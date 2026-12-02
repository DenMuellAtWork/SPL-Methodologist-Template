package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.element;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.composite.description.VitruviusChange;

/**
 * Conflicts between two recorded scenarios: changes of both that change the same existing element (of the initial
 * state). Elements are identified by {@link ChangeRecordingUtil#element} (file, class and path of names from the root).
 */
public final class ConflictDetection {

    private ConflictDetection() {
    }

    /**
     * Sorts the elements affected by the change into createdHere, if the scenario created them (in this or an earlier
     * change, collected in createdByScenario), and existing (elements of the initial state).
     */
    public static void sortAffected(VitruviusChange<EObject> change, Set<String> createdByScenario, Set<String> existing,
            Set<String> createdHere) {
        for (EChange<EObject> eChange : change.getEChanges()) {
            if (eChange instanceof CreateEObject<EObject> create) {
                createdByScenario.add(element(create.getAffectedElement()));
            }
        }
        for (EObject affected : change.getAffectedEObjects()) {
            String element = element(affected);
            (createdByScenario.contains(element) ? createdHere : existing).add(element);
        }
    }

    /**
     * Prints the conflicts of both scenarios: pairs of changes that change the same existing element (of the initial state),
     * in the view or by the reactions. Their order matters when they run in parallel. Elements created by a scenario do
     * not exist for the other one and cannot conflict; they are listed separately.
     */
    public static void printConflicts(RecordingScenarioTest a, RecordingScenarioTest b) {
        System.out.println("Conflicts of " + a.name() + " and " + b.name() + " (both change the same existing element):");
        boolean none = true;
        for (int i = 0; i < a.changes().size(); i++) {
            for (int j = 0; j < b.changes().size(); j++) {
                Set<String> common = new TreeSet<>(a.changes().get(i).existing());
                common.retainAll(b.changes().get(j).existing());
                if (!common.isEmpty()) {
                    none = false;
                    System.out.println("  " + a.name() + " change " + (i + 1) + " and " + b.name() + " change " + (j + 1) + ": " + common);
                }
            }
        }
        if (none) {
            System.out.println("  none");
        }
        for (RecordingScenarioTest scenario : List.of(a, b)) {
            System.out.println("  created by " + scenario.name() + " (no conflict possible): " + scenario.created());
        }
    }
}
