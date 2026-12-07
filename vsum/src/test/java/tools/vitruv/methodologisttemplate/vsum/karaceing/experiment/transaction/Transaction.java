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
 * One change of a scenario as transaction of the transaction manager, e.g. "R9 change 2/3", and what happened to it in a
 * run: per eChange whether it was applied, failed or undone, by which transactions it was blocked and whether it
 * committed or aborted. Filled by {@link TransactionRecorder}.
 */
public final class Transaction {

    /** What happened to an eChange of the transaction; null if it was not executed. */
    public enum Step { APPLYING, APPLIED, FAILED, UNDOING, UNDONE }

    /** How the transaction ended. */
    public enum Outcome { NOT_FINISHED, COMMITTED, ABORTED, NOT_ADMITTED }

    /**
     * An eChange of the transaction.
     *
     * @param number          its number in the transaction, starting with 1
     * @param eChange         the eChange on the elements of the VSUM of the run
     * @param text            e.g. "Added BOTSTravelSensor to BrakeSensors.elements"
     * @param byRole          whether the role made it (otherwise a reaction, when the scenario was recorded)
     * @param element         the UUID of the changed element; null for elements created by the scenario
     * @param elementName     e.g. "BrakeSensors"
     * @param feature         e.g. "elements"; null for creating and deleting
     * @param removes         the UUID of the element it deletes or removes from its container, null if none
     * @param resolvedElement the changed element in the VSUM of the run
     */
    public record Operation(int number, EChange<EObject> eChange, String text, boolean byRole, Uuid element, String elementName,
            String feature, Uuid removes, EObject resolvedElement) {

        /** Whether it changes the location. */
        public boolean isAt(Conflict.Location location) {
            return element != null && location.isAt(element, feature);
        }

        /**
         * Why the eChange does not fit the current state of the VSUM, e.g. "the current value is bots_warning, not the
         * recorded old value bots_overtravel_warning" or "it inserts at position 7, but BrakeSystemModel.subBlocks has
         * only 5 elements"; null if no such reason is found.
         */
        String problem() {
            if (eChange instanceof ReplaceSingleValuedEAttribute<EObject, ?> replace) {
                String current = EObjectToTextUtil.shortValue(resolvedElement.eGet(replace.getAffectedFeature()));
                String old = EObjectToTextUtil.shortValue(replace.getOldValue());
                return current.equals(old) ? null : "the current value is " + current + ", not the recorded old value " + old;
            }
            if (eChange instanceof UpdateSingleListEntryEChange<?, ?> update
                    && resolvedElement.eGet(update.getAffectedFeature()) instanceof List<?> list) {
                String where = elementName + "." + feature;
                if (eChange instanceof InsertInListEChange<?, ?, ?> && update.getIndex() > list.size()) {
                    return "it inserts at position " + update.getIndex() + ", but " + where + " has only " + list.size() + " elements";
                }
                if (eChange instanceof RemoveFromListEChange<?, ?, ?> remove && (update.getIndex() >= list.size()
                        || list.get(update.getIndex()) != ((SubtractiveEChange<?, ?>) remove).getOldValue())) {
                    return "position " + update.getIndex() + " of " + where + " does not hold the element to remove";
                }
            }
            return null;
        }
    }

    private final String scenario;
    private final int number;
    private final int count;
    private final int round;
    private final List<Operation> operations = new ArrayList<>();
    private final Step[] steps;
    /** Per eChange why it did not fit the state when it was applied (see {@link Operation#problem}), null if fine. */
    private final String[] problems;
    /** Per eChange whether the rollback applied it forward (again) instead of backward. */
    private final boolean[] undoneForward;
    private final Map<EChange<EObject>, Integer> indexOf = new IdentityHashMap<>();
    private final List<String> blockedBy = new ArrayList<>();
    private Outcome outcome = Outcome.NOT_FINISHED;
    private int order;
    private int failedAt = -1;
    private String failure;
    /** The index of the eChange being applied or undone, -1 if none. */
    private int current = -1;

    /**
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
            operations.add(new Operation(operations.size() + 1, eChange, EChangeToTextUtil.shortReport(eChange), operations.size() < roleChanges,
                    uuid(element, resolver), EObjectToTextUtil.shortValue(element), EChangeUtil.affectedFeature(eChange),
                    uuid(removed(eChange), resolver), element));
        }
    }

    /** E.g. "R9 change 2/3". */
    public String label() {
        return scenario + " change " + number + "/" + count;
    }

    public int round() { return round; }
    public List<Operation> operations() { return operations; }
    /** Per eChange what happened to it (null: not executed). */
    public List<Step> steps() { return Arrays.asList(steps); }
    /** The transactions it was blocked by, e.g. [R6 change 2/3]; once per block. */
    public List<String> blockedBy() { return blockedBy; }
    public Outcome outcome() { return outcome; }
    /** The position of its commit or abort in the run, starting with 1; 0 if it did not finish. */
    public int order() { return order; }
    /** The index of the eChange that could not be applied, -1 if none. */
    public int failedAt() { return failedAt; }
    /** Why the eChange failedAt could not be applied, e.g. "ABSControlUnit is not in a model any more". */
    public String failure() { return failure; }

    /** Whether the rollback applied the eChange (index) forward again instead of backward. */
    public boolean undoneForward(int index) { return undoneForward[index]; }

    /** Why the eChange (index) did not fit the state of the VSUM when it was applied; null if no reason was found. */
    String problem(int index) { return problems[index]; }

    /** The eChange that could not be applied, null if none. */
    public Operation failedOperation() {
        return failedAt < 0 ? null : operations.get(failedAt);
    }

    /** Whether the transaction creates the element. */
    boolean creates(EObject element) {
        return operations.stream().anyMatch(operation -> operation.eChange() instanceof CreateEObject<EObject> create
                && create.getAffectedElement() == element);
    }

    /** Its applied (not undone) eChanges that delete or remove the element of the operation, e.g. "R6 change 3/3: Removed ...". */
    Stream<String> removalsOf(Operation operation) {
        return IntStream.range(0, steps.length).filter(i -> steps[i] == Step.APPLIED && operation.element() != null
                && operation.element().equals(operations.get(i).removes())).mapToObj(i -> label() + ": " + operations.get(i).text());
    }

    // ------------------------------------------------------------------ called by TransactionRecorder

    /** Vitruvius starts to apply the eChange: the first time to apply it, the second time to undo it. */
    void applying(EChange<EObject> eChange, boolean applyForward) {
        Integer index = indexOf.get(eChange);
        if (index == null) {
            return;
        }
        if (steps[index] == null) {
            steps[index] = Step.APPLYING;
            problems[index] = problemOf(operations.get(index));
        } else {
            steps[index] = Step.UNDOING;
            undoneForward[index] = applyForward;
        }
        current = index;
    }

    /** Vitruvius applied the eChange started last. */
    void applied() {
        if (current >= 0) {
            steps[current] = steps[current] == Step.APPLYING ? Step.APPLIED : Step.UNDONE;
            current = -1;
        }
    }

    /**
     * The transaction aborts: the eChange whose application threw, otherwise the first one not executed (it was checked
     * before Vitruvius applied it), could not be applied.
     */
    void markFailure() {
        failedAt = IntStream.range(0, steps.length).filter(i -> steps[i] == Step.APPLYING).findFirst()
                .orElse(IntStream.range(0, steps.length).filter(i -> steps[i] == null).findFirst().orElse(-1));
        if (failedAt >= 0) {
            if (steps[failedAt] == null) { // checked before it was applied, e.g. the old value of an attribute
                problems[failedAt] = problemOf(operations.get(failedAt));
            }
            steps[failedAt] = Step.FAILED;
        }
    }

    void finish(Outcome outcome, int order, String failure) {
        this.outcome = outcome;
        this.order = order;
        this.failure = failure;
    }

    void notAdmitted(String reason) {
        finish(Outcome.NOT_ADMITTED, 0, reason);
    }

    /** The element the eChange deletes or removes from its container, null if none. */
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

    private static String problemOf(Operation operation) {
        try {
            return operation.resolvedElement() == null ? null : operation.problem();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Uuid uuid(EObject element, UuidResolver resolver) {
        return element != null && resolver.hasUuid(element) ? resolver.getUuid(element) : null;
    }
}
