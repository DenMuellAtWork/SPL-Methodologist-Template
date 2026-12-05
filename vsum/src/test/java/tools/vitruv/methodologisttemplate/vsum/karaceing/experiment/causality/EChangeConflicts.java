package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Origin;

/**
 * Conflicts between the eChanges of two scenarios: pairs of eChanges, one of each scenario, that change the same element
 * (same UUID). Elements created by a scenario have a new random UUID, so only elements of the initial state can conflict.
 * A conflict is
 * <ul>
 * <li>{@link Kind#SAME_FEATURE}: both change the same feature of the element, e.g. both set FrontBrakeDisk.ventilated -
 * the result depends on their order (lost update),</li>
 * <li>{@link Kind#SAME_ELEMENT}: they change different features of the element, or one creates/deletes it - the order
 * matters only if a reaction reads what the other changed.</li>
 * </ul>
 * With the causal graph every conflict is traced back to the commits and reactions that caused it, e.g. a conflict
 * between a reaction of R1 and the role of R7 is invisible when only the views are compared.
 */
public final class EChangeConflicts {

    /** How strongly two eChanges of the same element conflict. */
    public enum Kind {
        /** Same element and same feature. */
        SAME_FEATURE,
        /** Same element, different features. */
        SAME_ELEMENT
    }

    /** A pair of conflicting eChanges, a of the first and b of the second scenario. */
    public record Conflict(ChangeNode a, ChangeNode b, Kind kind) {

        /** E.g. "role/reaction": who made the eChange of the first and of the second scenario. */
        public String origins() {
            return name(a.origin()) + "/" + name(b.origin());
        }

        private static String name(Origin origin) {
            return origin.name().toLowerCase();
        }
    }

    /** Only static methods. */
    private EChangeConflicts() {
    }

    /** All conflicts of the eChanges of a and b, ordered by commit of a, commit of b and node. */
    public static List<Conflict> find(CausalGraph a, CausalGraph b) {
        Map<Object, List<ChangeNode>> nodesOfB = b.nodes().filter(node -> node.element() != null)
                .collect(Collectors.groupingBy(ChangeNode::element));
        List<Conflict> conflicts = new ArrayList<>();
        a.nodes().filter(node -> node.element() != null).forEach(nodeOfA -> {
            for (ChangeNode nodeOfB : nodesOfB.getOrDefault(nodeOfA.element(), List.of())) {
                boolean sameFeature = nodeOfA.feature() != null && Objects.equals(nodeOfA.feature(), nodeOfB.feature());
                conflicts.add(new Conflict(nodeOfA, nodeOfB, sameFeature ? Kind.SAME_FEATURE : Kind.SAME_ELEMENT));
            }
        });
        conflicts.sort(Comparator.comparingInt((Conflict conflict) -> conflict.a().commit().number())
                .thenComparingInt(conflict -> conflict.b().commit().number()));
        return conflicts;
    }

    /**
     * Prints the conflicts grouped by the pair of commits, each with the causal path of both eChanges, and a table how
     * many conflicts there are per origin (role or reaction) and kind. Example:
     * <pre>
     * eChange conflicts of R1 and R7: 2 (1 on the same feature)
     *   R1 commit 2 x R7 commit 1, element FrontBrakeDisk (des.brakesystem):
     *     SAME_ELEMENT  role/role
     *       R1: R1 commit 2 > Changed FrontBrakeDisk ventilated false to true
     *       R7: R7 commit 1 > Changed FrontBrakeDisk wearLimit 0.0 to 2.0
     *
     *   origin (R1/R7)       same feature  same element
     *   role/role                       0             1
     * </pre>
     */
    public static void print(CausalGraph a, CausalGraph b, List<Conflict> conflicts) {
        long sameFeature = conflicts.stream().filter(conflict -> conflict.kind() == Kind.SAME_FEATURE).count();
        StringBuilder out = new StringBuilder("\neChange conflicts of " + a.scenario() + " and " + b.scenario() + ": "
                + conflicts.size() + " (" + sameFeature + " on the same feature)\n");
        String group = null;
        for (Conflict conflict : conflicts) {
            String header = a.scenario() + " commit " + conflict.a().commit().number() + " x " + b.scenario() + " commit "
                    + conflict.b().commit().number() + ", element " + conflict.a().elementName() + " (" + conflict.a().model() + ")";
            if (!header.equals(group)) {
                out.append("  ").append(header).append(":\n");
                group = header;
            }
            out.append(String.format("    %-13s %s%n", conflict.kind(), conflict.origins()));
            out.append("      ").append(a.scenario()).append(": ").append(CausalGraph.path(conflict.a())).append('\n');
            out.append("      ").append(b.scenario()).append(": ").append(CausalGraph.path(conflict.b())).append('\n');
        }
        out.append(table(a, b, conflicts));
        System.out.println(out);
    }

    /** The number of conflicts per origin pair and kind, as aligned table. */
    private static String table(CausalGraph a, CausalGraph b, List<Conflict> conflicts) {
        Map<String, long[]> counts = new TreeMap<>();
        for (Conflict conflict : conflicts) {
            counts.computeIfAbsent(conflict.origins(), origins -> new long[2])[conflict.kind().ordinal()]++;
        }
        StringBuilder out = new StringBuilder(String.format("%n  %-20s %12s %13s%n", "origin (" + a.scenario() + "/" + b.scenario() + ")",
                "same feature", "same element"));
        counts.forEach((origins, count) -> out.append(String.format("  %-20s %12d %13d%n", origins, count[0], count[1])));
        if (counts.isEmpty()) {
            out.append("  none\n");
        }
        return out.toString();
    }
}
