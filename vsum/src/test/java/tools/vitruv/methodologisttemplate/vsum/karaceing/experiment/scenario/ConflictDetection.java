package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ChangeNode;

/**
 * Finds and prints the eChange conflicts of two scenarios recorded alone.
 *
 * <p>An eChange conflict is a pair of eChanges, one of each scenario, that change the same element (same UUID). Elements
 * created by a scenario have a new random UUID, so only elements of the initial state can conflict. With the eChange graph
 * every conflict is traced back to the commits and reactions that caused it.
 */
public final class ConflictDetection {

    /**
     * How strongly two eChanges of the same element conflict.
     *
     * <ul>
     * <li>SAME_FEATURE: both change the same feature; the result depends on their order (e.g. a lost update).</li>
     * <li>SAME_ELEMENT: they change different features, or one creates/deletes the element (no feature); the order
     * matters only if a reaction reads what the other changed.</li>
     * </ul>
     */
    public enum Kind { SAME_FEATURE, SAME_ELEMENT }

    /**
     * A pair of eChanges of the same element, one of each scenario.
     *
     * @param a    the eChange of the first scenario
     * @param b    the eChange of the second scenario
     * @param kind whether they change the same feature or only the same element
     */
    public record EChangeConflict(ChangeNode a, ChangeNode b, Kind kind) {
        /** Returns who made the eChange of the first and of the second scenario, e.g. "role/reaction". */
        public String origins() {
            return a.origin().name().toLowerCase() + "/" + b.origin().name().toLowerCase();
        }
    }

    /** Prevents instances: only static methods. */
    private ConflictDetection() {
    }

    /**
     * Finds all conflicts between the eChanges of two scenarios.
     *
     * <p>Every eChange of a is paired with every eChange of b on an element with the same UUID; eChanges without UUID are
     * skipped. The result is sorted by the commit of a, then by the commit of b.
     *
     * @param a the eChange graph of the first scenario, e.g. of R1
     * @param b the eChange graph of the second scenario, e.g. of R7
     */
    public static List<EChangeConflict> find(EChangeGraph a, EChangeGraph b) {
        // nodes without UUID (e.g. an element created and deleted in one commit) cannot be compared, so they are skipped;
        // b grouped by UUID, so every node of a finds its partners directly
        Map<Uuid, List<ChangeNode>> nodesOfB = b.nodes().filter(node -> node.element() != null)
                .collect(Collectors.groupingBy(ChangeNode::element));
        List<EChangeConflict> conflicts = new ArrayList<>();
        a.nodes().filter(node -> node.element() != null).forEach(nodeOfA -> {
            // same UUID = same element; only elements of the initial state match (a created element gets a new random UUID)
            for (ChangeNode nodeOfB : nodesOfB.getOrDefault(nodeOfA.element(), List.of())) {
                // same non-null feature: the result depends on the order (lost update); another feature, or a null
                // feature (one creates/deletes the element): only the same element
                boolean sameFeature = nodeOfA.feature() != null && Objects.equals(nodeOfA.feature(), nodeOfB.feature());
                conflicts.add(new EChangeConflict(nodeOfA, nodeOfB, sameFeature ? Kind.SAME_FEATURE : Kind.SAME_ELEMENT));
            }
        });
        // stable sort: by commit of a, then of b; within a commit pair the order of the nodes is kept
        conflicts.sort(Comparator.comparingInt((EChangeConflict conflict) -> conflict.a().commit().number())
                .thenComparingInt(conflict -> conflict.b().commit().number()));
        return conflicts;
    }

    /**
     * Prints the conflicts with the path of both eChanges and a table of their counts per origin and kind.
     *
     * <p>Consecutive conflicts with the same commit pair and element share one header line. Example:
     * <pre>
     * eChange conflicts of R1 and R7: 1 (0 on the same feature)
     *   R1 commit 2 x R7 commit 1, element FrontBrakeDisk (des.brakesystem):
     *     SAME_ELEMENT  role/role
     *       R1: R1 commit 2 > Changed FrontBrakeDisk ventilated false to true
     *       R7: R7 commit 1 > Changed FrontBrakeDisk brakeDiskThicknessInMM 4 to 3
     *
     * <p>  origin (R1/R7)       same feature  same element
     *   role/role                       0             1
     * </pre>
     *
     * @param a         the eChange graph of the first scenario, e.g. of R1
     * @param b         the eChange graph of the second scenario, e.g. of R7
     * @param conflicts their conflicts, as {@link #find} returns them
     */
    public static void print(EChangeGraph a, EChangeGraph b, List<EChangeConflict> conflicts) {
        long sameFeature = conflicts.stream().filter(conflict -> conflict.kind() == Kind.SAME_FEATURE).count();
        StringBuilder out = new StringBuilder("\neChange conflicts of " + a.scenario() + " and " + b.scenario() + ": "
                + conflicts.size() + " (" + sameFeature + " on the same feature)\n");
        String group = null;
        // per origins, e.g. "role/reaction", the counts indexed by Kind.ordinal(): [same feature, same element]
        Map<String, long[]> counts = new TreeMap<>();
        for (EChangeConflict conflict : conflicts) {
            String header = a.scenario() + " commit " + conflict.a().commit().number() + " x " + b.scenario() + " commit "
                    + conflict.b().commit().number() + ", element " + conflict.a().elementName() + " (" + conflict.a().model() + ")";
            // a new header line whenever commit pair or element differ from those of the previous conflict
            if (!header.equals(group)) {
                out.append("  ").append(header).append(":\n");
                group = header;
            }
            out.append(String.format("    %-13s %s%n", conflict.kind(), conflict.origins()));
            out.append("      ").append(a.scenario()).append(": ").append(EChangeGraph.path(conflict.a())).append('\n');
            out.append("      ").append(b.scenario()).append(": ").append(EChangeGraph.path(conflict.b())).append('\n');
            counts.computeIfAbsent(conflict.origins(), origins -> new long[2])[conflict.kind().ordinal()]++;
        }
        // the counts table: one row per origins (sorted by the TreeMap), one column per kind
        out.append(String.format("%n  %-20s %12s %13s%n", "origin (" + a.scenario() + "/" + b.scenario() + ")", "same feature", "same element"));
        counts.forEach((origins, count) -> out.append(String.format("  %-20s %12d %13d%n", origins, count[0], count[1])));
        if (counts.isEmpty()) {
            out.append("  none\n");
        }
        System.out.println(out);
    }
}
