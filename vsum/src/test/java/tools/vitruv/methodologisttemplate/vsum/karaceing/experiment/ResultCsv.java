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
     * Adds one row to {@code DIRECTORY/name-locks.csv} with the number of the run, the number of times a transaction was blocked by
     * the locks of another one and the number of times a transaction was chosen as deadlock victim (and restarted) in the replay.
     * The first run (1) starts the file with the header, the later runs append. Example (two runs of a parallel replay):
     * <pre>
     * run,blocks,deadlockVictims
     * 1,0,1
     * 2,0,1
     * </pre>
     *
     * @param name   the name of the file without "-locks.csv", the same as for {@link #write}, e.g. "s2pl-R11-R12-parallel"
     * @param run    the repetition of the test, starting with 1
     * @param result the result of the application of the recordings
     */
    static void writeLocks(String name, int run, ReplayResult result) throws IOException {
        Files.createDirectories(DIRECTORY);
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader("run", "blocks", "deadlockVictims").setSkipHeaderRecord(run != 1).get();
        StandardOpenOption mode = run == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
        try (Writer writer = Files.newBufferedWriter(DIRECTORY.resolve(name + "-locks.csv"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, mode); CSVPrinter printer = new CSVPrinter(writer, format)) {
            printer.printRecord(run, result.blocks(), result.deadlockVictims());
        }
    }

    /**
     * Adds a row for every violated check of the postconditions of the result to {@code DIRECTORY/name-postconditions.csv}: the number
     * of the run, the scenario whose postconditions do not hold and the failed check (all failed checks of a scenario, not only the
     * first; there is no number of a change, the postconditions are checked on the result of the whole application). The first run (1) starts the file with the header, the later runs append.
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
     * Writes the states of the V-SUMs of the results to {@code DIRECTORY/states/name-mode-runN.txt} (one line per element, correspondence
     * and notification, see {@link VsumState}) and adds the differences between every two of them to {@code DIRECTORY/name-state-diff.csv}
     * with the columns {@code run,comparison,only_in,line}: the line is only in the state of the named mode. No row means the two
     * states are equal. The first run (1) starts the file with the header, the later runs append.
     *
     * @param name    the name of the files, e.g. "s2pl-R6-R9"
     * @param run     the repetition of the test, starting with 1
     * @param results the results by the name of their mode, e.g. "R6->R9", "R9->R6", "R6||R9" (in this order)
     */
    static void writeStates(String name, int run, java.util.Map<String, ReplayResult> results) throws IOException {
        Path states = Files.createDirectories(DIRECTORY.resolve("states"));
        for (var entry : results.entrySet()) {
            Files.write(states.resolve(name + "-" + entry.getKey().replace("->", "-then-").replace("||", "-par-") + "-run" + run + ".txt"),
                    entry.getValue().state());
        }
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader("run", "comparison", "only_in", "line").setSkipHeaderRecord(run != 1).get();
        StandardOpenOption mode = run == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
        try (Writer writer = Files.newBufferedWriter(DIRECTORY.resolve(name + "-state-diff.csv"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, mode); CSVPrinter printer = new CSVPrinter(writer, format)) {
            List<String> modes = List.copyOf(results.keySet());
            for (int i = 0; i < modes.size(); i++) {
                for (int j = i + 1; j < modes.size(); j++) {
                    List<String> a = results.get(modes.get(i)).state();
                    List<String> b = results.get(modes.get(j)).state();
                    String comparison = modes.get(i) + " vs " + modes.get(j);
                    for (String line : a) {
                        if (!b.contains(line)) {
                            printer.printRecord(run, comparison, modes.get(i), line);
                        }
                    }
                    for (String line : b) {
                        if (!a.contains(line)) {
                            printer.printRecord(run, comparison, modes.get(j), line);
                        }
                    }
                }
            }
        }
    }

    /**
     * The class and the message of the throwable (the first line, all lines for an assertion), e.g. "IllegalStateException: dangling object ... detected" or
     * "AssertionFailedError: the separate ABS block is removed ==> expected: &lt;null&gt; but was: ...".
     */
    private static String describe(Throwable throwable) {
        String text = throwable.getMessage() == null ? "" : throwable.getMessage();
        // the message of a violated assertion is the answer (e.g. AssertJ: "[the separate ABS block is removed] \nExpecting null but was
        // ..."): all of it on one line, without the "at ..." line of the location that AssertJ adds to soft errors (always the wrapper); of other exceptions only the first line
        String message = throwable instanceof AssertionError
                ? text.lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("at ")).collect(java.util.stream.Collectors.joining(" "))
                : text.lines().findFirst().orElse("");
        return throwable.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
    }
}
