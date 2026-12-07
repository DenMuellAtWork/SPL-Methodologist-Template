package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.TransactionManagerIntegration.applyWithTransactionManager;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.printTimeComparison;

import java.nio.file.Path;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.ValuePrinter;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.RecordingScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.TransactionManagerIntegration;

/**
 * Steps 1 and 3 of the experiment, with transaction manager. Step 1 (each scenario alone, conflicts) is
 * {@link RunScenarioPairs}. Step 3 applies the recorded changes as transactions with the Transaction Manager on a fresh
 * copy of the initial state, once with one thread and once with two threads (see {@link TransactionManagerIntegration}),
 * and prints the final values of the conflict locations of both runs and the times. Each run is drawn as graph, e.g.
 * vsum/target/graphs/R6_R9_tm-sequential.svg: its transactions per round, which were blocked or aborted (with the failed
 * eChange and the rollback) and the values of the conflict locations after every round.
 * Step 2, without transaction manager, is {@link RunParallelWithoutTransactionManager}.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=RunParallelWithTransactionManager -Dsurefire.failIfNoSpecifiedTests=false
 */
public class RunParallelWithTransactionManager extends RunScenarioPairs {

    /** Step 3: applies a and b with the transaction manager with one and with two threads, prints the final values and times. */
    @Override
    protected void runTogether(Path vsumFolder, RecordingScenarioTest a, RecordingScenarioTest b, Conflict conflict) throws Exception {
        long sequential = applyWithTransactionManager(vsumFolder, false, a, b, conflict);
        long parallel = applyWithTransactionManager(vsumFolder, true, a, b, conflict);
        ValuePrinter.printFinalValues(conflict);
        printTimeComparison(a.name() + " || " + b.name() + " with transaction manager", sequential, parallel);
    }
}
