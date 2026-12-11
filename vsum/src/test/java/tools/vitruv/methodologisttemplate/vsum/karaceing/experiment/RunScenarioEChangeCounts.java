package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Counts the changes, initial and final EChanges of R1, R2, R3, R6, R7 and R9 and writes them as CSV files (see {@link ScenarioEChangeCounts}).
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunScenarioEChangeCounts -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunScenarioEChangeCounts {

    @Test
    void countEChanges(@TempDir Path vsumFolder) throws Exception {
        List<ScenarioEChangeCounts.ScenarioCount> counts = ScenarioEChangeCounts.countAll(vsumFolder, ScenarioEChangeCounts.SCENARIOS);
        ScenarioEChangeCounts.write(Path.of(System.getProperty("experiment.results.dir", "target/experiment-results")), counts);
        assertEquals(ScenarioEChangeCounts.SCENARIOS, counts.stream().map(ScenarioEChangeCounts.ScenarioCount::scenario).toList());
        counts.forEach(count -> {
            System.out.println("EChanges " + count.scenario() + ": " + count.numberOfChanges() + " changes, " + count.initial() + " initial, "
                    + count.finalCount() + " final");
            assertTrue(count.finalCount() >= count.initial());
        });
    }
}
