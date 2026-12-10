package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.methodologisttemplate.consistency.karaceing.KARaceIngUtil;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.FeatureLock;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.LockComputer;
import tools.vitruv.transactions.management.locking.LockMode;

/**
 * TEMPORARY diagnostic (enabled with the environment variable EXPERIMENT_LOCK_LOG): a {@link LockComputer} that passes the locks of
 * its delegate on and remembers, per transaction, which locks the S2PL step guard requests for each propagation step and when. When a
 * transaction finishes, it logs which of the other transactions that overlapped in time requested a lock on the same node in an
 * incompatible mode ("CONFLICT"; the later one then has to wait for the earlier one) and whether both held it at the same time
 * ("VIOLATION": the lock manager did not exclude them). The locks of the role change itself (model level, taken by the step guard
 * before the change is applied) are not requested through the lock computer and are not logged.
 *
 * <p>A lock is held from the next request of the transaction (the previous step has acquired its locks by then; for the last step:
 * from the end) until the transaction finishes (strict 2PL). Not for production use; delete after the investigation.
 */
final class LockLogging implements LockComputer {

    /** The environment variable that switches the logging on. */
    static final String ENABLED = "EXPERIMENT_LOCK_LOG";

    /** What a transaction requested: per step the time and the locks. */
    private static final class Record {
        String label;
        final List<Long> stepTimes = new ArrayList<>();
        final List<Map<Lock<EObject>, Set<LockMode>>> steps = new ArrayList<>();
        long end = -1;
    }

    private final LockComputer delegate;
    private final ThreadLocal<TransactionState<EObject>> running;
    private final String mode;
    private final Map<TransactionState<EObject>, Record> records = new ConcurrentHashMap<>();

    LockLogging(LockComputer delegate, ThreadLocal<TransactionState<EObject>> running, String mode) {
        this.delegate = delegate;
        this.running = running;
        this.mode = mode;
    }

    @Override
    public List<Lock<EObject>> locksFor(EChange<EObject> change) {
        List<Lock<EObject>> locks = delegate.locksFor(change);
        TransactionState<EObject> transaction = running.get();
        if (transaction != null) {
            Record record = records.computeIfAbsent(transaction, t -> new Record());
            synchronized (record) {
                Map<Lock<EObject>, Set<LockMode>> step = new LinkedHashMap<>();
                locks.forEach(lock -> step.computeIfAbsent(lock, l -> new TreeSet<>()).add(lock.getMode()));
                record.steps.add(step);
                record.stepTimes.add(System.nanoTime());
            }
        }
        return locks;
    }

    /** Called when a transaction committed or aborted: logs its locks and the incompatible requests of overlapping transactions. */
    void finished(TransactionState<EObject> transaction, String label) {
        Record mine = records.get(transaction);
        if (mine == null) {
            return;
        }
        synchronized (mine) {
            mine.label = label;
            mine.end = System.nanoTime();
        }
        int locks = mine.steps.stream().mapToInt(Map::size).sum();
        log(mode, "LOCKS " + label + ": " + mine.steps.size() + " steps, " + locks + " lock requests");
        for (Map.Entry<TransactionState<EObject>, Record> entry : records.entrySet()) {
            Record other = entry.getValue();
            if (other == mine || other.label == null || other.stepTimes.isEmpty() || mine.stepTimes.isEmpty()) {
                continue;
            }
            long overlapStart = Math.max(mine.stepTimes.get(0), other.stepTimes.get(0));
            long overlapEnd = Math.min(mine.end, other.end);
            if (overlapStart >= overlapEnd) {
                continue; // did not run at the same time
            }
            List<String> conflicts = new ArrayList<>();
            int violations = 0;
            for (int i = 0; i < mine.steps.size(); i++) {
                for (Map.Entry<Lock<EObject>, Set<LockMode>> lock : mine.steps.get(i).entrySet()) {
                    for (int j = 0; j < other.steps.size(); j++) {
                        Set<LockMode> otherModes = other.steps.get(j).get(lock.getKey());
                        if (otherModes != null && incompatible(lock.getValue(), otherModes)) {
                            conflicts.add(describe(lock.getKey()) + " " + lock.getValue() + " vs " + otherModes);
                            if (heldFrom(mine, i) < heldUntil(other) && heldFrom(other, j) < heldUntil(mine)
                                    && heldFrom(mine, i) < heldUntil(mine) && heldFrom(other, j) < heldUntil(other)
                                    && Math.max(heldFrom(mine, i), heldFrom(other, j)) < Math.min(mine.end, other.end)) {
                                violations++;
                            }
                        }
                    }
                }
            }
            log(mode, "LOCKS   " + label + " overlaps " + other.label + ": " + conflicts.size() + " incompatible shared lock keys, "
                    + violations + " held at the same time" + (violations > 0 ? " VIOLATION" : conflicts.isEmpty() ? " NO-CONFLICT" : " CONFLICT"));
            conflicts.stream().distinct().limit(5).forEach(c -> log(mode, "LOCKS     " + c));
        }
    }

    private static long heldFrom(Record record, int step) {
        return step + 1 < record.stepTimes.size() ? record.stepTimes.get(step + 1) : record.end;
    }

    private static long heldUntil(Record record) {
        return record.end;
    }

    private static boolean incompatible(Set<LockMode> a, Set<LockMode> b) {
        for (LockMode x : a) {
            for (LockMode y : b) {
                if (!x.isCompatibleWith(y)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String describe(Lock<EObject> lock) {
        Object root = lock.getRoot();
        String where = root instanceof EObject element ? element.eClass().getName() + ":" + KARaceIngUtil.nameOf(element) : String.valueOf(root);
        if (lock instanceof FeatureLock<EObject> feature) {
            return "FeatureLock(" + where + "." + feature.getFeature().getName() + ")";
        }
        String text = lock.toString();
        return text.startsWith("MetamodelLevelLock") ? text.replaceAll(", [A-Z_]+\\)$", ")") : lock.getClass().getSimpleName() + "(" + where + ")";
    }
}
