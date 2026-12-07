package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.uuidText;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ReactionExecution;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts.Kind;

/**
 * Writes the causal graphs of two scenarios and their conflicts as Graphviz DOT file (render e.g. with
 * {@code dot -Tpdf R1_R7.dot -o R1_R7.pdf}). Layout, left to right: commit (black) -> eChange of the role -> reaction
 * (ellipse) -> eChanges of the reaction -> reaction -> ...; eChanges are colored by the model they change. Conflicts are red
 * lines between the eChanges of both scenarios (solid: same feature, dashed: same element), the conflicting eChanges have
 * a red border.
 *
 * <p>Two modes (see {@link Mode}):
 * <ul>
 * <li>{@link Mode#CONFLICTS}: a readable figure focused on the conflicts and their causes. An eChange of the role is only
 * shown if a reaction changed something because of it or if it conflicts; the others are summarized per commit ("+ 41
 * further eChanges of the role"). Of a reaction with more than {@link #MAX_EFFECTS} eChanges, only those that conflict or
 * trigger further reactions are shown, the others are summarized ("+ 21 further eChanges").</li>
 * <li>{@link Mode#FULL}: every eChange of the role and of the reactions, nothing summarized; large for big commits.</li>
 * </ul>
 * In both modes reactions that changed nothing are left out (they made no eChange; their number is in the table of
 * {@link CausalityReport#printCommitTable}).
 */
public final class GraphvizExporter {

    /** Which eChanges the graph shows. */
    public enum Mode {
        /** The conflicts and their causes; other eChanges are summarized. File e.g. R1_R7.dot. */
        CONFLICTS,
        /** All eChanges, nothing summarized. File e.g. R1_R7_full.dot. */
        FULL
    }

    /** Light colors that stay distinguishable in print, one per model (in the order the models appear). */
    private static final String[] MODEL_COLORS = { "#a6cee3", "#b2df8a", "#fdbf6f", "#cab2d6", "#fb9a99", "#ffff99",
            "#8dd3c7", "#fccde5", "#d9d9d9", "#bc80bd", "#ccebc5", "#ffed6f" };
    private static final String CONFLICT_COLOR = "#d62728";
    /** The maximum length of a line in a node; longer texts are wrapped at spaces. */
    private static final int LINE_LENGTH = 38;
    /** A reaction with more eChanges is shown with the important ones only (see the class comment). */
    private static final int MAX_EFFECTS = 6;

    private final StringBuilder dot = new StringBuilder();
    private final Map<String, String> modelColors = new LinkedHashMap<>();
    private final Set<ChangeNode> conflicting = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Mode mode;

    private GraphvizExporter(Mode mode) {
        this.mode = mode;
    }

    /**
     * Writes the DOT file of both graphs and their conflicts.
     *
     * @param file      e.g. target/causality/R1_R7.dot
     * @param conflicts the conflicts of a and b (see {@link EChangeConflicts#find})
     * @param mode      which eChanges are shown, e.g. {@link Mode#FULL} for all
     */
    public static void write(Path file, CausalGraph a, CausalGraph b, List<Conflict> conflicts, Mode mode) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, new GraphvizExporter(mode).toDot(a, b, conflicts));
    }

    private String toDot(CausalGraph a, CausalGraph b, List<Conflict> conflicts) {
        conflicts.forEach(conflict -> {
            conflicting.add(conflict.a());
            conflicting.add(conflict.b());
        });
        Stream.of(a, b).flatMap(CausalGraph::nodes).map(ChangeNode::model).distinct().sorted()
                .forEach(model -> modelColors.put(model, MODEL_COLORS[modelColors.size() % MODEL_COLORS.length]));

        dot.append("digraph causality {\n")
                .append("  graph [rankdir=LR, ordering=out, newrank=true, nodesep=0.12, ranksep=0.3, fontname=\"Helvetica\", fontsize=12,")
                .append(" labelloc=t, label=\"Causal graph of ").append(a.scenario()).append(" and ").append(b.scenario())
                .append(mode == Mode.FULL ? " (all eChanges)" : " (conflicts and their causes)").append("\"];\n")
                .append("  node [shape=box, style=\"rounded,filled\", fillcolor=white, color=\"#555555\", penwidth=0.8,")
                .append(" fontname=\"Helvetica\", fontsize=9, margin=\"0.08,0.03\", height=0.25];\n")
                .append("  edge [color=\"#777777\", arrowsize=0.5, penwidth=0.8];\n");
        appendScenario(b); // Graphviz places the cluster declared last at the top: a above b
        appendScenario(a);
        appendCommitOrder(a, b);
        for (Conflict conflict : conflicts) {
            dot.append("  ").append(quote(conflict.a().id())).append(" -> ").append(quote(conflict.b().id()))
                    .append(" [dir=none, constraint=false, color=\"").append(CONFLICT_COLOR).append("\", penwidth=1.4")
                    .append(conflict.kind() == Kind.SAME_FEATURE ? "" : ", style=dashed").append("];\n");
        }
        appendLegend();
        return dot.append("}\n").toString();
    }

    /**
     * The scenario as cluster: its commits one below the other, each with its causal tree. With ordering=out and
     * rankdir=LR, Graphviz places the edge declared first at the bottom; the edges are therefore declared in reverse order,
     * so that the eChanges appear in their order from top to bottom (and summaries at the bottom).
     */
    private void appendScenario(CausalGraph graph) {
        dot.append("  subgraph ").append(quote("cluster_" + graph.scenario())).append(" {\n")
                .append("    label=").append(quote(graph.scenario())).append("; style=rounded; color=\"#bbbbbb\"; fontsize=14;\n");
        for (Commit commit : graph.commits()) {
            String models = String.join(", ", commit.roleModels());
            dot.append("    ").append(quote(commit.id())).append(" [shape=box, style=filled, fillcolor=\"#333333\", fontcolor=white,")
                    .append(" label=").append(quote("commit " + commit.number() + (models.isEmpty() ? "" : "\n" + models))).append("];\n");
            List<ChangeNode> shown = commit.roleChanges().stream().filter(role -> isShown(commit, role)).toList();
            int hidden = commit.roleChanges().size() - shown.size();
            if (hidden > 0) {
                String id = commit.id() + ".hidden";
                dot.append("    ").append(quote(id)).append(" [style=\"rounded,dashed\", fontcolor=\"#777777\", label=")
                        .append(quote("+ " + hidden + " further eChange" + (hidden == 1 ? "" : "s") + "\nof the role")).append("];\n");
                appendEdge(commit.id(), id, "style=dashed");
            }
            for (ChangeNode unknown : commit.unknownChanges().reversed()) {
                appendNode(unknown);
                appendEdge(commit.id(), unknown.id(), "style=dotted");
                appendReactions(commit, unknown);
            }
            for (ChangeNode role : shown.reversed()) {
                appendNode(role);
                appendEdge(commit.id(), role.id());
                appendReactions(commit, role);
            }
        }
        dot.append("  }\n");
    }

    /**
     * All commits on the first rank, one below the other in the order of a and then b. Invisible edges between commits of
     * the same rank order them; with rankdir=LR the tail of such an edge is placed below its head, so they go from the
     * last commit to the first.
     */
    private void appendCommitOrder(CausalGraph a, CausalGraph b) {
        List<String> commits = Stream.of(a, b).flatMap(graph -> graph.commits().stream()).map(commit -> quote(commit.id())).toList();
        if (commits.isEmpty()) {
            return;
        }
        dot.append("  { rank=same; ").append(String.join("; ", commits)).append(" }\n");
        if (commits.size() > 1) {
            dot.append("  ").append(String.join(" -> ", commits.reversed())).append(" [style=invis];\n");
        }
    }

    /**
     * An eChange of the role (or of a reaction with many eChanges) is shown in {@link Mode#FULL} always, otherwise if a
     * reaction changed something because of it or if it conflicts.
     */
    private boolean isShown(Commit commit, ChangeNode role) {
        return mode == Mode.FULL || conflicting.contains(role)
                || commit.executionsTriggeredBy(role).stream().anyMatch(execution -> !execution.effects().isEmpty());
    }

    /**
     * The reactions that changed something because of the trigger, each with its eChanges and their reactions; declared in
     * reverse order (see {@link #appendScenario}).
     */
    private void appendReactions(Commit commit, ChangeNode trigger) {
        for (ReactionExecution execution : commit.executionsTriggeredBy(trigger).reversed()) {
            if (execution.effects().isEmpty()) {
                continue;
            }
            dot.append("    ").append(quote(execution.id())).append(" [shape=ellipse, style=filled, fillcolor=\"#f4f4f4\",")
                    .append(" fontsize=8, label=").append(quote(wrap(execution.reaction().replace("::", ":: ")))).append("];\n");
            appendEdge(trigger.id(), execution.id());
            List<ChangeNode> shown = mode == Mode.FULL || execution.effects().size() <= MAX_EFFECTS ? execution.effects()
                    : execution.effects().stream().filter(effect -> isShown(commit, effect)).toList();
            int hidden = execution.effects().size() - shown.size();
            if (hidden > 0) {
                String models = execution.effects().stream().filter(effect -> !shown.contains(effect)).map(ChangeNode::model)
                        .distinct().sorted().reduce((x, y) -> x + ", " + y).orElse("");
                String id = execution.id() + ".hidden";
                dot.append("    ").append(quote(id)).append(" [style=\"rounded,dashed,filled\", fillcolor=\"")
                        .append(modelColors.get(execution.effects().get(0).model())).append("\", label=")
                        .append(quote("+ " + hidden + " further eChange" + (hidden == 1 ? "" : "s") + "\n(" + models + ")")).append("];\n");
                appendEdge(execution.id(), id, "style=dashed");
            }
            for (ChangeNode effect : shown.reversed()) {
                appendNode(effect);
                appendEdge(execution.id(), effect.id());
                appendReactions(commit, effect);
            }
        }
    }

    /** An eChange: its short text, colored by model; with UUID and causal path as tooltip (in SVG). */
    private void appendNode(ChangeNode node) {
        String tooltip = (node.element() == null ? "" : "UUID " + uuidText(node.element()) + "\n") + CausalGraph.path(node);
        dot.append("    ").append(quote(node.id())).append(" [fillcolor=\"").append(modelColors.get(node.model())).append('"')
                .append(conflicting.contains(node) ? ", color=\"" + CONFLICT_COLOR + "\", penwidth=2" : "")
                .append(", label=").append(quote(wrap(node.text())))
                .append(", tooltip=").append(quote(tooltip)).append("];\n");
    }

    private void appendEdge(String from, String to, String... attributes) {
        dot.append("    ").append(quote(from)).append(" -> ").append(quote(to))
                .append(attributes.length == 0 ? "" : " [" + String.join(", ", attributes) + "]").append(";\n");
    }

    /** The colors of the models and the meaning of the conflict lines, as table. */
    private void appendLegend() {
        StringBuilder rows = new StringBuilder("<tr><td colspan=\"2\"><b>Legend</b></td></tr>");
        modelColors.forEach((model, color) -> rows.append("<tr><td bgcolor=\"").append(color).append("\" width=\"16\"></td><td align=\"left\">")
                .append(model).append("</td></tr>"));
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
            if (lineLength > 0 && lineLength + word.length() > LINE_LENGTH) {
                wrapped.append('\n');
                lineLength = 0;
            } else if (lineLength > 0) {
                wrapped.append(' ');
                lineLength++;
            }
            wrapped.append(word);
            lineLength += word.length();
        }
        return wrapped.toString();
    }

    /** A DOT string: in quotes, with quotes and backslashes escaped and line breaks as \n. */
    private static String quote(String text) {
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
    }
}
