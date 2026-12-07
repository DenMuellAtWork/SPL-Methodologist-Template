package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.findChangedAndCreatedElements;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.describe;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.shortReport;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.commit;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.folderUri;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.relocate;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.VsumUtil.resourceSet;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.junit.jupiter.api.Disabled;

import tools.vitruv.change.atomic.hid.HierarchicalId;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeResolverFactory;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;
import tools.vitruv.change.composite.recording.ChangeRecorder;
import tools.vitruv.change.interaction.MultipleChoiceSingleSelectionUserInteraction;
import tools.vitruv.framework.views.CommittableView;
import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.PropagationTracker;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.PropagationTracker.TrackedCommit;

/**
 * The scenarios of {@link ReportScenarioTest}; every modification of a view is recorded with an own ChangeRecorder,
 * printed and committed. A recording can be replayed on another VSUM. Not a test of its own (it is only used by the
 * experiments).
 */
@Disabled("helper of the experiments")
public class RecordingScenarioTest extends ReportScenarioTest {

    /**
     * A change of a scenario, i.e. one {@code change(...)} call of the scenario. Example (R1, change 2):
     * <ul>
     * <li>rootTypes: [Brakesystem], the root types of the view the change was made in,</li>
     * <li>change: the atomic changes with hierarchical IDs of the view (they contain the file URIs of the recording VSUM),
     * used to replay the change on another VSUM,</li>
     * <li>description: the detailed description of the atomic changes (see {@link tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil#describe}),</li>
     * <li>report: the short form with UUIDs, e.g. "Changed FrontBrakeDisk ventilated false to true (UUID: ord__s31-pWtKcUX1rHAbcYIl6Q)",</li>
     * <li>existing: the UUIDs of the elements of the initial state changed in the view or by the reactions, e.g. FrontBrakeDisk
     * and the BOM parameter value of DES-FrontBrakeDisc,</li>
     * <li>created: the UUIDs of the elements created by this change (in the view or by the reactions).</li>
     * </ul>
     * report, existing and created are filled while the change is propagated (only elements of the VSUM have UUIDs, see
     * {@link UuidLookup}).
     */
    public record RecordedChange(Collection<Class<?>> rootTypes, VitruviusChange<HierarchicalId> change, String description,
            List<String> report, Set<Uuid> existing, Set<Uuid> created) {
    }

    /** The name of the scenario, e.g. "R1", or of the replay, e.g. "parallel"; the label of its log lines. */
    private final String name;
    /** The recorded changes, in the order of the scenario. */
    private final List<RecordedChange> changes = new ArrayList<>();
    /** The dialogs of the reactions answered while recording, to answer them in the same way when replaying. */
    private final List<MultipleChoiceSingleSelectionUserInteraction> dialogs = new ArrayList<>();
    /** The UUIDs of all elements created by the scenario so far. */
    private final Set<Uuid> created = new HashSet<>();
    /** The UUIDs of the elements of the VSUM of this test (set when the initial state is loaded). */
    private UuidLookup uuidLookup;
    /** Whether a change of this scenario is being propagated (not while recordings are replayed on this VSUM). */
    private volatile boolean recording;
    /** The folder of the VSUM as file URI, e.g. "file:/tmp/junit123/R1"; see {@link #applyChange}. */
    private String folderUri;
    /** Which reactions the commits of the scenario triggered and what they changed (set when the initial state is loaded). */
    private PropagationTracker causality;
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

    /** The UUIDs of all elements created by the scenario (in the view or by the reactions). */
    public Set<Uuid> created() {
        return created;
    }

    /** The UUIDs of the elements of this VSUM and their readable names. */
    public UuidLookup uuidLookup() {
        return uuidLookup;
    }

    /** The causal graph of the commits of the scenario: which eChanges triggered which reactions and what they changed. */
    public CausalGraph causalGraph() {
        return causality.graph();
    }

    /**
     * Tracks the replays of recordings on this VSUM from now on: the returned graph receives every replayed commit with its
     * scenario and number from the recording (e.g. R1 commit 2) and the reactions it triggered, in the order the commits
     * were propagated - also when two recordings are replayed in parallel.
     */
    public CausalGraph trackReplay() {
        replayTracked = true;
        return PropagationTracker.attachToReplay(name, vsum, uuidLookup::uuidOf, replaying::get).graph();
    }

    /**
     * Loads the initial state (see {@link ReportScenarioTest#loadInitialState}) and adds a listener to the VSUM that, for
     * every propagated change, records the dialogs answered and - while a change of this scenario is propagated - its
     * report with UUIDs and the elements it changed. A {@link PropagationTracker} builds the causal graph of the commits of
     * the scenario and prints the causal tree of every commit.
     *
     * @param storageFolder the folder of the VSUM, e.g. vsumFolder/R1
     */
    @Override
    public void loadInitialState(Path storageFolder) {
        super.loadInitialState(storageFolder);
        folderUri = folderUri(vsum);
        uuidLookup = new UuidLookup(vsum);
        vsum.addChangePropagationListener(new ChangePropagationListener() {
            /** Remembers the UUIDs of all elements, so that elements deleted by the propagation still have one. */
            @Override
            public void startedChangePropagation(VitruviusChange<Uuid> change) {
                if (recording || replayTracked && replaying.get() != null) {
                    uuidLookup.rememberUuids();
                }
            }

            /**
             * Collects the answered dialogs and, while recording, the report and the changed elements of the last
             * recorded change. There is one PropagatedChange per propagation round: the first holds the change of the
             * role, the later ones the changes of the reactions of the round before.
             */
            @Override
            public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                boolean firstRound = true;
                for (PropagatedChange change : propagated) {
                    change.getOriginalChange().getUserInteractions().forEach(interaction -> {
                        if (interaction instanceof MultipleChoiceSingleSelectionUserInteraction dialog) {
                            dialogs.add(dialog);
                        }
                    });
                    if (recording) {
                        // the change of the role (in the first round) and the changes of the reactions, with the elements of the VSUM
                        RecordedChange last = changes.getLast();
                        if (firstRound) {
                            // the original change of the first round is the change of the role, now with the elements of the
                            // VSUM: unlike the elements of the view, they have UUIDs
                            last.report().addAll(shortReport(change.getOriginalChange(), uuidLookup::uuidOf));
                        }
                        findChangedAndCreatedElements(change.getOriginalChange(), uuidLookup, created, last.existing(), last.created());
                        findChangedAndCreatedElements(change.getConsequentialChanges(), uuidLookup, created, last.existing(), last.created());
                    }
                    firstRound = false;
                }
            }
        });
        // after the listener above: it remembers the UUIDs of elements deleted by the propagation
        causality = PropagationTracker.attach(name, vsum, uuidLookup::uuidOf, () -> recording);
    }

    /**
     * Replaces {@code change(...)} of the scenarios: records the modification with an own ChangeRecorder, logs it, keeps it
     * as {@link RecordedChange} and propagates it. Example: in R1,
     * {@code change(List.of(Brakesystem.class), view -> ...setVentilated(true))} logs
     * <pre>
     * 10:12:03.123 [R1] change 2:
     *   ReplaceSingleValuedEAttribute(affectedFeature=EAttribute ventilated, affectedElement=des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk, ...)
     * 10:12:03.456 [R1] change 2 changed existing elements [des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk [Uuid(...)], ...]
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
        // the elements of the view have no UUID yet: "new" marks the elements the scenario created in earlier changes
        Set<String> createdEarlier = created.stream().map(uuidLookup::label).collect(Collectors.toSet());
        String description = describe(change, createdEarlier);
        log(name, "change " + (changes.size() + 1) + ":\n" + description);
        VitruviusChange<HierarchicalId> withIds = VitruviusChangeResolverFactory.forHierarchicalIds(resourceSet).assignIds(change);
        // report, existing and created are filled by the listener while the change is propagated
        RecordedChange recorded = new RecordedChange(rootTypes, withIds.copy(), description, new ArrayList<>(), new HashSet<>(),
                new HashSet<>());
        changes.add(recorded);
        // the listener finds the changed and created elements (by UUID) while the change is propagated
        recording = true;
        try {
            commit(view, withIds);
        } finally {
            recording = false;
        }
        log(name, "change " + changes.size() + " changed existing elements " + uuidLookup.describe(recorded.existing()));
    }

    /**
     * Prints the changes of the scenario in short form, one line per atomic change, e.g.
     * <pre>
     * report R1
     * Change 3 (CADDocument)
     *   Create FrontBrakeDiscHole3
     *   Changed FrontBrakeDiscHole3 radius 0.0 to 0.008 (UUID: ord__NeUvMO_ZEfG1BZArw1DYng)
     * </pre>
     */
    public void printReport() {
        StringBuilder out = new StringBuilder("\nreport " + name + "\n");
        for (int i = 0; i < changes.size(); i++) {
            RecordedChange change = changes.get(i);
            out.append("Change ").append(i + 1).append(" (")
                    .append(change.rootTypes().stream().map(Class::getSimpleName).collect(Collectors.joining(", "))).append(")\n");
            change.report().forEach(line -> out.append("  ").append(line).append('\n'));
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
     * Applies a change of the recording in a new view on the current state of this VSUM and propagates it. The hierarchical
     * IDs of the change contain the folder of the recording VSUM (e.g. file:/tmp/junit123/R1); they are moved to the folder
     * of this VSUM (e.g. file:/tmp/junit123/parallel) first.
     *
     * @param recording the test that recorded the change, e.g. the one of R1
     * @param change    one of its recorded changes, e.g. {@code recording.changes().get(1)}
     */
    public void applyChange(RecordingScenarioTest recording, RecordedChange change) {
        replaying.set(new TrackedCommit(recording.name(), recording.changes().indexOf(change) + 1));
        try {
            commit(view(change.rootTypes()).withChangeRecordingTrait(), relocate(change.change(), recording.folderUri, folderUri));
        } finally {
            replaying.remove();
        }
    }
}
