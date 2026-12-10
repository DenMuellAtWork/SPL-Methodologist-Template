package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest.RecordedChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;

/**
 * Writes the results of the transaction manager as CSV files (Apache Commons CSV): which changes of the scenarios were applied
 * ({@link #write}) and why the others failed ({@link #writeFailures}). Example of {@code s2pl-R6-R9-parallel.csv}, one row per
 * change:
 * <pre>
 * run,R,change,pass
 * 1,R6,1,1
 * 1,R6,2,1
 * 1,R6,3,1
 * 1,R9,1,1
 * 1,R9,2,1
 * 1,R9,3,0
 * 2,R6,1,1
 * </pre>
 * {@code run} is the repetition of the test, {@code R} the scenario, {@code change} the number of the change in the scenario
 * (from 1), {@code pass} is 1 if the transaction of the change committed and 0 if it was aborted or could not be resolved.
 *
 * <p>{@code s2pl-R6-R9-parallel-postconditions.csv} has the violated postconditions of the scenarios (columns {@code run,R,cause}, one row
 * per scenario and run).
 *
 * <p>Example of {@code s2pl-R6-R9-parallel-failures.csv}, one row per failed change, with the cause the scheduler reported (class
 * and first line of the message of the exception):
 * <pre>
 * run,R,change,cause
 * 1,R9,3,"IllegalStateException: dangling object ... detected"
 * </pre>
 */
final class ResultCsv {

    /** The folder of the files: the system property {@code experiment.results.dir}, by default target/experiment-results. */
    private static final Path DIRECTORY = Path.of(System.getProperty("experiment.results.dir", "target/experiment-results"));

    /** Only static methods. */
    private ResultCsv() {
    }

    /**
     * Adds the rows of the recordings to {@code DIRECTORY/name.csv}. The first run (1) starts the file with the header, the later
     * runs append, so a repeated test writes all its repetitions to one file.
     *
     * @param name       the name of the file without ".csv", e.g. "s2pl-R6-R9-parallel"
     * @param run        the repetition of the test, starting with 1
     * @param result     the result of the application of the recordings
     * @param recordings the recordings that were applied, e.g. R6 and R9; a change is failed if it is in the failures of the result
     */
    static void write(String name, int run, ReplayResult result, TransactionRecording... recordings) throws IOException {
        Files.createDirectories(DIRECTORY);
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader("run", "R", "change", "pass").setSkipHeaderRecord(run != 1).get();
        StandardOpenOption mode = run == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
        try (Writer writer = Files.newBufferedWriter(DIRECTORY.resolve(name + ".csv"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, mode);
                CSVPrinter printer = new CSVPrinter(writer, format)) {
            for (TransactionRecording recording : recordings) {
                List<RecordedChange> changes = recording.scenario().changes();
                for (int i = 0; i < changes.size(); i++) {
                    RecordedChange change = changes.get(i);
                    boolean failed = result.failures().stream().anyMatch(failure -> failure.change() == change);
                    printer.printRecord(run, recording.name(), i + 1, failed ? 0 : 1);
                }
            }
        }
    }

    /**
     * Adds a row for every failed change of the result to {@code DIRECTORY/name-failures.csv}, with the number of the run, the
     * scenario, the number of the change and the cause. The first run (1) starts the file with the header (so the file exists, with
     * no rows, if nothing failed), the later runs append.
     *
     * @param name       the name of the file without "-failures.csv", the same as for {@link #write}, e.g. "s2pl-R6-R9-parallel"
     * @param run        the repetition of the test, starting with 1
     * @param result     the result of the application of the recordings
     * @param recordings the recordings that were applied, to find the scenario and number of a failed change
     */
    static void writeFailures(String name, int run, ReplayResult result, TransactionRecording... recordings) throws IOException {
        Files.createDirectories(DIRECTORY);
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader("run", "R", "change", "cause").setSkipHeaderRecord(run != 1).get();
        StandardOpenOption mode = run == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
        try (Writer writer = Files.newBufferedWriter(DIRECTORY.resolve(name + "-failures.csv"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, mode); CSVPrinter printer = new CSVPrinter(writer, format)) {
            for (TransactionRecording recording : recordings) {
                List<RecordedChange> changes = recording.scenario().changes();
                for (int i = 0; i < changes.size(); i++) {
                    RecordedChange change = changes.get(i);
                    for (var failure : result.failures()) {
                        if (failure.change() == change) {
                            printer.printRecord(run, recording.name(), i + 1,
                                    describe(failure.exception().getCause() != null ? failure.exception().getCause() : failure.exception()));
                        }
                    }
                }
            }
        }
    }

    /**
     * Adds a row for every violated postcondition of the result to {@code DIRECTORY/name-postconditions.csv}: the number of the run,
     * the scenario whose postconditions do not hold and the first failed check (there is no number of a change, the postconditions
     * are checked on the result of the whole application). The first run (1) starts the file with the header, the later runs append.
     *
     * @param name   the name of the file without "-postconditions.csv", the same as for {@link #write}, e.g. "s2pl-R6-R9-parallel"
     * @param run    the repetition of the test, starting with 1
     * @param result the result of the application of the recordings
     */
    static void writePostconditionFailures(String name, int run, ReplayResult result) throws IOException {
        Files.createDirectories(DIRECTORY);
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader("run", "R", "cause").setSkipHeaderRecord(run != 1).get();
        StandardOpenOption mode = run == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
        try (Writer writer = Files.newBufferedWriter(DIRECTORY.resolve(name + "-postconditions.csv"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, mode); CSVPrinter printer = new CSVPrinter(writer, format)) {
            for (var failure : result.postconditionFailures()) {
                printer.printRecord(run, failure.scenario(), describe(failure.error()));
            }
        }
    }

    /**
     * The class and the first line of the message of the throwable, e.g. "IllegalStateException: dangling object ... detected" or
     * "AssertionFailedError: the separate ABS block is removed ==> expected: &lt;null&gt; but was: ...".
     */
    private static String describe(Throwable throwable) {
        String message = throwable.getMessage() == null ? "" : throwable.getMessage().lines().findFirst().orElse("");
        return throwable.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
    }
}
