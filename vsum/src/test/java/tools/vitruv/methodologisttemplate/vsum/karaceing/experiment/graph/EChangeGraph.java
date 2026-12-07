package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import tools.vitruv.change.atomic.uuid.Uuid;

/**
 * The eChanges of a scenario as graph: per commit the eChanges of the role and, for every reaction that fired, the eChange
 * that triggered it and the eChanges it made. Built by {@link EChangeGraphRecorder}. Example (R1, commit 2):
 * <pre>
 * [role] Changed FrontBrakeDisk ventilated false to true
 *   -> brakesystem2bom::BrakeDiskChanged
 *        [1] Changed StringParameterValue of DES-FrontBrakeDisc value solid to vented
 * </pre>
 *
 * @param scenario the scenario, e.g. "R1", or the replay, e.g. "parallel"
 * @param commits  the commits in the order they were propagated
 */
public record EChangeGraph(String scenario, List<Commit> commits) {

    /** Who made an eChange: the role, a reaction, or unknown (the VSUM recorded it, but no reaction can be assigned). */
    public enum Origin { ROLE, REACTION, UNKNOWN }

    /**
     * One eChange in the VSUM. Compared by identity (two eChanges with the same values are two nodes).
     *
     * @param id      e.g. "R1.c2.n5"
     * @param cause   the reaction execution that made it; null for the role and unknown ones
     * @param depth   0 for the role, n for the eChanges of the n-th reaction in a chain
     * @param text    e.g. "Changed FrontBrakeDisk ventilated false to true"
     * @param element the UUID of the changed element; null if it has none (created and deleted in the commit)
     * @param feature e.g. "ventilated"; null for creating, deleting and root changes
     * @param model   e.g. "des.brakesystem"; "?" if unknown
     */
    public record ChangeNode(String id, Commit commit, Origin origin, ReactionExecution cause, int depth, String text,
            Uuid element, String elementName, String feature, String model) {
        @Override public boolean equals(Object other) { return this == other; }
        @Override public int hashCode() { return System.identityHashCode(this); }
        @Override public String toString() { return id + " " + text; }
    }

    /** A reaction that fired on the trigger and made the effects (possibly none), e.g. "R1.c2.x3 brakesystem2bom::BrakeDiskChanged". */
    public record ReactionExecution(String id, ChangeNode trigger, String reaction, List<ChangeNode> effects) {
        @Override public boolean equals(Object other) { return this == other; }
        @Override public int hashCode() { return System.identityHashCode(this); }
    }

    /** One commit of a view and everything it caused. */
    public static final class Commit {
        private final String scenario;
        private final int number;
        final List<ChangeNode> roleChanges = new ArrayList<>();
        final List<ReactionExecution> executions = new ArrayList<>();
        /** eChanges the VSUM recorded that no reaction execution made (normally none). */
        final List<ChangeNode> unknownChanges = new ArrayList<>();
        /** eChanges recorded for reactions that the VSUM did not record, left out (normally 0). */
        int discardedEffects;

        Commit(String scenario, int number) {
            this.scenario = scenario;
            this.number = number;
        }

        public String scenario() { return scenario; }
        public int number() { return number; }
        /** E.g. "R1.c2", the prefix of the IDs of its nodes. */
        public String id() { return scenario + ".c" + number; }
        public List<ChangeNode> roleChanges() { return roleChanges; }
        public List<ReactionExecution> executions() { return executions; }
        public List<ChangeNode> unknownChanges() { return unknownChanges; }
        public int discardedEffects() { return discardedEffects; }

        /** All eChanges: of the role, of the reactions (in the order they ran) and unknown ones. */
        public Stream<ChangeNode> nodes() {
            return Stream.of(roleChanges.stream(), executions.stream().flatMap(execution -> execution.effects().stream()),
                    unknownChanges.stream()).flatMap(nodes -> nodes);
        }

        public List<ReactionExecution> executionsTriggeredBy(ChangeNode node) {
            return executions.stream().filter(execution -> execution.trigger() == node).toList();
        }

        /** The longest chain of reactions, e.g. 2 for role -> reaction -> reaction. */
        public int depth() {
            return nodes().mapToInt(ChangeNode::depth).max().orElse(0);
        }
    }

    public EChangeGraph(String scenario) {
        this(scenario, new ArrayList<>());
    }

    /** All eChanges of all commits. */
    public Stream<ChangeNode> nodes() {
        return commits.stream().flatMap(Commit::nodes);
    }

    /** How the eChange came about, e.g. "R1 commit 2 > Changed FrontBrakeDisk ... > brakesystem2bom::BrakeDiskChanged > Changed ...". */
    public static String path(ChangeNode node) {
        if (node.cause() == null) {
            return node.commit().scenario() + " commit " + node.commit().number() + (node.origin() == Origin.UNKNOWN ? " > ?" : "")
                    + " > " + node.text();
        }
        return path(node.cause().trigger()) + " > " + node.cause().reaction() + " > " + node.text();
    }
}
