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
 * Writes the eChange graphs of two scenarios to {@link #OUTPUT_FOLDER}: R1_R7.dot (conflicts and their causes, other
 * eChanges summarized), R1_R7_full.dot (all eChanges) and R1_R7.csv (one row per eChange); the .dot files are rendered to
 * .svg and .pdf if Graphviz is installed. In the graphs, from left to right: commit -> eChange of the role -> reaction ->
 * eChanges of the reaction -> ...; eChanges are colored by model, conflicts are red lines (dashed: other feature).
 */
public final class EChangeGraphExporter {

    /** vsum/target/graphs (not deleted after the test). */
    public static final Path OUTPUT_FOLDER = Path.of("target", "graphs");
    private static final String[] MODEL_COLORS = { "#a6cee3", "#b2df8a", "#fdbf6f", "#cab2d6", "#fb9a99", "#ffff99",
            "#8dd3c7", "#fccde5", "#d9d9d9", "#bc80bd", "#ccebc5", "#ffed6f" };
    private static final String CONFLICT_COLOR = "#d62728";
    private static final int LINE_LENGTH = 38;
    /** Of a reaction with more eChanges, the summarized graph only shows those that conflict or trigger further reactions. */
    private static final int MAX_EFFECTS = 6;

    private final StringBuilder dot = new StringBuilder();
    private final Map<String, String> modelColors = new LinkedHashMap<>();
    private final Set<ChangeNode> conflicting = Collections.newSetFromMap(new IdentityHashMap<>());
    private final boolean full;

    private EChangeGraphExporter(boolean full) {
        this.full = full;
    }

    /** Writes and renders both graphs and writes the CSV, e.g. target/graphs/R1_R7.dot, R1_R7_full.dot, R1_R7.csv. */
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

    public static void writeFile(Path file, String content) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, content);
    }

    /** Renders the DOT file with Graphviz, e.g. R1_R7.dot to R1_R7.svg; prints a hint if Graphviz is not installed. */
    public static void render(Path dot, String format) {
        Path output = dot.resolveSibling(dot.getFileName().toString().replaceFirst("\\.dot$", "." + format));
        try {
            Process process = new ProcessBuilder("dot", "-T" + format, dot.toString(), "-o", output.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            boolean done = process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0;
            if (!done) {
                process.destroy();
            }
            System.out.println(done ? "  rendered: " + output.toAbsolutePath() : "  could not render " + output + " (dot failed or timed out)");
        } catch (IOException e) {
            System.out.println("  Graphviz (dot) not found; render with: dot -T" + format + " " + dot + " -o " + output);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** One CSV row; conflicts lists the IDs of the conflicting eChanges of the other scenario. */
    private static String csvRow(ChangeNode node, List<EChangeConflict> conflicts) {
        String conflictsWith = conflicts.stream()
                .flatMap(c -> c.a() == node ? Stream.of(c.b()) : c.b() == node ? Stream.of(c.a()) : Stream.empty())
                .map(ChangeNode::id).collect(Collectors.joining(" "));
        return Stream.of(node.id(), node.commit().scenario(), String.valueOf(node.commit().number()), node.origin().name(),
                String.valueOf(node.depth()), node.cause() == null ? "" : node.cause().reaction(),
                node.cause() == null ? "" : node.cause().trigger().id(), node.model(), node.element() == null ? "" : uuidText(node.element()),
                node.elementName(), node.feature() == null ? "" : node.feature(), conflictsWith, node.text())
                .map(value -> value.matches("(?s).*[,\"\n].*") ? '"' + value.replace("\"", "\"\"") + '"' : value)
                .collect(Collectors.joining(","));
    }

    // ------------------------------------------------------------------ DOT

    private String toDot(EChangeGraph a, EChangeGraph b, List<EChangeConflict> conflicts) {
        conflicts.forEach(conflict -> conflicting.addAll(List.of(conflict.a(), conflict.b())));
        Stream.of(a, b).flatMap(EChangeGraph::nodes).map(ChangeNode::model).distinct().sorted()
                .forEach(model -> modelColors.put(model, MODEL_COLORS[modelColors.size() % MODEL_COLORS.length]));
        dot.append("digraph eChanges {\n")
                .append("  graph [rankdir=LR, ordering=out, newrank=true, nodesep=0.12, ranksep=0.3, fontname=\"Helvetica\", fontsize=12,")
                .append(" labelloc=t, label=\"eChange graph of ").append(a.scenario()).append(" and ").append(b.scenario())
                .append(full ? " (all eChanges)" : " (conflicts and their causes)").append("\"];\n")
                .append("  node [shape=box, style=\"rounded,filled\", fillcolor=white, color=\"#555555\", penwidth=0.8,")
                .append(" fontname=\"Helvetica\", fontsize=9, margin=\"0.08,0.03\", height=0.25];\n")
                .append("  edge [color=\"#777777\", arrowsize=0.5, penwidth=0.8];\n");
        appendScenario(b); // Graphviz places the cluster declared last at the top: a above b
        appendScenario(a);
        // all commits on the first rank, in the order of a and b (with rankdir=LR the tail of an edge is placed below its head)
        List<String> commits = Stream.of(a, b).flatMap(graph -> graph.commits().stream()).map(commit -> quote(commit.id())).toList();
        if (!commits.isEmpty()) {
            dot.append("  { rank=same; ").append(String.join("; ", commits)).append(" }\n");
        }
        if (commits.size() > 1) {
            dot.append("  ").append(String.join(" -> ", commits.reversed())).append(" [style=invis];\n");
        }
        for (EChangeConflict conflict : conflicts) {
            dot.append("  ").append(quote(conflict.a().id())).append(" -> ").append(quote(conflict.b().id()))
                    .append(" [dir=none, constraint=false, color=\"").append(CONFLICT_COLOR).append("\", penwidth=1.4")
                    .append(conflict.kind() == Kind.SAME_FEATURE ? "" : ", style=dashed").append("];\n");
        }
        appendLegend();
        return dot.append("}\n").toString();
    }

    /**
     * The scenario as cluster, its commits one below the other. With ordering=out and rankdir=LR the edge declared first is
     * placed at the bottom, so edges are declared in reverse order (eChanges from top to bottom, summaries at the bottom).
     */
    private void appendScenario(EChangeGraph graph) {
        dot.append("  subgraph ").append(quote("cluster_" + graph.scenario())).append(" {\n")
                .append("    label=").append(quote(graph.scenario())).append("; style=rounded; color=\"#bbbbbb\"; fontsize=14;\n");
        for (Commit commit : graph.commits()) {
            String models = commit.roleChanges().stream().map(ChangeNode::model).distinct().sorted().collect(Collectors.joining(", "));
            dot.append("    ").append(quote(commit.id())).append(" [shape=box, style=filled, fillcolor=\"#333333\", fontcolor=white,")
                    .append(" label=").append(quote("commit " + commit.number() + (models.isEmpty() ? "" : "\n" + models))).append("];\n");
            List<ChangeNode> shown = commit.roleChanges().stream().filter(role -> isShown(commit, role)).toList();
            appendHidden(commit.id(), commit.id() + ".hidden", commit.roleChanges().size() - shown.size(), "of the role", null);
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

    /** Shown in the full graph always, otherwise if it conflicts or a reaction changed something because of it. */
    private boolean isShown(Commit commit, ChangeNode node) {
        return full || conflicting.contains(node) || commit.executionsTriggeredBy(node).stream().anyMatch(x -> !x.effects().isEmpty());
    }

    /** The reactions that changed something because of the trigger, each with its eChanges (reverse order, see above). */
    private void appendReactions(Commit commit, ChangeNode trigger) {
        for (ReactionExecution execution : commit.executionsTriggeredBy(trigger).reversed()) {
            if (execution.effects().isEmpty()) {
                continue;
            }
            dot.append("    ").append(quote(execution.id())).append(" [shape=ellipse, style=filled, fillcolor=\"#f4f4f4\",")
                    .append(" fontsize=8, label=").append(quote(wrap(execution.reaction().replace("::", ":: ")))).append("];\n");
            appendEdge(trigger.id(), execution.id(), null);
            List<ChangeNode> shown = full || execution.effects().size() <= MAX_EFFECTS ? execution.effects()
                    : execution.effects().stream().filter(effect -> isShown(commit, effect)).toList();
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

    /** A dashed node "+ n further eChanges" below the parent, if n > 0; filled with color if not null. */
    private void appendHidden(String parent, String id, int hidden, String detail, String color) {
        if (hidden <= 0) {
            return;
        }
        dot.append("    ").append(quote(id)).append(color == null ? " [style=\"rounded,dashed\", fontcolor=\"#777777\""
                : " [style=\"rounded,dashed,filled\", fillcolor=\"" + color + "\"").append(", label=")
                .append(quote("+ " + hidden + " further eChange" + (hidden == 1 ? "" : "s") + "\n" + detail)).append("];\n");
        appendEdge(parent, id, "style=dashed");
    }

    /** An eChange colored by model, with UUID and path as tooltip. */
    private void appendNode(ChangeNode node) {
        String tooltip = (node.element() == null ? "" : "UUID " + uuidText(node.element()) + "\n") + EChangeGraph.path(node);
        dot.append("    ").append(quote(node.id())).append(" [fillcolor=\"").append(modelColors.get(node.model())).append('"')
                .append(conflicting.contains(node) ? ", color=\"" + CONFLICT_COLOR + "\", penwidth=2" : "")
                .append(", label=").append(quote(wrap(node.text()))).append(", tooltip=").append(quote(tooltip)).append("];\n");
    }

    private void appendEdge(String from, String to, String attributes) {
        dot.append("    ").append(quote(from)).append(" -> ").append(quote(to))
                .append(attributes == null ? "" : " [" + attributes + "]").append(";\n");
    }

    private void appendLegend() {
        StringBuilder rows = new StringBuilder("<tr><td colspan=\"2\"><b>Legend</b></td></tr>");
        modelColors.forEach((model, color) -> rows.append("<tr><td bgcolor=\"").append(color)
                .append("\" width=\"16\"></td><td align=\"left\">").append(model).append("</td></tr>"));
        rows.append("<tr><td><font color=\"").append(CONFLICT_COLOR).append("\"><b>&#8212;&#8212;</b></font></td><td align=\"left\">conflict: same feature</td></tr>")
                .append("<tr><td><font color=\"").append(CONFLICT_COLOR).append("\">- -</font></td><td align=\"left\">conflict: same element</td></tr>");
        dot.append("  legend [shape=plaintext, style=\"\", label=<<table border=\"0\" cellborder=\"1\" cellspacing=\"0\" cellpadding=\"3\">")
                .append(rows).append("</table>>];\n");
    }

    /** The text with line breaks at spaces, so that no line is much longer than {@link #LINE_LENGTH}. */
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

    private static String quote(String text) {
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
    }
}
