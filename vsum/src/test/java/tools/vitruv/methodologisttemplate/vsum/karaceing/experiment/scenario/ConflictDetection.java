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
 * Finds and prints the conflicts of two scenarios recorded alone: pairs of eChanges, one of each scenario, that change the
 * same element (same UUID). Elements created by a scenario have a new random UUID, so only elements of the initial state
 * can conflict. With the eChange graph every conflict is traced back to the commits and reactions that caused it.
 */
public final class ConflictDetection {

    /**
     * How strongly two eChanges of the same element conflict: on the same feature (the result depends on their order) or on
     * different features, or one creates/deletes the element (the order matters only if a reaction reads what the other
     * changed).
     */
    public enum Kind { SAME_FEATURE, SAME_ELEMENT }

    /** A pair of eChanges of the same element, a of the first and b of the second scenario. */
    public record EChangeConflict(ChangeNode a, ChangeNode b, Kind kind) {
        /** E.g. "role/reaction": who made the eChange of the first and of the second scenario. */
        public String origins() {
            return a.origin().name().toLowerCase() + "/" + b.origin().name().toLowerCase();
        }
    }

    private ConflictDetection() {
    }

    /** All conflicts of the eChanges of a and b, ordered by the commits of a and b. */
    public static List<EChangeConflict> find(EChangeGraph a, EChangeGraph b) {
        Map<Uuid, List<ChangeNode>> nodesOfB = b.nodes().filter(node -> node.element() != null)
                .collect(Collectors.groupingBy(ChangeNode::element));
        List<EChangeConflict> conflicts = new ArrayList<>();
        a.nodes().filter(node -> node.element() != null).forEach(nodeOfA -> {
            for (ChangeNode nodeOfB : nodesOfB.getOrDefault(nodeOfA.element(), List.of())) {
                boolean sameFeature = nodeOfA.feature() != null && Objects.equals(nodeOfA.feature(), nodeOfB.feature());
                conflicts.add(new EChangeConflict(nodeOfA, nodeOfB, sameFeature ? Kind.SAME_FEATURE : Kind.SAME_ELEMENT));
            }
        });
        conflicts.sort(Comparator.comparingInt((EChangeConflict conflict) -> conflict.a().commit().number())
                .thenComparingInt(conflict -> conflict.b().commit().number()));
        return conflicts;
    }

    /**
     * Prints the conflicts grouped by the pair of commits, each with the path of both eChanges, and how many there are per
     * origin and kind. Example:
     * <pre>
     * eChange conflicts of R1 and R7: 1 (0 on the same feature)
     *   R1 commit 2 x R7 commit 1, element FrontBrakeDisk (des.brakesystem):
     *     SAME_ELEMENT  role/role
     *       R1: R1 commit 2 > Changed FrontBrakeDisk ventilated false to true
     *       R7: R7 commit 1 > Changed FrontBrakeDisk brakeDiskThicknessInMM 4 to 3
     *
     *   origin (R1/R7)       same feature  same element
     *   role/role                       0             1
     * </pre>
     */
    public static void print(EChangeGraph a, EChangeGraph b, List<EChangeConflict> conflicts) {
        long sameFeature = conflicts.stream().filter(conflict -> conflict.kind() == Kind.SAME_FEATURE).count();
        StringBuilder out = new StringBuilder("\neChange conflicts of " + a.scenario() + " and " + b.scenario() + ": "
                + conflicts.size() + " (" + sameFeature + " on the same feature)\n");
        String group = null;
        Map<String, long[]> counts = new TreeMap<>();
        for (EChangeConflict conflict : conflicts) {
            String header = a.scenario() + " commit " + conflict.a().commit().number() + " x " + b.scenario() + " commit "
                    + conflict.b().commit().number() + ", element " + conflict.a().elementName() + " (" + conflict.a().model() + ")";
            if (!header.equals(group)) {
                out.append("  ").append(header).append(":\n");
                group = header;
            }
            out.append(String.format("    %-13s %s%n", conflict.kind(), conflict.origins()));
            out.append("      ").append(a.scenario()).append(": ").append(EChangeGraph.path(conflict.a())).append('\n');
            out.append("      ").append(b.scenario()).append(": ").append(EChangeGraph.path(conflict.b())).append('\n');
            counts.computeIfAbsent(conflict.origins(), origins -> new long[2])[conflict.kind().ordinal()]++;
        }
        out.append(String.format("%n  %-20s %12s %13s%n", "origin (" + a.scenario() + "/" + b.scenario() + ")", "same feature", "same element"));
        counts.forEach((origins, count) -> out.append(String.format("  %-20s %12d %13d%n", origins, count[0], count[1])));
        if (counts.isEmpty()) {
            out.append("  none\n");
        }
        System.out.println(out);
    }
}
