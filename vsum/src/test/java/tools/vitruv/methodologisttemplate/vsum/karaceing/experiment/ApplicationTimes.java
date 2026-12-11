package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ChangeTime;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;

/**
 * Measures the time to apply the changes of two scenarios (a scenario combination, e.g. R1 and R7) on a fresh copy of the initial state,
 * for three ways of application:
 * <ul>
 * <li>{@code sequential}: each scenario alone on its own fresh copy of the original V-SUM, without transaction manager
 * ({@link ScenarioRunner#replayAlone}); the elapsed time is the sum of the two,</li>
 * <li>{@code c2pl}: both scenarios in parallel with the Transaction Manager and its conservative two-phase locking
 * ({@link TransactionManagerIntegration#applyWithTransactionManager}),</li>
 * <li>{@code s2pl}: both scenarios in parallel with its strict two-phase locking ({@link TransactionManagerIntegration#applyWithS2PL}).</li>
 * </ul>
 * The time of every change is measured ({@link ChangeTime}) and summed per scenario. In the parallel modes the changes of a scenario
 * run one after the other (a chain), so the sum of a scenario is the time its chain needed, including the time its transactions
 * waited for locks; the elapsed time of the whole application of both scenarios is reported too ({@code elapsed_ms}).
 *
 * <p>The file {@code application_times.csv} has one row per run, combination, mode and scenario: {@code run,combination,mode,scenario,
 * changes,failed_changes,sum_of_changes_ms,elapsed_ms}; {@code changes} is the number of the measured changes, {@code failed_changes}
 * those of them that were aborted or could not be applied (they count in the sum).
 */
public final class ApplicationTimes {

    /** The scenario combinations of the experiments (the pairs of {@link RunParallelWithS2PL}). */
    public static final List<List<String>> COMBINATIONS = List.of(List.of("R1", "R7"), List.of("R2", "R3"), List.of("R6", "R9"));

    /** One row of the CSV file. */
    public record Row(int run, String combination, String mode, String scenario, int changes, int failedChanges, long sumNanos, long elapsedMillis) {
    }

    private ApplicationTimes() {
    }

    /**
     * Applies the two recorded scenarios in all three modes, each on a fresh copy of the initial state, and returns a row per mode and scenario.
     *
     * @param vsumFolder the folder for the VSUM copies
     * @param run        the repetition, starting with 1
     * @param a          the first recording, e.g. of R1
     * @param b          the second recording, e.g. of R7
     */
    public static List<Row> measure(Path vsumFolder, int run, TransactionRecording a, TransactionRecording b) throws Exception {
        Path folder = Files.createDirectories(vsumFolder.resolve("run-" + run + "-" + a.name() + "-" + b.name()));
        List<Row> rows = new ArrayList<>();
        String combination = a.name() + "-" + b.name();
        // each scenario alone on the original V-SUM; the elapsed time of both is the sum
        ReplayResult aloneA = ScenarioRunner.replayAlone(folder, a.scenario());
        ReplayResult aloneB = ScenarioRunner.replayAlone(folder, b.scenario());
        long sequentialMillis = aloneA.millis() + aloneB.millis();
        rows.addAll(rows(run, combination, "sequential", aloneA, sequentialMillis, a));
        rows.addAll(rows(run, combination, "sequential", aloneB, sequentialMillis, b));
        ReplayResult c2pl = TransactionManagerIntegration.applyWithTransactionManager(folder, true, a, b);
        rows.addAll(rows(run, combination, "c2pl", c2pl, c2pl.millis(), a, b));
        ReplayResult s2pl = TransactionManagerIntegration.applyWithS2PL(folder, true, a, b);
        rows.addAll(rows(run, combination, "s2pl", s2pl, s2pl.millis(), a, b));
        return rows;
    }

    /** The rows of the recordings of one application; {@code elapsed} is the elapsed time of the whole application of both scenarios. */
    private static List<Row> rows(int run, String combination, String mode, ReplayResult result, long elapsed, TransactionRecording... recordings) {
        List<Row> rows = new ArrayList<>();
        for (TransactionRecording recording : recordings) {
            List<ChangeTime> times = result.changeTimes().stream().filter(time -> time.scenario().equals(recording.name())).toList();
            long failed = times.stream().filter(time -> result.failures().stream().anyMatch(failure -> failure.change() == recording.scenario().changes().get(time.change() - 1))).count();
            rows.add(new Row(run, combination, mode, recording.name(), times.size(), (int) failed,
                    times.stream().mapToLong(ChangeTime::nanos).sum(), elapsed));
        }
        return rows;
    }

    /** Writes {@code application_times.csv} with the rows to the folder (created if missing). */
    public static void write(Path folder, List<Row> rows) throws IOException {
        Files.createDirectories(folder);
        try (CSVPrinter printer = new CSVPrinter(Files.newBufferedWriter(folder.resolve("application_times.csv")), CSVFormat.DEFAULT.builder()
                .setHeader("run", "combination", "mode", "scenario", "changes", "failed_changes", "sum_of_changes_ms", "elapsed_ms").get())) {
            for (Row row : rows) {
                printer.printRecord(row.run(), row.combination(), row.mode(), row.scenario(), row.changes(), row.failedChanges(),
                        String.format(Locale.ROOT, "%.3f", row.sumNanos() / 1e6), row.elapsedMillis());
            }
        }
    }
}
