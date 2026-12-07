package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil;

/**
 * A place where two scenarios can get in each other's way: a feature of an element of the initial state that an eChange
 * of a conflict changes. The conflicts are found in step 1, by comparing the causal graphs of both scenarios recorded
 * alone ({@link EChangeConflicts}); every conflict gives the location of its eChange of the first and of the second
 * scenario (the same one for a conflict on the same feature). Example: FrontBrakeDisk.ventilated (des.brakesystem). For an
 * eChange of the element itself (creating or deleting it) the feature is null; the value then tells whether it exists.
 *
 * @param element     the UUID of the element; the same in every copy of the initial state, so it is found in every run
 * @param elementName the name of the element, e.g. "FrontBrakeDisk"
 * @param model       the file of the element, e.g. "des.brakesystem"
 * @param feature     the name of the feature, e.g. "ventilated"; null for the element itself
 */
public record ConflictLocation(Uuid element, String elementName, String model, String feature) {

    /** The value of a location whose element does not exist (any more). */
    public static final String DELETED = "(deleted)";

    /**
     * The value of a location at one point in time.
     *
     * @param text     the value in short form, e.g. "true", "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]", "exists",
     *                 {@link #DELETED}
     * @param elements for a list feature the short forms of its elements in their order, e.g. [FrontBrakeDiscHole1,
     *                 FrontBrakeDiscHole2]; null otherwise
     */
    public record Value(String text, List<String> elements) {
    }

    /** The locations of the conflicts, each once (by element and feature), sorted by their text. */
    public static List<ConflictLocation> of(List<Conflict> conflicts) {
        Map<List<Object>, ConflictLocation> locations = new LinkedHashMap<>();
        for (Conflict conflict : conflicts) {
            for (ChangeNode node : List.of(conflict.a(), conflict.b())) {
                locations.putIfAbsent(Arrays.asList(node.element(), node.feature()),
                        new ConflictLocation(node.element(), node.elementName(), node.model(), node.feature()));
            }
        }
        return locations.values().stream().sorted(Comparator.comparing(ConflictLocation::toString)).toList();
    }

    /** Whether the eChange changes this location: same element (UUID) and same feature. */
    public boolean isChangedBy(ChangeNode node) {
        return isAt(node.element(), node.feature());
    }

    /** Whether the feature of the element (null: the element itself) is this location. */
    public boolean isAt(Uuid element, String feature) {
        return this.element.equals(element) && Objects.equals(this.feature, feature);
    }

    /**
     * The current value of the location in the VSUM in short form (see {@link ChangeFormatUtil#shortValue}), e.g. "true"
     * or "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]"; "exists" for the element itself; {@link #DELETED} if the element
     * is not in the VSUM.
     */
    public Value valueIn(InternalVirtualModel vsum) {
        UuidResolver resolver = vsum.getUuidResolver();
        EObject object = resolver.hasEObject(element) ? resolver.getEObject(element) : null;
        if (object == null || object.eResource() == null) {
            return new Value(DELETED, null);
        }
        if (feature == null) {
            return new Value("exists", null);
        }
        EStructuralFeature structuralFeature = object.eClass().getEStructuralFeature(feature);
        Object value = structuralFeature == null ? "?" : object.eGet(structuralFeature);
        List<String> elements = value instanceof Collection<?> list ? list.stream().map(ChangeFormatUtil::shortValue).toList() : null;
        return new Value(ChangeFormatUtil.shortValue(value), elements);
    }

    /** E.g. "FrontBrakeDisk.ventilated (des.brakesystem)", "FrontCaliperHousing (karaceing.bom)" for the element itself. */
    @Override
    public String toString() {
        return elementName + (feature == null ? "" : "." + feature) + " (" + model + ")";
    }
}
