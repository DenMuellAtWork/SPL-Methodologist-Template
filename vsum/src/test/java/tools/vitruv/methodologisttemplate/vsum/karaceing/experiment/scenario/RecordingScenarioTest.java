package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.describe;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.shortReport;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.close;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.resourceSet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.junit.jupiter.api.Disabled;

import tools.vitruv.change.atomic.AdditiveEChange;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.SubtractiveEChange;
import tools.vitruv.change.atomic.feature.FeatureEChange;
import tools.vitruv.change.atomic.feature.list.UpdateSingleListEntryEChange;
import tools.vitruv.change.atomic.feature.single.ReplaceSingleValuedFeatureEChange;
import tools.vitruv.change.atomic.resolve.AtomicEChangeResolverHelper;
import tools.vitruv.change.atomic.root.RootEChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;
import tools.vitruv.change.composite.recording.ChangeRecorder;
import tools.vitruv.change.interaction.MultipleChoiceSingleSelectionUserInteraction;
import tools.vitruv.framework.views.CommittableView;
import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraphRecorder;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraphRecorder.TrackedCommit;

/**
 * The scenarios of {@link ReportScenarioTest}, recorded: while a commit of the scenario is propagated, a listener on the
 * VSUM keeps its eChanges with the UUIDs of their elements ({@link RecordedChange}) and an {@link EChangeGraphRecorder}
 * which reaction made which eChange. A recording can be replayed on another VSUM. Not a test of its own (it is only used
 * by the experiments).
 */
@Disabled("helper of the experiments")
public class RecordingScenarioTest extends ReportScenarioTest {

    /**
     * A change of a scenario, i.e. one {@code change(...)} call of the scenario. Example (R1, change 2):
     * <ul>
     * <li>roleChanges: the atomic changes of the role with the UUIDs of the elements, as the VSUM received them when the
     * view was committed; used to replay the change on another VSUM. An element of the initial state has the same UUID in
     * every copy of it, so a replay changes the same element even if the other scenario moved it in a list before.</li>
     * <li>reactionChanges: the atomic changes the reactions made because of it, with UUIDs; together with roleChanges the
     * transaction of the change for the transaction manager (which applies changes without running the reactions).</li>
     * <li>report: the short form of roleChanges with UUIDs, e.g. "Changed FrontBrakeDisk ventilated false to true (UUID:
     * ord__s31-pWtKcUX1rHAbcYIl6Q)".</li>
     * </ul>
     * All are filled while the change is propagated (only elements of the VSUM have UUIDs, see {@link UuidLookup}).
     */
    public record RecordedChange(List<EChange<Uuid>> roleChanges, List<EChange<Uuid>> reactionChanges, List<String> report) {
    }

    /** The name of the scenario, e.g. "R1", or of the replay, e.g. "parallel"; the label of its log lines. */
    private final String name;
    /** The recorded changes, in the order of the scenario. */
    private final List<RecordedChange> changes = new ArrayList<>();
    /** The dialogs of the reactions answered while recording, to answer them in the same way when replaying. */
    private final List<MultipleChoiceSingleSelectionUserInteraction> dialogs = new ArrayList<>();
    /** The UUIDs of the elements of the VSUM of this test (set when the initial state is loaded). */
    private UuidLookup uuidLookup;
    /** Whether a change of this scenario is being propagated (not while recordings are replayed on this VSUM). */
    private volatile boolean recording;
    /** Which reactions the commits of the scenario triggered and what they changed (set when the initial state is loaded). */
    private EChangeGraphRecorder graphRecorder;
    /** The recorded change the current thread replays on this VSUM, e.g. R1 commit 2 (see {@link #applyChange}). */
    private final ThreadLocal<TrackedCommit> replaying = new ThreadLocal<>();
    /** Whether the replays on this VSUM are tracked (see {@link #trackReplay}). */
    private volatile boolean replayTracked;

    /**
     * A test that records a scenario or replays recordings; call {@link #loadInitialState} before using it (done by
     * {@link ScenarioRunner#openInitialState}).
     *
     * @param name the name of the scenario, e.g. "R1", or of the replay, e.g. "parallel"
     */
    public RecordingScenarioTest(String name) {
        this.name = name;
    }

    /** The name of the scenario, e.g. "R1", or of the replay, e.g. "parallel". */
    public String name() {
        return name;
    }

    /** The recorded changes, one per {@code change(...)} call of the scenario, e.g. three for R1. */
    public List<RecordedChange> changes() {
        return changes;
    }

    /** The eChange graph of the commits of the scenario: which eChanges triggered which reactions and what they changed. */
    public EChangeGraph eChangeGraph() {
        return graphRecorder.graph();
    }

    /**
     * Tracks the replays of recordings on this VSUM from now on: the returned graph receives every replayed commit with its
     * scenario and number from the recording (e.g. R1 commit 2) and the reactions it triggered, in the order the commits
     * were propagated - also when two recordings are replayed in parallel.
     */
    public EChangeGraph trackReplay() {
        replayTracked = true;
        return EChangeGraphRecorder.attachToReplay(name, vsum, uuidLookup::uuidOf, replaying::get).graph();
    }

    /**
     * Loads the initial state (see {@link ReportScenarioTest#loadInitialState}) and adds a listener to the VSUM that, for
     * every propagated change, records the dialogs answered and - while a change of this scenario is propagated - its
     * eChanges with UUIDs and its report. An {@link EChangeGraphRecorder} builds the eChange graph of the commits of
     * the scenario and prints the tree of every commit.
     *
     * @param storageFolder the folder of the VSUM, e.g. vsumFolder/R1
     */
    @Override
    public void loadInitialState(Path storageFolder) {
        super.loadInitialState(storageFolder);
        uuidLookup = new UuidLookup(vsum);
        vsum.addChangePropagationListener(new ChangePropagationListener() {
            /**
             * While recording, keeps the change of the role with UUIDs (to replay it). Remembers the UUIDs of all elements,
             * so that elements deleted by the propagation still have one.
             */
            @Override
            public void startedChangePropagation(VitruviusChange<Uuid> change) {
                if (recording) {
                    changes.getLast().roleChanges().addAll(change.copy().getEChanges());
                }
                if (recording || replayTracked && replaying.get() != null) {
                    uuidLookup.rememberUuids();
                }
            }

            /**
             * Collects the answered dialogs and, while recording, the eChanges of the reactions and the report of the last
             * recorded change. There is one PropagatedChange per propagation round: the first holds the change of the
             * role, the later ones the changes of the reactions of the round before.
             */
            @Override
            public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                boolean firstRound = true;
                Map<EObject, Uuid> newUuids = new HashMap<>();
                for (PropagatedChange change : propagated) {
                    change.getOriginalChange().getUserInteractions().forEach(interaction -> {
                        if (interaction instanceof MultipleChoiceSingleSelectionUserInteraction dialog) {
                            dialogs.add(dialog);
                        }
                    });
                    if (recording) {
                        RecordedChange last = changes.getLast();
                        if (firstRound) {
                            // the original change of the first round is the change of the role, now with the elements of the
                            // VSUM: unlike the elements of the view, they have UUIDs
                            last.report().addAll(shortReport(change.getOriginalChange(), uuidLookup::uuidOf));
                        }
                        last.reactionChanges().addAll(withUuids(change.getConsequentialChanges(), newUuids));
                    }
                    firstRound = false;
                }
            }
        });
        // after the listener above: it remembers the UUIDs of elements deleted by the propagation
        graphRecorder = EChangeGraphRecorder.attach(name, vsum, uuidLookup::uuidOf, () -> recording);
    }

    /**
     * Replaces {@code change(...)} of the scenarios: logs the modification in detail (recorded with an own ChangeRecorder on
     * the view, only for this log), adds a {@link RecordedChange} (filled by the listener while the change is propagated)
     * and commits the view. A modification that changes nothing is not committed; its RecordedChange stays empty (so the
     * numbers of the changes stay those of the scenario) and is skipped when replayed. Example: in R1, {@code change(List.of(Brakesystem.class), view -> ...setVentilated(true))} logs
     * <pre>
     * 10:12:03.123 [R1] change 2:
     *   ReplaceSingleValuedEAttribute(affectedFeature=EAttribute ventilated, affectedElement=des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk, ...)
     * </pre>
     *
     * @param rootTypes    the root types of the models in the view, e.g. {@code List.of(CADDocument.class)}
     * @param modification the change of the role in the view
     */
    @Override
    protected void change(Collection<Class<?>> rootTypes, Consumer<CommittableView> modification) {
        CommittableView view = view(rootTypes).withChangeRecordingTrait();
        ResourceSet resourceSet = resourceSet(view);
        TransactionalChange<EObject> change;
        try (ChangeRecorder recorder = new ChangeRecorder(resourceSet)) {
            recorder.addToRecording(resourceSet);
            recorder.beginRecording();
            modification.accept(view);
            change = recorder.endRecording();
        }
        // roleChanges, reactionChanges and report are filled by the listener while the change is propagated
        changes.add(new RecordedChange(new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
        if (!change.containsConcreteChange()) {
            // e.g. a value set to the value it already has: Vitruvius rejects committing an empty change
            log(name, "change " + changes.size() + ": nothing changed, not committed");
            close(view);
            return;
        }
        log(name, "change " + changes.size() + ":\n" + describe(change));
        recording = true;
        try {
            view.commitChanges();
        } finally {
            recording = false;
            close(view);
        }
    }

    /**
     * The atomic changes with the UUIDs of their elements; an element deleted by the propagation has its UUID from before
     * (see {@link UuidLookup}), one created and deleted within it a new UUID, the same in all rounds (kept in newUuids).
     */
    private List<EChange<Uuid>> withUuids(VitruviusChange<EObject> change, Map<EObject, Uuid> newUuids) {
        return change.getEChanges().stream().map(eChange -> AtomicEChangeResolverHelper.resolveChange(eChange, element -> {
            Uuid uuid = uuidLookup.uuidOf(element);
            return uuid != null ? uuid : newUuids.computeIfAbsent(element, vsum.getUuidResolver()::generateUuid);
        }, resource -> resource)).toList();
    }

    /**
     * Prints the changes of the scenario in short form, one line per atomic change, e.g.
     * <pre>
     * report R1
     * Change 3
     *   Create FrontBrakeDiscHole3
     *   Changed FrontBrakeDiscHole3 radius 0.0 to 0.008 (UUID: ord__NeUvMO_ZEfG1BZArw1DYng)
     * </pre>
     */
    public void printReport() {
        StringBuilder out = new StringBuilder("\nreport " + name + "\n");
        for (int i = 0; i < changes.size(); i++) {
            out.append("Change ").append(i + 1).append('\n');
            changes.get(i).report().forEach(line -> out.append("  ").append(line).append('\n'));
        }
        System.out.println(out);
    }

    /**
     * Answers the dialogs of the reactions as in the given recordings (same message, same choice), all others with the
     * defaults. Example: R1 answered "[FCPR] The new Requirement ANF-R01 ..." with "Existing feature"; a replay of R1
     * answers it in the same way.
     *
     * @param recordings the recordings to be replayed on this VSUM, e.g. R1 and R7
     */
    public void answerAs(List<RecordingScenarioTest> recordings) {
        recordings.forEach(recording -> recording.dialogs.forEach(dialog -> userInteraction
                .onMultipleChoiceSingleSelection(d -> dialog.getMessage().equals(d.getMessage()))
                .respondWith(dialog.getChoices().get(dialog.getSelectedIndex()))));
        answerRemainingDialogsWithDefaults();
    }

    /**
     * Propagates the change of the role of a recorded change in this VSUM, as the commit of a view does; the reactions run
     * again. The elements are found by their UUID: an element of the initial state has the same UUID in every copy of it,
     * an element created by the scenario gets the UUID it had when recorded (so later changes of the scenario find it).
     * Example: R3 change 1 changes the parameter values of DES-FrontCaliperPiston also after R2 removed an item before it
     * from the BOM (a position in the list, as a hierarchical ID gives it, would point to the next item). The change is
     * adjusted to the current state first (see {@link #onCurrentState}), as the role would make it now.
     *
     * @param recording the test that recorded the change, e.g. the one of R1
     * @param change    one of its recorded changes, e.g. {@code recording.changes().get(1)}
     */
    public void applyChange(RecordingScenarioTest recording, RecordedChange change) {
        // root changes refer to the model files of the recording VSUM; the report scenarios make none
        if (change.roleChanges().stream().anyMatch(RootEChange.class::isInstance)) {
            throw new IllegalStateException("replaying root changes (new or removed models) is not supported");
        }
        replaying.set(new TrackedCommit(recording.name(), recording.changes().indexOf(change) + 1));
        try {
            synchronized (vsum) { // the lock of propagateChange: the other thread must not change the state in between
                vsum.propagateChange(onCurrentState(change.roleChanges()));
            }
        } finally {
            replaying.remove();
        }
    }

    /**
     * A copy of the recorded change of the role, adjusted to the current state of this VSUM: the old value of a replaced
     * value is the current one, an element is inserted into a list at most at its end and removed at its current
     * position. The positions and old values recorded are those of the recording VSUM; the other scenario may have
     * changed them. Example: R9 added BOTSTravelSensor at position 5 of BrakeSensors.elements; after R6 removed
     * ABSControlUnit the list has 4 elements, so it is added at position 4. Several eChanges on the same feature are
     * adjusted one after the other.
     */
    private VitruviusChange<Uuid> onCurrentState(List<EChange<Uuid>> recorded) {
        VitruviusChange<Uuid> change = VitruviusChangeFactory.getInstance().createTransactionalChange(recorded).copy();
        UuidResolver resolver = vsum.getUuidResolver();
        Map<List<Object>, Object> values = new HashMap<>(); // per element and feature its value after the eChanges so far
        for (EChange<Uuid> eChange : change.getEChanges()) {
            if (!(eChange instanceof FeatureEChange<Uuid, ?> featureChange) || !resolver.hasEObject(featureChange.getAffectedElement())) {
                continue; // e.g. an element created by this change
            }
            EObject element = resolver.getEObject(featureChange.getAffectedElement());
            EStructuralFeature feature = featureChange.getAffectedFeature();
            List<Object> key = List.of(featureChange.getAffectedElement(), feature);
            Object current = values.containsKey(key) ? values.get(key) : withUuids(element.eGet(feature), resolver);
            if (eChange instanceof ReplaceSingleValuedFeatureEChange<Uuid, ?, ?> replace) {
                eChange.eSet(eChange.eClass().getEStructuralFeature("oldValue"), current);
                values.put(key, replace.getNewValue());
            } else if (eChange instanceof UpdateSingleListEntryEChange<Uuid, ?> update && current instanceof List<?> list) {
                List<Object> after = new ArrayList<>(list);
                if (eChange instanceof AdditiveEChange<Uuid, ?> insert) {
                    update.setIndex(Math.min(update.getIndex(), after.size()));
                    after.add(update.getIndex(), insert.getNewValue());
                } else if (eChange instanceof SubtractiveEChange<Uuid, ?> remove && after.indexOf(remove.getOldValue()) >= 0) {
                    update.setIndex(after.indexOf(remove.getOldValue()));
                    after.remove(update.getIndex());
                }
                values.put(key, after);
            }
        }
        return change;
    }

    /** The value with the UUIDs of the elements of this VSUM instead of the elements, a list element by element. */
    private static Object withUuids(Object value, UuidResolver resolver) {
        if (value instanceof List<?> list) {
            List<Object> uuids = new ArrayList<>();
            list.forEach(element -> uuids.add(withUuids(element, resolver)));
            return uuids;
        }
        return value instanceof EObject element && resolver.hasUuid(element) ? resolver.getUuid(element) : value;
    }
}
