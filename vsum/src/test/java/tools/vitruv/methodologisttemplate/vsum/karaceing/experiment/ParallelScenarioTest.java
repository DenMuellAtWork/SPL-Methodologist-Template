package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.record;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.replayScenarios;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;


/**
 * Records the changes of two report scenarios with a ChangeRecorder (each on its own copy of the initial state), prints
 * which changes conflict (change the same existing element), and replays them without transaction manager on a fresh copy of the initial
 * state, once one after the other and once in parallel, to compare the times.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=ParallelScenarioTest -Dsurefire.failIfNoSpecifiedTests=false
 */
public class ParallelScenarioTest {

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
        RecordingScenarioTest a = record(vsumFolder, nameA);
        RecordingScenarioTest b = record(vsumFolder, nameB);
        printConflicts(a, b);
        long sequential = replayScenarios(vsumFolder, false, a, b);
        long parallel = replayScenarios(vsumFolder, true, a, b);
        System.out.printf("Time %s || %s: sequential %d ms, parallel %d ms, saved %d ms (%.0f %%)%n", nameA, nameB, sequential, parallel,
                sequential - parallel, 100.0 * (sequential - parallel) / sequential);
    }
}
