package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ChangeRecordingUtil.record;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs a scenario of the report and prints the changes of every view (recorded with a ChangeRecorder).
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunR1AndShowChange -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunR1AndShowChange {

    @Test
    void runR1(@TempDir Path vsumFolder) throws Exception {
        record(vsumFolder, "R1");
    }
}
