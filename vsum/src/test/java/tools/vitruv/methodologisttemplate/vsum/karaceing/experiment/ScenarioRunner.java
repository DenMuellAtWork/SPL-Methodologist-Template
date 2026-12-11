package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest.POSTCONDITIONS;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.logState;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.millisSince;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.SoftTestAssertions;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest.RecordedChange;

/**
 * Runs the scenarios of {@link ReportScenarioTest} for the experiments: records a scenario with a ChangeRecorder
 * ({@link #record}) and replays two recordings without transaction manager, one after the other or in parallel
 * ({@link #replay}).
 */
public final class ScenarioRunner {

    /** The scenarios of {@link ReportScenarioTest} by their name in the report (R10 is disabled there; R11 and R12 are not part of the report). */
    public static final Map<String, Consumer<ReportScenarioTest>> SCENARIOS = Map.ofEntries(
            Map.entry("R1", ReportScenarioTest::reportScenario1VentedBrakeDisc),
            Map.entry("R2", ReportScenarioTest::reportScenario2TwoPieceCaliper),
            Map.entry("R3", ReportScenarioTest::reportScenario3PistonSupplierChange),
            Map.entry("R4", ReportScenarioTest::reportScenario4BrakePedalMaterial),
            Map.entry("R5", ReportScenarioTest::reportScenario5ScatterShieldRemoval),
            Map.entry("R6", ReportScenarioTest::reportScenario6IntegratedAbsBots),
            Map.entry("R7", ReportScenarioTest::reportScenario7WearTracking),
            Map.entry("R8", ReportScenarioTest::reportScenario8IntermediateTyre),
            Map.entry("R9", ReportScenarioTest::reportScenario9BotsSensor),
            Map.entry("R11", ReportScenarioTest::reportScenario11ThinnerBrakeDisc),
            Map.entry("R12", ReportScenarioTest::reportScenario12DrilledBrakeDisc));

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
     * The outcome of a replay: the time in ms, the changes that failed (e.g. R9 change 2/3 with a ConcurrentModificationException;
     * empty if every change could be applied) and the postconditions of the replayed scenarios that do not hold on the result
     * (empty if they all hold: one entry for every violated check, not only the first), and the state of the VSUM
     * ({@link VsumState#of}), e.g. to compare it with the state after another order of the changes. With a lock scheduler (S2PL, C2PL),
     * {@code blocks} counts how often a transaction was blocked by the locks of another one and {@code deadlockVictims} how often one was
     * chosen as deadlock victim and restarted (both 0 for the other replays).
     */
    public record ReplayResult(long millis, List<RecordedChangeReplayResult> failures, List<PostconditionFailure> postconditionFailures,
            List<String> state, List<ChangeTime> changeTimes, int blocks, int deadlockVictims) {

        /** A replay without lock scheduler (no blocks, no deadlock victims). */
        public ReplayResult(long millis, List<RecordedChangeReplayResult> failures, List<PostconditionFailure> postconditionFailures,
                List<String> state, List<ChangeTime> changeTimes) {
            this(millis, failures, postconditionFailures, state, changeTimes, 0, 0);
        }
    }

    /**
     * The time it took to apply one change of a scenario in a replay: for the replay without transaction manager from the start of the
     * application of the change to its end, with the transaction manager from the admission of the transaction to its commit or abort
     * (so it includes the time the transaction waited for locks and was restarted). Resolving the change before the admission and the
     * bookkeeping of the experiment after the commit are not included. Example: {@code new ChangeTime("R1", 2, 12_500_000)}.
     *
     * @param scenario the name of the scenario, e.g. "R1"
     * @param change   the number of the change in the scenario, from 1
     * @param nanos    the time in ns
     */
    public record ChangeTime(String scenario, int change, long nanos) {
    }

    /**
     * A violated check of the postconditions of a replayed scenario. A scenario has one entry for every check that does not hold on
     * the VSUM after the replay. Example:
     * {@code new PostconditionFailure("R3", e)} where e is the AssertionError of {@code assertScenario3Postconditions}.
     *
     * @param scenario the name of the scenario, e.g. "R3"
     * @param error    the error thrown by its postconditions
     */
    public record PostconditionFailure(String scenario, Throwable error) {
    }

    /**
     * The result of replaying one recorded change that could not be applied: the change and the exception thrown.
     * Example: {@code new RecordedChangeReplayResult(r9.changes().get(1), e)} for the second change of R9.
     *
     * @param change    the recorded change that was replayed
     * @param exception the exception thrown while applying it
     */
    public record RecordedChangeReplayResult(RecordedChange change, RuntimeException exception) {
    }

    /**
     * Replays both recordings without transaction manager on a fresh copy of the initial state in vsumFolder/sequential-A-B
     * (a, then b; e.g. sequential-R1-R7) or vsumFolder/parallel (one thread each), logs the resulting state, checks the
     * postconditions of both scenarios ({@link ReportScenarioTest#POSTCONDITIONS}) on it and returns the time in ms, the
     * failed changes and the failed postconditions. Example: {@code ReplayResult result = replay(vsumFolder, true, r1, r7);} logs e.g.
     * "[parallel] state: artefacts without feature [], configurations 122 constraints, 0 violated (40 ms)".
     *
     * @param vsumFolder the folder for the VSUM copy
     * @param parallel   whether a and b are replayed in two threads at the same time
     * @param a          the first recording, e.g. of R1
     * @param b          the second recording, e.g. of R7
     */
    public static ReplayResult replay(Path vsumFolder, boolean parallel, RecordingScenarioTest a, RecordingScenarioTest b) throws Exception {
        // the order is part of the name, so that a replay in the other order (b, then a) gets its own copy
        String mode = parallel ? "parallel" : "sequential-" + a.name() + "-" + b.name();
        RecordingScenarioTest target = openInitialState(vsumFolder, mode);
        target.answerAs(List.of(a, b));

        // written by both threads when replaying in parallel
        List<RecordedChangeReplayResult> failures = new CopyOnWriteArrayList<>();
        List<ChangeTime> changeTimes = new CopyOnWriteArrayList<>();
        long start = System.nanoTime();
        if (parallel) {
            runInParallel(() -> failures.addAll(applyAllChanges(target, a, changeTimes)), () -> failures.addAll(applyAllChanges(target, b, changeTimes)));
        } else {
            failures.addAll(applyAllChanges(target, a, changeTimes));
            failures.addAll(applyAllChanges(target, b, changeTimes));
        }
        long millis = millisSince(start);

        logState(mode, target);
        // what holds after each scenario: checked on the VSUM before it is disposed (they read the models through views)
        List<PostconditionFailure> postconditionFailures = checkPostconditions(mode, target, List.of(a.name(), b.name()), POSTCONDITIONS);
        List<String> state = VsumState.of(target);
        target.vsum.dispose();
        return new ReplayResult(millis, failures, postconditionFailures, state, changeTimes);
    }

    /**
     * Replays one recording alone on a fresh copy of the initial state in vsumFolder/alone-NAME (e.g. alone-R3), without transaction
     * manager, checks the postconditions of its scenario and returns the result. Replaying two recordings in isolation applies each of
     * them to the original VSUM, so the position of an element in a list does not depend on the changes of the other scenario.
     *
     * @param vsumFolder the folder for the VSUM copy
     * @param recording  the recording, e.g. of R3
     */
    public static ReplayResult replayAlone(Path vsumFolder, RecordingScenarioTest recording) throws Exception {
        String mode = "alone-" + recording.name();
        RecordingScenarioTest target = openInitialState(vsumFolder, mode);
        target.answerAs(List.of(recording));
        List<ChangeTime> changeTimes = new CopyOnWriteArrayList<>();
        long start = System.nanoTime();
        List<RecordedChangeReplayResult> failures = applyAllChanges(target, recording, changeTimes);
        long millis = millisSince(start);
        logState(mode, target);
        List<PostconditionFailure> postconditionFailures = checkPostconditions(mode, target, List.of(recording.name()), POSTCONDITIONS);
        List<String> state = VsumState.of(target);
        target.vsum.dispose();
        return new ReplayResult(millis, failures, postconditionFailures, state, changeTimes);
    }

    /**
     * Checks the postconditions of the scenarios on the VSUM of the target and returns every violated check (see
     * {@link SoftTestAssertions#collect}), logging each. Example: {@code checkPostconditions("parallel", target, List.of("R1", "R7"), POSTCONDITIONS)}.
     *
     * @param mode           the label of the log lines, e.g. "s2pl-parallel"
     * @param target         the test with the VSUM to check
     * @param scenarios      the names of the scenarios whose postconditions are checked, e.g. "R1"
     * @param postconditions the postconditions by the name of the scenario, e.g. {@link ReportScenarioTest#POSTCONDITIONS}
     */
    public static List<PostconditionFailure> checkPostconditions(String mode, ReportScenarioTest target, List<String> scenarios,
            Map<String, Consumer<ReportScenarioTest>> postconditions) {
        List<PostconditionFailure> violated = new ArrayList<>();
        for (String scenario : scenarios) {
            for (Throwable error : SoftTestAssertions.collect(() -> postconditions.get(scenario).accept(target))) {
                log(mode + " " + scenario, "postconditions FAILED: " + error);
                violated.add(new PostconditionFailure(scenario, error));
            }
        }
        return violated;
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
     * Replays the changes of the recording one after another; a failing change is logged, collected and the next one is
     * applied. Returns the failures with their exceptions, e.g. R9 change 2/3 with a ConcurrentModificationException. Example log lines: "[parallel R1] change 2/3 started", "[parallel R1] change 2/3 done",
     * "[parallel R9] change 2/3 FAILED: java.util.ConcurrentModificationException".
     *
     * @param target    the test with the VSUM to replay on
     * @param recording the test that recorded the changes
     * @param times     receives the time of each change that was applied (see {@link ChangeTime}); also of the failed ones
     * @return one entry per failed change (with the exception), empty if all were applied
     */
    private static List<RecordedChangeReplayResult> applyAllChanges(RecordingScenarioTest target, RecordingScenarioTest recording,
            List<ChangeTime> times) {
        String label = target.name() + " " + recording.name();
        List<RecordedChange> changes = recording.changes();
        List<RecordedChangeReplayResult> failures = new ArrayList<>();
        for (int i = 0; i < changes.size(); i++) {
            String change = "change " + (i + 1) + "/" + changes.size();
            log(label, change + " started");
            long start = System.nanoTime();
            try {
                target.applyChange(recording, changes.get(i));
                log(label, change + " done");
            } catch (RuntimeException e) {
                log(label, change + " FAILED: " + e);
                failures.add(new RecordedChangeReplayResult(changes.get(i), e));
            } finally {
                times.add(new ChangeTime(recording.name(), i + 1, System.nanoTime() - start));
            }
        }
        return failures;
    }
}
