package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.logState;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.millisSince;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.resourceWithSameFileName;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.util.EcoreUtil;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.resolve.AtomicEChangeResolverHelper;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.TransactionGraphExporter;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.RecordingScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.RecordingScenarioTest.RecordedChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ScenarioRunner;
import tools.vitruv.transactions.management.locking.C2PLScheduler;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;

/**
 * Applies recorded scenarios with the Transaction Manager (branch implement-transactions of
 * <a href="https://github.com/vitruv-tools/Transaction-Manager">Transaction-Manager</a>).
 *
 * <p>Every recorded change of a scenario (one {@code change(...)} call, see {@link RecordedChange}) becomes one
 * transaction. The transaction manager applies the atomic changes of a transaction directly to the models, without
 * consistency preservation: a transaction therefore contains the change of the role and the changes the reactions made
 * while propagating it in the recording VSUM (roleChanges and reactionChanges). The {@link C2PLScheduler} (conservative
 * two-phase locking) acquires the locks of all atomic changes of a transaction before applying it; a transaction that
 * needs a lock held by another one is blocked and restarted later, a transaction whose atomic change cannot be applied
 * is rolled back (aborted).
 */
public final class TransactionManagerIntegration {

    /** Prevents instances: only static methods. */
    private TransactionManagerIntegration() {
    }

    /**
     * Applies the transactions of both recordings with the transaction manager and returns the time in ms.
     *
     * <p>Runs on a fresh copy of the initial state in vsumFolder/tm-sequential (one thread: all transactions of a, then
     * those of b, one per round) or vsumFolder/tm-parallel (two threads: round i holds the i-th transaction of a and of
     * b). Every round gets a new {@link C2PLScheduler} and ends when all its transactions are done, so the transactions
     * of one scenario stay in their order and only transactions of the same round can block each other. Logs
     * admissions, blocks, commits and aborts (see {@link TransactionRecorder}), logs the resulting state, collects the
     * final values of the conflict locations in conflict and writes the run as graph, e.g.
     * target/graphs/R6_R9_tm-sequential.svg (see {@link TransactionGraphExporter}). Example log lines:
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
     * @param conflict   receives the final values of the conflict locations of a and b in this run
     */
    public static long applyWithTransactionManager(Path vsumFolder, boolean parallel, RecordingScenarioTest a, RecordingScenarioTest b,
            Conflict conflict) throws Exception {
        String mode = parallel ? "tm-parallel" : "tm-sequential";
        RecordingScenarioTest target = ScenarioRunner.openInitialState(vsumFolder, mode);
        conflict.startRun(target, false);
        Map<RecordingScenarioTest, Map<Uuid, EObject>> createdElements = Map.of(a, new HashMap<>(), b, new HashMap<>());
        // parallel: round i holds the i-th change of a and of b; sequential: one round per change, first those of a,
        // then those of b. Rounds beyond the changes of a scenario are skipped below.
        int count = Math.max(a.changes().size(), b.changes().size());
        List<List<RecordingScenarioTest>> rounds = new ArrayList<>();
        for (RecordingScenarioTest scenario : parallel ? List.of(a) : List.of(a, b)) {
            for (int i = 0; i < count; i++) {
                rounds.add(parallel ? List.of(a, b) : List.of(scenario));
            }
        }

        Map<RecordingScenarioTest, Integer> next = new HashMap<>(Map.of(a, 0, b, 0));
        TransactionRecorder recorder = new TransactionRecorder(mode, target.vsum, conflict.locations());
        // start() registers at a static list of Vitruvius (for the whole JVM): stop() in finally, also if the run fails
        recorder.start();
        long start = System.nanoTime();
        long millis;
        try {
            int roundNumber = 0;
            for (List<RecordingScenarioTest> round : rounds) {
                List<RecordingScenarioTest> admitted = new ArrayList<>();
                for (RecordingScenarioTest scenario : round) {
                    int index = next.get(scenario);
                    if (index < scenario.changes().size() && scenario.changes().get(index).roleChanges().isEmpty()) {
                        // nothing was committed when recorded: the transaction manager rejects empty transactions
                        next.put(scenario, index + 1);
                        log(mode, scenario.name() + " change " + (index + 1) + "/" + scenario.changes().size() + " skipped (nothing changed when recorded)");
                    } else if (index < scenario.changes().size()) {
                        admitted.add(scenario);
                    }
                }
                if (admitted.isEmpty()) {
                    // a round needs at least one transaction (e.g. for the graph): no scheduler, no round number
                    continue;
                }
                roundNumber++;
                C2PLScheduler scheduler = new C2PLScheduler(target.vsum, parallel ? 2 : 1);
                scheduler.addListener(recorder);
                // resolve all transactions of the round first, then admit them one right after the other: a transaction
                // runs as soon as it is admitted, so they overlap only if nothing else happens in between
                Map<Transaction, VitruviusChange<EObject>> transactions = new LinkedHashMap<>();
                for (RecordingScenarioTest scenario : admitted) {
                    int index = next.get(scenario);
                    next.put(scenario, index + 1);
                    RecordedChange change = scenario.changes().get(index);
                    List<EChange<Uuid>> withUuids = new ArrayList<>(change.roleChanges());
                    withUuids.addAll(change.reactionChanges());
                    try {
                        VitruviusChange<EObject> transaction = resolve(withUuids, createdElements.get(scenario), target.vsum);
                        transactions.put(new Transaction(scenario.name(), index + 1, scenario.changes().size(), roundNumber,
                                transaction.getEChanges(), change.roleChanges().size(), target.vsum.getUuidResolver()), transaction);
                    } catch (RuntimeException e) {
                        recorder.notAdmitted(new Transaction(scenario.name(), index + 1, scenario.changes().size(), roundNumber,
                                List.of(), 0, target.vsum.getUuidResolver()), e);
                    }
                }
                transactions.forEach((transaction, change) -> {
                    // admit() first: admitTransaction calls observeAdmission, which maps the new state to it
                    recorder.admit(transaction);
                    scheduler.admitTransaction(change);
                });
                scheduler.waitForApplicationOfRunningTransactions();
                recorder.endRound(roundNumber);
            }
            millis = millisSince(start);
        } finally {
            recorder.stop();
        }

        logState(mode, target);
        conflict.endRun(target);
        TransactionGraphExporter.write(a.name() + "_" + b.name(), recorder);
        target.vsum.dispose();
        return millis;
    }

    /**
     * Resolves the UUIDs of the transaction to the elements of the target VSUM.
     *
     * <p>Elements of the initial state have the same UUID in every copy and are found by it; resources are found by
     * their file name. An element created by the scenario gets a new object, kept per scenario, so that its later
     * transactions refer to the same object (the transaction manager registers it under a new UUID, so the recorded
     * UUID is not known to the target VSUM). Example: the CreateEObject of FrontBrakeDiscHole1 in transaction 3 of R1
     * creates a new Cylinder; "Added FrontBrakeDiscHole1 to FrontBrakeDiscVented.tools" in the same transaction refers
     * to this Cylinder.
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
                // a new element: create its object once, later transactions of the scenario find it in created
                created.put(create.getAffectedElement(), EcoreUtil.create(create.getAffectedEObjectType()));
            }
            // created elements of the scenario first, otherwise by UUID; resources of the recording VSUM by file name
            resolved.add(AtomicEChangeResolverHelper.resolveChange(eChange,
                    uuid -> created.containsKey(uuid) ? created.get(uuid) : resolver.getEObject(uuid),
                    resource -> resourceWithSameFileName(target, resource)));
        }
        return VitruviusChangeFactory.getInstance().createTransactionalChange(resolved);
    }
}
