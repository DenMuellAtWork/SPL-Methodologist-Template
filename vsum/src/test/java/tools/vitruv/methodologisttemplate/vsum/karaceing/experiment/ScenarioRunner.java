package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.logState;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.millisSince;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest.RecordedChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ConflictValues;

/**
 * Runs the scenarios of {@link ReportScenarioTest} for the experiments: records a scenario with a ChangeRecorder
 * ({@link #record}) and replays two recordings without transaction manager, one after the other or in parallel
 * ({@link #replay}).
 */
public final class ScenarioRunner {

    /** The scenarios of {@link ReportScenarioTest} by their name in the report (R10 is disabled there). */
    public static final Map<String, Consumer<ReportScenarioTest>> SCENARIOS = Map.of(
            "R1", ReportScenarioTest::reportScenario1VentedBrakeDisc,
            "R2", ReportScenarioTest::reportScenario2TwoPieceCaliper,
            "R3", ReportScenarioTest::reportScenario3PistonSupplierChange,
            "R4", ReportScenarioTest::reportScenario4BrakePedalMaterial,
            "R5", ReportScenarioTest::reportScenario5ScatterShieldRemoval,
            "R6", ReportScenarioTest::reportScenario6IntegratedAbsBots,
            "R7", ReportScenarioTest::reportScenario7WearTracking,
            "R8", ReportScenarioTest::reportScenario8IntermediateTyre,
            "R9", ReportScenarioTest::reportScenario9BotsSensor);

    /** Only static methods. */
    private ScenarioRunner() {
    }

    // ------------------------------------------------------------------ record

    /**
     * Runs the scenario (e.g. "R1") on its own copy of the initial state in vsumFolder/name, logging and recording its
     * changes, and prints its report. beforeScenario is called with the loaded VSUM before the scenario starts, e.g. to
     * add a listener; pass {@code test -> { }} if nothing is to be done. Example:
     * {@code RecordingScenarioTest r1 = record(vsumFolder, "R1", test -> { });} then {@code r1.changes()} holds its three changes.
     *
     * @param vsumFolder     the folder for the VSUM copy, e.g. a JUnit {@code @TempDir}; the VSUM is in vsumFolder/name
     * @param name           the name of the scenario, a key of {@link #SCENARIOS}, e.g. "R1"
     * @param beforeScenario called with the loaded test before the scenario starts
     * @throws IllegalArgumentException if there is no scenario with this name
     */
    public static RecordingScenarioTest record(Path vsumFolder, String name, Consumer<RecordingScenarioTest> beforeScenario) throws Exception {
        Consumer<ReportScenarioTest> scenario = SCENARIOS.get(name);
        if (scenario == null) {
            throw new IllegalArgumentException("Unknown scenario " + name + ", known are " + SCENARIOS.keySet());
        }
        RecordingScenarioTest test = openInitialState(vsumFolder, name);
        beforeScenario.accept(test);
        scenario.accept(test);
        test.vsum.dispose();
        test.printReport();
        return test;
    }

    /**
     * A fresh copy of the initial state in vsumFolder/name, opened as VSUM. Example:
     * {@code openInitialState(vsumFolder, "parallel")} opens the VSUM in vsumFolder/parallel.
     *
     * @param vsumFolder the folder for the VSUM copy
     * @param name       the name of the test and of its subfolder, e.g. "R1" or "parallel"
     */
    public static RecordingScenarioTest openInitialState(Path vsumFolder, String name) throws Exception {
        RecordingScenarioTest test = new RecordingScenarioTest(name);
        test.loadInitialState(Files.createDirectories(vsumFolder.resolve(name)));
        return test;
    }

    // ------------------------------------------------------------------ replay

    /**
     * Replays both recordings without transaction manager on a fresh copy of the initial state in vsumFolder/sequential
     * (a, then b) or vsumFolder/parallel (one thread each), logs the resulting state and returns the time in ms. The
     * values of the conflict locations are collected in values: every eChange on them with the commit and reaction that
     * made it, and their values at the end (the tracking of the reactions is included in the time). Example:
     * {@code long millis = replay(vsumFolder, true, r1, r7, values);} logs e.g.
     * "[parallel] state: artefacts without feature [], configurations 122 constraints, 0 violated (40 ms)".
     *
     * @param vsumFolder the folder for the VSUM copy
     * @param parallel   whether a and b are replayed in two threads at the same time
     * @param a          the first recording, e.g. of R1
     * @param b          the second recording, e.g. of R7
     * @param values     receives the history and the final values of the conflict locations of a and b in this run
     */
    public static long replay(Path vsumFolder, boolean parallel, RecordingScenarioTest a, RecordingScenarioTest b, ConflictValues values)
            throws Exception {
        String mode = parallel ? "parallel" : "sequential";
        RecordingScenarioTest target = openInitialState(vsumFolder, mode);
        target.answerAs(List.of(a, b));
        values.startRun(target, true);

        long start = System.nanoTime();
        if (parallel) {
            runInParallel(() -> applyAllChanges(target, a), () -> applyAllChanges(target, b));
        } else {
            applyAllChanges(target, a);
            applyAllChanges(target, b);
        }
        long millis = millisSince(start);

        logState(mode, target);
        values.endRun(target);
        target.vsum.dispose();
        return millis;
    }

    /**
     * Runs both tasks in their own thread and waits until both are done. Example:
     * {@code runInParallel(() -> applyAllChanges(target, a), () -> applyAllChanges(target, b));}
     */
    private static void runInParallel(Runnable first, Runnable second) throws InterruptedException {
        Thread firstThread = new Thread(first);
        Thread secondThread = new Thread(second);
        firstThread.start();
        secondThread.start();
        firstThread.join();
        secondThread.join();
    }

    /**
     * Replays the changes of the recording one after another; a failing change is logged and the next one is applied.
     * Example log lines: "[parallel R1] change 2/3 started", "[parallel R1] change 2/3 done",
     * "[parallel R9] change 2/3 FAILED: java.util.ConcurrentModificationException".
     *
     * @param target    the test with the VSUM to replay on
     * @param recording the test that recorded the changes
     */
    private static void applyAllChanges(RecordingScenarioTest target, RecordingScenarioTest recording) {
        String label = target.name() + " " + recording.name();
        List<RecordedChange> changes = recording.changes();
        for (int i = 0; i < changes.size(); i++) {
            String change = "change " + (i + 1) + "/" + changes.size();
            log(label, change + " started");
            try {
                target.applyChange(recording, changes.get(i));
                log(label, change + " done");
            } catch (RuntimeException e) {
                log(label, change + " FAILED: " + e);
            }
        }
    }
}
