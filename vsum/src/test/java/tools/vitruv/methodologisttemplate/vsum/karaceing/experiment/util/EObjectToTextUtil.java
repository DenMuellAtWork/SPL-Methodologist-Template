package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.ENamedElement;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

import tools.vitruv.methodologisttemplate.vsum.karaceing.InitialStateLoader;

/**
 * Turns model elements and values into readable text for printing.
 *
 * <p>The text does not identify elements: names and positions are not unique and change; elements are identified by their
 * UUID (see {@link tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.UuidLookup}).
 */
public final class EObjectToTextUtil {

    /** Only static methods. */
    private EObjectToTextUtil() {
    }

    /**
     * Gives a short name of the element, e.g. "FrontBrakeDiscHole3".
     *
     * <p>The name is the attribute name, id or instanceName (see {@link InitialStateLoader#nameOf}). An element without name
     * is given by its class and the element containing it, e.g. "StringParameterValue of DES-FrontBrakeDisc".
     *
     * @param element the element
     */
    public static String shortName(EObject element) {
        String name = InitialStateLoader.nameOf(element);
        if (name != null) {
            return name;
        }
        // no name (e.g. a parameter value): the class alone is ambiguous, so add the container (recursively)
        return element.eClass().getName() + (element.eContainer() == null ? "" : " of " + shortName(element.eContainer()));
    }

    /**
     * Turns a value into short text.
     *
     * <p>Metamodel elements are given by their name, model elements by their {@link #shortName}, lists element by element,
     * everything else (also null) by {@link String#valueOf}. Examples: "FrontBrakeDiscBody" (Cylinder), "radius"
     * (EAttribute), "0.008", "null", "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]" (list of Cylinders).
     *
     * @param value the value, e.g. the new value of an eChange
     */
    public static String shortValue(Object value) {
        // metamodel elements first: an EAttribute is an EObject too, but its name is what matters
        if (value instanceof ENamedElement metamodelElement) {
            return metamodelElement.getName();
        }
        if (value instanceof Collection<?> list) {
            return list.stream().map(EObjectToTextUtil::shortValue).collect(Collectors.joining(", ", "[", "]"));
        }
        return value instanceof EObject element ? shortName(element) : String.valueOf(value);
    }

    /**
     * Gives the element by its file, class and path from the root of the model.
     *
     * <p>Example: "des.cad Cylinder DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc/FrontBrakeDiscBody". Elements
     * without name are given by their position in the containing list, e.g. "karaceing.bom StringParameterValue
     * KA-RaceIng BOM/DES-FrontBrakeDisc/@parameterValues.1". The file is "?" for an element in no resource (e.g. a
     * deleted one).
     *
     * @param element the element
     */
    public static String qualifiedName(EObject element) {
        String file = element.eResource() == null ? "?" : element.eResource().getURI().lastSegment();
        return file + " " + element.eClass().getName() + " " + path(element);
    }

    /**
     * Gives the path of names from the root of the model to the element.
     *
     * <p>Example: "DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc", or "KA-RaceIng
     * BOM/DES-FrontBrakeDisc/@parameterValues.1" for an element without name.
     *
     * @param element the element
     */
    private static String path(EObject element) {
        String segment = InitialStateLoader.nameOf(element);
        if (segment == null) {
            // no name: the position in the containing list tells the elements apart
            segment = positionInContainer(element);
        }
        return element.eContainer() == null ? segment : path(element.eContainer()) + "/" + segment;
    }

    /**
     * Gives the position of the element in its container, e.g. "@parameterValues.1" for the second element of the list
     * parameterValues.
     *
     * <p>Like EMF URI fragments: "@feature.index" for a list, "@feature" for a single-valued feature; the class name for an
     * element without container.
     *
     * @param element the element
     */
    private static String positionInContainer(EObject element) {
        EStructuralFeature feature = element.eContainingFeature();
        if (feature == null) {
            return element.eClass().getName();
        }
        // the index is 0-based
        String index = feature.isMany() ? "." + ((List<?>) element.eContainer().eGet(feature)).indexOf(element) : "";
        return "@" + feature.getName() + index;
    }
}
