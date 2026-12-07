package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.command.ApplyEChangeObserver;
import tools.vitruv.change.atomic.command.internal.ApplyEChangeSwitch;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.Transaction.Outcome;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.Transaction.Step;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.scheduling.SchedulingEventObserver;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict.Value;

/**
 * Observes a run of the transaction manager and logs its events, e.g. "R9 change 2/3 ABORTED at eChange 3/12 ...".
 *
 * <p>Records per {@link Transaction} which of its eChanges were applied, which one failed and which were undone, by
 * which transactions it was blocked and whether it committed or aborted; after every round the values of the conflict
 * locations.
 *
 * <p>How it works: the scheduler tells when a transaction runs, is blocked, commits or aborts
 * ({@link SchedulingEventObserver}); Vitruvius tells every eChange it applies ({@link ApplyEChangeObserver}, registered
 * at {@link ApplyEChangeSwitch}). A transaction runs in one thread of the scheduler, so the thread tells to which
 * transaction an applied eChange belongs. An eChange applied a second time in the same transaction is the undo of the
 * rollback.
 *
 * <p>Usage: {@link #start}, per round {@code scheduler.addListener(recorder)}, {@link #admit} before every
 * {@code admitTransaction} and {@link #endRound} after {@code waitForApplicationOfRunningTransactions}, then
 * {@link #stop}.
 */
public final class TransactionRecorder implements SchedulingEventObserver<EObject>, ApplyEChangeObserver {

    /**
     * The values of the conflict locations at one point of the run.
     *
     * @param label  the point of the run, e.g. "after round 2"
     * @param values the value of every conflict location at this point
     */
    public record Snapshot(String label, Map<Conflict.Location, Value> values) {
    }

    /** The blocker if the scheduler names none, e.g. because the lock was released in the meantime. */
    public static final String UNKNOWN_BLOCKER = "a lock released in the meantime";

    private final String run;
    private final InternalVirtualModel vsum;
    private final List<Conflict.Location> locations;
    private final List<Transaction> transactions = new ArrayList<>();
    private final List<Snapshot> snapshots = new ArrayList<>();
    /** The transaction of every state of the scheduler, by identity. */
    private final Map<TransactionState<EObject>, Transaction> byState = new IdentityHashMap<>();
    /** The transaction running in a thread of the scheduler; concurrent, as the apply callbacks read it unlocked. */
    private final Map<Thread, Transaction> running = new ConcurrentHashMap<>();
    /** The transaction being admitted, for {@link #observeAdmission}. */
    private Transaction admitting;
    /** How many transactions committed or aborted so far. */
    private int finished;

    /**
     * Creates a recorder for one run.
     *
     * @param run       the run, e.g. "tm-sequential"
     * @param vsum      the VSUM the transactions are applied to
     * @param locations the conflict locations whose values are taken after every round
     */
    public TransactionRecorder(String run, InternalVirtualModel vsum, List<Conflict.Location> locations) {
        this.run = run;
        this.vsum = vsum;
        this.locations = locations;
    }

    /** Takes the initial values and starts observing the applied eChanges. */
    public void start() {
        snapshots.add(new Snapshot("initial values", valuesNow()));
        // a static list: the observer sees every eChange applied in the JVM until stop()
        ApplyEChangeSwitch.registerObserver(this);
    }

    /** Stops observing the applied eChanges. */
    public void stop() {
        ApplyEChangeSwitch.deregisterObserver(this);
    }

    /**
     * Records that the transaction is admitted next; call right before {@code admitTransaction}.
     *
     * <p>Logs e.g. "R1 change 2/3 admitted (4 atomic changes)".
     *
     * @param transaction the transaction to admit
     */
    public synchronized void admit(Transaction transaction) {
        transactions.add(transaction);
        // admitTransaction calls observeAdmission right after this, which maps the new state to this transaction
        admitting = transaction;
        log(run, transaction.label() + " admitted (" + transaction.operations().size() + " atomic changes)");
    }

    /**
     * Records that the transaction could not be admitted, e.g. because an element of it is not in the VSUM.
     *
     * @param transaction the transaction, without eChanges
     * @param reason      the exception thrown when resolving its eChanges
     */
    public synchronized void notAdmitted(Transaction transaction, RuntimeException reason) {
        transactions.add(transaction);
        transaction.notAdmitted(String.valueOf(reason.getMessage()));
        log(run, transaction.label() + " FAILED to resolve: " + reason);
    }

    /**
     * Takes the values of the conflict locations; call when all transactions of the round are done.
     *
     * @param number the number of the round, starting with 1
     */
    public synchronized void endRound(int number) {
        snapshots.add(new Snapshot("after round " + number, valuesNow()));
    }

    /** The transactions in the order they were admitted. */
    public List<Transaction> transactions() {
        return transactions;
    }

    /** The initial values, then the values after every round. */
    public List<Snapshot> snapshots() {
        return snapshots;
    }

    /** The conflict locations. */
    public List<Conflict.Location> locations() {
        return locations;
    }

    /** The run, e.g. "tm-sequential". */
    public String run() {
        return run;
    }

    // ------------------------------------------------------------------ events of the scheduler

    /**
     * Maps the state of the scheduler to the transaction being admitted.
     *
     * @param state the state of the admitted transaction
     */
    @Override
    public synchronized void observeAdmission(TransactionState<EObject> state) {
        byState.put(state, admitting);
    }

    /**
     * Records that the transaction runs in the current thread.
     *
     * <p>Called in the scheduler thread that runs it; a restarted transaction may run in another thread than before.
     *
     * @param state the state of the running transaction
     */
    @Override
    public synchronized void observeRunning(TransactionState<EObject> state) {
        // the whole run of a transaction (locking, applying, rollback) happens in this thread
        running.put(Thread.currentThread(), byState.get(state));
    }

    /**
     * Records and logs that the transaction is blocked, e.g. "R7 change 1/2 BLOCKED by [R1 change 2/3]".
     *
     * <p>A blocked transaction applied nothing; the scheduler restarts it when a blocking transaction finished.
     *
     * @param blocked  the state of the blocked transaction
     * @param blocking the states of the transactions holding the locks it needs
     */
    @Override
    public synchronized void observeBlockOf(TransactionState<EObject> blocked, Collection<TransactionState<EObject>> blocking) {
        running.remove(Thread.currentThread());
        List<String> by = blocking.stream().map(byState::get).filter(java.util.Objects::nonNull).map(Transaction::label).toList();
        // blocking is the live set of lock holders: it may be empty if they released the lock in the meantime
        byState.get(blocked).blockedBy().addAll(by.isEmpty() ? List.of(UNKNOWN_BLOCKER) : by);
        log(run, byState.get(blocked).label() + " BLOCKED by " + by);
    }

    /**
     * Records and logs that the transaction committed.
     *
     * @param state the state of the committed transaction
     */
    @Override
    public synchronized void observeCommit(TransactionState<EObject> state) {
        Transaction transaction = running.remove(Thread.currentThread());
        transaction.finish(Outcome.COMMITTED, ++finished, null);
        log(run, transaction.label() + " committed");
    }

    /**
     * Records and logs that the transaction aborted, with the failed eChange, the reason and how many eChanges were
     * undone.
     *
     * <p>Called after the rollback. Example: "R9 change 2/3 ABORTED at eChange 3/12 (...): the current value is 4, not
     * the recorded old value 3; 2 eChanges undone (2 of them by applying them forward again)".
     *
     * @param state the state of the aborted transaction
     */
    @Override
    public synchronized void observeAbort(TransactionState<EObject> state) {
        Transaction transaction = running.remove(Thread.currentThread());
        transaction.markFailure();
        transaction.finish(Outcome.ABORTED, ++finished, failureReason(transaction));
        long undone = transaction.steps().stream().filter(step -> step == Step.UNDONE).count();
        long forward = IntStream.range(0, transaction.operations().size()).filter(transaction::undoneForward).count();
        String at = transaction.failedOperation() == null ? "" : " at eChange " + (transaction.failedAt() + 1) + "/"
                + transaction.operations().size() + " (" + transaction.failedOperation().text() + ")";
        log(run, transaction.label() + " ABORTED" + at + ": " + transaction.failure() + "; " + undone + " eChanges undone"
                + (forward > 0 ? " (" + forward + " of them by applying them forward again)" : ""));
    }

    // ------------------------------------------------------------------ eChanges applied by Vitruvius

    /**
     * Records that Vitruvius starts to apply an eChange of the transaction running in this thread.
     *
     * <p>The first apply is the forward application, a second apply of the same eChange the undo of the rollback.
     * eChanges applied in threads without a running transaction, e.g. by other VSUMs, are ignored.
     *
     * @param eChange      the eChange Vitruvius applies
     * @param applyForward whether Vitruvius applies it forward
     */
    @Override
    public void startToApplyEChange(EChange<EObject> eChange, boolean applyForward) {
        // not synchronized: the thread identifies the transaction, and each thread only touches its own transaction
        Transaction transaction = running.get(Thread.currentThread());
        if (transaction != null) {
            transaction.applying(eChange, applyForward);
        }
    }

    /**
     * Records that Vitruvius finished applying the eChange started last in this thread.
     *
     * <p>Not called for an eChange that cannot be applied: Vitruvius throws before.
     *
     * @param commands the commands Vitruvius executed for the eChange
     */
    @Override
    public void endApplyEChange(Iterable<Command> commands) {
        Transaction transaction = running.get(Thread.currentThread());
        if (transaction != null) {
            transaction.applied();
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Why the failed eChange of the aborted transaction could not be applied.
     *
     * <p>Checks in this order (if no eChange failed, an exception in the transaction manager is assumed): the changed
     * element was created by another transaction that aborted; the element is not in a model any more (and by which
     * transaction it was removed, if known); the problem of the eChange (see {@link Transaction.Operation#problem});
     * otherwise a generic reason. Examples: "Warning signal was created by R9 change 2/3, which aborted",
     * "ABSControlUnit is not in a model any more (removed by R6 change 3/3: Removed ABSControlUnit from
     * BrakeSensors.elements)" or "the current value is 4, not the recorded old value 3".
     *
     * @param transaction the aborted transaction, after {@link Transaction#markFailure}
     */
    private String failureReason(Transaction transaction) {
        Transaction.Operation failed = transaction.failedOperation();
        if (failed == null) {
            return "no eChange failed (exception in the transaction manager)";
        }
        EObject element = failed.resolvedElement();
        // created elements are shared by the transactions of a scenario, so it may use an element whose creator aborted
        Transaction creator = transactions.stream().filter(other -> other != transaction && other.creates(element)).findFirst().orElse(null);
        if (element != null && creator != null && creator.outcome() == Outcome.ABORTED) {
            return failed.elementName() + " was created by " + creator.label() + ", which aborted";
        }
        // not in a resource although this transaction did not create it: it was removed, e.g. by another transaction
        if (element != null && element.eResource() == null && !transaction.creates(element)) {
            String by = transactions.stream().filter(other -> other != transaction).flatMap(other -> other.removalsOf(failed))
                    .findFirst().map(removal -> " (removed by " + removal + ")").orElse("");
            return failed.elementName() + " is not in a model any more" + by;
        }
        String problem = transaction.problem(transaction.failedAt());
        return problem != null ? problem : "Vitruvius could not apply it";
    }

    /** The current value of every conflict location in the VSUM. */
    private Map<Conflict.Location, Value> valuesNow() {
        Map<Conflict.Location, Value> values = new LinkedHashMap<>();
        locations.forEach(location -> values.put(location, location.valueIn(vsum)));
        return values;
    }
}
