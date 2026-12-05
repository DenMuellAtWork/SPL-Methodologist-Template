package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.hid.HierarchicalId;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.framework.views.CommittableView;
import tools.vitruv.framework.views.View;
import tools.vitruv.framework.views.impl.ModifiableView;
import tools.vitruv.framework.views.impl.ViewCreatingViewType;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

/** Helpers for a VSUM and its views: UUIDs, resources, and committing a given change through a view. */
public final class VsumUtil {

    /** Only static methods. */
    private VsumUtil() {
    }

    // ------------------------------------------------------------------ VSUM

    /**
     * The folder of the VSUM as file URI; the hierarchical IDs of a recorded change start with it. Example:
     * "file:/tmp/junit123/R1" for the VSUM in /tmp/junit123/R1.
     */
    public static String folderUri(InternalVirtualModel vsum) {
        return URI.createFileURI(vsum.getFolder().toAbsolutePath().toString()).toString();
    }

    /**
     * The UUIDs of all elements of the models of the VSUM, e.g. FrontBrakeDisk (des.brakesystem) to
     * Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q). Elements unknown to the UUID resolver are left out.
     */
    public static Map<EObject, Uuid> uuidsOfAllElements(InternalVirtualModel vsum) {
        UuidResolver resolver = vsum.getUuidResolver();
        Map<EObject, Uuid> uuids = new HashMap<>();
        for (Resource resource : vsum.getViewSourceModels()) {
            resource.getAllContents().forEachRemaining(element -> {
                if (resolver.hasUuid(element)) {
                    uuids.put(element, resolver.getUuid(element));
                }
            });
        }
        return uuids;
    }

    /**
     * The file of the model of every element of the VSUM, e.g. "des.cad" for FrontBrakeDiscBody. Remembered before a
     * propagation, it gives the model of elements the propagation deletes (they have no resource afterwards).
     */
    public static Map<EObject, String> modelFilesOfAllElements(InternalVirtualModel vsum) {
        Map<EObject, String> files = new HashMap<>();
        for (Resource resource : vsum.getViewSourceModels()) {
            String file = resource.getURI().lastSegment();
            resource.getAllContents().forEachRemaining(element -> files.put(element, file));
        }
        return files;
    }

    /**
     * The model of the VSUM with the same file name as the given resource (of another VSUM, e.g. the recording one);
     * the given resource if there is none. Example: for des.cad of the VSUM in /tmp/junit123/R1 the model des.cad of the
     * VSUM in /tmp/junit123/tm-parallel.
     *
     * @param vsum     the VSUM to search in
     * @param resource a model of another VSUM
     */
    public static Resource resourceWithSameFileName(InternalVirtualModel vsum, Resource resource) {
        String fileName = resource.getURI().lastSegment();
        return vsum.getViewSourceModels().stream()
                .filter(candidate -> candidate.getURI().lastSegment().equals(fileName))
                .findFirst().orElse(resource);
    }

    // ------------------------------------------------------------------ views

    /**
     * The resource set holding the models of the view, e.g. to add a ChangeRecorder to it:
     * {@code new ChangeRecorder(resourceSet(view))}. The view must show at least one model.
     */
    public static ResourceSet resourceSet(View view) {
        return view.getRootObjects().iterator().next().eResource().getResourceSet();
    }

    /**
     * Commits the given change (instead of the one recorded by the view) and closes the view: what
     * {@code view.commitChanges()} does with the change of its own recorder - resolve it to UUIDs and propagate it.
     * Example: {@code commit(view(rootTypes).withChangeRecordingTrait(), recordedChange)} replays a recorded change.
     *
     * @param view   a view with change recording trait on the VSUM the change is to be applied to
     * @param change the change with hierarchical IDs of this VSUM (see {@link #relocate})
     */
    @SuppressWarnings("unchecked")
    public static void commit(CommittableView view, VitruviusChange<HierarchicalId> change) {
        ModifiableView modifiable = (ModifiableView) view;
        ((ViewCreatingViewType<?, HierarchicalId>) modifiable.getViewType()).commitViewChanges(modifiable, change);
        close(view);
    }

    /**
     * Closes the view; {@link View#close()} declares a checked exception, which is rethrown as IllegalStateException.
     */
    public static void close(View view) {
        try {
            view.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ changes

    /**
     * A copy of the change for another VSUM: the hierarchical IDs (and resource URIs) of a recorded change contain the
     * folder of the recording VSUM ({@code fromFolderUri}); in the copy they contain {@code toFolderUri}. Example: with
     * from "file:/tmp/junit123/R1" and to "file:/tmp/junit123/parallel" the ID "file:/tmp/junit123/R1/des.cad#//@children.0"
     * becomes "file:/tmp/junit123/parallel/des.cad#//@children.0". The given change is not changed.
     */
    public static VitruviusChange<HierarchicalId> relocate(VitruviusChange<HierarchicalId> change, String fromFolderUri, String toFolderUri) {
        VitruviusChange<HierarchicalId> copy = change.copy();
        for (EChange<HierarchicalId> eChange : copy.getEChanges()) {
            for (EStructuralFeature feature : eChange.eClass().getEAllStructuralFeatures()) {
                Object value = feature.isChangeable() && eChange.eIsSet(feature) ? eChange.eGet(feature) : null;
                if (value instanceof HierarchicalId id) {
                    eChange.eSet(feature, new HierarchicalId(id.getId().replace(fromFolderUri, toFolderUri)));
                } else if (value instanceof String uri && uri.startsWith(fromFolderUri)) {
                    eChange.eSet(feature, uri.replace(fromFolderUri, toFolderUri));
                }
            }
        }
        return copy;
    }
}
