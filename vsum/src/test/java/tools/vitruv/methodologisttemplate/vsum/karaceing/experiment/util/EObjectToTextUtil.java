package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.ENamedElement;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

import tools.vitruv.methodologisttemplate.vsum.karaceing.InitialStateLoader;

/**
 * Readable names of model elements and values for printing. They do not identify elements: names and positions are not unique and
 * change; elements are identified by their UUID (see {@link tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.UuidLookup}).
 */
public final class EObjectToTextUtil {

    /** Only static methods. */
    private EObjectToTextUtil() {
    }

    /**
     * The name of the element, e.g. "FrontBrakeDiscHole3"; for an element without name its class and the element
     * containing it, e.g. "StringParameterValue of DES-FrontBrakeDisc".
     */
    public static String shortName(EObject element) {
        String name = InitialStateLoader.nameOf(element);
        if (name != null) {
            return name;
        }
        return element.eClass().getName() + (element.eContainer() == null ? "" : " of " + shortName(element.eContainer()));
    }

    /**
     * A value in short form: the name of a model or metamodel element, a list element by element, otherwise the value
     * itself. Examples: "FrontBrakeDiscBody" (Cylinder), "radius" (EAttribute), "0.008", "null",
     * "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]" (list of Cylinders).
     */
    public static String shortValue(Object value) {
        if (value instanceof ENamedElement metamodelElement) {
            return metamodelElement.getName();
        }
        if (value instanceof Collection<?> list) {
            return list.stream().map(EObjectToTextUtil::shortValue).collect(Collectors.joining(", ", "[", "]"));
        }
        return value instanceof EObject element ? shortName(element) : String.valueOf(value);
    }

    /**
     * The element by its file, class and path from the root of the model, e.g.
     * "des.cad Cylinder DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc/FrontBrakeDiscBody". Elements without name are given
     * by their position in the containing list, e.g. "karaceing.bom StringParameterValue KA-RaceIng BOM/DES-FrontBrakeDisc/@parameterValues.1".
     */
    public static String qualifiedName(EObject element) {
        String file = element.eResource() == null ? "?" : element.eResource().getURI().lastSegment();
        return file + " " + element.eClass().getName() + " " + path(element);
    }

    /**
     * The path of names from the root of the model to the element, e.g. "DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc"
     * or "KA-RaceIng BOM/DES-FrontBrakeDisc/@parameterValues.1" for an element without name.
     */
    private static String path(EObject element) {
        String segment = InitialStateLoader.nameOf(element);
        if (segment == null) {
            segment = positionInContainer(element);
        }
        return element.eContainer() == null ? segment : path(element.eContainer()) + "/" + segment;
    }

    /** E.g. "@parameterValues.1" for the second element of the list parameterValues of its container. */
    private static String positionInContainer(EObject element) {
        EStructuralFeature feature = element.eContainingFeature();
        if (feature == null) {
            return element.eClass().getName();
        }
        String index = feature.isMany() ? "." + ((List<?>) element.eContainer().eGet(feature)).indexOf(element) : "";
        return "@" + feature.getName() + index;
    }
}
