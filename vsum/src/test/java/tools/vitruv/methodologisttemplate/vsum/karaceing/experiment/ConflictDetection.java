package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest.RecordedChange;

/**
 * Conflicts between two recorded scenarios: changes of both that change the same existing element (of the initial
 * state). Elements are identified by their UUID in the VSUM (see {@link UuidLookup}).
 */
public final class ConflictDetection {

    /** Only static methods. */
    private ConflictDetection() {
    }

    /**
     * Finds the elements the change changes (a change propagated in the VSUM, so that its elements have UUIDs) and splits
     * their UUIDs into existing (elements of the initial state: they can conflict with the other scenario) and createdHere
     * (created by the scenario in this or an earlier change, collected in createdByScenario: they cannot conflict). Example: change 3 of R1 (holes in the brake disc) adds FrontBrakeDisc (it gets new
     * children) to existing and FrontBrakeDiscHole1-6 and FrontBrakeDiscVented to createdHere and createdByScenario.
     *
     * @param change            a change propagated in the VSUM (original or consequential changes of a PropagatedChange)
     * @param uuidLookup        looks up the UUIDs of the elements of the VSUM
     * @param createdByScenario the UUIDs of all elements created by the scenario so far; elements created here are added
     * @param existing          receives the UUIDs of the changed elements of the initial state
     * @param createdHere       receives the UUIDs of the changed elements created by the scenario
     */
    public static void findChangedAndCreatedElements(VitruviusChange<EObject> change, UuidLookup uuidLookup, Set<Uuid> createdByScenario, Set<Uuid> existing,
            Set<Uuid> createdHere) {
        for (EChange<EObject> eChange : change.getEChanges()) {
            if (eChange instanceof CreateEObject<EObject> create) {
                Uuid uuid = uuidLookup.uuidOf(create.getAffectedElement());
                if (uuid != null) {
                    createdByScenario.add(uuid);
                }
            }
        }
        for (EObject affected : change.getAffectedEObjects()) {
            Uuid uuid = uuidLookup.uuidOf(affected);
            if (uuid != null) {
                (createdByScenario.contains(uuid) ? createdHere : existing).add(uuid);
            }
        }
    }

    /**
     * Prints the conflicts of both scenarios: pairs of changes that change the same existing element (of the initial state),
     * in the view or by the reactions. Their order matters when they run in parallel. Elements created by a scenario do
     * not exist for the other one (they have a new UUID) and cannot conflict; they are listed separately. Example output:
     * <pre>
     * Conflicts of R1 and R7 (both change the same existing element):
     *   R1 change 2 and R7 change 1: [des.brakesystem BrakeDisk BRAKE/FrontBrakeDisk [Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q)]]
     *   created by R1 (no conflict possible): [des.cad Cylinder .../FrontBrakeDiscHole1 [Uuid(...)], ...]
     *   created by R7 (no conflict possible): []
     * </pre>
     *
     * @param a the first recorded scenario, e.g. R1
     * @param b the second recorded scenario, e.g. R7
     */
    public static void printConflicts(RecordingScenarioTest a, RecordingScenarioTest b) {
        System.out.println("Conflicts of " + a.name() + " and " + b.name() + " (both change the same existing element):");
        boolean foundConflict = false;

        // compare every change of a with every change of b, e.g. 3 x 2 = 6 pairs for R1 and R7
        for (int indexA = 0; indexA < a.changes().size(); indexA++) {
            for (int indexB = 0; indexB < b.changes().size(); indexB++) {
                RecordedChange changeOfA = a.changes().get(indexA);
                RecordedChange changeOfB = b.changes().get(indexB);

                Set<Uuid> changedByBoth = existingElementsChangedByBoth(changeOfA, changeOfB);
                if (!changedByBoth.isEmpty()) {
                    foundConflict = true;
                    System.out.println("  " + a.name() + " change " + (indexA + 1) + " and " + b.name() + " change " + (indexB + 1)
                            + ": " + a.uuidLookup().describe(changedByBoth));
                }
            }
        }
        if (!foundConflict) {
            System.out.println("  none");
        }

        // elements created by a scenario do not exist in the other one: listed for information only
        for (RecordingScenarioTest scenario : List.of(a, b)) {
            System.out.println("  created by " + scenario.name() + " (no conflict possible): " + scenario.uuidLookup().describe(scenario.created()));
        }
    }

    /**
     * The UUIDs of the elements of the initial state that both changes change (in the view or by the reactions): the
     * intersection of their {@code existing} sets, compared by {@link Uuid#equals}. This works across scenarios because
     * every scenario runs on a copy of the same initial state, in which an element has the same UUID. Example: change 2
     * of R1 (ventilated = true) and change 1 of R7 (wear data) both change FrontBrakeDisk, so the result is
     * {Uuid(ord__s31-pWtKcUX1rHAbcYIl6Q)}.
     */
    private static Set<Uuid> existingElementsChangedByBoth(RecordedChange changeOfA, RecordedChange changeOfB) {
        Set<Uuid> changedByBoth = new HashSet<>(changeOfA.existing());
        changedByBoth.retainAll(changeOfB.existing());   // keeps the UUIDs that are also in changeOfB
        return changedByBoth;
    }
}
