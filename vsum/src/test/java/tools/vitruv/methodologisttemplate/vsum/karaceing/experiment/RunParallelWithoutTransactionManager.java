package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.record;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.replay;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.printTimeComparison;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalityReport;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ConflictValues;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ValuePrinter;

/**
 * Steps 1 and 2 of the experiment, without transaction manager:
 * <ol>
 * <li>Records the changes of two report scenarios with a ChangeRecorder, each alone on its own copy of the initial state,
 * and prints which changes and eChanges conflict (change the same existing element), with the commits and reactions that
 * caused them; the causal graph is written to vsum/target/causality (see {@link CausalityReport}).</li>
 * <li>Replays them on a fresh copy of the initial state, once one after the other and once in parallel (the reactions run
 * again), and prints the history of every conflict location in the parallel run - which scenario, commit, reaction and
 * eChange set which value in which order - and the final values of both runs; also the times.</li>
 * </ol>
 * Step 3, with transaction manager, is {@link RunParallelWithTransactionManager}.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunParallelWithoutTransactionManager -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallelWithoutTransactionManager {

    /** R1 (vented brake disc) and R7 (wear tracking): both change FrontBrakeDisk of the brake specification. */
    @Test
    void r1AndR7(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R1", "R7");
    }

    /** R2 (two-piece caliper) and R3 (piston supplier change): both concern the front brake caliper. */
    @Test
    void r2AndR3(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R2", "R3");
    }

    /** R6 (ABS and brake over-travel switch) and R9 (over-travel sensor): both add sensors to the brake sensors. */
    @Test
    void r6AndR9(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R6", "R9");
    }

    /**
     * Records both scenarios, prints their conflicts (step 1), replays them without transaction manager once one after the
     * other and once in parallel and prints the history of the conflict locations in the parallel run, their final values
     * and the times (step 2). Example: {@code run(vsumFolder, "R1", "R7")} prints the reports of R1 and R7, their
     * conflicts, the value histories and e.g. "Time R1 || R7: sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param vsumFolder the folder for the VSUM copies (one per scenario and run)
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     */
    private static void run(Path vsumFolder, String nameA, String nameB) throws Exception {
        // step 1: each scenario alone, conflicts
        RecordingScenarioTest a = record(vsumFolder, nameA, test -> { });
        RecordingScenarioTest b = record(vsumFolder, nameB, test -> { });
        printConflicts(a, b);
        CausalityReport.print(a.causalGraph(), b.causalGraph());

        // step 2: both on one VSUM, the values of the conflict locations
        ConflictValues values = ConflictValues.of(a.causalGraph(), b.causalGraph());
        long sequential = replay(vsumFolder, false, a, b, values);
        long parallel = replay(vsumFolder, true, a, b, values);
        ValuePrinter.printHistory(values, "parallel");
        ValuePrinter.printFinalValues(values);
        printTimeComparison(nameA + " || " + nameB, sequential, parallel);
    }
}
