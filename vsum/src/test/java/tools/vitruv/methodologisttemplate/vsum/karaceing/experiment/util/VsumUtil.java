package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;

import tools.vitruv.framework.views.View;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;

/** Helpers for a VSUM and its views: the model files of all elements, resources, closing a view. */
public final class VsumUtil {

    /** Only static methods. */
    private VsumUtil() {
    }

    // ------------------------------------------------------------------ VSUM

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
     * Closes the view; {@link View#close()} declares a checked exception, which is rethrown as IllegalStateException.
     */
    public static void close(View view) {
        try {
            view.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
