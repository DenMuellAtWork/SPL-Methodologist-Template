package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeUtil.affectedElement;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeUtil.affectedFeature;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.describe;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.shortReport;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EObjectToTextUtil.shortName;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.ResourceSet;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.CompositeChange;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;
import tools.vitruv.change.composite.recording.ChangeRecorder;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.Origin;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ReactionExecution;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil;

/**
 * Builds the {@link EChangeGraph} while commits are propagated in the VSUM. {@link ReactionLog} tells which reaction is
 * called with which eChange and which one fires; from the firing until the next reaction is called, an own
 * {@link ChangeRecorder} records the effects of the reaction. When the propagation is finished, the effects are linked to
 * the eChanges the VSUM recorded: the trigger of a later reaction is an eChange of the VSUM, a different object than the
 * recorded effect, so they are matched by their detailed description (in the order they were made).
 */
public final class EChangeGraphRecorder implements ChangePropagationListener, ReactionLog.Listener {

    /** The scenario and number of a commit, e.g. R1 commit 2. */
    public record TrackedCommit(String scenario, int number) {
    }

    /** A reaction execution as recorded, before it is linked into the graph. */
    private record Execution(EChange<EObject> trigger, String reaction, List<EChange<EObject>> effects) {
    }

    private final InternalVirtualModel vsum;
    private final Function<EObject, Uuid> uuidOf;
    private final EChangeGraph graph;
    private final boolean printTrees;
    /** The commit a propagation that starts now belongs to; null if it is not to be tracked. */
    private Supplier<TrackedCommit> commitOf;
    private TrackedCommit tracking;
    private final List<Execution> executions = new ArrayList<>();
    private ChangeRecorder recorder;
    private EChange<EObject> calledWith;
    private Execution running;
    /** The model file of every element before the propagation: the model of elements it deletes. */
    private Map<EObject, String> modelsBefore = Map.of();

    private EChangeGraphRecorder(String name, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf, boolean printTrees) {
        this.graph = new EChangeGraph(name);
        this.vsum = vsum;
        this.uuidOf = uuidOf;
        this.printTrees = printTrees;
        vsum.addChangePropagationListener(this);
    }

    /**
     * Records the commits of a scenario while active, e.g. {@code attach("R1", vsum, uuidLookup::uuidOf, () -> recording)},
     * and prints the tree of every commit. Attach it after listeners that must run first (e.g. remembering UUIDs).
     */
    public static EChangeGraphRecorder attach(String scenario, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf,
            BooleanSupplier active) {
        EChangeGraphRecorder recorder = new EChangeGraphRecorder(scenario, vsum, uuidOf, true);
        recorder.commitOf = () -> active.getAsBoolean() ? new TrackedCommit(scenario, recorder.graph.commits().size() + 1) : null;
        return recorder;
    }

    /**
     * Records the replayed commits of several scenarios in one graph, in the order they were propagated, each with the
     * scenario and number it had when recorded (commitOf, null for a propagation not to be tracked). Prints nothing.
     */
    public static EChangeGraphRecorder attachToReplay(String replay, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf,
            Supplier<TrackedCommit> commitOf) {
        EChangeGraphRecorder recorder = new EChangeGraphRecorder(replay, vsum, uuidOf, false);
        recorder.commitOf = commitOf;
        return recorder;
    }

    public EChangeGraph graph() {
        return graph;
    }

    @Override
    public void startedChangePropagation(VitruviusChange<Uuid> change) {
        if (tracking != null) { // the previous propagation failed: forget it
            ReactionLog.stopListening();
            stopRecording();
        }
        tracking = commitOf.get();
        executions.clear();
        if (tracking != null) {
            modelsBefore = VsumUtil.modelFilesOfAllElements(vsum);
            ReactionLog.listen(this);
        }
    }

    @Override
    public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
        if (tracking == null) {
            return;
        }
        ReactionLog.stopListening();
        stopRecording();
        Commit commit = new Builder(new Commit(tracking.scenario(), tracking.number())).build(propagated);
        tracking = null;
        graph.commits().add(commit);
        if (printTrees) {
            EChangeGraphPrinter.printTree(commit);
        }
    }

    @Override
    public void reactionCalled(EChange<EObject> eChange) {
        stopRecording();
        calledWith = eChange;
    }

    @Override
    public void reactionFired(String reactionClass) {
        stopRecording();
        running = new Execution(calledWith, reactionName(reactionClass), new ArrayList<>());
        if (recorder == null) { // on all models of the VSUM; models created later are added by the recorder itself
            ResourceSet models = vsum.getViewSourceModels().iterator().next().getResourceSet();
            recorder = new ChangeRecorder(models);
            recorder.addToRecording(models);
        }
        recorder.beginRecording();
    }

    private void stopRecording() {
        if (running != null) {
            running.effects().addAll(recorder.endRecording().getEChanges());
            executions.add(running);
            running = null;
        }
    }

    /** E.g. "brakesystem2bom::BrakeDiskChanged" for mir.reactions.brakesystem2bom.BrakeDiskChangedReaction. */
    private static String reactionName(String reactionClass) {
        String[] parts = reactionClass.split("\\.");
        String file = parts.length > 1 ? parts[parts.length - 2] : "?";
        return file + "::" + parts[parts.length - 1].replaceFirst("Reaction$", "");
    }

    /** Links the recorded executions and the eChanges of the VSUM of one propagation into a commit. */
    private final class Builder {
        private final Commit commit;
        /** The node of an eChange of the VSUM, by identity. */
        private final Map<EChange<EObject>, ChangeNode> nodeOf = new IdentityHashMap<>();
        /** Effects not yet linked to an eChange of the VSUM, by their detailed description, in their order. */
        private final Map<String, Deque<ChangeNode>> unlinked = new HashMap<>();
        private int nextNode = 1;

        Builder(Commit commit) {
            this.commit = commit;
        }

        Commit build(Iterable<PropagatedChange> propagated) {
            List<EChange<EObject>> recordedByVsum = addRoleChanges(propagated);
            for (Execution recorded : executions) {
                ChangeNode trigger = nodeOf(recorded.trigger());
                ReactionExecution execution = new ReactionExecution(commit.id() + ".x" + (commit.executions.size() + 1), trigger,
                        recorded.reaction(), new ArrayList<>());
                for (EChange<EObject> effect : recorded.effects()) {
                    ChangeNode node = node(effect, Origin.REACTION, execution, trigger.depth() + 1);
                    execution.effects().add(node);
                    unlinked.computeIfAbsent(describe(effect), key -> new ArrayDeque<>()).add(node);
                }
                commit.executions.add(execution);
            }
            recordedByVsum.forEach(this::nodeOf); // links the effects that triggered nothing
            // effects the VSUM did not record (e.g. an element removed and added again) are left out
            Set<ChangeNode> notRecordedByVsum = Collections.newSetFromMap(new IdentityHashMap<>());
            unlinked.values().forEach(notRecordedByVsum::addAll);
            commit.executions.forEach(execution -> execution.effects().removeAll(notRecordedByVsum));
            commit.discardedEffects = notRecordedByVsum.size();
            return commit;
        }

        /** Adds the original changes that are no change of a reaction of an earlier round; returns the eChanges of the reactions. */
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
                if (change.getConsequentialChanges() instanceof CompositeChange<EObject, ?> composite) {
                    changesOfReactions.addAll(composite.getChanges());
                }
                recordedByVsum.addAll(change.getConsequentialChanges().getEChanges());
            }
            return recordedByVsum;
        }

        /** The node of an eChange of the VSUM: known, the first unlinked effect with the same description, or a new unknown one. */
        private ChangeNode nodeOf(EChange<EObject> eChange) {
            return nodeOf.computeIfAbsent(eChange, key -> {
                Deque<ChangeNode> candidates = unlinked.get(describe(eChange));
                ChangeNode node = candidates == null ? null : candidates.poll();
                if (node == null) {
                    node = node(eChange, Origin.UNKNOWN, null, 1);
                    commit.unknownChanges.add(node);
                }
                return node;
            });
        }

        private ChangeNode node(EChange<EObject> eChange, Origin origin, ReactionExecution cause, int depth) {
            EObject element = affectedElement(eChange);
            return new ChangeNode(commit.id() + ".n" + nextNode++, commit, origin, cause, depth, shortReport(eChange),
                    element == null ? null : uuidOf.apply(element), element == null ? "?" : shortName(element),
                    affectedFeature(eChange), element == null ? "?" : modelOf(element));
        }

        /** E.g. "des.cad"; for an element deleted by the propagation the one from before. */
        private String modelOf(EObject element) {
            return element.eResource() != null ? element.eResource().getURI().lastSegment() : modelsBefore.getOrDefault(element, "?");
        }
    }
}
