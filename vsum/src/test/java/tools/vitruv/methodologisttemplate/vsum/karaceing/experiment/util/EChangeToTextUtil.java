package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeUtil.affectedElement;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EObjectToTextUtil.qualifiedName;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EObjectToTextUtil.shortName;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EObjectToTextUtil.shortValue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.ENamedElement;
import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.AdditiveEChange;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.SubtractiveEChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.feature.FeatureEChange;
import tools.vitruv.change.atomic.feature.UnsetFeature;
import tools.vitruv.change.atomic.feature.list.InsertInListEChange;
import tools.vitruv.change.atomic.feature.list.RemoveFromListEChange;
import tools.vitruv.change.atomic.feature.single.ReplaceSingleValuedFeatureEChange;
import tools.vitruv.change.atomic.root.InsertRootEObject;
import tools.vitruv.change.atomic.root.RemoveRootEObject;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.VitruviusChange;

/**
 * Turns eChanges into text for the console, the graphs, the CSV and the log (with the elements of a view or VSUM, not with
 * IDs):
 * <ul>
 * <li>{@link #shortReport}: one short line per atomic change, e.g. "Changed FrontBrakeDiscHole3 radius 0.0 to 0.008",</li>
 * <li>{@link #describe}: all set attributes of every atomic change, for the detailed log.</li>
 * </ul>
 */
public final class EChangeToTextUtil {

    /** Only static methods. */
    private EChangeToTextUtil() {
    }

    // ------------------------------------------------------------------ short report

    /**
     * The change in short form, one line per atomic change, every line followed by the UUID of the changed element (see
     * {@link EChangeUtil#affectedElement}), e.g. "Changed FrontBrakeDiscHole5 visible true to false (UUID:
     * ord__8ifdBu_UEfGH2u3CazpKGA)". The name of an element created in the change is already in its "Create" line; setting
     * it is left out.
     *
     * @param uuidOf the UUID of an element, null if it has none (then the line has no UUID); e.g. {@code uuidLookup::uuidOf} of
     *               {@link tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.UuidLookup} for a change with the
     *               elements of the VSUM - the elements of a view have no UUID
     */
    public static List<String> shortReport(VitruviusChange<EObject> change, Function<EObject, Uuid> uuidOf) {
        Set<EObject> createdHere = new HashSet<>();
        List<String> lines = new ArrayList<>();
        for (EChange<EObject> eChange : change.getEChanges()) {
            if (eChange instanceof CreateEObject<EObject> create) {
                createdHere.add(create.getAffectedElement());
            }
            if (!setsNameOfCreatedElement(eChange, createdHere)) {
                lines.add(shortReport(eChange) + uuidSuffix(affectedElement(eChange), uuidOf));
            }
        }
        return lines;
    }

    /**
     * One atomic change in short form; changes without a short form are described in full (see {@link #describe}). Examples:
     * <ul>
     * <li>CreateEObject: "Create FrontBrakeDiscHole3"</li>
     * <li>DeleteEObject: "Delete FrontCaliperBody"</li>
     * <li>ReplaceSingleValuedEAttribute: "Changed FrontBrakeDisk ventilated false to true"</li>
     * <li>ReplaceSingleValuedEReference: "Changed FrontBrakeDiscVented base null to FrontBrakeDiscBody"</li>
     * <li>InsertEReference: "Added FrontBrakeDiscHole3 to FrontBrakeDisc.children"</li>
     * <li>RemoveEReference: "Removed FrontCaliperBody from FrontBrakeCaliper.children"</li>
     * <li>UnsetFeature: "Unset FrontBrakeDiscVented.base"</li>
     * <li>InsertRootEObject: "Added root DES to file:/tmp/junit123/R1/des.cad"</li>
     * </ul>
     */
    public static String shortReport(EChange<EObject> eChange) {
        if (eChange instanceof CreateEObject<EObject> create) {
            return "Create " + shortName(create.getAffectedElement());
        }
        if (eChange instanceof DeleteEObject<EObject> delete) {
            return "Delete " + shortName(delete.getAffectedElement());
        }
        if (eChange instanceof InsertRootEObject<EObject> insert) {
            return "Added root " + shortValue(insert.getNewValue()) + " to " + insert.getUri();
        }
        if (eChange instanceof RemoveRootEObject<EObject> remove) {
            return "Removed root " + shortValue(remove.getOldValue()) + " from " + remove.getUri();
        }
        if (eChange instanceof FeatureEChange<?, ?> featureChange) {
            String target = shortName((EObject) featureChange.getAffectedElement());
            String feature = featureChange.getAffectedFeature().getName();
            if (eChange instanceof ReplaceSingleValuedFeatureEChange<?, ?, ?> replace) {
                return "Changed " + target + " " + feature + " " + shortValue(replace.getOldValue()) + " to " + shortValue(replace.getNewValue());
            }
            if (eChange instanceof InsertInListEChange<?, ?, ?> insert) {
                return "Added " + shortValue(((AdditiveEChange<?, ?>) insert).getNewValue()) + " to " + target + "." + feature;
            }
            if (eChange instanceof RemoveFromListEChange<?, ?, ?> remove) {
                return "Removed " + shortValue(((SubtractiveEChange<?, ?>) remove).getOldValue()) + " from " + target + "." + feature;
            }
            if (eChange instanceof UnsetFeature<?, ?>) {
                return "Unset " + target + "." + feature;
            }
        }
        return describe(eChange);
    }

    /** " (UUID: ord__8ifdBu_UEfGH2u3CazpKGA)" for the element, "" if it or its UUID is unknown. */
    private static String uuidSuffix(EObject element, Function<EObject, Uuid> uuidOf) {
        Uuid uuid = element == null ? null : uuidOf.apply(element);
        return uuid == null ? "" : " (UUID: " + uuidText(uuid) + ")";
    }

    /** The value of the UUID, e.g. "ord__8ifdBu_UEfGH2u3CazpKGA" ({@link Uuid#toString()} is "Uuid(ord__8ifdBu_UEfGH2u3CazpKGA)"). */
    public static String uuidText(Uuid uuid) {
        String text = uuid.toString();
        return text.startsWith("Uuid(") && text.endsWith(")") ? text.substring(5, text.length() - 1) : text;
    }

    /**
     * Whether the atomic change sets the name of an element created in the same change, e.g. "Changed FrontBrakeDiscHole3
     * name null to FrontBrakeDiscHole3" after "Create FrontBrakeDiscHole3".
     */
    private static boolean setsNameOfCreatedElement(EChange<EObject> eChange, Set<EObject> createdHere) {
        return eChange instanceof ReplaceSingleValuedFeatureEChange<?, ?, ?> replace
                && createdHere.contains(replace.getAffectedElement())
                && "name".equals(replace.getAffectedFeature().getName());
    }

    // ------------------------------------------------------------------ detailed description

    /**
     * One indented line per atomic change with all its set attributes, e.g. ReplaceSingleValuedEAttribute(affectedFeature=EAttribute radius,
     * affectedElement=des.cad Cylinder DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc/FrontBrakeDiscHole1, newValue=0.008).
     */
    public static String describe(VitruviusChange<EObject> change) {
        return change.getEChanges().stream().map(eChange -> "  " + describe(eChange)).collect(Collectors.joining("\n"));
    }

    /**
     * One atomic change with all its set attributes, e.g. "ReplaceSingleValuedEAttribute(affectedFeature=EAttribute
     * ventilated, affectedElement=des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk, isUnset=false, newValue=true,
     * wasUnset=false, oldValue=false)". Elements are written by their {@link EObjectToTextUtil#qualifiedName}, metamodel
     * elements with their kind, e.g. "EAttribute radius".
     */
    public static String describe(EChange<EObject> eChange) {
        return eChange.eClass().getName() + eChange.eClass().getEAllStructuralFeatures().stream()
                .filter(eChange::eIsSet)
                .map(feature -> feature.getName() + "=" + detailedValue(eChange.eGet(feature)))
                .collect(Collectors.joining(", ", "(", ")"));
    }

    private static String detailedValue(Object value) {
        if (value instanceof ENamedElement metamodelElement) {
            return metamodelElement.eClass().getName() + " " + metamodelElement.getName();
        }
        return value instanceof EObject element ? qualifiedName(element) : String.valueOf(value);
    }
}
