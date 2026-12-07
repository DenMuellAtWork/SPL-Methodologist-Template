package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.feature.FeatureEChange;
import tools.vitruv.change.atomic.root.InsertRootEObject;
import tools.vitruv.change.atomic.root.RemoveRootEObject;

/** Tells what an eChange changes: the element and the feature. */
public final class EChangeUtil {

    /** Only static methods. */
    private EChangeUtil() {
    }

    /**
     * Gives the element changed by the atomic change.
     *
     * <p>That is the created or deleted element, the added or removed root element, or the element whose feature changed;
     * null for other changes. Example: FrontBrakeDisc (not FrontBrakeDiscHole1) for "Added FrontBrakeDiscHole1 to
     * FrontBrakeDisc.children".
     *
     * @param eChange the atomic change
     */
    public static EObject affectedElement(EChange<EObject> eChange) {
        if (eChange instanceof CreateEObject<EObject> create) {
            return create.getAffectedElement();
        }
        if (eChange instanceof DeleteEObject<EObject> delete) {
            return delete.getAffectedElement();
        }
        // root changes: the root element itself, the resource is no EObject
        if (eChange instanceof InsertRootEObject<EObject> insert) {
            return insert.getNewValue();
        }
        if (eChange instanceof RemoveRootEObject<EObject> remove) {
            return remove.getOldValue();
        }
        // feature changes: the element that owns the feature, not the value added, removed or set
        // (for "Added X to Y.f" it is Y, not X)
        if (eChange instanceof FeatureEChange<?, ?> featureChange) {
            return (EObject) featureChange.getAffectedElement();
        }
        return null;
    }

    /**
     * Gives the name of the feature changed by the atomic change, null for creating, deleting and root changes.
     *
     * <p>Example: "ventilated" for "Changed FrontBrakeDisk ventilated false to true".
     *
     * @param eChange the atomic change
     */
    public static String affectedFeature(EChange<EObject> eChange) {
        return eChange instanceof FeatureEChange<?, ?> featureChange ? featureChange.getAffectedFeature().getName() : null;
    }
}
