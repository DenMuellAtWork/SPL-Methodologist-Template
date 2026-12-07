package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ModelElementUtil.qualifiedName;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ModelElementUtil.shortName;

import java.util.ArrayList;
import java.util.Collection;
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
 * Text forms of recorded changes (with the elements of a view or VSUM, not with IDs):
 * <ul>
 * <li>{@link #shortReport}: one short line per atomic change for the report, e.g. "Changed FrontBrakeDiscHole3 radius 0.0 to 0.008",</li>
 * <li>{@link #describe}: all set attributes of every atomic change, for the detailed log.</li>
 * </ul>
 */
public final class ChangeFormatUtil {

    /** Only static methods. */
    private ChangeFormatUtil() {
    }

    // ------------------------------------------------------------------ short report

    /**
     * The change in short form, one line per atomic change, e.g. "Create FrontBrakeDiscHole3",
     * "Changed FrontBrakeDiscHole3 radius 0.0 to 0.008", "Added FrontBrakeDiscHole3 to FrontBrakeDisc.children". The name
     * of an element created in the change is already in its "Create" line; setting it is left out.
     */
    public static List<String> shortReport(VitruviusChange<EObject> change) {
        return shortReport(change, element -> null);
    }

    /**
     * As {@link #shortReport(VitruviusChange)}, every line followed by the UUID of the changed element, e.g.
     * "Changed FrontBrakeDiscHole5 visible true to false (UUID: ord__8ifdBu_UEfGH2u3CazpKGA)". The changed element is the
     * affected element of the atomic change: the created, deleted or changed element; for "Added"/"Removed" the element
     * whose list changed (FrontBrakeDisc in "Added FrontBrakeDiscHole1 to FrontBrakeDisc.children").
     *
     * @param uuidOf the UUID of an element, null if it has none (then the line has no UUID); e.g. {@code uuidLookup::uuidOf} of
     *               {@link tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.UuidLookup} for a change with the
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
        return describe(eChange, Set.of());
    }

    /**
     * The element changed by the atomic change: the created/deleted element, the root element, or the element whose
     * feature changed; null for other changes. Example: FrontBrakeDisc for "Added FrontBrakeDiscHole1 to FrontBrakeDisc.children".
     */
    public static EObject affectedElement(EChange<EObject> eChange) {
        if (eChange instanceof CreateEObject<EObject> create) {
            return create.getAffectedElement();
        }
        if (eChange instanceof DeleteEObject<EObject> delete) {
            return delete.getAffectedElement();
        }
        if (eChange instanceof InsertRootEObject<EObject> insert) {
            return insert.getNewValue();
        }
        if (eChange instanceof RemoveRootEObject<EObject> remove) {
            return remove.getOldValue();
        }
        if (eChange instanceof FeatureEChange<?, ?> featureChange) {
            return (EObject) featureChange.getAffectedElement();
        }
        return null;
    }

    /**
     * The name of the feature changed by the atomic change, e.g. "ventilated" for "Changed FrontBrakeDisk ventilated false to
     * true"; null for creating, deleting and root changes.
     */
    public static String affectedFeature(EChange<EObject> eChange) {
        return eChange instanceof FeatureEChange<?, ?> featureChange ? featureChange.getAffectedFeature().getName() : null;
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
            return list.stream().map(ChangeFormatUtil::shortValue).collect(Collectors.joining(", ", "[", "]"));
        }
        return value instanceof EObject element ? shortName(element) : String.valueOf(value);
    }

    // ------------------------------------------------------------------ detailed description

    /**
     * One indented line per atomic change with all its set attributes, e.g. ReplaceSingleValuedEAttribute(affectedFeature=EAttribute radius,
     * affectedElement=new des.cad Cylinder DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc/FrontBrakeDiscHole1, newValue=0.008).
     * Elements are written by their {@link ModelElementUtil#qualifiedName}; those in {@code created} are marked "new".
     */
    public static String describe(VitruviusChange<EObject> change, Set<String> created) {
        return change.getEChanges().stream().map(eChange -> "  " + describe(eChange, created)).collect(Collectors.joining("\n"));
    }

    /**
     * One atomic change with all its set attributes (see {@link #describe(VitruviusChange, Set)}), e.g.
     * "ReplaceSingleValuedEAttribute(affectedFeature=EAttribute ventilated, affectedElement=des.brakesystem BrakeDisk
     * BRAKE/FrontBrakeDisk, isUnset=false, newValue=true, wasUnset=false, oldValue=false)".
     *
     * @param created qualified names of elements to be marked "new" (see {@link ModelElementUtil#qualifiedName})
     */
    public static String describe(EChange<EObject> eChange, Set<String> created) {
        return eChange.eClass().getName() + eChange.eClass().getEAllStructuralFeatures().stream()
                .filter(eChange::eIsSet)
                .map(feature -> feature.getName() + "=" + detailedValue(eChange.eGet(feature), created))
                .collect(Collectors.joining(", ", "(", ")"));
    }

    /**
     * A value in detailed form. Examples: "EAttribute radius" (metamodel element with its kind),
     * "des.cad Cylinder DES/.../FrontBrakeDiscBody" (model element, see {@link ModelElementUtil#qualifiedName}),
     * "new des.cad Cylinder DES/.../FrontBrakeDiscHole1" (model element in {@code created}), "0.008".
     */
    private static String detailedValue(Object value, Set<String> created) {
        if (value instanceof ENamedElement metamodelElement) {
            return metamodelElement.eClass().getName() + " " + metamodelElement.getName();
        }
        if (value instanceof EObject element) {
            String name = qualifiedName(element);
            return created.contains(name) ? "new " + name : name;
        }
        return String.valueOf(value);
    }
}
