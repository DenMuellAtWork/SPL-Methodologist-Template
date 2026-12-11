package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ConflictDetection.printConflicts;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.applyWithTransactionManager;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.record;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RunParallel.evaluate;

import java.nio.file.Path;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.ReplayResult;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.TransactionManagerIntegration.TransactionRecording;

/**
 * Records two report scenarios, prints which changes conflict (change the same existing element), and applies their
 * changes as transactions with the Transaction Manager on a fresh copy of the initial state, once with one thread (in both
 * orders) and once with two threads, to compare the times, the failed changes and the postconditions of the scenarios. See
 * {@link TransactionManagerIntegration} and {@link RunParallel}, which does the same without transaction manager.
 *
 * <p>The tests use the conservative two-phase locking protocol (C2PL), which applies the recorded changes of the reactions as
 * they are. In the parallel application every scenario is a chain: the commit (or abort) of a change submits the next change of
 * the same scenario, and the two chains do not wait for each other; only the locks of the scheduler order their transactions.
 * The results are written as CSV files ({@link ResultCsv}), as in {@link RunParallelWithS2PL}, with the prefix "c2pl-". No reactions run, so only the state postconditions of the scenarios are checked (values and elements of the models),
 * not the ones that depend on the reactions (notifications, correspondences); see
 * {@link tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest#STATE_POSTCONDITIONS}. The strict two-phase locking
 * protocol, which propagates the changes of the roles through the reactions, is used in {@link RunParallelWithS2PL}.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunParallelWithC2PL -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallelWithC2PL {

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
     * Records both scenarios, prints their conflicts, applies the transactions with the transaction manager once one after the
     * other (in both orders) and once in parallel, and reports and asserts the result like
     * {@link RunParallel#evaluate}. Example: {@code run(vsumFolder, "R1", "R7", false)} prints the reports of R1 and R7, their
     * conflicts and e.g. "Time R1 || R7 with transaction manager: sequential 900 ms, parallel 600 ms, saved 300 ms (33 %)".
     *
     * @param vsumFolder the folder for the VSUM copies (one per scenario and run)
     * @param nameA      the first scenario, e.g. "R1"
     * @param nameB      the second scenario, e.g. "R7"
     * @param mayFail    whether the sequential applications may fail even without a reported conflict (a known failure): reported,
     *                   but not asserted
     * @param run        the repetition of the test; the rows of the CSV files get it as {@code run}
     */
    private static void run(Path vsumFolder, String nameA, String nameB, boolean mayFail, int run) throws Exception {
        TransactionRecording a = record(vsumFolder, nameA);
        TransactionRecording b = record(vsumFolder, nameB);
        boolean conflicts = printConflicts(a.scenario(), b.scenario());
        ReplayResult sequential = applyWithTransactionManager(vsumFolder, false, a, b);
        ReplayResult reversed = applyWithTransactionManager(vsumFolder, false, b, a);
        ReplayResult parallel = applyWithTransactionManager(vsumFolder, true, a, b);
        // the results as CSV files (see ResultCsv), before the assertions of evaluate can fail the test
        String name = "c2pl-" + nameA + "-" + nameB;
        ResultCsv.write(name + "-sequential-" + nameA + "-" + nameB, run, sequential, a, b);
        ResultCsv.write(name + "-sequential-" + nameB + "-" + nameA, run, reversed, b, a);
        ResultCsv.write(name + "-parallel", run, parallel, a, b);
        ResultCsv.writeFailures(name + "-sequential-" + nameA + "-" + nameB, run, sequential, a, b);
        ResultCsv.writeFailures(name + "-sequential-" + nameB + "-" + nameA, run, reversed, b, a);
        ResultCsv.writeFailures(name + "-parallel", run, parallel, a, b);
        ResultCsv.writePostconditionFailures(name + "-sequential-" + nameA + "-" + nameB, run, sequential);
        ResultCsv.writePostconditionFailures(name + "-sequential-" + nameB + "-" + nameA, run, reversed);
        ResultCsv.writePostconditionFailures(name + "-parallel", run, parallel);
        ResultCsv.writeLocks(name + "-sequential-" + nameA + "-" + nameB, run, sequential);
        ResultCsv.writeLocks(name + "-sequential-" + nameB + "-" + nameA, run, reversed);
        ResultCsv.writeLocks(name + "-parallel", run, parallel);
        evaluate(nameA + " || " + nameB + " with transaction manager", nameA, nameB, conflicts, mayFail, sequential, reversed, parallel);
    }
}
