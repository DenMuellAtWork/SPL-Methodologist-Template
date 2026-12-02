package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.applyWithTransactionManager;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.record;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;

/**
 * Records two report scenarios, prints which changes conflict (change the same existing element), and applies their
 * changes as transactions with the Transaction Manager on a fresh copy of the initial state, once with one thread and
 * once with two threads, to compare the times. See {@link TransactionManagerIntegration}.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=ParallelScenarioTestWithTransactionManager -Dsurefire.failIfNoSpecifiedTests=false
 */
public class ParallelScenarioTestWithTransactionManager {

    @Test
    void r1AndR7(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R1", "R7");
    }

    @Test
    void r2AndR3(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R2", "R3");
    }

    @Test
    void r6AndR9(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R6", "R9");
    }

    private static void run(Path vsumFolder, String nameA, String nameB) throws Exception {
        TransactionRecording a = record(vsumFolder, nameA);
        TransactionRecording b = record(vsumFolder, nameB);
        printConflicts(a.scenario(), b.scenario());
        long sequential = applyWithTransactionManager(vsumFolder, false, a, b);
        long parallel = applyWithTransactionManager(vsumFolder, true, a, b);
        System.out.printf("Time %s || %s with transaction manager: sequential %d ms, parallel %d ms, saved %d ms (%.0f %%)%n", nameA, nameB,
                sequential, parallel, sequential - parallel, 100.0 * (sequential - parallel) / sequential);
    }
}
