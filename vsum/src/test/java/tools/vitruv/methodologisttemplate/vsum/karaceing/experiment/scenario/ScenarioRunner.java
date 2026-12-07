package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.logState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.RecordingScenarioTest.RecordedChange;

/**
 * Runs the scenarios of {@link ReportScenarioTest} for the experiments.
 *
 * <p>Step 1 records a scenario alone on its own copy of the initial state ({@link #record}, see
 * {@link RecordingScenarioTest}); step 2 replays two recordings without transaction manager on one VSUM, one after the
 * other or in parallel ({@link #replay}).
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

    /** Prevents instances: only static methods. */
    private ScenarioRunner() {
    }

    // ------------------------------------------------------------------ record

    /**
     * Records a scenario alone on its own copy of the initial state.
     *
     * <p>The scenario runs in vsumFolder/name; its changes are logged and recorded (with UUIDs, and its eChange graph),
     * then the VSUM is disposed and the report is printed. Example: after
     * {@code RecordingScenarioTest r1 = record(vsumFolder, "R1");} {@code r1.changes()} holds its three changes.
     *
     * @param vsumFolder the folder for the VSUM copy, e.g. a JUnit {@code @TempDir}; the VSUM is in vsumFolder/name
     * @param name       the name of the scenario, a key of {@link #SCENARIOS}, e.g. "R1"
     * @throws IllegalArgumentException if there is no scenario with this name
     */
    public static RecordingScenarioTest record(Path vsumFolder, String name) throws Exception {
        Consumer<ReportScenarioTest> scenario = SCENARIOS.get(name);
        if (scenario == null) {
            throw new IllegalArgumentException("Unknown scenario " + name + ", known are " + SCENARIOS.keySet());
        }
        RecordingScenarioTest test = openInitialState(vsumFolder, name);
        scenario.accept(test);
        test.vsum.dispose();
        test.printReport();
        return test;
    }

    /**
     * Opens a fresh copy of the initial state as VSUM in vsumFolder/name.
     *
     * <p>Example: {@code openInitialState(vsumFolder, "parallel")} opens the VSUM in vsumFolder/parallel.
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
     * Replays two recordings without transaction manager on one VSUM, one after the other or in parallel.
     *
     * <p>The VSUM is a fresh copy of the initial state in vsumFolder/sequential (a, then b) or vsumFolder/parallel (one
     * thread each); the dialogs are answered as when recorded. The VSUM propagates one commit at a time
     * ({@code propagateChange} is synchronized), so in parallel the commits of a and b are interleaved, not propagated at
     * the same time. The values of the conflict locations are collected in conflict: every eChange on them with the commit
     * and reaction that made it, and their values at the end. At the end the resulting state is logged and the VSUM is
     * disposed. Example: {@code replay(vsumFolder, true, r1, r7, conflict);} logs e.g.
     * "[parallel] state: artefacts without feature [], configurations 122 constraints, 0 violated (40 ms)".
     *
     * @param vsumFolder the folder for the VSUM copy
     * @param parallel   whether a and b are replayed in two threads
     * @param a          the first recording, e.g. of R1
     * @param b          the second recording, e.g. of R7
     * @param conflict   receives the history and the final values of the conflict locations of a and b in this run
     */
    public static void replay(Path vsumFolder, boolean parallel, RecordingScenarioTest a, RecordingScenarioTest b, Conflict conflict)
            throws Exception {
        String mode = parallel ? "parallel" : "sequential";
        RecordingScenarioTest target = openInitialState(vsumFolder, mode);
        target.answerAs(List.of(a, b));
        conflict.startRun(target, true); // with history: tracks the replayed commits from now on
        if (parallel) {
            // "parallel" interleaves whole commits: propagateChange is synchronized, one commit runs at a time
            runInParallel(() -> applyAllChanges(target, a), () -> applyAllChanges(target, b));
        } else {
            applyAllChanges(target, a);
            applyAllChanges(target, b);
        }
        logState(mode, target);
        conflict.endRun(target);
        target.vsum.dispose();
    }

    /**
     * Runs both tasks in their own thread and waits until both are done.
     *
     * <p>Example: {@code runInParallel(() -> applyAllChanges(target, a), () -> applyAllChanges(target, b));}
     *
     * @param first  the task of the first thread
     * @param second the task of the second thread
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
     * Replays the changes of a recording on the VSUM of target, one after another.
     *
     * <p>Empty changes are skipped; a failing change is logged and the next one is applied. Example log lines:
     * "[parallel R1] change 2/3 started", "[parallel R1] change 2/3 done",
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
            // no role changes: not committed when recorded (it changed nothing, Vitruvius rejects an empty change)
            if (changes.get(i).roleChanges().isEmpty()) {
                log(label, change + " skipped (nothing changed when recorded)");
                continue;
            }
            log(label, change + " started");
            try {
                target.applyChange(recording, changes.get(i));
                log(label, change + " done");
            } catch (RuntimeException e) { // a failing change does not stop the replay: log it, apply the next one
                log(label, change + " FAILED: " + e);
            }
        }
    }
}
