package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest.POSTCONDITIONS;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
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
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ChangeTime;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.TransactionStatus;
import tools.vitruv.transactions.management.locking.C2PLScheduler;
import tools.vitruv.transactions.management.locking.LockComputer;
import tools.vitruv.transactions.management.locking.ReactionFootprintLockComputer;
import tools.vitruv.transactions.management.locking.S2PLScheduler;
import tools.vitruv.transactions.management.scheduling.Scheduler;
import tools.vitruv.transactions.management.scheduling.TransactionExecutorThread;
import tools.vitruv.transactions.management.scheduling.SchedulingEventObserver;

/**
 * Applies recorded scenarios with the Transaction Manager (https://github.com/vitruv-tools/Transaction-Manager, branch
 * implement-transactions).
 *
 * <p>Every change of a scenario (one {@code change(...)} call) becomes one transaction. There are two protocols
 * ({@link Protocol}):
 * <ul>
 * <li>{@link Protocol#C2PL}: the {@link C2PLScheduler} (conservative two-phase locking) applies the atomic changes of a
 * transaction directly to the models, without consistency preservation: a transaction therefore contains the change of the
 * role and the changes the reactions made while propagating it in the recording VSUM. It acquires the locks of all atomic
 * changes before applying them; a transaction that needs a lock held by another one is blocked and restarted later, a
 * transaction whose atomic change cannot be applied is rolled back (aborted). The changes of the reactions are applied as
 * recorded, including the list positions of the recording VSUM, which may not exist after the other scenario.</li>
 * <li>{@link Protocol#S2PL}: the {@link S2PLScheduler} (strict two-phase locking) gets only the change of the role and
 * propagates it through the reactions of the VSUM, locking every propagation step (with the footprints of the reactions,
 * {@link ReactionFootprintLockComputer}). The reactions run on the current state, so their positions are always valid, and the
 * notifications and correspondences are produced.</li>
 * </ul>
 */
public final class TransactionManagerIntegration {

    /** Only static methods. */
    private TransactionManagerIntegration() {
    }

    /** The protocols of the Transaction Manager that apply the recorded transactions. */
    public enum Protocol {
        /** Conservative two-phase locking: applies the recorded atomic changes, including those of the reactions. */
        C2PL,
        /** Strict two-phase locking: propagates the change of the role through the reactions. */
        S2PL
    }

    /**
     * A recorded scenario and its transactions: per change the atomic changes of the role and of the reactions, with UUIDs.
     * Example: R1 has three transactions; the second holds "FrontBrakeDisk ventilated false to true" (role) and "BOM
     * specification solid to vented" (reaction).
     *
     * @param scenario    the recorded scenario
     * @param transactions per change the atomic changes of the role followed by those of the reactions
     * @param roleChanges  per change only the atomic changes of the role (the first part of the transaction), which the reactions
     *                     of another VSUM propagate themselves ({@link Protocol#S2PL})
     */
    public record TransactionRecording(RecordingScenarioTest scenario, List<List<EChange<Uuid>>> transactions,
            List<List<EChange<Uuid>>> roleChanges) {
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
        List<List<EChange<Uuid>>> roleChanges = new ArrayList<>();
        RecordingScenarioTest scenario = ScenarioRunner.record(vsumFolder, name,
                test -> test.vsum.addChangePropagationListener(new TransactionRecorder(test.vsum, transactions, roleChanges)));
        return new TransactionRecording(scenario, transactions, roleChanges);
    }

    /** Collects per propagation the change of the role (already with UUIDs) and the changes of the reactions (converted to UUIDs). */
    private static final class TransactionRecorder implements ChangePropagationListener {
        /** The recording VSUM. */
        private final InternalVirtualModel vsum;
        /** The transactions recorded so far, one per propagation. */
        private final List<List<EChange<Uuid>>> transactions;
        /** The changes of the role of each propagation, without those of the reactions. */
        private final List<List<EChange<Uuid>>> roleChanges;
        /** The transaction of the running propagation. */
        private List<EChange<Uuid>> transaction;
        /** The change of the role of the running propagation. */
        private List<EChange<Uuid>> roleChange;
        /** The UUIDs of all elements when the running propagation started. */
        private Map<EObject, Uuid> uuidsBefore;

        /**
         * @param vsum         the VSUM the scenario runs on
         * @param transactions the list to add a transaction to after every propagation
         * @param roleChanges  the list to add the change of the role (without the reactions) to after every propagation
         */
        TransactionRecorder(InternalVirtualModel vsum, List<List<EChange<Uuid>>> transactions, List<List<EChange<Uuid>>> roleChanges) {
            this.vsum = vsum;
            this.transactions = transactions;
            this.roleChanges = roleChanges;
        }

        /** Starts the transaction with the change of the role (already with UUIDs) and remembers the UUIDs of all elements. */
        @Override
        public void startedChangePropagation(VitruviusChange<Uuid> change) {
            transaction = new ArrayList<>(change.copy().getEChanges());
            roleChange = new ArrayList<>(transaction);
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
            roleChanges.add(roleChange);
        }
    }

    // ------------------------------------------------------------------ apply

    /**
     * Applies the transactions of both recordings with the {@link C2PLScheduler} on a fresh copy of the initial state in
     * vsumFolder/tm-sequential-A-B (one thread: a, then b; e.g. tm-sequential-R1-R7) or vsumFolder/tm-parallel (two threads).
     * Every transaction is submitted after the commit (or abort) of the one before it in its scenario; in parallel, the two
     * scenarios are chains that do not wait for each other, see {@code runChains}. Logs admissions, blocks, commits and aborts, prints the resulting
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
        return apply(vsumFolder, parallel, Protocol.C2PL, a, b);
    }

    /**
     * Like {@link #applyWithTransactionManager}, but with the {@link S2PLScheduler}: only the change of the role of every
     * transaction is submitted, and the reactions of the target VSUM propagate it, so the positions of the changes of the reactions are
     * computed on the current state. The dialogs of the reactions are answered as in the recordings (see
     * {@link RecordingScenarioTest#answerAs}), the notifications and correspondences are produced, and all postconditions of the
     * scenarios ({@link tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest#POSTCONDITIONS}) are checked. The
     * VSUM copies are vsumFolder/s2pl-sequential-A-B and vsumFolder/s2pl-parallel. In parallel, every scenario is a chain: the commit
     * (or abort) of a change submits the next change of the same scenario ({@link ChainedS2PLScheduler}), the chains do not wait for
     * each other. Sequentially, a, then b (each change after the commit of the one before).
     *
     * @param vsumFolder the folder for the VSUM copies, e.g. a JUnit {@code @TempDir}
     * @param parallel   whether the transactions of a and b run in two threads
     * @param a          the first recording, e.g. of R1
     * @param b          the second recording, e.g. of R7
     */
    public static ReplayResult applyWithS2PL(Path vsumFolder, boolean parallel, TransactionRecording a, TransactionRecording b)
            throws Exception {
        return apply(vsumFolder, parallel, Protocol.S2PL, a, b);
    }

    private static ReplayResult apply(Path vsumFolder, boolean parallel, Protocol protocol, TransactionRecording a, TransactionRecording b)
            throws Exception {
        boolean s2pl = protocol == Protocol.S2PL;
        // TEMPORARY diagnostic: the reactions log which of them passed their precondition check at TRACE level
        if (System.getenv("EXPERIMENT_REACTION_TRACE") != null) {
            org.apache.logging.log4j.core.config.Configurator.setLevel(System.getenv("EXPERIMENT_REACTION_TRACE"),
                    org.apache.logging.log4j.Level.TRACE);
        }
        // the order is part of the name, so that an application in the other order (b, then a) gets its own copy
        String mode = (s2pl ? "s2pl-" : "tm-") + (parallel ? "parallel" : "sequential-" + a.name() + "-" + b.name());
        RecordingScenarioTest target = ScenarioRunner.openInitialState(vsumFolder, mode);
        if (s2pl) {
            target.answerAs(List.of(a.scenario(), b.scenario()));
        }
        Map<TransactionRecording, Map<Uuid, EObject>> createdElements = Map.of(a, new HashMap<>(), b, new HashMap<>());

        // sequential: one round per transaction, first all of a, then all of b; parallel: two chains, see runChains
        List<List<TransactionRecording>> rounds = new ArrayList<>();
        if (!parallel) {
            for (TransactionRecording recording : List.of(a, b)) {
                for (int i = 0; i < recording.transactions().size(); i++) {
                    rounds.add(List.of(recording));
                }
            }
        }

        // S2PL: the UUIDs the scheduler assigned to the elements a transaction creates, see rememberTargetUuids
        Map<TransactionState<EObject>, List<Uuid>> targetUuids = new ConcurrentHashMap<>();
        ThreadLocal<TransactionState<EObject>> running = new ThreadLocal<>();
        if (s2pl) {
            target.vsum.addChangePropagationListener(rememberTargetUuids(mode, target.vsum, running, targetUuids));
        }
        // written by the scheduler threads (aborts) and the main thread
        List<RecordedChangeReplayResult> failures = new CopyOnWriteArrayList<>();
        // the time of each change, see ChangeTime (written by the scheduler threads)
        List<ChangeTime> changeTimes = new CopyOnWriteArrayList<>();
        Map<TransactionRecording, Integer> next = new HashMap<>(Map.of(a, 0, b, 0));
        long start = System.nanoTime();
        if (parallel) {
            runChains(mode, target, s2pl, a, b, createdElements, targetUuids, running, failures, changeTimes);
        }
        for (List<TransactionRecording> round : rounds) {
            Scheduler<EObject> scheduler = s2pl
                    ? new S2PLScheduler(target.vsum, 1, new ReactionFootprintLockComputer(target.vsum))
                    : new C2PLScheduler(target.vsum, 1);
            Map<TransactionState<EObject>, CreatedByTransaction> createdByTransaction = new HashMap<>();
            LoggingObserver observer = new LoggingObserver(mode, running, failures);
            scheduler.addListener(observer);
            diagLabels = observer.labels;
            // the change of this round (a round has one) and the time its transaction was admitted
            String[] timedScenario = new String[1];
            int[] timedChange = new int[1];
            long[] admittedAt = new long[1];
            for (TransactionRecording recording : round) {
                int index = next.get(recording);
                if (index >= recording.transactions().size()) {
                    continue;
                }
                next.put(recording, index + 1);
                String label = recording.name() + " change " + (index + 1) + "/" + recording.transactions().size();
                RecordedChange change = index < recording.scenario().changes().size() ? recording.scenario().changes().get(index) : null;
                try {
                    VitruviusChange<EObject> transaction = resolve((s2pl ? recording.roleChanges() : recording.transactions()).get(index),
                            createdElements.get(recording), target.vsum);
                    observer.admitting.set(label);
                    observer.admittingChange.set(change);
                    log(mode, label + " admitted (" + transaction.getEChanges().size() + " atomic changes)");
                    timedScenario[0] = recording.name();
                    timedChange[0] = index + 1;
                    admittedAt[0] = System.nanoTime();
                    TransactionState<EObject> admitted = scheduler.admitTransaction(transaction);
                    if (s2pl) {
                        createdByTransaction.put(admitted, new CreatedByTransaction(createdElements.get(recording),
                                createdElementsOf((s2pl ? recording.roleChanges() : recording.transactions()).get(index))));
                    }
                } catch (RuntimeException e) {
                    log(mode, label + " FAILED to resolve: " + e);
                    if (change != null) {
                        failures.add(new RecordedChangeReplayResult(change, e));
                    }
                }
            }
            scheduler.waitForApplicationOfRunningTransactions();
            if (timedScenario[0] != null) {
                changeTimes.add(new ChangeTime(timedScenario[0], timedChange[0], System.nanoTime() - admittedAt[0]));
            }
            if (s2pl) {
                replaceByElementsInModel(createdByTransaction, targetUuids, target.vsum.getUuidResolver());
            }
        }
        long millis = millisSince(start);

        logState(mode, target);
        // what holds after each scenario: checked before the VSUM is disposed (they read the models through views)
        List<PostconditionFailure> postconditionFailures = ScenarioRunner.checkPostconditions(mode, target,
                List.of(a.name(), b.name()), s2pl ? POSTCONDITIONS : STATE_POSTCONDITIONS);
        List<String> state = VsumState.of(target);
        target.vsum.dispose();
        return new ReplayResult(millis, failures, postconditionFailures, state, changeTimes);
    }

    /** A scheduler that can admit transactions from its observers (see {@link ChainedS2PLScheduler}). */
    private interface ChainScheduler extends Scheduler<EObject> {
        /**
         * Admits and starts a transaction like {@code admitTransaction}, but without the monitor of the scheduler and without
         * reporting the admission to the observers.
         *
         * @param change      the change of the transaction
         * @param beforeStart called with the transaction before it starts to run, e.g. to name it for the log
         */
        default TransactionState<EObject> admitConcurrently(VitruviusChange<EObject> change, Consumer<TransactionState<EObject>> beforeStart) {
            return admitConcurrently(change, beforeStart, false);
        }

        /**
         * Like {@link #admitConcurrently(VitruviusChange, Consumer)}; with {@code reserved}, {@link #reserve()} was called for this
         * transaction before, so it is not counted again.
         */
        TransactionState<EObject> admitConcurrently(VitruviusChange<EObject> change, Consumer<TransactionState<EObject>> beforeStart,
                boolean reserved);

        /**
         * Counts a transaction that is going to be admitted by another thread, so that the wait loop of the scheduler does not end
         * before it was admitted and ran.
         */
        void reserve();

        /** Takes back a reservation of which no transaction was admitted, and wakes the wait loop so that it checks its counter. */
        void release();
    }

    /** The same for the C2PL scheduler. */
    private static final class ChainedC2PLScheduler extends C2PLScheduler implements ChainScheduler {
        /** Admissions are serialised among themselves (not with the wait loop). */
        private final Object admissionLock = new Object();

        ChainedC2PLScheduler(InternalVirtualModel vsum, int maximumConcurrentNumberOfThreads) {
            super(vsum, maximumConcurrentNumberOfThreads);
        }

        @Override
        public TransactionState<EObject> admitConcurrently(VitruviusChange<EObject> change, Consumer<TransactionState<EObject>> beforeStart,
                boolean reserved) {
            synchronized (admissionLock) {
                var transaction = lockManager.submitTransaction(change);
                beforeStart.accept(transaction);
                if (!reserved) {
                    submittedTasksCounter.incrementAndGet();
                }
                startExecutionOf(createNewExecutorThread(transaction));
                return transaction;
            }
        }

        @Override
        public void reserve() {
            submittedTasksCounter.incrementAndGet();
        }

        @Override
        public void release() {
            submittedTasksCounter.decrementAndGet();
            // a result that changes nothing, only to let the wait loop check its counter again
            finishedThreadQueue.offer(new TransactionExecutorThread.Result<>(TransactionStatus.BLOCKED, List.of()));
        }
    }

    /**
     * An S2PL scheduler that admits transactions from its observers. {@code admitTransaction} and
     * {@code waitForApplicationOfRunningTransactions} are both synchronized on the scheduler, and the wait loop holds the monitor
     * until all transactions are done, so an observer (running on a scheduler thread, before the result of the transaction reaches
     * the wait loop) cannot call {@code admitTransaction}. {@link #admitConcurrently} does what it does without the monitor. The
     * counter of the running transactions still includes the transaction that is finishing, so the wait loop of the scheduler does
     * not end before the transaction admitted by its observer is done, and it restarts blocked transactions as usual.
     */
    private static final class ChainedS2PLScheduler extends S2PLScheduler implements ChainScheduler {
        /** Admissions are serialised among themselves (not with the wait loop). */
        private final Object admissionLock = new Object();

        ChainedS2PLScheduler(InternalVirtualModel vsum, int maximumConcurrentNumberOfThreads, LockComputer locks) {
            super(vsum, maximumConcurrentNumberOfThreads, locks);
        }

        @Override
        public TransactionState<EObject> admitConcurrently(VitruviusChange<EObject> change, Consumer<TransactionState<EObject>> beforeStart,
                boolean reserved) {
            synchronized (admissionLock) {
                var transaction = lockManager.submitTransaction(change);
                beforeStart.accept(transaction);
                if (!reserved) {
                    submittedTasksCounter.incrementAndGet();
                }
                startExecutionOf(createNewExecutorThread(transaction));
                return transaction;
            }
        }

        @Override
        public void reserve() {
            submittedTasksCounter.incrementAndGet();
        }

        @Override
        public void release() {
            submittedTasksCounter.decrementAndGet();
            // a result that changes nothing, only to let the wait loop check its counter again
            finishedThreadQueue.offer(new TransactionExecutorThread.Result<>(TransactionStatus.BLOCKED, List.of()));
        }
    }

    /** Logs the events of the scheduler, names the transactions, records the aborts and calls {@code onFinished} for commits and aborts. */
    private static final class LoggingObserver implements SchedulingEventObserver<EObject> {
        private final String mode;
        private final ThreadLocal<TransactionState<EObject>> running;
        private final List<RecordedChangeReplayResult> failures;
        /** "R1 change 2/3" of each transaction. */
        final Map<TransactionState<EObject>, String> labels = new ConcurrentHashMap<>();
        /** The recorded change of each transaction. */
        final Map<TransactionState<EObject>, RecordedChange> changes = new ConcurrentHashMap<>();
        /** The label and change of the transaction being admitted by {@code admitTransaction} (admitted by one thread). */
        final AtomicReference<String> admitting = new AtomicReference<>();
        final AtomicReference<RecordedChange> admittingChange = new AtomicReference<>();
        /** Called with a transaction that committed or aborted, on the thread that ran it. */
        volatile Consumer<TransactionState<EObject>> onFinished = transaction -> { };

        LoggingObserver(String mode, ThreadLocal<TransactionState<EObject>> running, List<RecordedChangeReplayResult> failures) {
            this.mode = mode;
            this.running = running;
            this.failures = failures;
        }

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

        /** The scheduler thread that runs the transaction also assigns its UUIDs and propagates it: see rememberTargetUuids. */
        @Override
        public void observeRunning(TransactionState<EObject> transaction) {
            running.set(transaction);
        }

        /** Logs e.g. "R1 change 2/3 restarted" (S2PL: chosen as deadlock victim, the propagation is reverted and repeated). */
        @Override
        public void observeMarkAsDeadlockVictim(TransactionState<EObject> victim) {
            log(mode, labels.get(victim) + " chosen as DEADLOCK victim, restarted");
        }

        /** Logs e.g. "R1 change 2/3 committed". */
        @Override
        public void observeCommit(TransactionState<EObject> transaction) {
            log(mode, labels.get(transaction) + " committed");
            onFinished.accept(transaction);
        }

        /** Logs e.g. "R7 change 1/2 ABORTED (rolled back)" and records the change as failed, with the cause the scheduler reports (may be null). */
        @Override
        public void observeAbort(TransactionState<EObject> transaction, Throwable cause) {
            log(mode, labels.get(transaction) + " ABORTED (rolled back)");
            if (changes.containsKey(transaction)) {
                failures.add(new RecordedChangeReplayResult(changes.get(transaction), new IllegalStateException(
                        labels.get(transaction) + " aborted (rolled back)" + (cause == null ? "" : ": " + cause.getMessage()), cause)));
            }
            onFinished.accept(transaction);
        }
    }

    /**
     * Applies the transactions of both recordings with the S2PL or C2PL scheduler as two chains running in parallel: the commit (or
     * abort) of a change submits the next change of the same scenario; the chains do not wait for each other, only the locks of the
     * scheduler order them. With S2PL, only the change of the role is submitted (the reactions propagate it) and, before the next
     * change is resolved, the elements the committed change created are replaced by the elements in the model (see
     * {@link #replaceByElementsInModel}); with C2PL, the recorded transaction with the changes of the reactions is applied as it is.
     * The first changes are admitted here, then the wait loop of the scheduler runs until all chains are done (it also restarts
     * the transactions that were blocked or chosen as deadlock victims).
     */
    private static void runChains(String mode, RecordingScenarioTest target, boolean s2pl, TransactionRecording a, TransactionRecording b,
            Map<TransactionRecording, Map<Uuid, EObject>> createdElements, Map<TransactionState<EObject>, List<Uuid>> targetUuids,
            ThreadLocal<TransactionState<EObject>> running, List<RecordedChangeReplayResult> failures, List<ChangeTime> changeTimes) {
        // The virtual model does not save after every propagation of the S2PL chains: saving also removes the correspondences of elements
        // that another running propagation has detached but not yet propagated, so the reactions of that propagation would not find them.
        // The models are saved once, when all chains are done.
        boolean manualSave = s2pl;
        if (manualSave) {
            target.vsum.setAutoSaveModels(false);
        }
        // TEMPORARY diagnostic, with the environment variable EXPERIMENT_LOCK_LOG: which locks the transactions request (see LockLogging)
        LockComputer stepLocks = new ReactionFootprintLockComputer(target.vsum);
        // TEMPORARY experiment, with the environment variable EXPERIMENT_CORR_LOCKS: a lock for the correspondences (see CorrespondenceLocks)
        if (s2pl && System.getenv(CorrespondenceLocks.ENABLED) != null) {
            stepLocks = new CorrespondenceLocks(stepLocks,
                    new tools.vitruv.dsls.reactions.runtime.access.ReactionsPropagationFootprints(target.vsum.getChangePropagationSpecifications()));
        }
        LockLogging lockLogging = null;
        if (s2pl && System.getenv(LockLogging.ENABLED) != null) {
            lockLogging = new LockLogging(stepLocks, running, mode);
            stepLocks = lockLogging;
        }
        ChainScheduler scheduler = s2pl
                ? new ChainedS2PLScheduler(target.vsum, 2, stepLocks)
                : new ChainedC2PLScheduler(target.vsum, 2);
        LoggingObserver observer = new LoggingObserver(mode, running, failures);
        scheduler.addListener(observer);
        diagLabels = observer.labels;
        Map<TransactionRecording, Integer> next = new ConcurrentHashMap<>(Map.of(a, 0, b, 0));
        Map<TransactionState<EObject>, TransactionRecording> chainOf = new ConcurrentHashMap<>();
        Map<TransactionState<EObject>, CreatedByTransaction> createdByTransaction = new ConcurrentHashMap<>();
        // per transaction: the number of its change in the scenario and the time (System.nanoTime) it was admitted, see ChangeTime
        Map<TransactionState<EObject>, long[]> admittedAs = new ConcurrentHashMap<>();
        // TEMPORARY experiment, with the environment variable EXPERIMENT_RESOLVER_THREAD: the next change is resolved and admitted by a
        // dedicated thread instead of the scheduler thread that ran the previous change. Resolving looks up elements by UUID, which marks
        // them as touched in the transaction of the calling thread (ElementRemovalTracker); on a scheduler thread, that transaction ends
        // with the next transaction of this thread, which may be after another scenario removed the elements: "dangling object".
        boolean separateThread = System.getenv("EXPERIMENT_RESOLVER_THREAD") != null;
        ExecutorService resolverThread = separateThread ? Executors.newSingleThreadExecutor(r -> new Thread(r, "chain-resolver")) : null;
        BiConsumer<TransactionRecording, Boolean> admitNext = new BiConsumer<>() {
            @Override
            public void accept(TransactionRecording recording, Boolean reserved) {
                // a change that cannot be resolved is recorded as failed; the chain goes on with the next one
                while (true) {
                    int index = next.get(recording);
                    List<List<EChange<Uuid>>> transactions = s2pl ? recording.roleChanges() : recording.transactions();
                    if (index >= transactions.size()) {
                        if (reserved) {
                            scheduler.release();
                        }
                        return;
                    }
                    next.put(recording, index + 1);
                    String label = recording.name() + " change " + (index + 1) + "/" + transactions.size();
                    RecordedChange change = index < recording.scenario().changes().size() ? recording.scenario().changes().get(index) : null;
                    try {
                        VitruviusChange<EObject> transaction = resolve(transactions.get(index), createdElements.get(recording), target.vsum);
                        log(mode, label + " admitted (" + transaction.getEChanges().size() + " atomic changes)");
                        long admittedAt = System.nanoTime();
                        int changeNumber = index + 1;
                        scheduler.admitConcurrently(transaction, admitted -> {
                            admittedAs.put(admitted, new long[] { changeNumber, admittedAt });
                            observer.labels.put(admitted, label);
                            if (change != null) {
                                observer.changes.put(admitted, change);
                            }
                            chainOf.put(admitted, recording);
                            createdByTransaction.put(admitted, new CreatedByTransaction(createdElements.get(recording),
                                    createdElementsOf(transactions.get(index))));
                        }, reserved);
                        return;
                    } catch (RuntimeException e) {
                        log(mode, label + " FAILED to resolve: " + e);
                        if (change != null) {
                            failures.add(new RecordedChangeReplayResult(change, e));
                        }
                    }
                }
            }
        };
        LockLogging finalLockLogging = lockLogging;
        observer.onFinished = finished -> {
            long[] admission = admittedAs.remove(finished);
            TransactionRecording finishedRecording = chainOf.get(finished);
            if (admission != null && finishedRecording != null) {
                changeTimes.add(new ChangeTime(finishedRecording.name(), (int) admission[0], System.nanoTime() - admission[1]));
            }
            if (finalLockLogging != null) {
                finalLockLogging.finished(finished, observer.labels.get(finished));
            }
            TransactionRecording recording = chainOf.get(finished);
            Runnable followUp = () -> {
                try {
                    if (s2pl) {
                        replaceByElementsInModel(Map.of(finished, createdByTransaction.get(finished)), targetUuids,
                                target.vsum.getUuidResolver());
                    }
                    if (recording != null) {
                        admitNext.accept(recording, separateThread);
                    }
                } catch (RuntimeException e) {
                    log(mode, "chain of " + (recording == null ? "?" : recording.name()) + " FAILED: " + e);
                }
            };
            if (!separateThread) {
                followUp.run();
            } else if (recording != null
                    && next.get(recording) < (s2pl ? recording.roleChanges() : recording.transactions()).size()) {
                scheduler.reserve();
                resolverThread.execute(followUp);
            }
        };
        admitNext.accept(a, false);
        admitNext.accept(b, false);
        scheduler.waitForApplicationOfRunningTransactions();
        if (resolverThread != null) {
            resolverThread.shutdown();
        }
        if (manualSave) {
            target.vsum.save();
            target.vsum.setAutoSaveModels(true);
        }
    }

    /**
     * The elements a transaction of a scenario creates, for the S2PL scheduler: the objects {@link #resolve} created for them
     * ({@code objects}, shared by all transactions of the scenario, by the UUID of the recording) and the UUIDs of the recording in
     * the order of the creating changes.
     */
    private record CreatedByTransaction(Map<Uuid, EObject> objects, List<Uuid> recordedUuids) {
    }

    /** The UUIDs (of the recording) of the elements the changes create, in order. */
    private static List<Uuid> createdElementsOf(List<EChange<Uuid>> changes) {
        List<Uuid> created = new ArrayList<>();
        for (EChange<Uuid> change : changes) {
            if (change instanceof CreateEObject<Uuid> create) {
                created.add(create.getAffectedElement());
            }
        }
        return created;
    }

    /**
     * A listener for the target VSUM that remembers the UUIDs of the elements a transaction creates in the S2PL scheduler. The
     * scheduler thread that runs a transaction first calls {@code observeRunning}, which sets {@code running}, then assigns new
     * UUIDs to the objects resolved for the created elements and propagates the change. The propagator creates a <em>new</em>
     * object for every created element ({@code AtomicEChangeUuidResolver}) and registers it under that UUID, so the resolved
     * object never enters the model. The listener is called on the same thread at the start of the propagation with the change
     * that has these UUIDs, so they are stored for the running transaction; after a restart (deadlock victim) the later ones
     * replace them.
     */
    /** TEMPORARY diagnostic (EXPERIMENT_PROPAGATION_LOG): the labels of the transactions of the running chains, set by runChains. */
    private static volatile Map<TransactionState<EObject>, String> diagLabels;

    /** TEMPORARY diagnostic: the BOM items that correspond (tag "overlap") to the CAD part FrontCaliperBody, or "no part" if it is gone. */
    private static String diagCorrespondences(InternalVirtualModel vsum) {
        try {
            EObject part = null;
            for (var resource : vsum.getViewSourceModels()) {
                if (resource.getURI().lastSegment().equals("des.cad") && !resource.getContents().isEmpty()) {
                    for (var it = resource.getAllContents(); it.hasNext() && part == null;) {
                        EObject candidate = it.next();
                        if ("FrontCaliperBody".equals(tools.vitruv.methodologisttemplate.consistency.karaceing.KARaceIngUtil.nameOf(candidate))) {
                            part = candidate;
                        }
                    }
                }
            }
            if (part == null) {
                return "no part";
            }
            var view = vsum.getCorrespondenceModel().getEditableView(tools.vitruv.dsls.reactions.runtime.correspondence.ReactionsCorrespondence.class,
                    tools.vitruv.dsls.reactions.runtime.correspondence.CorrespondenceFactory.eINSTANCE::createReactionsCorrespondence);
            return "part in model=" + (part.eResource() != null) + " items=" + view.getCorrespondingEObjects(part, "overlap").stream()
                    .map(tools.vitruv.methodologisttemplate.consistency.karaceing.KARaceIngUtil::nameOf).toList();
        } catch (RuntimeException e) {
            return "error " + e;
        }
    }

    private static ChangePropagationListener rememberTargetUuids(String mode, InternalVirtualModel vsum,
            ThreadLocal<TransactionState<EObject>> running, Map<TransactionState<EObject>, List<Uuid>> targetUuids) {
        return new ChangePropagationListener() {
            @Override
            public void startedChangePropagation(VitruviusChange<Uuid> change) {
                TransactionState<EObject> transaction = running.get();
                if (transaction != null && System.getenv("EXPERIMENT_PROPAGATION_LOG") != null) {
                    Map<TransactionState<EObject>, String> labels = diagLabels;
                    String label = labels == null ? "?" : String.valueOf(labels.get(transaction));
                    if (label.startsWith("R2 change 2")) {
                        log(mode, "CORR start " + label + ": " + diagCorrespondences(vsum));
                    }
                }
                if (transaction != null) {
                    targetUuids.put(transaction, createdElementsOf(new ArrayList<>(change.getEChanges())));
                }
            }

            @Override
            public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                if (System.getenv("EXPERIMENT_PROPAGATION_LOG") == null) {
                    return;
                }
                // TEMPORARY diagnostic: what the reactions changed and deleted while a transaction was propagated
                TransactionState<EObject> transaction = running.get();
                Map<TransactionState<EObject>, String> labels = diagLabels;
                String label = transaction == null || labels == null ? "?" : String.valueOf(labels.get(transaction));
                for (PropagatedChange propagatedChange : propagated) {
                    List<String> deletes = new ArrayList<>();
                    var consequential = propagatedChange.getConsequentialChanges().getEChanges();
                    for (EChange<EObject> eChange : consequential) {
                        if (eChange instanceof tools.vitruv.change.atomic.eobject.DeleteEObject<EObject> delete) {
                            deletes.add(delete.getAffectedElement().eClass().getName() + ":"
                                    + tools.vitruv.methodologisttemplate.consistency.karaceing.KARaceIngUtil.nameOf(delete.getAffectedElement()));
                        }
                    }
                    log(mode, "PROPAGATION " + label + " consequential changes=" + consequential.size() + " deleted=" + deletes);
                    if (label.startsWith("R2 change 2")) {
                        log(mode, "CORR end " + label + ": " + diagCorrespondences(vsum));
                    }
                    if (label.startsWith("R2 change 2")) {
                        Map<String, Integer> original = new java.util.TreeMap<>();
                        for (EChange<EObject> eChange : propagatedChange.getOriginalChange().getEChanges()) {
                            String kind = eChange.eClass().getName();
                            if (eChange instanceof tools.vitruv.change.atomic.feature.FeatureEChange<EObject, ?> feature) {
                                kind += " " + feature.getAffectedElement().eClass().getName() + "." + feature.getAffectedFeature().getName();
                            } else if (eChange instanceof tools.vitruv.change.atomic.eobject.EObjectExistenceEChange<EObject> existence) {
                                kind += " " + existence.getAffectedElement().eClass().getName();
                            }
                            original.merge(kind, 1, Integer::sum);
                        }
                        original.forEach((kind, count) -> log(mode, "ORIG " + label + " " + count + " x " + kind));
                    }
                    if (label.startsWith("R2 change 2") && !consequential.isEmpty()) {
                        Map<String, Integer> kinds = new java.util.TreeMap<>();
                        for (EChange<EObject> eChange : consequential) {
                            String kind = eChange.eClass().getName();
                            if (eChange instanceof tools.vitruv.change.atomic.feature.FeatureEChange<EObject, ?> feature) {
                                kind += " " + feature.getAffectedElement().eClass().getName() + "." + feature.getAffectedFeature().getName();
                            } else if (eChange instanceof tools.vitruv.change.atomic.eobject.EObjectExistenceEChange<EObject> existence) {
                                kind += " " + existence.getAffectedElement().eClass().getName();
                            }
                            kinds.merge(kind, 1, Integer::sum);
                        }
                        kinds.forEach((kind, count) -> log(mode, "KIND " + label + " " + count + " x " + kind));
                    }
                }
            }
        };
    }

    /**
     * Replaces the objects {@link #resolve} created for the elements of a scenario by the elements in the model of the target VSUM,
     * for the transactions of the round that created elements: the n-th created element of the transaction has the UUID of the
     * recording {@code recordedUuids.get(n)} and the UUID {@code targetUuids.get(transaction).get(n)} in the target VSUM. Later
     * transactions of the scenario then refer to the element in the model (an aborted transaction has not created anything).
     *
     * @param createdByTransaction the transactions of the round and the elements they create
     * @param targetUuids          the UUIDs the scheduler assigned to the created elements, see {@link #rememberTargetUuids}
     * @param resolver             the UUID resolver of the target VSUM
     */
    private static void replaceByElementsInModel(Map<TransactionState<EObject>, CreatedByTransaction> createdByTransaction,
            Map<TransactionState<EObject>, List<Uuid>> targetUuids, UuidResolver resolver) {
        createdByTransaction.forEach((transaction, created) -> {
            List<Uuid> target = targetUuids.get(transaction);
            if (target == null || target.size() != created.recordedUuids().size()) {
                return;
            }
            for (int i = 0; i < target.size(); i++) {
                if (resolver.hasEObject(target.get(i))) {
                    created.objects().put(created.recordedUuids().get(i), resolver.getEObject(target.get(i)));
                }
            }
        });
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
