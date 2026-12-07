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
 * Builds the {@link EChangeGraph} while commits are propagated in the VSUM.
 *
 * <p>{@link ReactionLog} tells which reaction is called with which eChange and which one fires; from the firing until the
 * next reaction is called, an own {@link ChangeRecorder} records the effects of the reaction. When the propagation is
 * finished, the effects are linked to the eChanges the VSUM recorded: the trigger of a later reaction is an eChange of
 * the VSUM, a different object than the recorded effect, so they are matched by their detailed description (in the
 * order they were made).
 */
public final class EChangeGraphRecorder implements ChangePropagationListener, ReactionLog.Listener {

    /**
     * The scenario and number of a commit, e.g. R1 commit 2.
     *
     * @param scenario the scenario the commit was recorded in, e.g. "R1"
     * @param number   the number of the commit in its scenario, e.g. 2
     */
    public record TrackedCommit(String scenario, int number) {
    }

    /**
     * A reaction execution as recorded, before it is linked into the graph.
     *
     * @param trigger  the eChange of the VSUM the reaction was called with
     * @param reaction the reaction, e.g. "overlapBrakesystemToBom::DiskVentilatedChanged"
     * @param effects  the eChanges the own recorder recorded while the reaction ran (other objects than the VSUM's)
     */
    private record Execution(EChange<EObject> trigger, String reaction, List<EChange<EObject>> effects) {
    }

    private final InternalVirtualModel vsum;
    private final Function<EObject, Uuid> uuidOf;
    private final EChangeGraph graph;
    /** Whether the tree of every commit is printed when it is finished. */
    private final boolean printTrees;
    /** The commit a propagation that starts now belongs to; null if it is not to be tracked. */
    private Supplier<TrackedCommit> commitOf;
    /** The commit of the propagation running now; null if none is tracked. */
    private TrackedCommit tracking;
    /** The reaction executions of the running propagation, in the order the reactions fired. */
    private final List<Execution> executions = new ArrayList<>();
    /** Records the effects of the firing reaction; created at the first firing. */
    private ChangeRecorder recorder;
    /** The eChange the reaction called last was called with. */
    private EChange<EObject> calledWith;
    /** The execution whose effects are recorded now; null if none. */
    private Execution running;
    /** The model file of every element before the propagation: the model of elements it deletes. */
    private Map<EObject, String> modelsBefore = Map.of();

    /**
     * Creates a recorder with an empty graph and registers it as listener of the VSUM.
     *
     * @param name       the name of the graph: the scenario, e.g. "R1", or the replay, e.g. "parallel"
     * @param vsum       the VSUM whose propagations are recorded
     * @param uuidOf     gives the UUID of an element
     * @param printTrees whether the tree of every commit is printed
     */
    private EChangeGraphRecorder(String name, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf, boolean printTrees) {
        this.graph = new EChangeGraph(name);
        this.vsum = vsum;
        this.uuidOf = uuidOf;
        this.printTrees = printTrees;
        vsum.addChangePropagationListener(this);
    }

    /**
     * Records the commits of a scenario while active and prints the tree of every commit.
     *
     * <p>Example: {@code attach("R1", vsum, uuidLookup::uuidOf, () -> recording)}. The commits are numbered 1, 2, ... in
     * the order they are propagated. Attach it after listeners that must run first (e.g. remembering UUIDs).
     *
     * @param scenario the scenario, e.g. "R1"
     * @param vsum     the VSUM whose propagations are recorded
     * @param uuidOf   gives the UUID of an element
     * @param active   whether a propagation that starts now belongs to the scenario
     */
    public static EChangeGraphRecorder attach(String scenario, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf,
            BooleanSupplier active) {
        EChangeGraphRecorder recorder = new EChangeGraphRecorder(scenario, vsum, uuidOf, true);
        recorder.commitOf = () -> active.getAsBoolean() ? new TrackedCommit(scenario, recorder.graph.commits().size() + 1) : null;
        return recorder;
    }

    /**
     * Records the replayed commits of several scenarios in one graph, in the order they were propagated.
     *
     * <p>Each commit keeps the scenario and number it had when recorded. Prints nothing.
     *
     * @param replay   the name of the replay, e.g. "parallel"
     * @param vsum     the VSUM whose propagations are recorded
     * @param uuidOf   gives the UUID of an element
     * @param commitOf the commit a propagation that starts now belongs to, e.g. R1 commit 2; null if it is not to be
     *                 tracked
     */
    public static EChangeGraphRecorder attachToReplay(String replay, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf,
            Supplier<TrackedCommit> commitOf) {
        EChangeGraphRecorder recorder = new EChangeGraphRecorder(replay, vsum, uuidOf, false);
        recorder.commitOf = commitOf;
        return recorder;
    }

    /** The graph recorded so far. */
    public EChangeGraph graph() {
        return graph;
    }

    /**
     * Starts tracking the propagation if it belongs to a commit to be tracked.
     *
     * <p>Forgets what is left of a previous propagation that failed, remembers the model file of every element (for the
     * elements the propagation deletes) and listens to the reactions this thread runs.
     *
     * @param change the change of the view that is propagated
     */
    @Override
    public void startedChangePropagation(VitruviusChange<Uuid> change) {
        if (tracking != null) { // the previous propagation failed (finished was not called): forget it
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

    /**
     * Builds the commit of the tracked propagation, adds it to the graph and prints its tree if wanted.
     *
     * @param propagated the changes the VSUM propagated: each original change with the consequential changes of the
     *                   reactions
     */
    @Override
    public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
        if (tracking == null) {
            return;
        }
        ReactionLog.stopListening();
        stopRecording(); // the last reaction that fired
        Commit commit = new Builder(new Commit(tracking.scenario(), tracking.number())).build(propagated);
        tracking = null;
        graph.commits().add(commit);
        if (printTrees) {
            EChangeGraphPrinter.printTree(commit);
        }
    }

    /**
     * Ends the recording of the reaction that fired before and remembers the eChange.
     *
     * @param eChange the eChange of the VSUM the reaction is called with
     */
    @Override
    public void reactionCalled(EChange<EObject> eChange) {
        // reactions run one after another: everything recorded since the last firing is the effect of that reaction
        stopRecording();
        calledWith = eChange;
    }

    /**
     * Starts recording the effects of the reaction that fired.
     *
     * <p>The own recorder runs from now until the next reaction is called (or the propagation is finished); as reactions
     * run one after another, everything recorded in between is the effect of this reaction.
     *
     * @param reactionClass the class of the reaction, e.g.
     *                      "mir.reactions.overlapBrakesystemToBom.DiskVentilatedChangedReaction"
     */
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

    /** Ends the recording of the running reaction, if any, and keeps its execution with the effects. */
    private void stopRecording() {
        if (running != null) {
            running.effects().addAll(recorder.endRecording().getEChanges());
            executions.add(running);
            running = null;
        }
    }

    /**
     * Turns the class name of a reaction into its short name, e.g. "overlapBrakesystemToBom::DiskVentilatedChanged".
     *
     * @param reactionClass the class of the reaction, e.g.
     *                      "mir.reactions.overlapBrakesystemToBom.DiskVentilatedChangedReaction"
     */
    private static String reactionName(String reactionClass) {
        String[] parts = reactionClass.split("\\.");
        String file = parts.length > 1 ? parts[parts.length - 2] : "?"; // package = reactions segment
        return file + "::" + parts[parts.length - 1].replaceFirst("Reaction$", "");
    }

    /** Links the recorded executions and the eChanges of the VSUM of one propagation into a commit. */
    private final class Builder {
        private final Commit commit;
        /** The node of an eChange of the VSUM, by identity. */
        private final Map<EChange<EObject>, ChangeNode> nodeOf = new IdentityHashMap<>();
        /** Effects not yet linked to an eChange of the VSUM, by their detailed description, in their order. */
        private final Map<String, Deque<ChangeNode>> unlinked = new HashMap<>();
        /** The number of the next node, for its ID, e.g. 5 for "R1.c2.n5". */
        private int nextNode = 1;

        /**
         * Creates a builder that fills the commit.
         *
         * @param commit the empty commit
         */
        Builder(Commit commit) {
            this.commit = commit;
        }

        /**
         * Links the role changes, the recorded executions and the eChanges of the VSUM into the commit.
         *
         * <p>The executions are linked in the order the reactions fired, so the trigger of an execution is a role change or
         * matches an earlier effect (see {@link #nodeOf}). Then the remaining eChanges of the VSUM are linked; the
         * effects still unlinked were not recorded by the VSUM and are discarded.
         *
         * @param propagated the changes the VSUM propagated
         */
        Commit build(Iterable<PropagatedChange> propagated) {
            List<EChange<EObject>> recordedByVsum = addRoleChanges(propagated);
            for (Execution recorded : executions) {
                ChangeNode trigger = nodeOf(recorded.trigger()); // a role change or the VSUM's copy of an earlier effect
                ReactionExecution execution = new ReactionExecution(commit.id() + ".x" + (commit.executions.size() + 1), trigger,
                        recorded.reaction(), new ArrayList<>());
                for (EChange<EObject> effect : recorded.effects()) {
                    ChangeNode node = node(effect, Origin.REACTION, execution, trigger.depth() + 1);
                    execution.effects().add(node);
                    // the VSUM's eChange is another object: matched later by the detailed description, in order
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

        /**
         * Adds the eChanges of the role to the commit and returns the eChanges of the reactions recorded by the VSUM.
         *
         * <p>The VSUM propagates the changes of the reactions again, as original changes of later propagated changes;
         * these are no role changes. They are known beforehand, as the change that made them comes first.
         *
         * @param propagated the changes the VSUM propagated, in order
         */
        private List<EChange<EObject>> addRoleChanges(Iterable<PropagatedChange> propagated) {
            Set<VitruviusChange<EObject>> changesOfReactions = Collections.newSetFromMap(new IdentityHashMap<>());
            List<EChange<EObject>> recordedByVsum = new ArrayList<>();
            for (PropagatedChange change : propagated) {
                if (!changesOfReactions.contains(change.getOriginalChange())) { // not made by a reaction: by the role
                    for (EChange<EObject> eChange : change.getOriginalChange().getEChanges()) {
                        ChangeNode node = node(eChange, Origin.ROLE, null, 0);
                        commit.roleChanges.add(node);
                        nodeOf.put(eChange, node);
                    }
                }
                // the changes of the reactions: each is propagated again later as an original change
                if (change.getConsequentialChanges() instanceof CompositeChange<EObject, ?> composite) {
                    changesOfReactions.addAll(composite.getChanges());
                }
                recordedByVsum.addAll(change.getConsequentialChanges().getEChanges());
            }
            return recordedByVsum;
        }

        /**
         * Finds or creates the node of an eChange of the VSUM.
         *
         * <p>Three cases: the eChange is already known (role change or linked before); else the first unlinked effect with
         * the same detailed description is its node; else no reaction made it and a new UNKNOWN node is created.
         *
         * @param eChange the eChange as the VSUM recorded it
         */
        private ChangeNode nodeOf(EChange<EObject> eChange) {
            return nodeOf.computeIfAbsent(eChange, key -> {
                Deque<ChangeNode> candidates = unlinked.get(describe(eChange));
                ChangeNode node = candidates == null ? null : candidates.poll(); // first made, first linked
                if (node == null) { // no recorded effect matches
                    node = node(eChange, Origin.UNKNOWN, null, 1);
                    commit.unknownChanges.add(node);
                }
                return node;
            });
        }

        /**
         * Creates a node for the eChange with the next ID of the commit.
         *
         * @param eChange the eChange
         * @param origin  who made it
         * @param cause   the reaction execution that made it; null for the role and unknown ones
         * @param depth   the number of reactions between the commit and the eChange, e.g. 0 for the role
         */
        private ChangeNode node(EChange<EObject> eChange, Origin origin, ReactionExecution cause, int depth) {
            EObject element = affectedElement(eChange);
            return new ChangeNode(commit.id() + ".n" + nextNode++, commit, origin, cause, depth, shortReport(eChange),
                    element == null ? null : uuidOf.apply(element), element == null ? "?" : shortName(element),
                    affectedFeature(eChange), element == null ? "?" : modelOf(element));
        }

        /**
         * Finds the model file of the element, e.g. "des.cad".
         *
         * @param element the changed element
         */
        private String modelOf(EObject element) {
            // an element deleted by the propagation has no resource any more: use its model from before
            return element.eResource() != null ? element.eResource().getURI().lastSegment() : modelsBefore.getOrDefault(element, "?");
        }
    }
}
