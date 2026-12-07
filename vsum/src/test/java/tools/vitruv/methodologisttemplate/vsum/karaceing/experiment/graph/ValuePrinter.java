package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import java.util.ArrayList;
import java.util.List;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.Origin;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.Conflict.Value;

/**
 * Prints the {@link Conflict} of an experiment: the history of the locations in a run and their final values. Lists
 * are written as their difference to the initial value, e.g. "+ANF-R06, +ANF-R09" (added elements in their order in the
 * list, then removed ones with "-"); in the history only lists with more than {@link #MAX_LIST_SIZE} elements.
 */
public final class ValuePrinter {

    /** Longer lists are written as their difference to the initial value. */
    private static final int MAX_LIST_SIZE = 6;

    /** Only static methods. */
    private ValuePrinter() {
    }

    /**
     * Prints per conflict location every eChange of the run on it, in the order they were made, with the scenario, commit
     * and reaction that made it and the ID of the eChange (the same as in the eChange graph of the recording if the
     * reactions did the same), and the final value. Example:
     * <pre>
     * Value history of the conflict locations in the parallel run of R6 and R9
     *   commits in the order they were propagated: R9 c1, R6 c1, R9 c2, R9 c3, R6 c2, R6 c3
     *   BrakeSensors.elements (elec.electrical, UUID ord__fZHtT-qIoQizhXEynwPJcg)
     *     initial value: [FrontCaliperTemperatureSensor, FrontWheelSpeedSensor, ABSControlUnit]
     *     1. R9 commit 2  role  R9.c2.n2  Added BOTSTravelSensor to BrakeSensors.elements
     *     2. R6 commit 3  role  R6.c3.n1  Removed ABSControlUnit from BrakeSensors.elements
     *     final value: [FrontCaliperTemperatureSensor, FrontWheelSpeedSensor, BOTSTravelSensor]
     * </pre>
     *
     * @param values the values of the experiment
     * @param run    the run, e.g. "parallel"; it must have a history (see {@link Conflict#startRun})
     */
    public static void printHistory(Conflict values, String run) {
        StringBuilder out = new StringBuilder("\nValue history of the conflict locations in the " + run + " run of " + values.pair() + "\n");
        out.append("  commits in the order they were propagated: ").append(values.commitOrder(run)).append('\n');
        if (values.locations().isEmpty()) {
            out.append("  no conflict locations\n");
        }
        for (Conflict.Location location : values.locations()) {
            Value initial = values.initialValue(location);
            out.append("  ").append(location.withUuid()).append('\n');
            out.append("    initial value: ").append(showInitial(initial, MAX_LIST_SIZE)).append('\n');
            List<List<String>> rows = new ArrayList<>();
            for (ChangeNode node : values.history(run, location)) {
                rows.add(List.of((rows.size() + 1) + ".", node.commit().scenario() + " commit " + node.commit().number(), madeBy(node),
                        node.id(), node.text()));
            }
            appendTable(out, "    ", rows);
            if (rows.isEmpty()) {
                out.append("    no eChange in this run\n");
            }
            out.append("    final value: ").append(show(values.finalValue(run, location), initial, MAX_LIST_SIZE)).append('\n');
        }
        System.out.print(out);
    }

    /**
     * Prints the value of every conflict location before the runs and at the end of every run; values that differ from the
     * first run are marked with "*". Example:
     * <pre>
     * Final values of the conflict locations of R6 and R9 (* = differs from sequential)
     *   location                                         initial       sequential          parallel
     *   DESRequirements.requirements (prj.requirements)  294 elements  +ANF-R06, +ANF-R09  +ANF-R09, +ANF-R06 *
     * </pre>
     */
    public static void printFinalValues(Conflict values) {
        List<String> runs = values.runs();
        String reference = runs.isEmpty() ? "" : runs.getFirst();
        StringBuilder out = new StringBuilder("\nFinal values of the conflict locations of " + values.pair() + " (* = differs from "
                + reference + ")\n");
        List<List<String>> rows = new ArrayList<>();
        List<String> header = new ArrayList<>(List.of("location", "initial"));
        header.addAll(runs);
        rows.add(header);
        for (Conflict.Location location : values.locations()) {
            Value initial = values.initialValue(location);
            List<String> row = new ArrayList<>(List.of(location.toString(), showInitial(initial, 0)));
            for (String run : runs) {
                Value value = values.finalValue(run, location);
                row.add(show(value, initial, 0) + (value.equals(values.finalValue(reference, location)) ? "" : " *"));
            }
            rows.add(row);
        }
        appendTable(out, "  ", rows);
        if (values.locations().isEmpty()) {
            out.append("  no conflict locations\n");
        }
        System.out.print(out);
    }

    /**
     * The value in short form as in the history: a list with more than {@link #MAX_LIST_SIZE} elements as its difference to
     * the initial value, e.g. "+ANF-R06, +ANF-R09".
     */
    public static String shortText(Value value, Value initial) {
        return show(value, initial, MAX_LIST_SIZE);
    }

    /** The initial value in short form as in the history, a list with more than {@link #MAX_LIST_SIZE} elements e.g. "294 elements". */
    public static String shortText(Value initial) {
        return showInitial(initial, MAX_LIST_SIZE);
    }

    /** The initial value in short form; a list with more than maxListSize elements as e.g. "294 elements". */
    private static String showInitial(Value initial, int maxListSize) {
        return initial.elements() == null || initial.elements().size() <= maxListSize ? initial.text() : initial.elements().size() + " elements";
    }

    /**
     * The value in short form; a list with more than maxListSize elements as its difference to the initial value, e.g.
     * "+ANF-R06, +ANF-R09, -ANF-003", "same elements, other order" or "unchanged".
     */
    private static String show(Value value, Value initial, int maxListSize) {
        if (value.elements() == null || initial.elements() == null || value.elements().size() <= maxListSize) {
            return value.text();
        }
        List<String> changes = new ArrayList<>();
        value.elements().stream().filter(element -> !initial.elements().contains(element)).forEach(element -> changes.add("+" + element));
        initial.elements().stream().filter(element -> !value.elements().contains(element)).forEach(element -> changes.add("-" + element));
        if (!changes.isEmpty()) {
            return String.join(", ", changes);
        }
        return value.elements().equals(initial.elements()) ? "unchanged" : "same elements, other order";
    }

    /** E.g. "role", "reaction bom2cad::ParameterValueChanged". */
    private static String madeBy(ChangeNode node) {
        if (node.origin() == Origin.REACTION) {
            return "reaction " + node.cause().reaction();
        }
        return node.origin().name().toLowerCase();
    }

    /** The rows as table, every column as wide as its widest cell, every line starting with the indent. */
    private static void appendTable(StringBuilder out, String indent, List<List<String>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        int[] widths = new int[rows.getFirst().size()];
        for (List<String> row : rows) {
            for (int column = 0; column < row.size(); column++) {
                widths[column] = Math.max(widths[column], row.get(column).length());
            }
        }
        for (List<String> row : rows) {
            StringBuilder line = new StringBuilder(indent);
            for (int column = 0; column < row.size(); column++) {
                line.append(String.format("%-" + widths[column] + "s", row.get(column))).append("  ");
            }
            out.append(line.toString().stripTrailing()).append('\n');
        }
    }
}
