package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.feature.FeatureEChange;
import tools.vitruv.change.atomic.root.InsertRootEObject;
import tools.vitruv.change.atomic.root.RemoveRootEObject;

/** What an eChange changes: the element and the feature. */
public final class EChangeUtil {

    /** Only static methods. */
    private EChangeUtil() {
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
}
