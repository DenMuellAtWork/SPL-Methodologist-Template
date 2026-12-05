package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.GraphvizExporter.Mode;

/**
 * The causality part of the output of an experiment with two scenarios: per scenario a table of its commits and their
 * reactions, the eChange conflicts of both with their causal paths, and the files of the causal graph in
 * {@link #OUTPUT_FOLDER}, each rendered to .svg and .pdf if Graphviz is installed:
 * <ul>
 * <li>R1_R7.dot: the conflicts and their causes, other eChanges summarized ({@link Mode#CONFLICTS}),</li>
 * <li>R1_R7_full.dot: all eChanges ({@link Mode#FULL}),</li>
 * <li>R1_R7.csv: all eChanges as table.</li>
 * </ul>
 */
public final class CausalityReport {

    /** The folder of the files, relative to the module: vsum/target/causality (not deleted after the test). */
    public static final Path OUTPUT_FOLDER = Path.of("target", "causality");

    /** Only static methods. */
    private CausalityReport() {
    }

    /** Prints the tables and conflicts of both scenarios and writes the graph files. */
    public static void print(CausalGraph a, CausalGraph b) throws IOException {
        printCommitTable(a);
        printCommitTable(b);
        List<Conflict> conflicts = EChangeConflicts.find(a, b);
        EChangeConflicts.print(a, b, conflicts);

        String name = a.scenario() + "_" + b.scenario();
        writeGraph(OUTPUT_FOLDER.resolve(name + ".dot"), a, b, conflicts, Mode.CONFLICTS);
        writeGraph(OUTPUT_FOLDER.resolve(name + "_full.dot"), a, b, conflicts, Mode.FULL);
        CsvExporter.write(OUTPUT_FOLDER.resolve(name + ".csv"), a, b, conflicts);
        System.out.println("eChanges as table: " + OUTPUT_FOLDER.resolve(name + ".csv").toAbsolutePath());
    }

    /** Writes the graph in the mode and renders it, e.g. "Causal graph of R1 and R7 (FULL): .../R1_R7_full.dot". */
    private static void writeGraph(Path dot, CausalGraph a, CausalGraph b, List<Conflict> conflicts, Mode mode) throws IOException {
        GraphvizExporter.write(dot, a, b, conflicts, mode);
        System.out.println("Causal graph of " + a.scenario() + " and " + b.scenario() + " (" + mode + "): " + dot.toAbsolutePath());
        render(dot, "svg");
        render(dot, "pdf");
    }

    /**
     * Prints per commit how many eChanges the role made, how many reactions fired and changed something, how many eChanges
     * they made, the longest chain of reactions and the models they changed. Example:
     * <pre>
     * Causality of R1
     *   commit  role eChanges  reactions fired  with change  reaction eChanges  depth  models changed by reactions
     *   2                   1                3            1                  1      1  karaceing.bom
     * </pre>
     */
    public static void printCommitTable(CausalGraph graph) {
        String format = "  %-6s %14s %16s %12s %18s %6s  %s%n";
        StringBuilder out = new StringBuilder("\nCausality of " + graph.scenario() + "\n");
        out.append(String.format(format, "commit", "role eChanges", "reactions fired", "with change", "reaction eChanges", "depth",
                "models changed by reactions"));
        int[] total = new int[4];
        for (Commit commit : graph.commits()) {
            int[] row = { commit.roleChanges().size(), commit.executions().size(),
                    (int) commit.executions().stream().filter(execution -> !execution.effects().isEmpty()).count(),
                    (int) commit.nodes().filter(node -> node.depth() > 0).count() };
            String models = commit.nodes().filter(node -> node.depth() > 0).map(ChangeNode::model).distinct().sorted()
                    .collect(Collectors.joining(", "));
            out.append(String.format(format, commit.number(), row[0], row[1], row[2], row[3], commit.depth(),
                    models.isEmpty() ? "-" : models));
            for (int i = 0; i < total.length; i++) {
                total[i] += row[i];
            }
        }
        out.append(String.format(format, "total", total[0], total[1], total[2], total[3], "", ""));
        System.out.print(out);
    }

    /** Renders the DOT file with Graphviz, e.g. R1_R7.dot to R1_R7.svg; prints a hint if Graphviz is not installed. */
    private static void render(Path dot, String format) {
        Path output = dot.resolveSibling(dot.getFileName().toString().replaceFirst("\\.dot$", "." + format));
        try {
            Process process = new ProcessBuilder("dot", "-T" + format, dot.toString(), "-o", output.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) {
                System.out.println("  rendered: " + output.toAbsolutePath());
            } else {
                process.destroy();
                System.out.println("  could not render " + output + " (dot failed or timed out)");
            }
        } catch (IOException e) {
            System.out.println("  Graphviz (dot) not found; render with: dot -T" + format + " " + dot + " -o " + output);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
