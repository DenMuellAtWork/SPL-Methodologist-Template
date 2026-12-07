package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.uuidText;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;

import java.util.List;
import java.util.stream.Collectors;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ReactionExecution;

/**
 * Prints eChange graphs to the console: the tree of every commit and a table per scenario.
 *
 * <p>The conflicts between two scenarios are printed by {@code ConflictDetection}.
 */
public final class EChangeGraphPrinter {

    /** Only static methods. */
    private EChangeGraphPrinter() {
    }

    /**
     * Logs the summary of the commit and prints its tree.
     *
     * <p>[n] is the number of reactions between the commit and the eChange; reactions that changed nothing are left out.
     * Unknown eChanges (not assigned to a reaction) are printed after the role eChanges. Example: the summary "commit 2:
     * 1 eChange(s) of the role, 3 reactions fired (2 without change), 1 eChanges by reactions, depth 1" (logged with
     * time and scenario, e.g. "10:12:03.456 [R1] "), then the tree:
     * <pre>
     *   [role] Changed FrontBrakeDisk ventilated false to true   (des.brakesystem, UUID ord__s31-pWtKcUX1rHAbcYIl6Q)
     *     └─▶ overlapBrakesystemToBom::DiskVentilatedChanged
     *          └─ [1] Changed StringParameterValue of DES-FrontBrakeDisc value solid to vented   (karaceing.bom, ...)
     * </pre>
     *
     * @param commit the commit
     */
    public static void printTree(Commit commit) {
        long withoutChange = commit.executions().stream().filter(execution -> execution.effects().isEmpty()).count();
        long byReactions = commit.executions().stream().mapToLong(execution -> execution.effects().size()).sum();
        log(commit.scenario(), "commit " + commit.number() + ": " + commit.roleChanges().size() + " eChange(s) of the role, "
                + commit.executions().size() + " reactions fired (" + withoutChange + " without change), " + byReactions
                + " eChanges by reactions, depth " + commit.depth()
                + (commit.unknownChanges().isEmpty() ? "" : ", " + commit.unknownChanges().size() + " eChanges not assigned")
                + (commit.discardedEffects() == 0 ? "" : ", " + commit.discardedEffects() + " recorded eChanges not in the VSUM"));
        StringBuilder out = new StringBuilder();
        for (ChangeNode role : commit.roleChanges()) {
            out.append("  ").append(line(role)).append('\n');
            appendReactions(out, commit, role, "   ");
        }
        for (ChangeNode unknown : commit.unknownChanges()) {
            out.append("  ").append(line(unknown)).append("   <- not assigned to a reaction\n");
            appendReactions(out, commit, unknown, "   ");
        }
        System.out.print(out);
    }

    /**
     * Appends the reactions that fired on the trigger and changed something, with their eChanges, as a subtree.
     *
     * <p>Recursive: below every eChange follow the reactions it triggered. A child that is not the last one gets "├", the
     * last one "└"; below a child that is not the last one the indentation continues the line with "│", below the last
     * one with spaces, so the line ends at the last child. Example:
     * <pre>
     *    ├─▶ reaction A
     *    │    └─ [1] eChange of A
     *    └─▶ reaction B
     *         ├─ [1] first eChange of B
     *         │   └─▶ reaction C
     *         │        └─ [2] eChange of C
     *         └─ [1] second eChange of B
     * </pre>
     *
     * @param out     the text to append to
     * @param commit  the commit of the trigger
     * @param trigger the eChange whose reactions are appended
     * @param indent  the indentation of the trigger's subtree: spaces and "│" of the levels above
     */
    private static void appendReactions(StringBuilder out, Commit commit, ChangeNode trigger, String indent) {
        List<ReactionExecution> reactions = commit.executionsTriggeredBy(trigger).stream().filter(x -> !x.effects().isEmpty()).toList();
        for (int i = 0; i < reactions.size(); i++) {
            boolean lastReaction = i == reactions.size() - 1;
            out.append(indent).append(lastReaction ? " └─▶ " : " ├─▶ ").append(reactions.get(i).reaction()).append('\n');
            // the effects are indented below the reaction; "│" continues the line to the next reaction
            String reactionIndent = indent + (lastReaction ? "      " : " │    ");
            List<ChangeNode> effects = reactions.get(i).effects();
            for (int j = 0; j < effects.size(); j++) {
                boolean lastEffect = j == effects.size() - 1;
                out.append(reactionIndent).append(lastEffect ? "└─ " : "├─ ").append(line(effects.get(j))).append('\n');
                // the reactions of the effect one level deeper; "│" continues the line to the next effect
                appendReactions(out, commit, effects.get(j), reactionIndent + (lastEffect ? "   " : "│  "));
            }
        }
    }

    /**
     * Writes the eChange as one line of the tree.
     *
     * <p>Example: "[role] Changed FrontBrakeDisk ventilated false to true   (des.brakesystem, UUID
     * ord__s31-pWtKcUX1rHAbcYIl6Q)"; the other eChanges get their depth instead of "role", e.g. "[1]".
     *
     * @param node the eChange
     */
    private static String line(ChangeNode node) {
        String uuid = node.element() == null ? "" : ", UUID " + uuidText(node.element());
        return (node.depth() == 0 ? "[role]" : "[" + node.depth() + "]") + " " + node.text() + "   (" + node.model() + uuid + ")";
    }

    /**
     * Prints a table of the commits of the graph, with a total row.
     *
     * <p>Per commit: eChanges of the role, reactions fired, those that changed something, the eChanges not of the role
     * (by reactions or unknown), the depth and the models changed by reactions.
     *
     * @param graph the graph of a scenario, e.g. of "R1"
     */
    public static void printCommitTable(EChangeGraph graph) {
        String format = "  %-6s %14s %16s %12s %18s %6s  %s%n";
        StringBuilder out = new StringBuilder("\neChange graph of " + graph.scenario() + "\n");
        out.append(String.format(format, "commit", "role eChanges", "reactions fired", "with change", "reaction eChanges", "depth",
                "models changed by reactions"));
        int[] total = new int[4]; // the sums of the four count columns
        for (Commit commit : graph.commits()) {
            int[] row = { commit.roleChanges().size(), commit.executions().size(),
                    (int) commit.executions().stream().filter(execution -> !execution.effects().isEmpty()).count(),
                    (int) commit.nodes().filter(node -> node.depth() > 0).count() };
            String models = commit.nodes().filter(node -> node.depth() > 0).map(ChangeNode::model).distinct().sorted()
                    .collect(Collectors.joining(", "));
            out.append(String.format(format, commit.number(), row[0], row[1], row[2], row[3], commit.depth(), models.isEmpty() ? "-" : models));
            for (int i = 0; i < total.length; i++) {
                total[i] += row[i];
            }
        }
        out.append(String.format(format, "total", total[0], total[1], total[2], total[3], "", ""));
        System.out.print(out);
    }
}
