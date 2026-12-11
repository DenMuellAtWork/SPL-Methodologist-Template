package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.record;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.replay;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.printTimeComparison;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;


/**
 * Records the changes of two report scenarios with a ChangeRecorder (each on its own copy of the initial state), prints
 * which changes conflict (change the same existing element), and replays them without transaction manager on a fresh copy of the initial
 * state, once one after the other and once in parallel, to compare the times.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=ParallelScenarioTest -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallel {

    /** R1 (vented brake disc) and R7 (wear tracking): both change FrontBrakeDisk of the brake specification. */
    @RepeatedTest(30)
    void r1AndR7(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R1", "R7", false);
    }

    /**
     * R2 (two-piece caliper) and R3 (piston supplier change): both concern the front brake caliper.
     *
     * <p>Known failure: {@link ConflictDetection#printConflicts} finds no conflict (no existing element is changed by both), but replaying
     * R2 and then R3 fails: the first change of R3 (supplier and material of the piston in the BOM) throws
     * {@code IllegalStateException: no EObject could be found for ID: Id(.../karaceing.bom#/0/@items.98/@parameterValues.2)}.
     * Replaying R3 and then R2, and replaying both in parallel, succeeds. The skipped change also violates the postconditions of
     * R3 (the supplier stays "PistonSupplier A"). The test therefore reports both, but does not assert them ({@code mayFail}).
     *
     * <p>Cause: the recorded change addresses the BOM parameter values by index paths ({@code @items.98/@parameterValues.1}
     * and {@code .2}). In the initial state, {@code @items.98} is DES-FrontCaliperPiston (4 parameter values). R2 deletes the BOM item of
     * the monobloc housing DES-FrontCaliperBody ({@code @items.56}), so every later item moves up by one and {@code @items.98} is
     * then ELEC-FrontCaliperTemperatureSensor, which has only 2 parameter values: {@code @parameterValues.2} does not exist.
     * The UUID-based conflict detection does not see this, because R2 and R3 change different elements. Note that
     * {@code @parameterValues.1} still resolves, to the sensor: with an item that had one more parameter value, the replay would
     * not fail but change the wrong element.
     * (Checked on the initial BOM, vsum/target/test-classes/initialstate/karaceing.bom; not checked in the replayed VSUM.)
     */
    @RepeatedTest(30)
    void r2AndR3(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R2", "R3", true);
    }

    /**
     * R6 (ABS and brake over-travel switch) and R9 (over-travel sensor): both add sensors to the brake sensors.
     *
     * <p>Repeated, because the parallel replay is not deterministic: without isolation, the changes of both threads
     * interleave differently in every run (e.g. a lost update of the changed pin signal of R9, or the block of the integrated unit
     * of R6 missing in the simulation model). The failures of the parallel replay and the postconditions it violates are printed
     * for every repetition. The R6/R9 pair has conflicts, so nothing is asserted.
     */
    @RepeatedTest(30)
    void r6AndR9(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R6", "R9", false);
    }

    /**
     * R11 (thinner brake disc) and R12 (cross-drilled brake disc): the Design Engineer changes the height of the front disc body
     * (R11) and cuts holes of the same height from it (R12); both change the geometry, so both rewrite the mass, inertia and heat
     * capacity of the simulation and the mass of the BOM item of the disc. Repeated, because the parallel replay is not deterministic.
     */
    @RepeatedTest(30)
    void r11AndR12(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R11", "R12", false);
    }

    /**
     * Records both scenarios, prints their conflicts and the time of both runs, replayed without transaction manager once one after the
     * other and once in parallel. Example: {@code run(vsumFolder, "R1", "R7", false)} prints the reports of R1 and R7, their
     * conflicts and e.g. "Time R1 || R7...: sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param vsumFolder the folder for the VSUM copies (one per scenario and run)
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     * @param mayFail    whether the sequential replays may fail even without a reported conflict (a known failure, see the test): they are
     *                   reported, but not asserted
     */
    private static void run(Path vsumFolder, String nameA, String nameB, boolean mayFail) throws Exception {
        RecordingScenarioTest a = record(vsumFolder, nameA, test -> { });
        RecordingScenarioTest b = record(vsumFolder, nameB, test -> { });
      
        boolean conflicts = printConflicts(a, b);
        ReplayResult sequential = replay(vsumFolder, false, a, b);
        ReplayResult reversed = replay(vsumFolder, false, b, a);
        ReplayResult parallel = replay(vsumFolder, true, a, b);
        evaluate(nameA + " || " + nameB, nameA, nameB, conflicts, mayFail, sequential, reversed, parallel);
    }

    /**
     * Prints the time and the failed changes and violated postconditions of the three replays, and asserts that, without
     * conflicts, both sequential replays apply all changes and satisfy the postconditions of both scenarios. Used for the
     * replays with and without transaction manager ({@link RunParallelWithC2PL}, {@link RunParallelWithS2PL}).
     *
     * @param title      what was run, e.g. "R1 || R7"
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     * @param conflicts  whether the scenarios have conflicts (see {@link ConflictDetection#printConflicts})
     * @param mayFail    whether the sequential replays may fail even without conflicts (a known failure): reported, not asserted
     * @param sequential the replay in the order A, B
     * @param reversed   the replay in the order B, A
     * @param parallel   the replay in two threads
     */
    static void evaluate(String title, String nameA, String nameB, boolean conflicts, boolean mayFail, ReplayResult sequential,
            ReplayResult reversed, ReplayResult parallel) {
        printTimeComparison(title, sequential.millis(), parallel.millis());
        
        Function<ReplayResult, String> reportFailures = result -> "reports the following failures:\n"
            + result.failures().stream().map(failure -> {
                return "change" + failure.change().change() + "\n" 
                + "fails with " + failure.exception() + "\n";
            }).reduce("", (s1, s2) -> s1 + s2);
        Function<ReplayResult, String> reportViolations = result -> "violates the following postconditions:\n"
            + result.postconditionFailures().stream()
                .map(failure -> failure.scenario() + ": " + failure.error() + "\n")
                .reduce("", (s1, s2) -> s1 + s2);
       
        System.out.println("Applying changes in parallel " 
            + reportFailures.apply(parallel) 
            + reportViolations.apply(parallel));
        System.out.println("Applying changes in order " + nameA + "->" + nameB + " " 
            + reportFailures.apply(sequential) 
            + reportViolations.apply(sequential));
        System.out.println("Applying changes in order " + nameB + "->" + nameA + " " 
            + reportFailures.apply(reversed) 
            + reportViolations.apply(reversed));

        // without conflicts, the recorded changes must be applicable one after the other; with conflicts, a change may refer to
        // an element the other scenario changed (e.g. by its index in the model), so the sequential replay may fail as well;
        // the parallel replay may fail in both cases; likewise the postconditions of both scenarios must hold after a
        // sequential replay without conflicts
        assertAll(
            () -> assertTrue(conflicts || mayFail || sequential.failures().isEmpty(), () -> "In order " + nameA + "->" + nameB + " " + reportFailures.apply(sequential)),
            () -> assertTrue(conflicts || mayFail || sequential.postconditionFailures().isEmpty(), () -> "In order " + nameA + "->" + nameB + " " + reportViolations.apply(sequential)),
            () -> assertTrue(conflicts || mayFail || reversed.failures().isEmpty(), () -> "In order " + nameB + "->" + nameA + " " + reportFailures.apply(reversed)),
            () -> assertTrue(conflicts || mayFail || reversed.postconditionFailures().isEmpty(), () -> "In order " + nameB + "->" + nameA + " " + reportViolations.apply(reversed)));
    }
}
