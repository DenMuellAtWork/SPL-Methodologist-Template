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
 * Records the scenarios of {@link ReportScenarioTest} and replays recordings on another VSUM.
 *
 * <p>While a commit of the scenario is propagated, a listener on the VSUM keeps its eChanges with the UUIDs of their
 * elements ({@link RecordedChange}) and an {@link EChangeGraphRecorder} which reaction made which eChange. A recording can
 * be replayed on another VSUM ({@link #applyChange}). Not a test of its own (it is only used by the experiments).
 */
@Disabled("helper of the experiments")
public class RecordingScenarioTest extends ReportScenarioTest {

    /**
     * One recorded change of a scenario, i.e. one {@code change(...)} call of the scenario, e.g. R1 change 2.
     *
     * <p>All lists are filled by the listener while the change is propagated (only elements of the VSUM have UUIDs, see
     * {@link UuidLookup}); all stay empty if the change was not committed because it changed nothing. An element of the
     * initial state has the same UUID in every copy of it, so a replay changes the same element even if the other scenario
     * moved it in a list before.
     *
     * @param roleChanges     the atomic changes of the role with the UUIDs of the elements, as the VSUM received them when
     *                        the view was committed; used to replay the change on another VSUM
     * @param reactionChanges the atomic changes the reactions made because of it, with UUIDs; together with roleChanges
     *                        the transaction of the change for the transaction manager (which applies changes without
     *                        running the reactions)
     * @param report          the short form of the change of the role with UUIDs, e.g. "Changed FrontBrakeDisk ventilated
     *                        false to true (UUID: ord__s31-pWtKcUX1rHAbcYIl6Q)"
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
    /**
     * Whether a change of this scenario is being propagated; set only around the commit in {@link #change}, so the
     * listeners record nothing while recordings are replayed on this VSUM.
     */
    private volatile boolean recording;
    /**
     * Which reactions the commits of the scenario triggered and what they changed (set when the initial state is
     * loaded).
     */
    private EChangeGraphRecorder graphRecorder;
    /** The recorded change the current thread replays on this VSUM, e.g. R1 commit 2 (see {@link #applyChange}). */
    private final ThreadLocal<TrackedCommit> replaying = new ThreadLocal<>();
    /** Whether the replays on this VSUM are tracked (see {@link #trackReplay}). */
    private volatile boolean replayTracked;

    /**
     * Creates a test that records a scenario or replays recordings.
     *
     * <p>Call {@link #loadInitialState} before using it (done by {@link ScenarioRunner#openInitialState}).
     *
     * @param name the name of the scenario, e.g. "R1", or of the replay, e.g. "parallel"
     */
    public RecordingScenarioTest(String name) {
        this.name = name;
    }

    /** Returns the name of the scenario, e.g. "R1", or of the replay, e.g. "parallel". */
    public String name() {
        return name;
    }

    /** Returns the recorded changes, one per {@code change(...)} call of the scenario, e.g. three for R1. */
    public List<RecordedChange> changes() {
        return changes;
    }

    /** Returns the eChange graph of the scenario: which eChanges triggered which reactions and what they changed. */
    public EChangeGraph eChangeGraph() {
        return graphRecorder.graph();
    }

    /**
     * Tracks the replays of recordings on this VSUM from now on and returns the graph they are added to.
     *
     * <p>The graph receives every replayed commit with its scenario and number from the recording (e.g. R1 commit 2) and
     * the reactions it triggered, in the order the commits were propagated - also when two recordings are replayed in
     * parallel.
     */
    public EChangeGraph trackReplay() {
        replayTracked = true; // the listener now also remembers the UUIDs before every replayed commit
        // replaying::get tells the recorder, in the thread of the propagation, which recorded commit is propagated
        return EChangeGraphRecorder.attachToReplay(name, vsum, uuidLookup::uuidOf, replaying::get).graph();
    }

    /**
     * Loads the initial state and adds the listeners that record the changes of the scenario.
     *
     * <p>See {@link ReportScenarioTest#loadInitialState}. The first listener records, for every propagated change, the
     * dialogs answered and - while a change of this scenario is propagated - its eChanges with UUIDs and its report. Then
     * an {@link EChangeGraphRecorder} builds the eChange graph of the commits of the scenario and prints the tree of every
     * commit.
     *
     * @param storageFolder the folder of the VSUM, e.g. vsumFolder/R1
     */
    @Override
    public void loadInitialState(Path storageFolder) {
        super.loadInitialState(storageFolder);
        uuidLookup = new UuidLookup(vsum);
        vsum.addChangePropagationListener(new ChangePropagationListener() {
            /**
             * Keeps the change of the role while recording and remembers the UUIDs of all elements.
             *
             * <p>The change of the role is kept with UUIDs to replay it; the UUIDs are remembered so that elements
             * deleted by the propagation still have one (while recording or while a tracked replay runs).
             *
             * @param change the change of the role, as the VSUM received it from the view
             */
            @Override
            public void startedChangePropagation(VitruviusChange<Uuid> change) {
                if (recording) {
                    // the change the VSUM received already refers to the elements by UUID; copied so the recording does
                    // not share the eChange objects with the propagation
                    changes.getLast().roleChanges().addAll(change.copy().getEChanges());
                }
                if (recording || replayTracked && replaying.get() != null) {
                    uuidLookup.rememberUuids();
                }
            }

            /**
             * Collects the answered dialogs and, while recording, the eChanges of the reactions and the report.
             *
             * <p>There is one PropagatedChange per propagation round: the first holds the change of the role, the later
             * ones the changes of the reactions of the round before. The eChanges of the reactions are taken from the
             * consequential changes of every round and added to the last recorded change.
             *
             * @param propagated the propagated changes, one per round
             */
            @Override
            public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                boolean firstRound = true;
                // shared by all rounds: an element without UUID gets the same new UUID in every round it appears in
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
        // added after the listener above, so the UUIDs are already remembered whenever the recorder is notified: it needs
        // them for the elements deleted by the propagation
        graphRecorder = EChangeGraphRecorder.attach(name, vsum, uuidLookup::uuidOf, () -> recording);
    }

    /**
     * Makes and records one change of the scenario in a view.
     *
     * <p>Replaces {@code change(...)} of the scenarios: logs the modification in detail (recorded with an own
     * ChangeRecorder on the view, only for this log), adds a {@link RecordedChange} (filled by the listener while the
     * change is propagated) and commits the view. A modification that changes nothing is not committed; its
     * RecordedChange stays empty (so the numbers of the changes stay those of the scenario) and is skipped when replayed.
     * Example: in R1,
     * {@code change(List.of(Brakesystem.class), view -> ...setVentilated(true))} logs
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
        // added also for an empty change, so the numbers stay those of the scenario; roleChanges, reactionChanges and
        // report are filled by the listener while the change is propagated
        changes.add(new RecordedChange(new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
        if (!change.containsConcreteChange()) {
            // e.g. a value set to the value it already has: Vitruvius rejects committing an empty change
            log(name, "change " + changes.size() + ": nothing changed, not committed");
            close(view);
            return;
        }
        log(name, "change " + changes.size() + ":\n" + describe(change));
        recording = true; // only during this commit the listeners record
        try {
            view.commitChanges();
        } finally {
            recording = false;
            close(view);
        }
    }

    /**
     * Converts the atomic changes of a change to atomic changes with the UUIDs of their elements.
     *
     * <p>An element deleted by the propagation has its UUID from before (see {@link UuidLookup}); one without UUID (created
     * and deleted within the propagation) gets a new UUID, the same in all rounds (kept in newUuids).
     *
     * @param change   the change with the elements of the VSUM, e.g. the consequential changes of a round
     * @param newUuids the new UUIDs of elements without UUID, shared by all rounds of one propagation
     */
    private List<EChange<Uuid>> withUuids(VitruviusChange<EObject> change, Map<EObject, Uuid> newUuids) {
        return change.getEChanges().stream().map(eChange -> AtomicEChangeResolverHelper.resolveChange(eChange, element -> {
            Uuid uuid = uuidLookup.uuidOf(element);
            return uuid != null ? uuid : newUuids.computeIfAbsent(element, vsum.getUuidResolver()::generateUuid);
        }, resource -> resource)).toList();
    }

    /**
     * Prints the changes of the scenario in short form, one line per atomic change.
     *
     * <p>Example:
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
     * Answers the dialogs of the reactions as in the given recordings, all others with the defaults.
     *
     * <p>A dialog is matched by its message and gets the same choice. Example: R1 answered "[FCPR] The new Requirement
     * ANF-R01 ..." with "Existing feature"; a replay of R1 answers it in the same way.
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
     * Replays a recorded change on this VSUM, as the commit of a view does; the reactions run again.
     *
     * <p>The elements are found by their UUID: an element of the initial state has the same UUID in every copy of it,
     * an element created by the scenario gets the UUID it had when recorded (so later changes of the scenario find it).
     * Example: R3 change 1 changes the parameter values of DES-FrontCaliperPiston also after R2 removed an item before it
     * from the BOM (a position in the list, as a hierarchical ID gives it, would point to the next item). The change is
     * adjusted to the current state first (see {@link #onCurrentState}), as the role would make it now.
     *
     * @param recording the test that recorded the change, e.g. the one of R1
     * @param change    one of its recorded changes, e.g. {@code recording.changes().get(1)}
     */
    public void applyChange(RecordingScenarioTest recording, RecordedChange change) {
        // guard: root changes refer to the model files of the recording VSUM; the report scenarios make none
        if (change.roleChanges().stream().anyMatch(RootEChange.class::isInstance)) {
            throw new IllegalStateException("replaying root changes (new or removed models) is not supported");
        }
        // per thread: in a parallel replay both threads call this; the replay recorder reads it in the propagating thread
        replaying.set(new TrackedCommit(recording.name(), recording.changes().indexOf(change) + 1));
        try {
            // the same lock as the synchronized propagateChange: the other thread cannot change the state between
            // adjusting the change to the current state and propagating it
            synchronized (vsum) {
                vsum.propagateChange(onCurrentState(change.roleChanges()));
            }
        } finally {
            replaying.remove();
        }
    }

    /**
     * Copies the recorded change of the role and adjusts it to the current state of this VSUM.
     *
     * <p>The positions and old values recorded are those of the recording VSUM; the other scenario may have changed them.
     * So the old value of a replaced value is the current one, an element is inserted into a list at most at its end and
     * removed at its current position. Several eChanges on the same feature are adjusted one after the other. Example: R9
     * added BOTSTravelSensor at position 5 of BrakeSensors.elements; after R6 removed ABSControlUnit the list has 4
     * elements, so it is added at position 4.
     *
     * @param recorded the recorded change of the role, see {@link RecordedChange#roleChanges()}
     */
    private VitruviusChange<Uuid> onCurrentState(List<EChange<Uuid>> recorded) {
        // a copy: adjusting must not alter the recording, which is replayed again (e.g. sequential and parallel)
        VitruviusChange<Uuid> change = VitruviusChangeFactory.getInstance().createTransactionalChange(recorded).copy();
        UuidResolver resolver = vsum.getUuidResolver();
        Map<List<Object>, Object> values = new HashMap<>(); // per element and feature its value after the eChanges so far
        for (EChange<Uuid> eChange : change.getEChanges()) {
            if (!(eChange instanceof FeatureEChange<Uuid, ?> featureChange) || !resolver.hasEObject(featureChange.getAffectedElement())) {
                continue; // e.g. creating/deleting an element, or a feature of an element created by this change
            }
            EObject element = resolver.getEObject(featureChange.getAffectedElement());
            EStructuralFeature feature = featureChange.getAffectedFeature();
            List<Object> key = List.of(featureChange.getAffectedElement(), feature);
            // the value after an earlier eChange on this feature, else the current value in the VSUM (elements as UUIDs)
            Object current = values.containsKey(key) ? values.get(key) : withUuids(element.eGet(feature), resolver);
            if (eChange instanceof ReplaceSingleValuedFeatureEChange<Uuid, ?, ?> replace) {
                // old value = the current value, not the one of the recording VSUM
                eChange.eSet(eChange.eClass().getEStructuralFeature("oldValue"), current);
                values.put(key, replace.getNewValue());
            } else if (eChange instanceof UpdateSingleListEntryEChange<Uuid, ?> update && current instanceof List<?> list) {
                List<Object> after = new ArrayList<>(list);
                // insert at most at the end of the list; remove at the current position of the element (an element no
                // longer in the list keeps the recorded index)
                if (eChange instanceof AdditiveEChange<Uuid, ?> insert) {
                    update.setIndex(Math.min(update.getIndex(), after.size()));
                    after.add(update.getIndex(), insert.getNewValue());
                } else if (eChange instanceof SubtractiveEChange<Uuid, ?> remove && after.indexOf(remove.getOldValue()) >= 0) {
                    update.setIndex(after.indexOf(remove.getOldValue()));
                    after.remove(update.getIndex());
                }
                values.put(key, after); // the next eChange on this feature is adjusted to this list
            }
        }
        return change;
    }

    /**
     * Replaces the elements of this VSUM in a value by their UUIDs, a list element by element.
     *
     * @param value    a feature value, e.g. an EObject, a list of them or an attribute value (returned unchanged)
     * @param resolver the UUID resolver of this VSUM
     */
    private static Object withUuids(Object value, UuidResolver resolver) {
        if (value instanceof List<?> list) {
            List<Object> uuids = new ArrayList<>();
            list.forEach(element -> uuids.add(withUuids(element, resolver)));
            return uuids;
        }
        return value instanceof EObject element && resolver.hasUuid(element) ? resolver.getUuid(element) : value;
    }
}
