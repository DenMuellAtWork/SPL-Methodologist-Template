package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.Transaction;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.Transaction.Operation;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.Transaction.Outcome;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.Transaction.Step;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.TransactionRecorder;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.transaction.TransactionRecorder.Snapshot;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict.Value;

/**
 * Writes a run of the transaction manager as Graphviz graph.
 *
 * <p>From top to bottom: the initial values of the conflict locations, then per round its transactions and the values
 * after the round; the last ones are the final values. A transaction is green if it committed, red if it aborted and
 * gray otherwise. It lists its eChanges on conflict locations (yellow), the eChange that failed with the reason and
 * what the rollback did with the eChanges applied before; the others are summarized. A dashed orange arrow means
 * "blocked by". Values that changed in a round are yellow. Two files per run: e.g. target/graphs/R6_R9_tm-sequential.dot
 * (other eChanges summarized) and R6_R9_tm-sequential_full.dot (every eChange of every transaction as row).
 */
public final class TransactionGraphExporter {

    /**
     * A transaction shows at most this many rows of eChanges that were undone (or applied in an aborted transaction)
     * and are neither on a conflict location nor failed.
     */
    private static final int MAX_OTHER_ROWS = 8;
    /** Fill color of committed transactions. */
    private static final String COMMITTED = "#b7e1a1";
    /** Fill color of aborted transactions. */
    private static final String ABORTED = "#f4a3a3";
    /** Fill color of transactions that neither committed nor aborted. */
    private static final String OTHER = "#dddddd";
    /** Background of eChanges on a conflict location and of values that changed in the round. */
    private static final String CHANGED = "#fff3a0";
    /** Color of the "blocked by" arrows and rows. */
    private static final String BLOCKED = "#ff8c00";

    /** The DOT text being built. */
    private final StringBuilder dot = new StringBuilder();
    /** Whether every eChange gets a row (full graph) or only the important ones (summarized graph). */
    private final boolean full;

    /**
     * Only used by {@link #write}.
     *
     * @param full true for the full graph, false for the summarized one
     */
    private TransactionGraphExporter(boolean full) {
        this.full = full;
    }

    /**
     * Writes the graphs of the run and renders them to .svg and .pdf (if Graphviz is there).
     *
     * <p>Two graphs: target/graphs/name_run.dot with the important eChanges only and name_run_full.dot with all eChanges.
     *
     * @param name     the scenarios, e.g. "R6_R9"
     * @param recorder the recorded run, e.g. of "tm-sequential"
     * @throws IOException if a file cannot be written
     */
    public static void write(String name, TransactionRecorder recorder) throws IOException {
        for (boolean full : new boolean[] { false, true }) {
            Path file = EChangeGraphExporter.OUTPUT_FOLDER.resolve(name + "_" + recorder.run() + (full ? "_full" : "") + ".dot");
            EChangeGraphExporter.writeFile(file, new TransactionGraphExporter(full).toDot(name.replace('_', ' '), recorder));
            System.out.println("Transactions of " + recorder.run() + (full ? " (all eChanges)" : "") + " as graph: "
                    + file.toAbsolutePath());
            EChangeGraphExporter.render(file, "svg");
            EChangeGraphExporter.render(file, "pdf");
        }
    }

    /**
     * Returns the DOT text of the run.
     *
     * <p>The transactions are grouped by their round, each round is a cluster. Snapshot 0 holds the initial values,
     * snapshot i the values after the i-th round, so the state node "si" follows round i; the one after the last round
     * is labeled as final values. Every transaction of a round gets an edge from the state before and to the state
     * after.
     *
     * @param pair     the scenarios for the title, e.g. "R6 R9"
     * @param recorder the recorded run
     */
    private String toDot(String pair, TransactionRecorder recorder) {
        dot.append("digraph transactions {\n")
                .append("  graph [rankdir=TB, nodesep=0.4, ranksep=0.35, fontname=\"Helvetica\", fontsize=14, labelloc=t, label=")
                .append(quote("Transaction manager, " + recorder.run() + ": " + pair + (full ? " (all eChanges)" : ""))).append("];\n")
                .append("  node [shape=plaintext, fontname=\"Helvetica\", fontsize=9];\n")
                .append("  edge [color=\"#777777\", arrowsize=0.6];\n");
        List<Snapshot> snapshots = recorder.snapshots();
        Map<Conflict.Location, Value> initial = snapshots.getFirst().values();
        appendState("s0", "initial values", recorder.locations(), initial, initial, null);
        // the transactions by round, sorted by round number; in a round in the order they were admitted
        Map<Integer, List<Transaction>> rounds = new TreeMap<>();
        recorder.transactions().forEach(transaction -> rounds.computeIfAbsent(transaction.round(), r -> new ArrayList<>()).add(transaction));
        String previous = "s0";
        int index = 0;
        for (Map.Entry<Integer, List<Transaction>> round : rounds.entrySet()) {
            index++;
            boolean last = index == rounds.size();
            String state = "s" + index;
            dot.append("  subgraph cluster_round").append(round.getKey()).append(" {\n    label=")
                    .append(quote("round " + round.getKey())).append("; style=rounded; color=\"#bbbbbb\"; fontsize=11;\n");
            for (Transaction transaction : round.getValue()) {
                appendTransaction(transaction, recorder.locations());
            }
            dot.append("  }\n");
            // snapshots.get(index) = the values after this round; missing if the run ended before endRound, then the
            // edges below still point to the state, which Graphviz draws as a node with its ID only
            if (index < snapshots.size()) {
                appendState(state, last ? "final values (" + recorder.run() + ")" : snapshots.get(index).label(), recorder.locations(),
                        snapshots.get(index).values(), initial, snapshots.get(index - 1).values());
            }
            for (Transaction transaction : round.getValue()) {
                dot.append("  ").append(previous).append(" -> ").append(quote(transaction.label())).append(";\n");
                dot.append("  ").append(quote(transaction.label())).append(" -> ").append(state).append(";\n");
                // constraint=false: "blocked by" may point back to an earlier round or sideways, it must not change the
                // layout; the unknown blocker is no node, it only appears in the row of the transaction
                for (String blocker : transaction.blockedBy().stream().distinct().filter(by -> !by.equals(TransactionRecorder.UNKNOWN_BLOCKER)).toList()) {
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

    /**
     * Appends the values of the locations at one point of the run as table.
     *
     * <p>Values that changed against the snapshot before are yellow. Long lists are written in short form (see
     * {@link ValuePrinter#shortText}): in the initial values as their size, later as their difference to the initial
     * value.
     *
     * @param id        the node ID, e.g. "s1"
     * @param title     e.g. "initial values", "after round 1" or "final values (tm-sequential)"
     * @param locations the conflict locations, one row each
     * @param values    the values to show
     * @param initial   the initial values the lists are compared with
     * @param before    the values of the snapshot before; null for the initial values
     */
    private void appendState(String id, String title, List<Conflict.Location> locations, Map<Conflict.Location, Value> values,
            Map<Conflict.Location, Value> initial, Map<Conflict.Location, Value> before) {
        StringBuilder rows = new StringBuilder("<tr><td colspan=\"2\" bgcolor=\"#333333\"><font color=\"white\"><b>")
                .append(html(title)).append("</b></font></td></tr>");
        for (Conflict.Location location : locations) {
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

    /**
     * Appends the transaction as table: outcome, blocks, failure and its important eChanges with what happened to them.
     *
     * <p>The full graph shows every eChange as row. The summarized graph shows rows for eChanges on a conflict location
     * (yellow), the one that failed and those whose apply or undo threw. In addition at most {@link #MAX_OTHER_ROWS}
     * interesting ones: undone, or applied in an aborted transaction. All others are summarized per status, e.g. "+ 5
     * further eChanges applied".
     *
     * @param transaction the transaction
     * @param locations   the conflict locations
     */
    private void appendTransaction(Transaction transaction, List<Conflict.Location> locations) {
        String color = switch (transaction.outcome()) {
            case COMMITTED -> COMMITTED;
            case ABORTED -> ABORTED;
            default -> OTHER;
        };
        String outcome = switch (transaction.outcome()) {
            case COMMITTED -> "COMMITTED";
            case ABORTED -> "ABORTED";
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
            // failedAt is -1 if no eChange failed, e.g. if the transaction was not admitted
            String at = transaction.failedAt() < 0 ? "" : "eChange " + (transaction.failedAt() + 1) + " failed: ";
            rows.append("<tr><td colspan=\"4\" align=\"left\" balign=\"left\"><font color=\"#b00000\">").append(html(at + transaction.failure(), true))
                    .append("</font></td></tr>");
        }
        // per status text the number of eChanges without a row, sorted by status text
        Map<String, Integer> hidden = new TreeMap<>();
        int others = 0;
        for (Operation operation : transaction.operations()) {
            Step step = transaction.steps().get(operation.number() - 1);
            boolean atLocation = locations.stream().anyMatch(operation::isAt);
            // APPLYING/UNDOING: the apply or undo started but never ended, i.e. it threw
            boolean important = atLocation || step == Step.FAILED || step == Step.APPLYING || step == Step.UNDOING;
            boolean interesting = step == Step.UNDONE || transaction.outcome() == Outcome.ABORTED && step == Step.APPLIED;
            // others is only counted for interesting eChanges that are not important (&& binds before ||)
            if (full || important || interesting && others++ < MAX_OTHER_ROWS) {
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

    /**
     * Returns the status of an eChange as colored HTML text.
     *
     * <p>Green if applied, gray if not executed or undone normally, red otherwise (failed in bold, threw, or undone by
     * applying it forward).
     *
     * @param step          what happened to the eChange; null if it was not executed
     * @param undoneForward whether the rollback applied it forward again instead of backward
     */
    private static String status(Step step, boolean undoneForward) {
        String color = step == Step.APPLIED ? "#2a7a2a" : step == null || step == Step.UNDONE && !undoneForward ? "#777777" : "#b00000";
        return "<font color=\"" + color + "\">" + (step == Step.FAILED ? "<b>FAILED</b>" : statusText(step, undoneForward)) + "</font>";
    }

    /**
     * Returns the status of an eChange as text, e.g. "applied, then undone".
     *
     * @param step          what happened to the eChange; null if it was not executed
     * @param undoneForward whether the rollback applied it forward again instead of backward ("applied, undo applied it
     *                      again")
     */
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

    /** Appends the legend of the colors and the "blocked by" arrow. */
    private void appendLegend() {
        String rows = "<tr><td colspan=\"2\"><b>Legend</b></td></tr>"
                + "<tr><td bgcolor=\"" + COMMITTED + "\" width=\"16\"></td><td align=\"left\" balign=\"left\">transaction committed</td></tr>"
                + "<tr><td bgcolor=\"" + ABORTED + "\"></td><td align=\"left\" balign=\"left\">transaction aborted</td></tr>"
                + "<tr><td bgcolor=\"" + CHANGED + "\"></td><td align=\"left\" balign=\"left\">eChange on a conflict location / value changed in the round</td></tr>"
                + "<tr><td><font color=\"" + BLOCKED + "\">- - &gt;</font></td><td align=\"left\" balign=\"left\">blocked by (lock held by the other transaction)</td></tr>";
        appendTable("legend", new StringBuilder(rows));
    }

    /**
     * Appends a node with an HTML table as label.
     *
     * @param id   the node ID, e.g. "s1" or "\"R9 change 2/3\"" (quoted)
     * @param rows the HTML rows (tr elements) of the table
     */
    private void appendTable(String id, StringBuilder rows) {
        dot.append("  ").append(id).append(" [label=<<table border=\"0\" cellborder=\"1\" cellspacing=\"0\" cellpadding=\"3\">")
                .append(rows).append("</table>>];\n");
    }

    /**
     * Returns the text escaped for an HTML label, without wrapping.
     *
     * @param text e.g. "R9 change 2/3: ABORTED"
     */
    private static String html(String text) {
        return html(text, false);
    }

    /**
     * Returns the text escaped for an HTML label (&amp;, &lt;, &gt;), wrapped into lines if wrap.
     *
     * @param text e.g. "Added BOTSTravelSensor to BrakeSensors.elements"
     * @param wrap whether to wrap long text into lines (see {@link EChangeGraphExporter#wrap})
     */
    private static String html(String text, boolean wrap) {
        // wrapped before escaping, so that "&lt;" counts as one character
        String escaped = (wrap ? EChangeGraphExporter.wrap(text) : text).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        // an HTML label ignores \n; <br align="left"/> breaks the line and aligns it left instead of centered
        return escaped.replace("\n", "<br align=\"left\"/>");
    }

    /**
     * Returns the text as quoted DOT string; only quotes are escaped (enough for the IDs and titles used here).
     *
     * @param text e.g. "R9 change 2/3"
     */
    private static String quote(String text) {
        return '"' + text.replace("\"", "\\\"") + '"';
    }
}
