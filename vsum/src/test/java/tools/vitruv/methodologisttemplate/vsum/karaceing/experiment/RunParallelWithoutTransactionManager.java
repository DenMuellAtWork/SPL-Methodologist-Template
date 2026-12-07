package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ScenarioRunner.replay;

import java.nio.file.Path;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.ValuePrinter;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.RecordingScenarioTest;

/**
 * Runs steps 1 and 2 of the experiment, without transaction manager.
 *
 * <p>Step 1 (each scenario alone, conflicts) is {@link RunScenarioPairs}. Step 2 replays the recordings on a fresh copy of
 * the initial state, once one after the other and once in two threads (the reactions run again), and prints the history
 * of every conflict location in the parallel run - which scenario, commit, reaction and eChange set which value in which
 * order - and the final values of both runs. Step 3, with transaction manager, is
 * {@link RunParallelWithTransactionManager}.
 *
 * <p>Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunParallelWithoutTransactionManager -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallelWithoutTransactionManager extends RunScenarioPairs {

    /**
     * Runs step 2: replays a and b one after the other and in parallel, then prints the history and the final values.
     *
     * @param vsumFolder the folder for the VSUM copies (vsumFolder/sequential and vsumFolder/parallel)
     * @param a          the first recorded scenario, e.g. R1
     * @param b          the second recorded scenario, e.g. R7
     * @param conflict   the conflict locations of a and b; receives their values in both runs
     */
    @Override
    protected void runTogether(Path vsumFolder, RecordingScenarioTest a, RecordingScenarioTest b, Conflict conflict) throws Exception {
        replay(vsumFolder, false, a, b, conflict);
        replay(vsumFolder, true, a, b, conflict);
        // the history of the parallel run only: there the commits of a and b are interleaved
        ValuePrinter.printHistory(conflict, "parallel");
        ValuePrinter.printFinalValues(conflict);
    }
}
