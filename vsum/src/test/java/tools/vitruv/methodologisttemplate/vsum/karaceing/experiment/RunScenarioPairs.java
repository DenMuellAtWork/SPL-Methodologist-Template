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
 * The scenario pairs of the experiment and its step 1 for each pair: both scenarios are recorded, each alone on its own
 * copy of the initial state; their eChange graphs are printed and written to vsum/target/graphs (see
 * {@link EChangeGraphExporter}) and their eChange conflicts printed (see {@link ConflictDetection}). Then
 * {@link #runTogether} runs both on one VSUM: step 2 in {@link RunParallelWithoutTransactionManager}, step 3 in
 * {@link RunParallelWithTransactionManager}.
 */
public abstract class RunScenarioPairs {

    /** R1 (vented brake disc) and R7 (wear tracking): both change FrontBrakeDisk of the brake specification. */
    @Test
    void r1AndR7(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R1", "R7");
    }

    /** R2 (two-piece caliper) and R3 (piston supplier change): both concern the front brake caliper. */
    @Test
    void r2AndR3(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R2", "R3");
    }

    /** R6 (ABS and brake over-travel switch) and R9 (over-travel sensor): both add sensors to the brake sensors. */
    @Test
    void r6AndR9(@TempDir Path vsumFolder) throws Exception {
        run(vsumFolder, "R6", "R9");
    }

    /**
     * Runs both recorded scenarios on one VSUM, once one after the other and once in parallel, and prints what happened to
     * the conflict locations.
     *
     * @param vsumFolder the folder for the VSUM copies (one per run)
     * @param a          the first recorded scenario, e.g. R1
     * @param b          the second recorded scenario, e.g. R7
     * @param conflict   the conflict locations of a and b; receives their values in the runs
     */
    protected abstract void runTogether(Path vsumFolder, RecordingScenarioTest a, RecordingScenarioTest b, Conflict conflict)
            throws Exception;

    /** Step 1 for the scenarios nameA and nameB, e.g. "R1" and "R7", then {@link #runTogether}. */
    private void run(Path vsumFolder, String nameA, String nameB) throws Exception {
        RecordingScenarioTest a = record(vsumFolder, nameA);
        RecordingScenarioTest b = record(vsumFolder, nameB);
        EChangeGraphPrinter.printCommitTable(a.eChangeGraph());
        EChangeGraphPrinter.printCommitTable(b.eChangeGraph());
        List<EChangeConflict> conflicts = ConflictDetection.find(a.eChangeGraph(), b.eChangeGraph());
        ConflictDetection.print(a.eChangeGraph(), b.eChangeGraph(), conflicts);
        EChangeGraphExporter.write(a.eChangeGraph(), b.eChangeGraph(), conflicts);
        runTogether(vsumFolder, a, b, Conflict.of(nameA + " and " + nameB, conflicts));
    }
}
