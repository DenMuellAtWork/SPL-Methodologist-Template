package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.uuidText;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ReactionExecution;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ConflictDetection.EChangeConflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ConflictDetection.Kind;

/**
 * Writes the eChange graphs of two scenarios as Graphviz DOT and their eChanges as CSV.
 *
 * <p>Files in {@link #OUTPUT_FOLDER}, e.g. for R6 and R9: R6_R9.dot (conflicts and their causes, other eChanges
 * summarized), R6_R9_full.dot (all eChanges) and R6_R9.csv (one row per eChange); the .dot files are rendered to .svg
 * and .pdf if Graphviz is installed. In the graphs, from left to right: commit -> eChange of the role -> reaction ->
 * eChanges of the reaction -> ...; eChanges are colored by model, conflicts are red lines (solid: same feature, dashed:
 * same element, other feature).
 */
public final class EChangeGraphExporter {

    /** vsum/target/graphs (not deleted after the test). */
    public static final Path OUTPUT_FOLDER = Path.of("target", "graphs");
    /** Fill colors of the models, assigned in alphabetical order of the models (repeated if there are more models). */
    private static final String[] MODEL_COLORS = { "#a6cee3", "#b2df8a", "#fdbf6f", "#cab2d6", "#fb9a99", "#ffff99",
            "#8dd3c7", "#fccde5", "#d9d9d9", "#bc80bd", "#ccebc5", "#ffed6f" };
    private static final String CONFLICT_COLOR = "#d62728";
    /** Lines of node labels are wrapped after about this many characters. */
    private static final int LINE_LENGTH = 38;
    /**
     * Of a reaction with more eChanges, the summarized graph only shows those that conflict or trigger a reaction that
     * made eChanges.
     */
    private static final int MAX_EFFECTS = 6;

    /** The DOT text being built. */
    private final StringBuilder dot = new StringBuilder();
    /** Per model, e.g. "des.brakesystem", its fill color. */
    private final Map<String, String> modelColors = new LinkedHashMap<>();
    /** The eChanges that are part of a conflict (by identity, see {@link ChangeNode}). */
    private final Set<ChangeNode> conflicting = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Whether all eChanges are shown (full graph) or only the conflicts and their causes (summarized graph). */
    private final boolean full;

    /**
     * Creates an exporter for one graph.
     *
     * @param full true for the full graph, false for the summarized one
     */
    private EChangeGraphExporter(boolean full) {
        this.full = full;
    }

    /**
     * Writes and renders both graphs of two scenarios and writes their CSV.
     *
     * <p>Example for R6 and R9: target/graphs/R6_R9.dot, R6_R9_full.dot (each also as .svg and .pdf) and R6_R9.csv.
     *
     * @param a         the eChange graph of the first scenario, e.g. of R6; drawn at the top
     * @param b         the eChange graph of the second scenario, e.g. of R9
     * @param conflicts the eChange conflicts between a and b
     * @throws IOException if a file cannot be written
     */
    public static void write(EChangeGraph a, EChangeGraph b, List<EChangeConflict> conflicts) throws IOException {
        String name = a.scenario() + "_" + b.scenario();
        for (boolean full : new boolean[] { false, true }) {
            Path file = OUTPUT_FOLDER.resolve(name + (full ? "_full" : "") + ".dot");
            writeFile(file, new EChangeGraphExporter(full).toDot(a, b, conflicts));
            System.out.println("eChange graph of " + a.scenario() + " and " + b.scenario() + (full ? " (all eChanges)" : "") + ": "
                    + file.toAbsolutePath());
            render(file, "svg");
            render(file, "pdf");
        }
        Path csv = OUTPUT_FOLDER.resolve(name + ".csv");
        List<String> rows = new ArrayList<>(List.of("id,scenario,commit,origin,depth,reaction,trigger,model,uuid,element,feature,conflicts,text"));
        Stream.of(a, b).flatMap(EChangeGraph::nodes).forEach(node -> rows.add(csvRow(node, conflicts)));
        writeFile(csv, String.join("\n", rows) + "\n");
        System.out.println("eChanges as table: " + csv.toAbsolutePath());
    }

    /**
     * Writes the text to the file and creates its folders if needed.
     *
     * @param file    e.g. target/graphs/R6_R9.dot
     * @param content the text of the file
     * @throws IOException if the file cannot be written
     */
    public static void writeFile(Path file, String content) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, content);
    }

    /**
     * Renders a DOT file with Graphviz to a file of the format next to it, e.g. R6_R9.dot to R6_R9.svg.
     *
     * <p>Runs the external program {@code dot}, which must be on the PATH. If it is not installed, only a hint how to
     * render the file by hand is printed; the test does not fail.
     *
     * @param dot    the DOT file, e.g. target/graphs/R6_R9.dot
     * @param format the output format of Graphviz, e.g. "svg" or "pdf"
     */
    public static void render(Path dot, String format) {
        Path output = dot.resolveSibling(dot.getFileName().toString().replaceFirst("\\.dot$", "." + format));
        try {
            // the output of dot is discarded, it could otherwise fill the pipe buffer and block the process
            Process process = new ProcessBuilder("dot", "-T" + format, dot.toString(), "-o", output.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            // large graphs can take long; after 60 s the process is stopped so that the test does not hang
            boolean done = process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0;
            if (!done) {
                process.destroy();
            }
            System.out.println(done ? "  rendered: " + output.toAbsolutePath() : "  could not render " + output + " (dot failed or timed out)");
        } catch (IOException e) {
            // start() throws if the program dot is not found, i.e. Graphviz is not installed
            System.out.println("  Graphviz (dot) not found; render with: dot -T" + format + " " + dot + " -o " + output);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Returns the CSV row of an eChange.
     *
     * <p>The column conflicts lists the IDs of the conflicting eChanges of the other scenario, separated by spaces.
     *
     * @param node      the eChange
     * @param conflicts the eChange conflicts of both scenarios
     */
    private static String csvRow(ChangeNode node, List<EChangeConflict> conflicts) {
        String conflictsWith = conflicts.stream()
                .flatMap(c -> c.a() == node ? Stream.of(c.b()) : c.b() == node ? Stream.of(c.a()) : Stream.empty())
                .map(ChangeNode::id).collect(Collectors.joining(" "));
        return Stream.of(node.id(), node.commit().scenario(), String.valueOf(node.commit().number()), node.origin().name(),
                String.valueOf(node.depth()), node.cause() == null ? "" : node.cause().reaction(),
                node.cause() == null ? "" : node.cause().trigger().id(), node.model(), node.element() == null ? "" : uuidText(node.element()),
                node.elementName(), node.feature() == null ? "" : node.feature(), conflictsWith, node.text())
                // CSV (RFC 4180): a value with a comma, quote or line break is put in quotes, its quotes are doubled
                .map(value -> value.matches("(?s).*[,\"\n].*") ? '"' + value.replace("\"", "\"\"") + '"' : value)
                .collect(Collectors.joining(","));
    }

    // ------------------------------------------------------------------ DOT

    /**
     * Returns the DOT text of the graph of both scenarios.
     *
     * <p>Order: graph attributes, the cluster of each scenario, the commits on one rank, the conflict lines, the legend.
     *
     * @param a         the eChange graph of the first scenario, e.g. of R6; drawn at the top
     * @param b         the eChange graph of the second scenario, e.g. of R9
     * @param conflicts the eChange conflicts between a and b
     */
    private String toDot(EChangeGraph a, EChangeGraph b, List<EChangeConflict> conflicts) {
        conflicts.forEach(conflict -> conflicting.addAll(List.of(conflict.a(), conflict.b())));
        // sorted, so that a model has the same color in every graph with the same models
        Stream.of(a, b).flatMap(EChangeGraph::nodes).map(ChangeNode::model).distinct().sorted()
                .forEach(model -> modelColors.put(model, MODEL_COLORS[modelColors.size() % MODEL_COLORS.length]));
        // ordering=out: the out-edges of a node keep the order in which they are declared (see appendScenario)
        dot.append("digraph eChanges {\n")
                .append("  graph [rankdir=LR, ordering=out, newrank=true, nodesep=0.12, ranksep=0.3, fontname=\"Helvetica\", fontsize=12,")
                .append(" labelloc=t, label=\"eChange graph of ").append(a.scenario()).append(" and ").append(b.scenario())
                .append(full ? " (all eChanges)" : " (conflicts and their causes)").append("\"];\n")
                .append("  node [shape=box, style=\"rounded,filled\", fillcolor=white, color=\"#555555\", penwidth=0.8,")
                .append(" fontname=\"Helvetica\", fontsize=9, margin=\"0.08,0.03\", height=0.25];\n")
                .append("  edge [color=\"#777777\", arrowsize=0.5, penwidth=0.8];\n");
        appendScenario(b); // Graphviz places the cluster declared last at the top: a above b
        appendScenario(a);
        // all commits on the first rank (newrank=true allows rank=same across clusters), in the order of a and b; the
        // invisible edges fix this order: with rankdir=LR the tail of an edge is placed below its head, so the edges
        // run from the last commit to the first one
        List<String> commits = Stream.of(a, b).flatMap(graph -> graph.commits().stream()).map(commit -> quote(commit.id())).toList();
        if (!commits.isEmpty()) {
            dot.append("  { rank=same; ").append(String.join("; ", commits)).append(" }\n");
        }
        if (commits.size() > 1) {
            dot.append("  ").append(String.join(" -> ", commits.reversed())).append(" [style=invis];\n");
        }
        // constraint=false: the conflict lines connect the two clusters, they must not change the layout
        for (EChangeConflict conflict : conflicts) {
            dot.append("  ").append(quote(conflict.a().id())).append(" -> ").append(quote(conflict.b().id()))
                    .append(" [dir=none, constraint=false, color=\"").append(CONFLICT_COLOR).append("\", penwidth=1.4")
                    .append(conflict.kind() == Kind.SAME_FEATURE ? "" : ", style=dashed").append("];\n");
        }
        appendLegend();
        return dot.append("}\n").toString();
    }

    /**
     * Appends the scenario as cluster, with its commits one below the other and their eChanges and reactions.
     *
     * <p>With ordering=out and rankdir=LR, Graphviz places the edge declared first at the bottom. So the edges of a
     * node are declared in reverse order: the eChanges appear from top to bottom in their order, the
     * "+ n further eChanges" summary (declared first) at the bottom.
     *
     * @param graph the eChange graph of one scenario
     */
    private void appendScenario(EChangeGraph graph) {
        dot.append("  subgraph ").append(quote("cluster_" + graph.scenario())).append(" {\n")
                .append("    label=").append(quote(graph.scenario())).append("; style=rounded; color=\"#bbbbbb\"; fontsize=14;\n");
        for (Commit commit : graph.commits()) {
            String models = commit.roleChanges().stream().map(ChangeNode::model).distinct().sorted().collect(Collectors.joining(", "));
            dot.append("    ").append(quote(commit.id())).append(" [shape=box, style=filled, fillcolor=\"#333333\", fontcolor=white,")
                    .append(" label=").append(quote("commit " + commit.number() + (models.isEmpty() ? "" : "\n" + models))).append("];\n");
            List<ChangeNode> shown = commit.roleChanges().stream().filter(role -> isShown(commit, role)).toList();
            // declared first, so placed at the bottom
            appendHidden(commit.id(), commit.id() + ".hidden", commit.roleChanges().size() - shown.size(), "of the role", null);
            // eChanges no reaction can be assigned to, dotted, below those of the role
            for (ChangeNode unknown : commit.unknownChanges().reversed()) {
                appendNode(unknown);
                appendEdge(commit.id(), unknown.id(), "style=dotted");
                appendReactions(commit, unknown);
            }
            for (ChangeNode role : shown.reversed()) {
                appendNode(role);
                appendEdge(commit.id(), role.id(), null);
                appendReactions(commit, role);
            }
        }
        dot.append("  }\n");
    }

    /**
     * Returns whether the eChange is drawn.
     *
     * <p>The full graph draws every eChange. The summarized graph draws it only if it conflicts or triggered a reaction
     * that made eChanges (so it is a cause of the following eChanges); the others are counted in
     * "+ n further eChanges".
     *
     * @param commit the commit of the eChange
     * @param node   the eChange
     */
    private boolean isShown(Commit commit, ChangeNode node) {
        return full || conflicting.contains(node) || commit.executionsTriggeredBy(node).stream().anyMatch(x -> !x.effects().isEmpty());
    }

    /**
     * Appends the reactions fired on the trigger with the eChanges they made.
     *
     * <p>Reactions without eChanges are left out; the reactions of the shown eChanges are appended recursively. As in
     * {@link #appendScenario}, edges are declared in reverse order. In the summarized graph a reaction with more than
     * {@link #MAX_EFFECTS} eChanges only shows those that are {@link #isShown}.
     *
     * @param commit  the commit of the trigger
     * @param trigger the eChange the reactions fired on
     */
    private void appendReactions(Commit commit, ChangeNode trigger) {
        for (ReactionExecution execution : commit.executionsTriggeredBy(trigger).reversed()) {
            if (execution.effects().isEmpty()) {
                continue;
            }
            // "::" followed by a space, so that long reaction names can be wrapped there
            dot.append("    ").append(quote(execution.id())).append(" [shape=ellipse, style=filled, fillcolor=\"#f4f4f4\",")
                    .append(" fontsize=8, label=").append(quote(wrap(execution.reaction().replace("::", ":: ")))).append("];\n");
            appendEdge(trigger.id(), execution.id(), null);
            List<ChangeNode> shown = full || execution.effects().size() <= MAX_EFFECTS ? execution.effects()
                    : execution.effects().stream().filter(effect -> isShown(commit, effect)).toList();
            // the summary names the models of the hidden eChanges and has the color of the model of the first eChange
            String models = execution.effects().stream().filter(effect -> !shown.contains(effect)).map(ChangeNode::model)
                    .distinct().sorted().collect(Collectors.joining(", "));
            appendHidden(execution.id(), execution.id() + ".hidden", execution.effects().size() - shown.size(), "(" + models + ")",
                    modelColors.get(execution.effects().get(0).model()));
            for (ChangeNode effect : shown.reversed()) {
                appendNode(effect);
                appendEdge(execution.id(), effect.id(), null);
                appendReactions(commit, effect);
            }
        }
    }

    /**
     * Appends a dashed node "+ n further eChanges" for the eChanges that are not shown, if there are any.
     *
     * @param parent the ID of the node it hangs on, e.g. "R6.c2" (commit) or "R6.c2.x3" (reaction execution)
     * @param id     the ID of the new node, e.g. "R6.c2.hidden"
     * @param hidden the number of eChanges not shown; nothing is appended if 0
     * @param detail the second line, e.g. "of the role" or "(karaceing.bom)"
     * @param color  the fill color, e.g. the color of a model; null for no fill
     */
    private void appendHidden(String parent, String id, int hidden, String detail, String color) {
        if (hidden <= 0) {
            return;
        }
        dot.append("    ").append(quote(id)).append(color == null ? " [style=\"rounded,dashed\", fontcolor=\"#777777\""
                : " [style=\"rounded,dashed,filled\", fillcolor=\"" + color + "\"").append(", label=")
                .append(quote("+ " + hidden + " further eChange" + (hidden == 1 ? "" : "s") + "\n" + detail)).append("];\n");
        appendEdge(parent, id, "style=dashed");
    }

    /**
     * Appends an eChange as node colored by its model.
     *
     * <p>A conflicting eChange gets a red border; the tooltip shows the UUID and the path (see {@link EChangeGraph#path}).
     *
     * @param node the eChange
     */
    private void appendNode(ChangeNode node) {
        String tooltip = (node.element() == null ? "" : "UUID " + uuidText(node.element()) + "\n") + EChangeGraph.path(node);
        dot.append("    ").append(quote(node.id())).append(" [fillcolor=\"").append(modelColors.get(node.model())).append('"')
                .append(conflicting.contains(node) ? ", color=\"" + CONFLICT_COLOR + "\", penwidth=2" : "")
                .append(", label=").append(quote(wrap(node.text()))).append(", tooltip=").append(quote(tooltip)).append("];\n");
    }

    /**
     * Appends an edge between two nodes.
     *
     * @param from       the ID of the tail node, e.g. "R6.c2"
     * @param to         the ID of the head node, e.g. "R6.c2.n1"
     * @param attributes e.g. "style=dashed"; null for none
     */
    private void appendEdge(String from, String to, String attributes) {
        dot.append("    ").append(quote(from)).append(" -> ").append(quote(to))
                .append(attributes == null ? "" : " [" + attributes + "]").append(";\n");
    }

    /** Appends the legend: the color of every model and the two kinds of conflict lines. */
    private void appendLegend() {
        StringBuilder rows = new StringBuilder("<tr><td colspan=\"2\"><b>Legend</b></td></tr>");
        modelColors.forEach((model, color) -> rows.append("<tr><td bgcolor=\"").append(color)
                .append("\" width=\"16\"></td><td align=\"left\">").append(model).append("</td></tr>"));
        rows.append("<tr><td><font color=\"").append(CONFLICT_COLOR).append("\"><b>&#8212;&#8212;</b></font></td><td align=\"left\">conflict: same feature</td></tr>")
                .append("<tr><td><font color=\"").append(CONFLICT_COLOR).append("\">- -</font></td><td align=\"left\">conflict: same element</td></tr>");
        dot.append("  legend [shape=plaintext, style=\"\", label=<<table border=\"0\" cellborder=\"1\" cellspacing=\"0\" cellpadding=\"3\">")
                .append(rows).append("</table>>];\n");
    }

    /**
     * Wraps the text into lines at spaces, so that no line is much longer than {@link #LINE_LENGTH}.
     *
     * <p>A word that does not fit on the current line starts a new one; a single word longer than {@link #LINE_LENGTH}
     * stays unbroken on its own line.
     *
     * @param text e.g. "Changed FrontBrakeDisk ventilated false to true"
     */
    public static String wrap(String text) {
        StringBuilder wrapped = new StringBuilder();
        int lineLength = 0;
        for (String word : text.split(" ")) {
            if (lineLength > 0) {
                boolean newLine = lineLength + word.length() > LINE_LENGTH;
                wrapped.append(newLine ? '\n' : ' ');
                lineLength = newLine ? 0 : lineLength + 1;
            }
            wrapped.append(word);
            lineLength += word.length();
        }
        return wrapped.toString();
    }

    /**
     * Returns the text as quoted DOT string; line breaks become \n, which Graphviz draws as centered line breaks.
     *
     * @param text e.g. "R6.c2.n1" or a label
     */
    private static String quote(String text) {
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
    }
}
