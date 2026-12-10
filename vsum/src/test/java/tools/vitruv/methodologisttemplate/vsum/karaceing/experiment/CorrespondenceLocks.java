package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EcorePackage;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.dsls.reactions.runtime.access.PropagationFootprint;
import tools.vitruv.dsls.reactions.runtime.access.ReactionsPropagationFootprints;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.LockComputer;
import tools.vitruv.transactions.management.locking.LockMode;
import tools.vitruv.transactions.management.locking.MetamodelLevelLock;

/**
 * TEMPORARY experiment (enabled with the environment variable EXPERIMENT_CORR_LOCKS): the {@code ReactionFootprintLockComputer} of the
 * Transaction Manager ignores the {@code corr:} (correspondence) keys of the footprint of a propagation step, so reactions that read
 * correspondences are not ordered with reactions that write them. This computer adds one global lock for all correspondences: EXCLUSIVE
 * if a reaction that reacts to the change may write a correspondence, SHARED if it may only read one. The node of the lock is the
 * metamodel node of Ecore, which no footprint refers to. This is as coarse as possible (any writer of a correspondence excludes all
 * other transactions that touch correspondences); it only tests whether the missing correspondence locks cause the aborts.
 */
final class CorrespondenceLocks implements LockComputer {

    /** The environment variable that switches the experiment on. */
    static final String ENABLED = "EXPERIMENT_CORR_LOCKS";

    private final LockComputer delegate;
    private final ReactionsPropagationFootprints footprints;

    CorrespondenceLocks(LockComputer delegate, ReactionsPropagationFootprints footprints) {
        this.delegate = delegate;
        this.footprints = footprints;
    }

    @Override
    public List<Lock<EObject>> locksFor(EChange<EObject> change) {
        List<Lock<EObject>> locks = new ArrayList<>(delegate.locksFor(change));
        PropagationFootprint footprint = footprints.stepFootprintOf(change);
        if (footprint.writeKeys().stream().anyMatch(key -> key.startsWith("corr:"))) {
            locks.add(MetamodelLevelLock.onMetamodel(EcorePackage.eINSTANCE, LockMode.EXCLUSIVE));
        } else if (footprint.readKeys().stream().anyMatch(key -> key.startsWith("corr:"))) {
            locks.add(MetamodelLevelLock.onMetamodel(EcorePackage.eINSTANCE, LockMode.SHARED));
        }
        return locks;
    }
}
