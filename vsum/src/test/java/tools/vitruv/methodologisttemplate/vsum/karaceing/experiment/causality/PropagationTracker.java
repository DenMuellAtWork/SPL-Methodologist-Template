package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.ResourceSet;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;
import tools.vitruv.change.composite.recording.ChangeRecorder;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil;

/**
 * Builds the {@link CausalGraph} of a scenario while its commits are propagated in the VSUM, and prints the causal tree
 * of every commit (see {@link CausalTreePrinter}).
 *
 * <p>How it works: while a commit is propagated, {@link ReactionLog} tells which reaction is called with which eChange and
 * which of them fires (its trigger and precondition match). From the firing of a reaction until the next reaction is called,
 * this tracker records the VSUM with an own {@link ChangeRecorder}: these eChanges are the effects of the reaction on the
 * eChange (the reactions of the VSUM run one after another). When the propagation is finished, {@link CausalGraphBuilder}
 * links the recorded executions with the eChanges of the role and the eChanges the VSUM recorded.
 *
 * <p>Usage: {@code PropagationTracker.attach("R1", vsum, uuidLookup::uuidOf, () -> recording)} before the scenario runs, then
 * {@link #graph()}. For a replay of two recordings on one VSUM, {@link #attachToReplay} tracks the commits of both
 * scenarios in one graph, in the order they were propagated.
 */
public final class PropagationTracker implements ChangePropagationListener, ReactionLog.Listener {

    /** An execution of a reaction as recorded, before it is linked into the graph. */
    record RecordedExecution(EChange<EObject> trigger, String reaction, List<EChange<EObject>> effects) {
    }

    /** The scenario and number of a commit, e.g. R1 commit 2. */
    public record TrackedCommit(String scenario, int number) {
    }

    private final InternalVirtualModel vsum;
    private final Function<EObject, Uuid> uuidOf;
    private final CausalGraph graph;
    /** The commit a propagation that starts now belongs to; null if it is not to be tracked. */
    private Supplier<TrackedCommit> commitOf;
    /** Whether the causal tree of every commit is printed. */
    private final boolean printTrees;
    /** The executions of the running propagation. */
    private final List<RecordedExecution> executions = new ArrayList<>();
    /** Records the effects of a reaction; created when the first reaction is tracked. */
    private ChangeRecorder recorder;
    /** The eChange the last called reaction was called with: the trigger if it fires. */
    private EChange<EObject> calledWith;
    /** The trigger and reaction of the running execution, null if none is running. */
    private RecordedExecution running;
    /** The commit of the running propagation; null if it is not tracked. */
    private TrackedCommit tracking;
    /** The model file of every element before the running propagation: the model of elements deleted by it. */
    private Map<EObject, String> modelsBefore = Map.of();

    private PropagationTracker(CausalGraph graph, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf, boolean printTrees) {
        this.graph = graph;
        this.vsum = vsum;
        this.uuidOf = uuidOf;
        this.printTrees = printTrees;
    }

    /**
     * Creates a tracker and registers it at the VSUM. Register it after listeners that must run first, e.g. the one
     * remembering the UUIDs of deleted elements ({@code UuidLookup#rememberUuids}).
     *
     * @param scenario the scenario, e.g. "R1"
     * @param vsum     the VSUM the scenario runs on
     * @param uuidOf   the UUID of an element of the VSUM, e.g. {@code uuidLookup::uuidOf}
     * @param active   whether a propagation that starts now is to be tracked, e.g. only the commits of the scenario and not
     *                 the replays of recordings
     */
    public static PropagationTracker attach(String scenario, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf,
            BooleanSupplier active) {
        PropagationTracker tracker = new PropagationTracker(new CausalGraph(scenario), vsum, uuidOf, true);
        tracker.commitOf = () -> active.getAsBoolean() ? new TrackedCommit(scenario, tracker.graph.commits().size() + 1) : null;
        vsum.addChangePropagationListener(tracker);
        return tracker;
    }

    /**
     * Creates a tracker for a replay of recordings and registers it at the VSUM. Its graph holds the commits of all
     * replayed scenarios in the order they were propagated, each with the scenario and number it had when recorded, e.g.
     * R1 commit 2, R7 commit 1, R1 commit 3. The causal trees are not printed.
     *
     * @param replay   the name of the replay, e.g. "parallel"
     * @param vsum     the VSUM the recordings are replayed on
     * @param uuidOf   the UUID of an element of the VSUM, e.g. {@code uuidLookup::uuidOf}
     * @param commitOf the recorded commit a propagation that starts now replays (e.g. R1 commit 2); null if it is not to
     *                 be tracked
     */
    public static PropagationTracker attachToReplay(String replay, InternalVirtualModel vsum, Function<EObject, Uuid> uuidOf,
            Supplier<TrackedCommit> commitOf) {
        PropagationTracker tracker = new PropagationTracker(new CausalGraph(replay), vsum, uuidOf, false);
        tracker.commitOf = commitOf;
        vsum.addChangePropagationListener(tracker);
        return tracker;
    }

    /** The causal graph of all tracked commits so far. */
    public CausalGraph graph() {
        return graph;
    }

    // ------------------------------------------------------------------ propagation of a commit

    /** Starts listening to the reactions, if the commit is to be tracked. */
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

    /** Links the recorded executions into the graph and prints the causal tree of the commit. */
    @Override
    public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
        if (tracking == null) {
            return;
        }
        ReactionLog.stopListening();
        stopRecording();
        CausalGraph.Commit commit = new CausalGraphBuilder(tracking.scenario(), tracking.number(), uuidOf, this::modelOf)
                .build(propagated, executions);
        tracking = null;
        graph.add(commit);
        if (printTrees) {
            CausalTreePrinter.print(commit);
        }
    }

    // ------------------------------------------------------------------ executions of reactions

    /** A reaction is called with the eChange: the previous one is done. */
    @Override
    public void reactionCalled(EChange<EObject> eChange) {
        stopRecording();
        calledWith = eChange;
    }

    /** The reaction called last fires: record what it changes. */
    @Override
    public void reactionFired(String reactionClass) {
        stopRecording();
        running = new RecordedExecution(calledWith, reactionName(reactionClass), new ArrayList<>());
        recorder().beginRecording();
    }

    /** Ends the running execution, if any, and keeps it with its effects. */
    private void stopRecording() {
        if (running == null) {
            return;
        }
        running.effects().addAll(recorder.endRecording().getEChanges());
        executions.add(running);
        running = null;
    }

    /** The file of the model of the element, e.g. "des.cad"; for an element deleted by the propagation the one from before. */
    private String modelOf(EObject element) {
        return element.eResource() != null ? element.eResource().getURI().lastSegment() : modelsBefore.getOrDefault(element, "?");
    }

    /** The recorder of the effects, on all models of the VSUM (models created later are added by the recorder itself). */
    private ChangeRecorder recorder() {
        if (recorder == null) {
            ResourceSet models = vsum.getViewSourceModels().iterator().next().getResourceSet();
            recorder = new ChangeRecorder(models);
            recorder.addToRecording(models);
        }
        return recorder;
    }

    /** E.g. "brakesystem2bom::BrakeDiskChanged" for mir.reactions.brakesystem2bom.BrakeDiskChangedReaction. */
    private static String reactionName(String reactionClass) {
        String[] parts = reactionClass.split("\\.");
        String name = parts[parts.length - 1];
        String file = parts.length > 1 ? parts[parts.length - 2] : "?";
        return file + "::" + (name.endsWith("Reaction") ? name.substring(0, name.length() - "Reaction".length()) : name);
    }
}
