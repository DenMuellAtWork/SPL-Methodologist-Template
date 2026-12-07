package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

import tools.vitruv.methodologisttemplate.vsum.karaceing.KARaceIngTestBase;

/** Prints the console output of the experiments: log lines with time and label, the state of a VSUM and times. */
public final class LoggingUtil {

    /** The format of the time in log lines, e.g. "10:12:03.123". */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /** Only static methods. */
    private LoggingUtil() {
    }

    /**
     * Prints the message with the current time and a label.
     *
     * <p>Example: {@code log("R1", "change 1 started")} prints "10:12:03.123 [R1] change 1 started".
     *
     * @param label   who logs, e.g. the scenario "R1" or the replay "parallel R1"
     * @param message the message
     */
    public static void log(String label, String message) {
        System.out.println(LocalTime.now().format(TIME) + " [" + label + "] " + message);
    }

    /**
     * Logs the consistency state of the VSUM of the test.
     *
     * <p>The state is the list of artefacts without feature and the result of the VitruvOCL check of the configurations.
     * Example: {@code logState("parallel", target)} prints
     * "10:12:03.123 [parallel] state: artefacts without feature [], configurations 122 constraints, 0 violated (40 ms)".
     *
     * @param label the label of the log line, e.g. "sequential"
     * @param test  the test whose VSUM is checked
     */
    public static void logState(String label, KARaceIngTestBase test) {
        log(label, "state: artefacts without feature " + test.artefactsWithoutFeature() + ", configurations "
                + test.checkConfigurations().summary());
    }

    /**
     * Gives the milliseconds since a start time.
     *
     * @param startNanos the start time, a value of {@link System#nanoTime()} taken before the measured work
     */
    public static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /**
     * Prints the times of a sequential and a parallel run and the time saved.
     *
     * <p>Example: {@code printTimeComparison("R1 || R7", 900, 600)} prints
     * "Time R1 || R7: sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param title            what was run, e.g. "R1 || R7"
     * @param sequentialMillis the time of the sequential run in ms
     * @param parallelMillis   the time of the parallel run in ms
     */
    public static void printTimeComparison(String title, long sequentialMillis, long parallelMillis) {
        // negative if the parallel run was slower, e.g. "saved -100 ms (-11 %)"
        long saved = sequentialMillis - parallelMillis;
        System.out.printf("Time %s: sequential %d ms, parallel %d ms, saved %d ms (%.0f %%)%n", title, sequentialMillis, parallelMillis,
                saved, 100.0 * saved / sequentialMillis);
    }
}
