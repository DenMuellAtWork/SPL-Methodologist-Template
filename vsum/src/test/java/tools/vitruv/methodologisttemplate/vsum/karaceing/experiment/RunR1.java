package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.record;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs a scenario of the report and prints the changes of every view (recorded with a ChangeRecorder).
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunR1 -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunR1 {

    /**
     * Records R1 and prints its changes: the detailed log of every change and at the end the report, e.g.
     * "Changed FrontBrakeDisk ventilated false to true (UUID: ord__s31-pWtKcUX1rHAbcYIl6Q)".
     */
    @Test
    void runR1(@TempDir Path vsumFolder) throws Exception {
        record(vsumFolder, "R1", test -> { });
    }
}
