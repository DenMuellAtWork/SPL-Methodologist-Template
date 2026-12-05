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

/**
 * Records two report scenarios, prints which changes conflict (change the same existing element), and applies their
 * changes as transactions with the Transaction Manager on a fresh copy of the initial state, once with one thread and
 * once with two threads, to compare the times. See {@link TransactionManagerIntegration}. The conflicts are also printed
 * per eChange, with the commits and reactions that caused them, and the causal graph is written to vsum/target/causality
 * (see {@link CausalityReport}).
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
     * Records both scenarios, prints their conflicts and the time of both runs, applied with the transaction manager once one after the
     * other and once in parallel. Example: {@code run(vsumFolder, "R1", "R7")} prints the reports of R1 and R7, their
     * conflicts and e.g. "Time R1 || R7...: sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param vsumFolder the folder for the VSUM copies (one per scenario and run)
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     */
    private static void run(Path vsumFolder, String nameA, String nameB) throws Exception {
        TransactionRecording a = record(vsumFolder, nameA);
        TransactionRecording b = record(vsumFolder, nameB);
        printConflicts(a.scenario(), b.scenario());
        CausalityReport.print(a.scenario().causalGraph(), b.scenario().causalGraph());
        long sequential = applyWithTransactionManager(vsumFolder, false, a, b);
        long parallel = applyWithTransactionManager(vsumFolder, true, a, b);
        printTimeComparison(nameA + " || " + nameB + " with transaction manager", sequential, parallel);
    }
}
