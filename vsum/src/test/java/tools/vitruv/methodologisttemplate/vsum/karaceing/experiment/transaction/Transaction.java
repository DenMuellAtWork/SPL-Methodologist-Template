package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.SubtractiveEChange;
import tools.vitruv.change.atomic.feature.attribute.ReplaceSingleValuedEAttribute;
import tools.vitruv.change.atomic.feature.list.InsertInListEChange;
import tools.vitruv.change.atomic.feature.list.RemoveFromListEChange;
import tools.vitruv.change.atomic.feature.list.UpdateSingleListEntryEChange;
import tools.vitruv.change.atomic.feature.reference.RemoveEReference;
import tools.vitruv.change.atomic.root.RemoveRootEObject;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeUtil;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EObjectToTextUtil;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;

/**
 * One recorded change of a scenario as a transaction of the transaction manager, e.g. "R9 change 2/3".
 *
 * <p>Records what happened to it in a run: per eChange whether it was applied, failed or undone, by which transactions
 * it was blocked and whether it committed or aborted. Filled by {@link TransactionRecorder}.
 */
public final class Transaction {

    // per eChange: null -> APPLYING -> APPLIED, and if rolled back -> UNDOING -> UNDONE;
    // the eChange that could not be applied goes from null (rejected by a check) or APPLYING (threw) to FAILED
    /**
     * What happened to an eChange of the transaction; null if it was not executed.
     *
     * <p>APPLYING and UNDOING: Vitruvius started to apply it forward or to undo it (and did not finish, if the step
     * stays). APPLIED and UNDONE: it finished. FAILED: it could not be applied, so the transaction aborted. An eChange
     * of an aborted transaction stays APPLIED if the rollback skipped it (the transaction manager only undoes eChanges
     * that had an effect).
     */
    public enum Step { APPLYING, APPLIED, FAILED, UNDOING, UNDONE }

    /**
     * How the transaction ended.
     *
     * <p>NOT_FINISHED: it neither committed nor aborted (yet). NOT_ADMITTED: its eChanges could not be resolved, so it
     * was never given to the scheduler.
     */
    public enum Outcome { NOT_FINISHED, COMMITTED, ABORTED, NOT_ADMITTED }

    /**
     * An eChange of the transaction.
     *
     * @param number          its number in the transaction, starting with 1
     * @param eChange         the eChange on the elements of the VSUM of the run
     * @param text            e.g. "Added BOTSTravelSensor to BrakeSensors.elements"
     * @param byRole          whether the role made it (otherwise a reaction, when the scenario was recorded)
     * @param element         the UUID of the changed element in the VSUM of the run; null if it has none when the
     *                        transaction is built, e.g. an element the transaction creates
     * @param elementName     e.g. "BrakeSensors"
     * @param feature         e.g. "elements"; null for creating and deleting
     * @param removes         the UUID of the element it deletes or removes from its container, null if none
     * @param resolvedElement the changed element in the VSUM of the run
     */
    public record Operation(int number, EChange<EObject> eChange, String text, boolean byRole, Uuid element, String elementName,
            String feature, Uuid removes, EObject resolvedElement) {

        /**
         * Whether it changes the location.
         *
         * @param location the conflict location, e.g. FrontBrakeDisk.ventilated
         */
        public boolean isAt(Conflict.Location location) {
            return element != null && location.isAt(element, feature);
        }

        /**
         * Why the eChange does not fit the current state of the VSUM; null if no such reason is found.
         *
         * <p>Checks only three cases: a replaced attribute value whose current value differs from the recorded old
         * value, an insert at a position beyond the end of the list, and a remove whose position does not hold the
         * element to remove. Example: "the current value is bots_warning, not the recorded old value
         * bots_overtravel_warning" or "it inserts at position 7, but BrakeSystemModel.subBlocks has only 5 elements".
         */
        String problem() {
            if (eChange instanceof ReplaceSingleValuedEAttribute<EObject, ?> replace) {
                // the current value must be the recorded old value (compared by their short text)
                String current = EObjectToTextUtil.shortValue(resolvedElement.eGet(replace.getAffectedFeature()));
                String old = EObjectToTextUtil.shortValue(replace.getOldValue());
                return current.equals(old) ? null : "the current value is " + current + ", not the recorded old value " + old;
            }
            if (eChange instanceof UpdateSingleListEntryEChange<?, ?> update
                    && resolvedElement.eGet(update.getAffectedFeature()) instanceof List<?> list) {
                String where = elementName + "." + feature;
                // inserting at index == size appends, so only an index beyond the end does not fit
                if (eChange instanceof InsertInListEChange<?, ?, ?> && update.getIndex() > list.size()) {
                    return "it inserts at position " + update.getIndex() + ", but " + where + " has only " + list.size() + " elements";
                }
                // the element to remove must be at the recorded position (compared by identity)
                if (eChange instanceof RemoveFromListEChange<?, ?, ?> remove && (update.getIndex() >= list.size()
                        || list.get(update.getIndex()) != ((SubtractiveEChange<?, ?>) remove).getOldValue())) {
                    return "position " + update.getIndex() + " of " + where + " does not hold the element to remove";
                }
            }
            return null;
        }
    }

    private final String scenario;
    /** The number of the change in the scenario, e.g. 2. */
    private final int number;
    /** The number of changes of the scenario, e.g. 3. */
    private final int count;
    private final int round;
    private final List<Operation> operations = new ArrayList<>();
    /** Per eChange what happened to it, null if it was not executed. */
    private final Step[] steps;
    /** Per eChange why it did not fit the state when it was applied (see {@link Operation#problem}), null if fine. */
    private final String[] problems;
    /** Per eChange whether the rollback applied it forward (again) instead of backward. */
    private final boolean[] undoneForward;
    /** The index of each eChange, by identity: the transaction manager applies these same objects. */
    private final Map<EChange<EObject>, Integer> indexOf = new IdentityHashMap<>();
    private final List<String> blockedBy = new ArrayList<>();
    private Outcome outcome = Outcome.NOT_FINISHED;
    /** The position of its commit or abort in the run, starting with 1; 0 if it did not finish. */
    private int order;
    /** The index of the eChange that could not be applied, -1 if none. */
    private int failedAt = -1;
    /** Why the transaction aborted or was not admitted, null if it did not. */
    private String failure;
    /** The index of the eChange being applied or undone, -1 if none. */
    private int current = -1;

    /**
     * Creates the transaction of a recorded change, with all eChanges not executed yet.
     *
     * @param scenario    e.g. "R9"
     * @param number      the number of the change in the scenario, e.g. 2
     * @param count       the number of changes of the scenario, e.g. 3
     * @param round       the round of the run the transaction was admitted in, starting with 1
     * @param eChanges    the eChanges on the elements of the VSUM of the run
     * @param roleChanges how many of the first eChanges the role made
     * @param resolver    the UUIDs of the VSUM of the run
     */
    public Transaction(String scenario, int number, int count, int round, List<EChange<EObject>> eChanges, int roleChanges,
            UuidResolver resolver) {
        this.scenario = scenario;
        this.number = number;
        this.count = count;
        this.round = round;
        this.steps = new Step[eChanges.size()];
        this.problems = new String[eChanges.size()];
        this.undoneForward = new boolean[eChanges.size()];
        for (EChange<EObject> eChange : eChanges) {
            EObject element = EChangeUtil.affectedElement(eChange);
            indexOf.put(eChange, operations.size());
            // the eChanges of the role come first, then those of the reactions
            operations.add(new Operation(operations.size() + 1, eChange, EChangeToTextUtil.shortReport(eChange), operations.size() < roleChanges,
                    uuid(element, resolver), EObjectToTextUtil.shortValue(element), EChangeUtil.affectedFeature(eChange),
                    uuid(removed(eChange), resolver), element));
        }
    }

    /** Its label, e.g. "R9 change 2/3". */
    public String label() {
        return scenario + " change " + number + "/" + count;
    }

    /** The round of the run it was admitted in, starting with 1. */
    public int round() { return round; }
    /** Its eChanges in the order they are applied. */
    public List<Operation> operations() { return operations; }
    /** Per eChange what happened to it (null: not executed). */
    public List<Step> steps() { return Arrays.asList(steps); }
    /** The transactions it was blocked by, e.g. [R6 change 2/3]; once per block. */
    public List<String> blockedBy() { return blockedBy; }
    /** How it ended. */
    public Outcome outcome() { return outcome; }
    /** The position of its commit or abort in the run, starting with 1; 0 if it did not finish. */
    public int order() { return order; }
    /** The index of the eChange that could not be applied, -1 if none. */
    public int failedAt() { return failedAt; }
    /** Why the eChange failedAt could not be applied, e.g. "ABSControlUnit is not in a model any more". */
    public String failure() { return failure; }

    /**
     * Whether the rollback applied the eChange forward again instead of backward.
     *
     * @param index the index of the eChange, starting with 0
     */
    public boolean undoneForward(int index) { return undoneForward[index]; }

    /**
     * Why the eChange did not fit the state of the VSUM when it was applied; null if no reason was found.
     *
     * @param index the index of the eChange, starting with 0
     */
    String problem(int index) { return problems[index]; }

    /** The eChange that could not be applied, null if none. */
    public Operation failedOperation() {
        return failedAt < 0 ? null : operations.get(failedAt);
    }

    /**
     * Whether the transaction creates the element.
     *
     * @param element the element in the VSUM of the run
     */
    boolean creates(EObject element) {
        return operations.stream().anyMatch(operation -> operation.eChange() instanceof CreateEObject<EObject> create
                && create.getAffectedElement() == element);
    }

    /**
     * Its applied (not undone) eChanges that delete or remove the element of the operation.
     *
     * <p>Example: "R6 change 3/3: Removed ABSControlUnit from BrakeSensors.elements".
     *
     * @param operation an eChange of another transaction
     */
    Stream<String> removalsOf(Operation operation) {
        return IntStream.range(0, steps.length).filter(i -> steps[i] == Step.APPLIED && operation.element() != null
                && operation.element().equals(operations.get(i).removes())).mapToObj(i -> label() + ": " + operations.get(i).text());
    }

    // ------------------------------------------------------------------ called by TransactionRecorder

    /**
     * Records that Vitruvius starts to apply the eChange.
     *
     * <p>The first apply of an eChange is its forward application. A second apply of the same eChange object is the
     * undo of the rollback: the transaction manager rolls back by applying the original eChange again, so applyForward
     * tells whether it was applied backward (correct) or forward again (the bug recorded in undoneForward). eChanges
     * not of this transaction are ignored.
     *
     * @param eChange      the eChange Vitruvius applies
     * @param applyForward whether Vitruvius applies it forward
     */
    void applying(EChange<EObject> eChange, boolean applyForward) {
        Integer index = indexOf.get(eChange);
        if (index == null) {
            return;
        }
        if (steps[index] == null) { // first apply: the forward application
            steps[index] = Step.APPLYING;
            problems[index] = problemOf(operations.get(index)); // before applying: the state the eChange is applied to
        } else { // second apply of the same object: the undo of the rollback
            steps[index] = Step.UNDOING;
            undoneForward[index] = applyForward;
        }
        current = index;
    }

    /**
     * Records that Vitruvius finished applying the eChange started last.
     *
     * <p>Not called if applying it threw, so that eChange stays APPLYING (or UNDOING).
     */
    void applied() {
        if (current >= 0) {
            steps[current] = steps[current] == Step.APPLYING ? Step.APPLIED : Step.UNDONE;
            current = -1;
        }
    }

    /**
     * Records which eChange could not be applied when the transaction aborts.
     *
     * <p>This is the eChange that is still APPLYING (Vitruvius threw while applying it); otherwise the first eChange
     * not executed, which a check of the transaction manager rejected before applying it, e.g. the check of the old
     * value of a replaced attribute. Called after the rollback.
     */
    void markFailure() {
        // an eChange still APPLYING threw while applied; otherwise the first one not executed was rejected by a check
        failedAt = IntStream.range(0, steps.length).filter(i -> steps[i] == Step.APPLYING).findFirst()
                .orElse(IntStream.range(0, steps.length).filter(i -> steps[i] == null).findFirst().orElse(-1));
        if (failedAt >= 0) {
            if (steps[failedAt] == null) { // checked before it was applied, e.g. the old value of an attribute
                // its problem is taken now, i.e. after the rollback of the eChanges before it
                problems[failedAt] = problemOf(operations.get(failedAt));
            }
            steps[failedAt] = Step.FAILED;
        }
    }

    /**
     * Records how the transaction ended.
     *
     * @param outcome how it ended, e.g. COMMITTED
     * @param order   the position of its commit or abort in the run, starting with 1; 0 if not admitted
     * @param failure why it aborted or was not admitted, null if it committed
     */
    void finish(Outcome outcome, int order, String failure) {
        this.outcome = outcome;
        this.order = order;
        this.failure = failure;
    }

    /**
     * Records that the transaction could not be admitted.
     *
     * @param reason why, e.g. the message of the exception thrown when resolving its eChanges
     */
    void notAdmitted(String reason) {
        finish(Outcome.NOT_ADMITTED, 0, reason);
    }

    /**
     * The element the eChange deletes or removes from its container, null if none.
     *
     * <p>A removal is a DeleteEObject, a RemoveRootEObject or a removal from a containment reference; a removal from a
     * non-containment reference leaves the element in its model.
     *
     * @param eChange the eChange, e.g. "Removed ABSControlUnit from BrakeSensors.elements"
     */
    private static EObject removed(EChange<EObject> eChange) {
        if (eChange instanceof DeleteEObject<EObject> delete) {
            return delete.getAffectedElement();
        }
        if (eChange instanceof RemoveRootEObject<EObject> remove) {
            return remove.getOldValue();
        }
        if (eChange instanceof RemoveEReference<EObject> remove && remove.getAffectedFeature() instanceof EReference reference
                && reference.isContainment()) {
            return remove.getOldValue();
        }
        return null;
    }

    /**
     * The problem of the operation in the current state (see {@link Operation#problem}), null if none or not
     * computable.
     *
     * @param operation the eChange to check
     */
    private static String problemOf(Operation operation) {
        try {
            return operation.resolvedElement() == null ? null : operation.problem();
        } catch (RuntimeException e) {
            return null; // e.g. the feature does not belong to the element; only a diagnosis, so it must not break the run
        }
    }

    /**
     * The UUID of the element in the VSUM of the run, null if it has none (yet).
     *
     * @param element  the element, may be null
     * @param resolver the UUIDs of the VSUM of the run
     */
    private static Uuid uuid(EObject element, UuidResolver resolver) {
        return element != null && resolver.hasUuid(element) ? resolver.getUuid(element) : null;
    }
}
