package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.applyWithTransactionManager;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.record;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.printTimeComparison;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalityReport;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ConflictValues;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ValuePrinter;

/**
 * Steps 1 and 3 of the experiment, with transaction manager:
 * <ol>
 * <li>Records two report scenarios, each alone on its own copy of the initial state, and prints which changes and
 * eChanges conflict (change the same existing element), with the commits and reactions that caused them; the causal graph
 * is written to vsum/target/causality (see {@link CausalityReport}).</li>
 * <li value="3">Applies their changes as transactions with the Transaction Manager on a fresh copy of the initial state,
 * once with one thread and once with two threads (see {@link TransactionManagerIntegration}), and prints the final values
 * of the conflict locations of both runs and the times. Each run is drawn as graph, e.g.
 * vsum/target/causality/R6_R9_tm-sequential.svg: its transactions per round, which were blocked or aborted (with the
 * failed eChange and the rollback) and the values of the conflict locations after every round.</li>
 * </ol>
 * Step 2, without transaction manager, is {@link RunParallelWithoutTransactionManager}.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunParallelWithTransactionManager -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallelWithTransactionManager {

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
     * Records both scenarios, prints their conflicts (step 1), applies them with the transaction manager once one after the
     * other and once in parallel and prints the final values of the conflict locations and the times (step 3). Example:
     * {@code run(vsumFolder, "R1", "R7")} prints the reports of R1 and R7, their conflicts, the final values and e.g.
     * "Time R1 || R7 with transaction manager: sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param vsumFolder the folder for the VSUM copies (one per scenario and run)
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     */
    private static void run(Path vsumFolder, String nameA, String nameB) throws Exception {
        // step 1: each scenario alone, conflicts
        TransactionRecording a = record(vsumFolder, nameA);
        TransactionRecording b = record(vsumFolder, nameB);
        printConflicts(a.scenario(), b.scenario());
        CausalityReport.print(a.scenario().causalGraph(), b.scenario().causalGraph());

        // step 3: with transaction manager, the final values of the conflict locations
        ConflictValues values = ConflictValues.of(a.scenario().causalGraph(), b.scenario().causalGraph());
        long sequential = applyWithTransactionManager(vsumFolder, false, a, b, values);
        long parallel = applyWithTransactionManager(vsumFolder, true, a, b, values);
        ValuePrinter.printFinalValues(values);
        printTimeComparison(nameA + " || " + nameB + " with transaction manager", sequential, parallel);
    }
}
