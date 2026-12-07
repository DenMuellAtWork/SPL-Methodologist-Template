package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ScenarioRunner.record;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraphExporter;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraphPrinter;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ConflictDetection;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ConflictDetection.EChangeConflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.RecordingScenarioTest;

/**
 * Holds the scenario pairs of the experiment and runs step 1 for each pair.
 *
 * <p>Step 1: both scenarios are recorded, each alone on its own copy of the initial state; their eChange graphs are printed
 * and written to vsum/target/graphs (see {@link EChangeGraphExporter}) and their eChange conflicts printed (see
 * {@link ConflictDetection}). Then {@link #runTogether} runs both on one VSUM: step 2 in
 * {@link RunParallelWithoutTransactionManager}, step 3 in {@link RunParallelWithTransactionManager} (template method).
 * The test methods are inherited by these subclasses, so a single pair is run with e.g.
 * -Dtest='RunParallelWithTransactionManager#r1AndR7'.
 */
public abstract class RunScenarioPairs {

    /**
     * Runs R1 (vented brake disc) and R7 (wear tracking): both change FrontBrakeDisk of the brake specification.
     *
     * @param vsumFolder the folder for the VSUM copies, a fresh JUnit temporary folder
     */
    @Test
    void r1AndR7(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R1", "R7");
    }

    /**
     * Runs R2 (two-piece caliper) and R3 (piston supplier change): both concern the front brake caliper.
     *
     * @param vsumFolder the folder for the VSUM copies, a fresh JUnit temporary folder
     */
    @Test
    void r2AndR3(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R2", "R3");
    }

    /**
     * Runs R6 (ABS and brake over-travel switch) and R9 (over-travel sensor): both add sensors to the brake sensors.
     *
     * @param vsumFolder the folder for the VSUM copies, a fresh JUnit temporary folder
     */
    @Test
    void r6AndR9(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R6", "R9");
    }

    /**
     * Runs both recorded scenarios together on one VSUM (step 2 or 3 of the experiment).
     *
     * <p>Each run uses a fresh copy of the initial state; the values of the conflict locations in the runs are collected in
     * conflict and printed.
     *
     * @param vsumFolder the folder for the VSUM copies (one per run)
     * @param a          the first recorded scenario, e.g. R1
     * @param b          the second recorded scenario, e.g. R7
     * @param conflict   the conflict locations of a and b; receives their values in the runs
     */
    protected abstract void runTogether(Path vsumFolder, RecordingScenarioTest a, RecordingScenarioTest b, Conflict conflict)
            throws Exception;

    /**
     * Runs step 1 for two scenarios and then {@link #runTogether}.
     *
     * @param vsumFolder the folder for the VSUM copies
     * @param nameA      the name of the first scenario, e.g. "R1"
     * @param nameB      the name of the second scenario, e.g. "R7"
     */
    private void run(Path vsumFolder, String nameA, String nameB) throws Exception {
        // step 1: each scenario alone, in vsumFolder/R1 and vsumFolder/R7
        RecordingScenarioTest a = record(vsumFolder, nameA);
        RecordingScenarioTest b = record(vsumFolder, nameB);
        EChangeGraphPrinter.printCommitTable(a.eChangeGraph());
        EChangeGraphPrinter.printCommitTable(b.eChangeGraph());
        List<EChangeConflict> conflicts = ConflictDetection.find(a.eChangeGraph(), b.eChangeGraph());
        ConflictDetection.print(a.eChangeGraph(), b.eChangeGraph(), conflicts);
        EChangeGraphExporter.write(a.eChangeGraph(), b.eChangeGraph(), conflicts);
        // step 2 or 3, depending on the subclass (template method)
        runTogether(vsumFolder, a, b, Conflict.of(nameA + " and " + nameB, conflicts));
    }
}
