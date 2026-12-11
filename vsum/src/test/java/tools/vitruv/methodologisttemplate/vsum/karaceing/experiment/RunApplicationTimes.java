package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;

/**
 * Measures the time to apply the changes of R1/R7, R2/R3 and R6/R9 sequentially, with C2PL and with S2PL and writes
 * {@code application_times.csv} (see {@link ApplicationTimes}). The number of repetitions is the system property
 * {@code experiment.runs} (default 30). Nothing is asserted: failed changes and violated postconditions are known (see the other Run tests).
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunApplicationTimes -Dsurefire.failIfNoSpecifiedTests=false [-Dexperiment.runs=5]
 */
public class RunApplicationTimes {

    @Test
    void measureApplicationTimes(@TempDir Path vsumFolder) throws Exception {
        int runs = Integer.getInteger("experiment.runs", 30);
        List<ApplicationTimes.Row> rows = new ArrayList<>();
        for (List<String> combination : ApplicationTimes.COMBINATIONS) {
            TransactionRecording a = TransactionManagerIntegration.record(vsumFolder, combination.get(0));
            TransactionRecording b = TransactionManagerIntegration.record(vsumFolder, combination.get(1));
            for (int run = 1; run <= runs; run++) {
                rows.addAll(ApplicationTimes.measure(vsumFolder, run, a, b));
            }
        }
        ApplicationTimes.write(Path.of(System.getProperty("experiment.results.dir", "target/experiment-results")), rows);
    }
}
