package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;

import tools.vitruv.framework.views.View;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

/** Helps with a VSUM and its views: the model files of all elements, resources, closing a view. */
public final class VsumUtil {

    /** Only static methods. */
    private VsumUtil() {
    }

    // ------------------------------------------------------------------ VSUM

    /**
     * Gives the model file of every element of the VSUM, e.g. "des.cad" for FrontBrakeDiscBody.
     *
     * <p>Remembered before a propagation, it gives the model of the elements the propagation deletes: afterwards they have
     * no resource.
     *
     * @param vsum the VSUM
     */
    public static Map<EObject, String> modelFilesOfAllElements(InternalVirtualModel vsum) {
        // called when a propagation starts (see EChangeGraphRecorder): a deleted element loses its resource, so its model
        // file can only be looked up in this map
        Map<EObject, String> files = new HashMap<>();
        for (Resource resource : vsum.getViewSourceModels()) {
            String file = resource.getURI().lastSegment();
            resource.getAllContents().forEachRemaining(element -> files.put(element, file));
        }
        return files;
    }

    /**
     * Gives the model of the VSUM with the same file name as the given model of another VSUM.
     *
     * <p>Every VSUM is a copy of the initial state in its own folder, so the same model has the same file name but a
     * different URI. Example: for des.cad of the VSUM in /tmp/junit123/R1 the model des.cad of the VSUM in
     * /tmp/junit123/tm-parallel. If there is none, the given resource itself.
     *
     * @param vsum     the VSUM to search in
     * @param resource a model of another VSUM, e.g. of the recording one
     */
    public static Resource resourceWithSameFileName(InternalVirtualModel vsum, Resource resource) {
        // maps by file name only: the folders of the VSUM copies differ
        String fileName = resource.getURI().lastSegment();
        return vsum.getViewSourceModels().stream()
                .filter(candidate -> candidate.getURI().lastSegment().equals(fileName))
                .findFirst().orElse(resource);
    }

    // ------------------------------------------------------------------ views

    /**
     * Gives the resource set holding the models of the view, e.g. to add a ChangeRecorder to it.
     *
     * <p>The view must show at least one model; the set is found through its first root element. Example:
     * {@code new ChangeRecorder(resourceSet(view))}.
     *
     * @param view the view
     */
    public static ResourceSet resourceSet(View view) {
        return view.getRootObjects().iterator().next().eResource().getResourceSet();
    }

    /**
     * Closes the view, rethrowing the checked exception of {@link View#close()} as IllegalStateException.
     *
     * @param view the view
     */
    public static void close(View view) {
        try {
            view.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
