package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transactions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalityReport;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.GraphvizExporter;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transactions.Transaction.Operation;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transactions.Transaction.Outcome;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transactions.Transaction.Step;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transactions.TransactionLog.Snapshot;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ConflictLocation;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ConflictLocation.Value;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ValuePrinter;

/**
 * Writes a run of the transaction manager as Graphviz graph, from top to bottom: the initial values of the conflict
 * locations, then per round its transactions and the values after the round, the last ones are the final values.
 * A transaction is green if it committed and red if it aborted; it lists its eChanges on conflict locations (yellow), the
 * eChange that failed with the reason and the eChanges undone by the rollback, the others are summarized. A dashed orange
 * arrow means "blocked by". Values that changed in a round are yellow. File e.g. target/causality/R6_R9_tm-sequential.dot.
 */
public final class TransactionGraphExporter {

    /** A transaction shows at most this many eChanges that are neither on a conflict location nor failed. */
    private static final int MAX_OTHER_ROWS = 8;
    private static final String COMMITTED = "#b7e1a1";
    private static final String ABORTED = "#f4a3a3";
    private static final String OTHER = "#dddddd";
    private static final String CHANGED = "#fff3a0";
    private static final String BLOCKED = "#ff8c00";

    private final StringBuilder dot = new StringBuilder();

    private TransactionGraphExporter() {
    }

    /**
     * Writes the graph of the run to folder/name_run.dot and renders it to .svg and .pdf (if Graphviz is installed).
     *
     * @param name e.g. "R6_R9"
     */
    public static void write(String name, TransactionLog log) throws IOException {
        Path file = CausalityReport.OUTPUT_FOLDER.resolve(name + "_" + log.run() + ".dot");
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, new TransactionGraphExporter().toDot(name.replace('_', ' '), log));
        System.out.println("Transactions of " + log.run() + " as graph: " + file.toAbsolutePath());
        CausalityReport.render(file, "svg");
        CausalityReport.render(file, "pdf");
    }

    private String toDot(String pair, TransactionLog log) {
        dot.append("digraph transactions {\n")
                .append("  graph [rankdir=TB, nodesep=0.4, ranksep=0.35, fontname=\"Helvetica\", fontsize=14, labelloc=t, label=")
                .append(quote("Transaction manager, " + log.run() + ": " + pair)).append("];\n")
                .append("  node [shape=plaintext, fontname=\"Helvetica\", fontsize=9];\n")
                .append("  edge [color=\"#777777\", arrowsize=0.6];\n");
        List<Snapshot> snapshots = log.snapshots();
        Map<ConflictLocation, Value> initial = snapshots.getFirst().values();
        appendState("s0", "initial values", log.locations(), initial, initial, null);
        Map<Integer, List<Transaction>> rounds = new TreeMap<>();
        log.transactions().forEach(transaction -> rounds.computeIfAbsent(transaction.round(), r -> new ArrayList<>()).add(transaction));
        String previous = "s0";
        int index = 0;
        for (Map.Entry<Integer, List<Transaction>> round : rounds.entrySet()) {
            index++;
            boolean last = index == rounds.size();
            String state = "s" + index;
            dot.append("  subgraph cluster_round").append(round.getKey()).append(" {\n    label=")
                    .append(quote("round " + round.getKey())).append("; style=rounded; color=\"#bbbbbb\"; fontsize=11;\n");
            for (Transaction transaction : round.getValue()) {
                appendTransaction(transaction, log.locations());
            }
            dot.append("  }\n");
            if (index < snapshots.size()) {
                appendState(state, last ? "final values (" + log.run() + ")" : snapshots.get(index).label(), log.locations(),
                        snapshots.get(index).values(), initial, snapshots.get(index - 1).values());
            }
            for (Transaction transaction : round.getValue()) {
                dot.append("  ").append(previous).append(" -> ").append(quote(transaction.label())).append(";\n");
                dot.append("  ").append(quote(transaction.label())).append(" -> ").append(state).append(";\n");
                for (String blocker : transaction.blockedBy().stream().distinct().filter(by -> !by.equals(TransactionLog.UNKNOWN_BLOCKER)).toList()) {
                    dot.append("  ").append(quote(transaction.label())).append(" -> ").append(quote(blocker))
                            .append(" [style=dashed, color=\"").append(BLOCKED).append("\", fontcolor=\"").append(BLOCKED)
                            .append("\", fontsize=8, label=\"blocked by\", constraint=false];\n");
                }
            }
            previous = state;
        }
        appendLegend();
        return dot.append("}\n").toString();
    }

    /** The values of the locations as table; changed (against before) yellow, lists as their difference to the initial value. */
    private void appendState(String id, String title, List<ConflictLocation> locations, Map<ConflictLocation, Value> values,
            Map<ConflictLocation, Value> initial, Map<ConflictLocation, Value> before) {
        StringBuilder rows = new StringBuilder("<tr><td colspan=\"2\" bgcolor=\"#333333\"><font color=\"white\"><b>")
                .append(html(title)).append("</b></font></td></tr>");
        for (ConflictLocation location : locations) {
            Value value = values.get(location);
            boolean changed = before != null && !value.equals(before.get(location));
            String text = before == null ? ValuePrinter.shortText(value) : ValuePrinter.shortText(value, initial.get(location));
            rows.append("<tr><td align=\"left\" balign=\"left\">").append(html(location.toString())).append("</td><td align=\"left\" balign=\"left\"")
                    .append(changed ? " bgcolor=\"" + CHANGED + "\"" : "").append(">").append(html(text, true)).append("</td></tr>");
        }
        if (locations.isEmpty()) {
            rows.append("<tr><td colspan=\"2\">no conflict locations</td></tr>");
        }
        appendTable(id, rows);
    }

    /** The transaction as table: outcome, blocks, failure and its important eChanges with what happened to them. */
    private void appendTransaction(Transaction transaction, List<ConflictLocation> locations) {
        String color = switch (transaction.outcome()) {
            case COMMITTED -> COMMITTED;
            case ABORTED -> ABORTED;
            default -> OTHER;
        };
        String outcome = switch (transaction.outcome()) {
            case COMMITTED -> "COMMITTED";
            case ABORTED -> "ABORTED (rolled back)";
            case NOT_ADMITTED -> "NOT ADMITTED (could not be resolved)";
            case NOT_FINISHED -> "NEITHER COMMITTED NOR ABORTED (exception in the transaction manager)";
        };
        StringBuilder rows = new StringBuilder("<tr><td colspan=\"4\" bgcolor=\"").append(color).append("\"><b>")
                .append(html(transaction.label() + ": " + outcome)).append("</b>")
                .append(transaction.order() > 0 ? "<br/>finished as " + transaction.order() + ". in the run" : "").append("</td></tr>");
        if (!transaction.blockedBy().isEmpty()) {
            rows.append("<tr><td colspan=\"4\"><font color=\"").append(BLOCKED).append("\">blocked by ")
                    .append(html(String.join(", ", transaction.blockedBy().stream().distinct().toList()))).append(", then restarted</font></td></tr>");
        }
        if (transaction.failure() != null) {
            String at = transaction.failedAt() < 0 ? "" : "eChange " + (transaction.failedAt() + 1) + " failed: ";
            rows.append("<tr><td colspan=\"4\" align=\"left\" balign=\"left\"><font color=\"#b00000\">").append(html(at + transaction.failure(), true))
                    .append("</font></td></tr>");
        }
        Map<String, Integer> hidden = new TreeMap<>();
        int others = 0;
        for (Operation operation : transaction.operations()) {
            Step step = transaction.steps().get(operation.number() - 1);
            boolean atLocation = locations.stream().anyMatch(operation::isAt);
            boolean important = atLocation || step == Step.FAILED || step == Step.APPLYING || step == Step.UNDOING;
            boolean interesting = step == Step.UNDONE || transaction.outcome() == Outcome.ABORTED && step == Step.APPLIED;
            if (important || interesting && others++ < MAX_OTHER_ROWS) {
                rows.append("<tr><td align=\"right\">").append(operation.number()).append("</td><td>")
                        .append(operation.byRole() ? "role" : "reaction").append("</td><td align=\"left\" balign=\"left\"")
                        .append(atLocation ? " bgcolor=\"" + CHANGED + "\"" : "").append(">").append(html(operation.text(), true))
                        .append("</td><td>").append(status(step, transaction.undoneForward(operation.number() - 1))).append("</td></tr>");
            } else {
                hidden.merge(statusText(step, transaction.undoneForward(operation.number() - 1)), 1, Integer::sum);
            }
        }
        hidden.forEach((status, count) -> rows.append("<tr><td colspan=\"4\"><font color=\"#777777\">+ ").append(count)
                .append(" further eChange").append(count == 1 ? "" : "s").append(" ").append(status).append("</font></td></tr>"));
        appendTable(quote(transaction.label()), rows);
    }

    private static String status(Step step, boolean undoneForward) {
        String color = step == Step.APPLIED ? "#2a7a2a" : step == null || step == Step.UNDONE && !undoneForward ? "#777777" : "#b00000";
        return "<font color=\"" + color + "\">" + (step == Step.FAILED ? "<b>FAILED</b>" : statusText(step, undoneForward)) + "</font>";
    }

    /** E.g. "applied, then undone"; "applied, undo applied it again" if the rollback applied it forward instead of backward. */
    private static String statusText(Step step, boolean undoneForward) {
        if (step == null) {
            return "not executed";
        }
        return switch (step) {
            case APPLIED -> "applied";
            case FAILED -> "failed";
            case APPLYING -> "threw while applied";
            case UNDOING -> "threw while undone";
            case UNDONE -> undoneForward ? "applied, undo applied it again" : "applied, then undone";
        };
    }

    private void appendLegend() {
        String rows = "<tr><td colspan=\"2\"><b>Legend</b></td></tr>"
                + "<tr><td bgcolor=\"" + COMMITTED + "\" width=\"16\"></td><td align=\"left\" balign=\"left\">transaction committed</td></tr>"
                + "<tr><td bgcolor=\"" + ABORTED + "\"></td><td align=\"left\" balign=\"left\">transaction aborted and rolled back</td></tr>"
                + "<tr><td bgcolor=\"" + CHANGED + "\"></td><td align=\"left\" balign=\"left\">eChange on a conflict location / value changed in the round</td></tr>"
                + "<tr><td><font color=\"" + BLOCKED + "\">- - &gt;</font></td><td align=\"left\" balign=\"left\">blocked by (lock held by the other transaction)</td></tr>";
        appendTable("legend", new StringBuilder(rows));
    }

    private void appendTable(String id, StringBuilder rows) {
        dot.append("  ").append(id).append(" [label=<<table border=\"0\" cellborder=\"1\" cellspacing=\"0\" cellpadding=\"3\">")
                .append(rows).append("</table>>];\n");
    }

    private static String html(String text) {
        return html(text, false);
    }

    /** The text with &amp;, &lt;, &gt; escaped; wrapped into lines if wrap. */
    private static String html(String text, boolean wrap) {
        String escaped = (wrap ? GraphvizExporter.wrap(text) : text).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return escaped.replace("\n", "<br align=\"left\" balign=\"left\"/>");
    }

    private static String quote(String text) {
        return '"' + text.replace("\"", "\\\"") + '"';
    }
}
