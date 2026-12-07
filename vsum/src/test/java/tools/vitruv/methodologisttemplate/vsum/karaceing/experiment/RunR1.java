package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ScenarioRunner.record;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Records scenario R1 of the report alone and prints its changes.
 *
 * <p>Printed are per commit the detailed log and the tree of the reactions and their eChanges, and at the end the report.
 *
 * <p>Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunR1 -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunR1 {

    /**
     * Records R1 and prints its changes.
     *
     * <p>The report at the end has lines like "Changed FrontBrakeDisk ventilated false to true (UUID:
     * ord__s31-pWtKcUX1rHAbcYIl6Q)".
     *
     * @param vsumFolder the folder for the VSUM copy (in vsumFolder/R1), a fresh JUnit temporary folder
     */
    @Test
    void runR1(@TempDir Path vsumFolder) throws Exception {
        record(vsumFolder, "R1");
    }
}
