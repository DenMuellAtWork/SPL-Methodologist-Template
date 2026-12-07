package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest.STATE_POSTCONDITIONS;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.logState;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.millisSince;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.resourceWithSameFileName;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.uuidsOfAllElements;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.EObject;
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
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest.RecordedChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.PostconditionFailure;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.RecordedChangeReplayResult;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;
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

    /** Only static methods. */
    private TransactionManagerIntegration() {
    }

    /**
     * A recorded scenario and its transactions: per change the atomic changes of the role and of the reactions, with UUIDs.
     * Example: R1 has three transactions; the second holds "FrontBrakeDisk ventilated false to true" (role) and "BOM
     * specification solid to vented" (reaction).
     */
    public record TransactionRecording(RecordingScenarioTest scenario, List<List<EChange<Uuid>>> transactions) {
        /** The name of the scenario, e.g. "R1". */
        public String name() {
            return scenario.name();
        }
    }

    // ------------------------------------------------------------------ record

    /**
     * Records the scenario (see {@link ScenarioRunner#record}) and its transactions. Example:
     * {@code TransactionRecording r1 = record(vsumFolder, "R1");}
     *
     * @param vsumFolder the folder for the VSUM copies, e.g. a JUnit {@code @TempDir}
     * @param name       the name of the scenario, e.g. "R1" (see {@link ScenarioRunner#SCENARIOS})
     */
    public static TransactionRecording record(Path vsumFolder, String name) throws Exception {
        List<List<EChange<Uuid>>> transactions = new ArrayList<>();
        RecordingScenarioTest scenario = ScenarioRunner.record(vsumFolder, name,
                test -> test.vsum.addChangePropagationListener(new TransactionRecorder(test.vsum, transactions)));
        return new TransactionRecording(scenario, transactions);
    }

    /** Collects per propagation the change of the role (already with UUIDs) and the changes of the reactions (converted to UUIDs). */
    private static final class TransactionRecorder implements ChangePropagationListener {
        /** The recording VSUM. */
        private final InternalVirtualModel vsum;
        /** The transactions recorded so far, one per propagation. */
        private final List<List<EChange<Uuid>>> transactions;
        /** The transaction of the running propagation. */
        private List<EChange<Uuid>> transaction;
        /** The UUIDs of all elements when the running propagation started. */
        private Map<EObject, Uuid> uuidsBefore;

        /**
         * @param vsum         the VSUM the scenario runs on
         * @param transactions the list to add a transaction to after every propagation
         */
        TransactionRecorder(InternalVirtualModel vsum, List<List<EChange<Uuid>>> transactions) {
            this.vsum = vsum;
            this.transactions = transactions;
        }

        /** Starts the transaction with the change of the role (already with UUIDs) and remembers the UUIDs of all elements. */
        @Override
        public void startedChangePropagation(VitruviusChange<Uuid> change) {
            transaction = new ArrayList<>(change.copy().getEChanges());
            uuidsBefore = uuidsOfAllElements(vsum);
        }

        /** Adds the changes of the reactions (converted to UUIDs) to the transaction and stores it. */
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
    }

    // ------------------------------------------------------------------ apply

    /**
     * Applies the transactions of both recordings with the {@link C2PLScheduler} on a fresh copy of the initial state in
     * vsumFolder/tm-sequential-A-B (one thread: a, then b; e.g. tm-sequential-R1-R7) or vsumFolder/tm-parallel (two threads).
     * The transactions are admitted in rounds - round i holds the i-th transaction of each scenario - so that the
     * transactions of one scenario stay in their order. Logs admissions, blocks, commits and aborts, prints the resulting
     * state, checks the state postconditions of both scenarios ({@link tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest#STATE_POSTCONDITIONS})
     * on it and returns the time in ms, the failed changes and the violated postconditions. A change fails if it cannot be
     * resolved or admitted (the exception is recorded) or if its transaction is aborted (recorded as IllegalStateException).
     * No reactions run, so the postconditions that depend on them (notifications, correspondences) cannot hold and are not checked.
     * Example log lines:
     * <pre>
     * 10:12:03.123 [tm-parallel] R1 change 2/3 admitted (4 atomic changes)
     * 10:12:03.130 [tm-parallel] R7 change 1/2 BLOCKED by [R1 change 2/3]
     * 10:12:03.200 [tm-parallel] R1 change 2/3 committed
     * </pre>
     *
     * @param vsumFolder the folder for the VSUM copies, e.g. a JUnit {@code @TempDir}
     * @param parallel   whether the transactions of a and b run in two threads
     * @param a          the first recording, e.g. of R1
     * @param b          the second recording, e.g. of R7
     */
    public static ReplayResult applyWithTransactionManager(Path vsumFolder, boolean parallel, TransactionRecording a, TransactionRecording b)
            throws Exception {
        // the order is part of the name, so that an application in the other order (b, then a) gets its own copy
        String mode = parallel ? "tm-parallel" : "tm-sequential-" + a.name() + "-" + b.name();
        RecordingScenarioTest target = ScenarioRunner.openInitialState(vsumFolder, mode);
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

        // written by the scheduler threads (aborts) and the main thread
        List<RecordedChangeReplayResult> failures = new CopyOnWriteArrayList<>();
        Map<TransactionRecording, Integer> next = new HashMap<>(Map.of(a, 0, b, 0));
        long start = System.nanoTime();
        for (List<TransactionRecording> round : rounds) {
            C2PLScheduler scheduler = new C2PLScheduler(target.vsum, parallel ? 2 : 1);
            Map<TransactionState<EObject>, String> labels = new ConcurrentHashMap<>();
            Map<TransactionState<EObject>, RecordedChange> changes = new ConcurrentHashMap<>();
            AtomicReference<String> admitting = new AtomicReference<>();
            AtomicReference<RecordedChange> admittingChange = new AtomicReference<>();
            scheduler.addListener(new SchedulingEventObserver<>() {
                /** Names the admitted transaction, e.g. "R1 change 2/3", for the following log lines. */
                @Override
                public void observeAdmission(TransactionState<EObject> transaction) {
                    labels.put(transaction, admitting.get());
                    if (admittingChange.get() != null) {
                        changes.put(transaction, admittingChange.get());
                    }
                }

                /** Logs e.g. "R7 change 1/2 BLOCKED by [R1 change 2/3]". */
                @Override
                public void observeBlockOf(TransactionState<EObject> blocked, java.util.Collection<TransactionState<EObject>> blocking) {
                    log(mode, labels.get(blocked) + " BLOCKED by " + blocking.stream().map(labels::get).collect(Collectors.toList()));
                }

                /** Logs e.g. "R1 change 2/3 committed". */
                @Override
                public void observeCommit(TransactionState<EObject> transaction) {
                    log(mode, labels.get(transaction) + " committed");
                }

                /** Logs e.g. "R7 change 1/2 ABORTED (rolled back)". */
                @Override
                public void observeAbort(TransactionState<EObject> transaction) {
                    log(mode, labels.get(transaction) + " ABORTED (rolled back)");
                    if (changes.containsKey(transaction)) {
                        failures.add(new RecordedChangeReplayResult(changes.get(transaction),
                                new IllegalStateException(labels.get(transaction) + " aborted (rolled back)")));
                    }
                }
            });
            for (TransactionRecording recording : round) {
                int index = next.get(recording);
                if (index >= recording.transactions().size()) {
                    continue;
                }
                next.put(recording, index + 1);
                String label = recording.name() + " change " + (index + 1) + "/" + recording.transactions().size();
                RecordedChange change = index < recording.scenario().changes().size() ? recording.scenario().changes().get(index) : null;
                try {
                    VitruviusChange<EObject> transaction = resolve(recording.transactions().get(index), createdElements.get(recording), target.vsum);
                    admitting.set(label);
                    admittingChange.set(change);
                    log(mode, label + " admitted (" + transaction.getEChanges().size() + " atomic changes)");
                    scheduler.admitTransaction(transaction);
                } catch (RuntimeException e) {
                    log(mode, label + " FAILED to resolve: " + e);
                    if (change != null) {
                        failures.add(new RecordedChangeReplayResult(change, e));
                    }
                }
            }
            scheduler.waitForApplicationOfRunningTransactions();
        }
        long millis = millisSince(start);

        logState(mode, target);
        // what holds after each scenario: checked before the VSUM is disposed (they read the models through views)
        List<PostconditionFailure> postconditionFailures = new ArrayList<>();
        for (TransactionRecording recording : List.of(a, b)) {
            try {
                STATE_POSTCONDITIONS.get(recording.name()).accept(target);
            } catch (AssertionError | RuntimeException e) {
                log(mode + " " + recording.name(), "postconditions FAILED: " + e);
                postconditionFailures.add(new PostconditionFailure(recording.name(), e));
            }
        }
        target.vsum.dispose();
        return new ReplayResult(millis, failures, postconditionFailures);
    }

    /**
     * Resolves the UUIDs of the transaction to the elements of the target VSUM. Elements created by the scenario are new
     * objects; they are kept per scenario, so that its later transactions refer to the same objects. Example: the
     * CreateEObject of FrontBrakeDiscHole1 in transaction 3 of R1 creates a new Cylinder; "Added FrontBrakeDiscHole1 to
     * FrontBrakeDiscVented.tools" in the same transaction refers to this Cylinder.
     *
     * @param transaction the atomic changes with UUIDs
     * @param created     the elements created so far by the scenario, by UUID; new elements are added
     * @param target      the VSUM to apply the transaction to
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
                    resource -> resourceWithSameFileName(target, resource)));
        }
        return VitruviusChangeFactory.getInstance().createTransactionalChange(resolved);
    }
}
