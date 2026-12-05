package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.affectedElement;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.affectedFeature;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.describe;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.shortReport;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ModelElementUtil.shortName;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.CompositeChange;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Origin;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ReactionExecution;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.PropagationTracker.RecordedExecution;

/**
 * Builds the {@link Commit} of one propagation from the {@link PropagatedChange}s of the VSUM and the reaction executions
 * recorded by the {@link PropagationTracker}.
 *
 * <p>The eChanges of the VSUM and those recorded by the tracker are different objects for the same modification. The
 * trigger of a reaction is an eChange of the VSUM: the role's (round 1) or one the VSUM recorded in an earlier round. It
 * is linked to the effect of an earlier reaction with the same detailed description (in the order they were made). Effects
 * the VSUM did not record are left out (e.g. an element removed and added again in two reactions: the tracker records a
 * DeleteEObject, the VSUM does not); eChanges of the VSUM that match no effect become {@link Origin#UNKNOWN}.
 */
final class CausalGraphBuilder {

    private final Commit commit;
    private final Function<EObject, Uuid> uuidOf;
    private final Function<EObject, String> modelOf;
    /** The node of an eChange of the VSUM (by identity): of the role or of the VSUM's recording of an effect. */
    private final Map<EChange<EObject>, ChangeNode> nodeOf = new IdentityHashMap<>();
    /** The effects not yet linked to an eChange of the VSUM, by their detailed description, in their order. */
    private final Map<String, Deque<ChangeNode>> unlinkedEffects = new HashMap<>();
    private int nextNode = 1;

    /**
     * @param scenario the scenario, e.g. "R1"
     * @param number   the number of the commit in the scenario, e.g. 2
     * @param uuidOf   the UUID of an element of the VSUM
     * @param modelOf  the file of the model of an element of the VSUM, e.g. "des.cad", also for deleted elements
     */
    CausalGraphBuilder(String scenario, int number, Function<EObject, Uuid> uuidOf, Function<EObject, String> modelOf) {
        this.commit = new Commit(scenario, number);
        this.uuidOf = uuidOf;
        this.modelOf = modelOf;
    }

    /**
     * The commit with its eChanges and reaction executions.
     *
     * @param propagated the result of the propagation: per round the original change and the changes of the reactions
     * @param executions the reaction executions recorded by the tracker, in the order they ran
     */
    Commit build(Iterable<PropagatedChange> propagated, List<RecordedExecution> executions) {
        List<EChange<EObject>> recordedByVsum = addRoleChanges(propagated);
        for (RecordedExecution recorded : executions) {
            ChangeNode trigger = nodeOf(recorded.trigger());
            ReactionExecution execution = new ReactionExecution(commit.id() + ".x" + (commit.executions.size() + 1), trigger,
                    recorded.reaction(), new ArrayList<>());
            for (EChange<EObject> effect : recorded.effects()) {
                ChangeNode node = node(effect, Origin.REACTION, execution, trigger.depth() + 1);
                execution.effects().add(node);
                unlinkedEffects.computeIfAbsent(describe(effect, Set.of()), key -> new ArrayDeque<>()).add(node);
            }
            commit.executions.add(execution);
        }
        recordedByVsum.forEach(this::nodeOf); // links the effects that triggered nothing
        Set<ChangeNode> notRecordedByVsum = Collections.newSetFromMap(new IdentityHashMap<>());
        unlinkedEffects.values().forEach(notRecordedByVsum::addAll);
        commit.executions.forEach(execution -> execution.effects().removeAll(notRecordedByVsum));
        commit.discardedEffects = notRecordedByVsum.size();
        return commit;
    }

    /**
     * Adds the eChanges of the role: those of the original changes that are not a change of a reaction of an earlier
     * round (normally the original change of the first round). Returns the eChanges the VSUM recorded for the reactions.
     */
    private List<EChange<EObject>> addRoleChanges(Iterable<PropagatedChange> propagated) {
        Set<VitruviusChange<EObject>> changesOfReactions = Collections.newSetFromMap(new IdentityHashMap<>());
        List<EChange<EObject>> recordedByVsum = new ArrayList<>();
        for (PropagatedChange change : propagated) {
            if (!changesOfReactions.contains(change.getOriginalChange())) {
                for (EChange<EObject> eChange : change.getOriginalChange().getEChanges()) {
                    ChangeNode node = node(eChange, Origin.ROLE, null, 0);
                    commit.roleChanges.add(node);
                    nodeOf.put(eChange, node);
                }
            }
            VitruviusChange<EObject> consequential = change.getConsequentialChanges();
            if (consequential instanceof CompositeChange<EObject, ?> composite) {
                changesOfReactions.addAll(composite.getChanges());
            }
            recordedByVsum.addAll(consequential.getEChanges());
        }
        return recordedByVsum;
    }

    /**
     * The node of an eChange of the VSUM: known (role), the first unlinked effect with the same description, or a new
     * node of unknown origin.
     */
    private ChangeNode nodeOf(EChange<EObject> eChange) {
        ChangeNode node = nodeOf.get(eChange);
        if (node == null) {
            Deque<ChangeNode> candidates = unlinkedEffects.get(describe(eChange, Set.of()));
            node = candidates == null ? null : candidates.poll();
            if (node == null) {
                node = node(eChange, Origin.UNKNOWN, null, 1);
                commit.unknownChanges.add(node);
            }
            nodeOf.put(eChange, node);
        }
        return node;
    }

    /** A new node for the eChange. */
    private ChangeNode node(EChange<EObject> eChange, Origin origin, ReactionExecution cause, int depth) {
        EObject element = affectedElement(eChange);
        String model = element == null ? "?" : modelOf.apply(element);
        return new ChangeNode(commit.id() + ".n" + nextNode++, commit, origin, cause, depth, shortReport(eChange),
                element == null ? null : uuidOf.apply(element), element == null ? "?" : shortName(element),
                affectedFeature(eChange), model);
    }
}
