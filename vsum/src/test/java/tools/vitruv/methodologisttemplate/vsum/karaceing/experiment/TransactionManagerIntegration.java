package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.log;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.resolve.AtomicEChangeResolverHelper;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.C2PLScheduler;
import tools.vitruv.transactions.management.scheduling.SchedulingEventObserver;

/**
 * Applies recorded scenarios with the Transaction Manager (https://github.com/vitruv-tools/Transaction-Manager, branch
 * implement-transactions).
 *
 * <p>Every change of a scenario (one {@code change(...)} call) becomes one transaction. The transaction manager applies
 * the atomic changes of a transaction directly to the models, without consistency preservation: a transaction therefore
 * contains the change of the role and the changes the reactions made while propagating it in the recording VSUM. The
 * {@link C2PLScheduler} (conservative two-phase locking) acquires the locks of all atomic changes of a transaction before
 * applying it; a transaction that needs a lock held by another one is blocked and restarted later, a transaction whose
 * atomic change cannot be applied is rolled back (aborted).
 */
public final class TransactionManagerIntegration {

    private TransactionManagerIntegration() {
    }

    /** A recorded scenario and its transactions: per change the atomic changes of the role and of the reactions, with UUIDs. */
    public record TransactionRecording(RecordingScenarioTest scenario, List<List<EChange<Uuid>>> transactions) {
        public String name() {
            return scenario.name();
        }
    }

    // ------------------------------------------------------------------ record

    /** Records the scenario (see {@link ChangeRecordingUtil#record}) and its transactions. */
    public static TransactionRecording record(Path vsumFolder, String name) throws Exception {
        List<List<EChange<Uuid>>> transactions = new ArrayList<>();
        RecordingScenarioTest scenario = ChangeRecordingUtil.record(vsumFolder, name,
                test -> test.vsum.addChangePropagationListener(new TransactionRecorder(test.vsum, transactions)));
        return new TransactionRecording(scenario, transactions);
    }

    /** Collects per propagation the change of the role (already with UUIDs) and the changes of the reactions (converted to UUIDs). */
    private static final class TransactionRecorder implements ChangePropagationListener {
        private final InternalVirtualModel vsum;
        private final List<List<EChange<Uuid>>> transactions;
        private List<EChange<Uuid>> transaction;
        private Map<EObject, Uuid> uuidsBefore;

        TransactionRecorder(InternalVirtualModel vsum, List<List<EChange<Uuid>>> transactions) {
            this.vsum = vsum;
            this.transactions = transactions;
        }

        @Override
        public void startedChangePropagation(VitruviusChange<Uuid> change) {
            transaction = new ArrayList<>(change.copy().getEChanges());
            uuidsBefore = uuidsOfAllElements(vsum);
        }

        @Override
        public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
            UuidResolver resolver = vsum.getUuidResolver();
            Map<EObject, Uuid> uuidsOfRemovedElements = new HashMap<>();
            for (PropagatedChange change : propagated) {
                for (EChange<EObject> eChange : change.getConsequentialChanges().getEChanges()) {
                    // elements deleted by the reactions are no longer known to the resolver: use their UUID from before
                    transaction.add(AtomicEChangeResolverHelper.resolveChange(eChange,
                            element -> resolver.hasUuid(element) ? resolver.getUuid(element)
                                    : uuidsBefore.containsKey(element) ? uuidsBefore.get(element)
                                    : uuidsOfRemovedElements.computeIfAbsent(element, resolver::generateUuid),
                            resource -> resource));
                }
            }
            transactions.add(transaction);
        }

        private static Map<EObject, Uuid> uuidsOfAllElements(InternalVirtualModel vsum) {
            UuidResolver resolver = vsum.getUuidResolver();
            Map<EObject, Uuid> uuids = new HashMap<>();
            for (Resource resource : vsum.getViewSourceModels()) {
                resource.getAllContents().forEachRemaining(element -> {
                    if (resolver.hasUuid(element)) {
                        uuids.put(element, resolver.getUuid(element));
                    }
                });
            }
            return uuids;
        }
    }

    // ------------------------------------------------------------------ apply

    /**
     * Applies the transactions of both recordings with the {@link C2PLScheduler} on a fresh copy of the initial state in
     * vsumFolder/tm-sequential (one thread: a, then b) or vsumFolder/tm-parallel (two threads). The transactions are
     * admitted in rounds - round i holds the i-th transaction of each scenario - so that the transactions of one scenario
     * stay in their order. Logs admissions, blocks, commits and aborts, prints the resulting state and returns the time in ms.
     */
    public static long applyWithTransactionManager(Path vsumFolder, boolean parallel, TransactionRecording a, TransactionRecording b)
            throws Exception {
        String mode = parallel ? "tm-parallel" : "tm-sequential";
        RecordingScenarioTest target = new RecordingScenarioTest(mode);
        target.loadInitialState(Files.createDirectories(vsumFolder.resolve(mode)));
        Map<TransactionRecording, Map<Uuid, EObject>> createdElements = Map.of(a, new HashMap<>(), b, new HashMap<>());

        List<List<TransactionRecording>> rounds = new ArrayList<>();
        int roundCount = Math.max(a.transactions().size(), b.transactions().size());
        for (int i = 0; i < roundCount; i++) {
            if (parallel) {
                rounds.add(List.of(a, b));
            } else {
                rounds.add(List.of(a));
            }
        }
        if (!parallel) {
            for (int i = 0; i < roundCount; i++) {
                rounds.add(List.of(b));
            }
        }

        Map<TransactionRecording, Integer> next = new HashMap<>(Map.of(a, 0, b, 0));
        long start = System.nanoTime();
        for (List<TransactionRecording> round : rounds) {
            C2PLScheduler scheduler = new C2PLScheduler(target.vsum, parallel ? 2 : 1);
            Map<TransactionState<EObject>, String> labels = new ConcurrentHashMap<>();
            AtomicReference<String> admitting = new AtomicReference<>();
            scheduler.addListener(new SchedulingEventObserver<>() {
                @Override
                public void observeAdmission(TransactionState<EObject> transaction) {
                    labels.put(transaction, admitting.get());
                }

                @Override
                public void observeBlockOf(TransactionState<EObject> blocked, java.util.Collection<TransactionState<EObject>> blocking) {
                    log(mode, labels.get(blocked) + " BLOCKED by " + blocking.stream().map(labels::get).collect(Collectors.toList()));
                }

                @Override
                public void observeCommit(TransactionState<EObject> transaction) {
                    log(mode, labels.get(transaction) + " committed");
                }

                @Override
                public void observeAbort(TransactionState<EObject> transaction) {
                    log(mode, labels.get(transaction) + " ABORTED (rolled back)");
                }
            });
            for (TransactionRecording recording : round) {
                int index = next.get(recording);
                if (index >= recording.transactions().size()) {
                    continue;
                }
                next.put(recording, index + 1);
                String label = recording.name() + " change " + (index + 1) + "/" + recording.transactions().size();
                try {
                    VitruviusChange<EObject> transaction = resolve(recording.transactions().get(index), createdElements.get(recording), target.vsum);
                    admitting.set(label);
                    log(mode, label + " admitted (" + transaction.getEChanges().size() + " atomic changes)");
                    scheduler.admitTransaction(transaction);
                } catch (RuntimeException e) {
                    log(mode, label + " FAILED to resolve: " + e);
                }
            }
            scheduler.waitForApplicationOfRunningTransactions();
        }
        long millis = (System.nanoTime() - start) / 1_000_000;

        log(mode, "state: artefacts without feature " + target.artefactsWithoutFeature() + ", configurations "
                + target.checkConfigurations().summary());
        target.vsum.dispose();
        return millis;
    }

    /**
     * Resolves the UUIDs of the transaction to the elements of the target VSUM. Elements created by the scenario are new
     * objects; they are kept per scenario, so that its later transactions refer to the same objects.
     */
    private static VitruviusChange<EObject> resolve(List<EChange<Uuid>> transaction, Map<Uuid, EObject> created, InternalVirtualModel target) {
        UuidResolver resolver = target.getUuidResolver();
        List<EChange<EObject>> resolved = new ArrayList<>();
        for (EChange<Uuid> eChange : transaction) {
            if (eChange instanceof CreateEObject<Uuid> create && !created.containsKey(create.getAffectedElement())
                    && !resolver.hasEObject(create.getAffectedElement())) {
                created.put(create.getAffectedElement(), EcoreUtil.create(create.getAffectedEObjectType()));
            }
            resolved.add(AtomicEChangeResolverHelper.resolveChange(eChange,
                    uuid -> created.containsKey(uuid) ? created.get(uuid) : resolver.getEObject(uuid),
                    resource -> resourceIn(target, resource)));
        }
        return VitruviusChangeFactory.getInstance().createTransactionalChange(resolved);
    }

    /** The resource of the target VSUM with the same file name as the given one (of the recording VSUM). */
    private static Resource resourceIn(InternalVirtualModel target, Resource resource) {
        return target.getViewSourceModels().stream()
                .filter(candidate -> candidate.getURI().lastSegment().equals(resource.getURI().lastSegment()))
                .findFirst().orElse(resource);
    }
}
