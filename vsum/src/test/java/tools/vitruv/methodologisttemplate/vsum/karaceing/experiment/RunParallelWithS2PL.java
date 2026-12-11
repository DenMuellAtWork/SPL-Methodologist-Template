package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RunParallel.evaluate;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.applyWithS2PL;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.record;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;

/**
 * Records two report scenarios, prints which changes conflict (change the same existing element), and applies the changes of
 * their roles as transactions with the Transaction Manager and its strict two-phase locking protocol (S2PL) on a fresh copy of
 * the initial state, once with one thread (in both orders) and once with two threads, to compare the times, the failed changes
 * and the postconditions of the scenarios. See {@link TransactionManagerIntegration}, {@link RunParallelWithC2PL}
 * (conservative protocol, C2PL) and {@link RunParallel} (without transaction manager).
 *
 * <p>The S2PL scheduler propagates every change of a role through the reactions of the VSUM, locking each propagation step. The
 * reactions run on the current state, so the positions in lists of the changes they make are valid (the C2PL scheduler applies
 * the recorded changes of the reactions with the positions of the recording VSUM), and the notifications and correspondences
 * are produced: all postconditions of the scenarios are checked, see
 * {@link tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest#POSTCONDITIONS}.
 *
 * <p>In the parallel application every scenario is a chain: the commit (or abort) of a change submits the next change of the same
 * scenario, and the two chains do not wait for each other; only the locks of the scheduler order their transactions. (The C2PL
 * variant applies the i-th changes of both scenarios together and waits for them before the next round.)
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunParallelWithS2PL -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallelWithS2PL {

    /** R1 (vented brake disc) and R7 (wear tracking): both change FrontBrakeDisk of the brake specification. */
    @RepeatedTest(30)
    void r1AndR7(@TempDir Path vsumFolder, RepetitionInfo repetition) throws Exception {
        run(vsumFolder, "R1", "R7", false, repetition.getCurrentRepetition());
    }

    /** R2 (two-piece caliper) and R3 (piston supplier change): both concern the front brake caliper. */
    @RepeatedTest(30)
    void r2AndR3(@TempDir Path vsumFolder, RepetitionInfo repetition) throws Exception {
        run(vsumFolder, "R2", "R3", false, repetition.getCurrentRepetition());
    }

    /**
     * R6 (ABS and brake over-travel switch) and R9 (over-travel sensor): both add sensors to the brake sensors. Repeated,
     * because the parallel application is not deterministic (see {@link RunParallel#r6AndR9}). The R6/R9 pair has
     * conflicts, so nothing is asserted.
     */
    @RepeatedTest(30)
    void r6AndR9(@TempDir Path vsumFolder, RepetitionInfo repetition) throws Exception {
        run(vsumFolder, "R6", "R9", false, repetition.getCurrentRepetition());
    }

    /**
     * R11 (thinner brake disc) and R12 (cross-drilled brake disc): both change the geometry of the front disc, so both rewrite the
     * mass, inertia and heat capacity of the simulation and the mass of the BOM item of the disc. Repeated, because the parallel
     * application is not deterministic (see {@link RunParallel#r11AndR12}).
     */
    @RepeatedTest(30)
    void r11AndR12(@TempDir Path vsumFolder, RepetitionInfo repetition) throws Exception {
        run(vsumFolder, "R11", "R12", false, repetition.getCurrentRepetition());
    }

    /**
     * Records both scenarios, prints their conflicts, applies the changes of their roles with the S2PL scheduler once one after the
     * other (in both orders) and once in parallel, and reports and asserts the result like {@link RunParallel#evaluate}. Example:
     * {@code run(vsumFolder, "R1", "R7", false)} prints the reports of R1 and R7, their conflicts and e.g. "Time R1 || R7 with S2PL:
     * sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param vsumFolder the folder for the VSUM copies (one per scenario and run)
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     * @param mayFail    whether the sequential applications may fail even without a reported conflict (a known failure): reported,
     *                   but not asserted
     * @param run        the repetition of the test (1 if it is not repeated); the rows of the CSV files get it as {@code run}
     */
    private static void run(Path vsumFolder, String nameA, String nameB, boolean mayFail, int run) throws Exception {
        TransactionRecording a = record(vsumFolder, nameA);
        TransactionRecording b = record(vsumFolder, nameB);
        boolean conflicts = printConflicts(a.scenario(), b.scenario());
        ReplayResult sequential = applyWithS2PL(vsumFolder, false, a, b);
        ReplayResult reversed = applyWithS2PL(vsumFolder, false, b, a);
        ReplayResult parallel = applyWithS2PL(vsumFolder, true, a, b);
        // the results as CSV files (see ResultCsv), before the assertions of evaluate can fail the test
        ResultCsv.write("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameA + "-" + nameB, run, sequential, a, b);
        ResultCsv.write("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameB + "-" + nameA, run, reversed, b, a);
        ResultCsv.write("s2pl-" + nameA + "-" + nameB + "-parallel", run, parallel, a, b);
        ResultCsv.writeFailures("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameA + "-" + nameB, run, sequential, a, b);
        ResultCsv.writeFailures("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameB + "-" + nameA, run, reversed, b, a);
        ResultCsv.writeFailures("s2pl-" + nameA + "-" + nameB + "-parallel", run, parallel, a, b);
        ResultCsv.writePostconditionFailures("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameA + "-" + nameB, run, sequential);
        ResultCsv.writePostconditionFailures("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameB + "-" + nameA, run, reversed);
        ResultCsv.writePostconditionFailures("s2pl-" + nameA + "-" + nameB + "-parallel", run, parallel);
        ResultCsv.writeLocks("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameA + "-" + nameB, run, sequential);
        ResultCsv.writeLocks("s2pl-" + nameA + "-" + nameB + "-sequential-" + nameB + "-" + nameA, run, reversed);
        ResultCsv.writeLocks("s2pl-" + nameA + "-" + nameB + "-parallel", run, parallel);
        Map<String, ReplayResult> states = new LinkedHashMap<>();
        states.put(nameA + "->" + nameB, sequential);
        states.put(nameB + "->" + nameA, reversed);
        states.put(nameA + "||" + nameB, parallel);
        ResultCsv.writeStates("s2pl-" + nameA + "-" + nameB, run, states);
        evaluate(nameA + " || " + nameB + " with S2PL", nameA, nameB, conflicts, mayFail, sequential, reversed, parallel);
    }
}
