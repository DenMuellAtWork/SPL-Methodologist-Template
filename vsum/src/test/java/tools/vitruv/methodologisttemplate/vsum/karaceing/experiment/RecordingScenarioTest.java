package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.describe;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.sortAffected;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.junit.jupiter.api.Disabled;

import tools.vitruv.change.atomic.EChange;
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
import tools.vitruv.framework.views.View;
import tools.vitruv.framework.views.impl.ModifiableView;
import tools.vitruv.framework.views.impl.ViewCreatingViewType;
import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;

/**
 * The scenarios of {@link ReportScenarioTest}; every modification of a view is recorded with an own ChangeRecorder,
 * printed and committed. A recording can be replayed on another VSUM. Not a test of its own (it is only used by the
 * experiments).
 */
@Disabled("helper of the experiments")
public class RecordingScenarioTest extends ReportScenarioTest {

    /**
     * A change of a scenario: the root types of its view, the change with hierarchical IDs of the view (they contain the
     * file URIs of the recording VSUM), its description, and the elements it changed - in the view or by the reactions
     * while propagating it (e.g. "des.cad Cylinder FrontBrakeDiscBody"): existing elements (of the initial state) and
     * elements created by the scenario.
     */
    public record RecordedChange(Collection<Class<?>> rootTypes, VitruviusChange<HierarchicalId> change, String description,
            Set<String> existing, Set<String> created) {
    }

    private final String name;
    private final List<RecordedChange> changes = new ArrayList<>();
    private final List<MultipleChoiceSingleSelectionUserInteraction> dialogs = new ArrayList<>();
    private final Set<String> created = new TreeSet<>();
    private String folderUri;

    public RecordingScenarioTest(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    public List<RecordedChange> changes() {
        return changes;
    }

    /** All elements created by the scenario (in the view or by the reactions). */
    public Set<String> created() {
        return created;
    }

    /** Also records the dialogs answered and the elements changed by the reactions during the propagations. */
    @Override
    public void loadInitialState(Path storageFolder) {
        super.loadInitialState(storageFolder);
        folderUri = URI.createFileURI(vsum.getFolder().toAbsolutePath().toString()).toString();
        vsum.addChangePropagationListener(new ChangePropagationListener() {
            @Override
            public void startedChangePropagation(VitruviusChange<Uuid> change) {
            }

            @Override
            public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                for (PropagatedChange change : propagated) {
                    change.getOriginalChange().getUserInteractions().forEach(interaction -> {
                        if (interaction instanceof MultipleChoiceSingleSelectionUserInteraction dialog) {
                            dialogs.add(dialog);
                        }
                    });
                    if (!changes.isEmpty()) {
                        sortAffected(change.getConsequentialChanges(), created, changes.getLast().existing(), changes.getLast().created());
                    }
                }
            }
        });
    }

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
        Set<String> existing = new TreeSet<>();
        Set<String> createdHere = new TreeSet<>();
        sortAffected(change, created, existing, createdHere);
        String description = describe(change, created);
        log(name, "change " + (changes.size() + 1) + ":\n" + description);
        VitruviusChange<HierarchicalId> withIds = VitruviusChangeResolverFactory.forHierarchicalIds(resourceSet).assignIds(change);
        changes.add(new RecordedChange(rootTypes, withIds.copy(), description, existing, createdHere));
        commit(view, withIds);
    }

    /** Answers the dialogs as in the given recordings, all others with the defaults. */
    public void answerAs(List<RecordingScenarioTest> recordings) {
        recordings.forEach(recording -> recording.dialogs.forEach(dialog -> userInteraction
                .onMultipleChoiceSingleSelection(d -> dialog.getMessage().equals(d.getMessage()))
                .respondWith(dialog.getChoices().get(dialog.getSelectedIndex()))));
        answerRemainingDialogsWithDefaults();
    }

    /** Applies a change of the recording in a new view on the current state of this VSUM and propagates it. */
    public void applyChange(RecordingScenarioTest recording, RecordedChange change) {
        commit(view(change.rootTypes()).withChangeRecordingTrait(), relocate(change.change(), recording.folderUri, folderUri));
    }

    /** What {@code view.commitChanges()} does with the change of its own recorder: resolve it to UUIDs and propagate it. */
    @SuppressWarnings("unchecked")
    private static void commit(CommittableView view, VitruviusChange<HierarchicalId> change) {
        ModifiableView modifiable = (ModifiableView) view;
        ((ViewCreatingViewType<?, HierarchicalId>) modifiable.getViewType()).commitViewChanges(modifiable, change);
        try {
            view.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The hierarchical IDs contain the file URIs of the models: a copy of the change with the folder of the target VSUM. */
    private static VitruviusChange<HierarchicalId> relocate(VitruviusChange<HierarchicalId> change, String from, String to) {
        VitruviusChange<HierarchicalId> copy = change.copy();
        for (EChange<HierarchicalId> eChange : copy.getEChanges()) {
            for (EStructuralFeature feature : eChange.eClass().getEAllStructuralFeatures()) {
                Object value = feature.isChangeable() && eChange.eIsSet(feature) ? eChange.eGet(feature) : null;
                if (value instanceof HierarchicalId id) {
                    eChange.eSet(feature, new HierarchicalId(id.getId().replace(from, to)));
                } else if (value instanceof String uri && uri.startsWith(from)) {
                    eChange.eSet(feature, uri.replace(from, to));
                }
            }
        }
        return copy;
    }

    private static ResourceSet resourceSet(View view) {
        return view.getRootObjects().iterator().next().eResource().getResourceSet();
    }
}
