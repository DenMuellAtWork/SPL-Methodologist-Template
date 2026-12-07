package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import tools.vitruv.change.atomic.uuid.Uuid;

/**
 * Holds the eChanges of a scenario as a graph of who made which eChange.
 *
 * <p>Per commit it holds the eChanges of the role and, for every reaction that fired, the eChange that triggered it and
 * the eChanges it made. Built by {@link EChangeGraphRecorder}. Example (R1, commit 2):
 * <pre>
 * [role] Changed FrontBrakeDisk ventilated false to true
 *   -> overlapBrakesystemToBom::DiskVentilatedChanged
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
     * One eChange in the VSUM.
     *
     * @param id          the ID, e.g. "R1.c2.n5"
     * @param commit      the commit the eChange belongs to
     * @param origin      who made the eChange
     * @param cause       the reaction execution that made it; null for the role and unknown ones
     * @param depth       0 for the role, n for the eChanges of the n-th reaction in a chain (1 for unknown ones)
     * @param text        the short description, e.g. "Changed FrontBrakeDisk ventilated false to true"
     * @param element     the UUID of the changed element; null if it has none (e.g. created and deleted in the commit)
     * @param elementName the short name of the changed element, e.g. "FrontBrakeDisk"; "?" if there is none
     * @param feature     the changed feature, e.g. "ventilated"; null for creating, deleting and root changes
     * @param model       the model file, e.g. "des.brakesystem"; "?" if unknown
     */
    public record ChangeNode(String id, Commit commit, Origin origin, ReactionExecution cause, int depth, String text,
            Uuid element, String elementName, String feature, String model) {
        // identity: two eChanges with the same values must stay two nodes, and the generated equals/hashCode would
        // recurse endlessly (cause -> effects -> this node)
        /** Compares by identity. */
        @Override public boolean equals(Object other) { return this == other; }
        /** The identity hash code. */
        @Override public int hashCode() { return System.identityHashCode(this); }
        /** The ID and text, e.g. "R1.c2.n5 Changed FrontBrakeDisk ventilated false to true", without the cause. */
        @Override public String toString() { return id + " " + text; }
    }

    /**
     * A reaction that fired on the trigger and made the effects (possibly none).
     *
     * @param id       the ID, e.g. "R1.c2.x3"
     * @param trigger  the eChange the reaction fired on
     * @param reaction the reaction, e.g. "overlapBrakesystemToBom::DiskVentilatedChanged"
     * @param effects  the eChanges the reaction made, in their order
     */
    public record ReactionExecution(String id, ChangeNode trigger, String reaction, List<ChangeNode> effects) {
        // identity for the same reasons as ChangeNode (equal values stay two executions, no recursion via the effects)
        /** Compares by identity. */
        @Override public boolean equals(Object other) { return this == other; }
        /** The identity hash code. */
        @Override public int hashCode() { return System.identityHashCode(this); }
    }

    /** One commit of a view and everything it caused. */
    public static final class Commit {
        /** The scenario the commit was recorded in, e.g. "R1" (also in a replay). */
        private final String scenario;
        /** The number of the commit in its scenario, starting at 1. */
        private final int number;
        final List<ChangeNode> roleChanges = new ArrayList<>();
        /** The reaction executions in the order the reactions ran. */
        final List<ReactionExecution> executions = new ArrayList<>();
        /** eChanges the VSUM recorded that no reaction execution made (normally none). */
        final List<ChangeNode> unknownChanges = new ArrayList<>();
        /** Number of eChanges recorded for reactions that the VSUM did not record; they are left out (normally 0). */
        int discardedEffects;

        /**
         * Creates an empty commit.
         *
         * @param scenario the scenario the commit was recorded in, e.g. "R1"
         * @param number   the number of the commit in its scenario, e.g. 2
         */
        Commit(String scenario, int number) {
            this.scenario = scenario;
            this.number = number;
        }

        /** The scenario the commit was recorded in, e.g. "R1". */
        public String scenario() { return scenario; }
        /** The number of the commit in its scenario, e.g. 2. */
        public int number() { return number; }
        /** The ID, e.g. "R1.c2", the prefix of the IDs of its nodes. */
        public String id() { return scenario + ".c" + number; }
        /** The eChanges of the role. */
        public List<ChangeNode> roleChanges() { return roleChanges; }
        /** The reaction executions in the order the reactions ran. */
        public List<ReactionExecution> executions() { return executions; }
        /** The eChanges the VSUM recorded that no reaction execution made. */
        public List<ChangeNode> unknownChanges() { return unknownChanges; }
        /** The number of eChanges recorded for reactions that the VSUM did not record. */
        public int discardedEffects() { return discardedEffects; }

        /** All eChanges: of the role, of the reactions (in the order they ran) and unknown ones. */
        public Stream<ChangeNode> nodes() {
            return Stream.of(roleChanges.stream(), executions.stream().flatMap(execution -> execution.effects().stream()),
                    unknownChanges.stream()).flatMap(nodes -> nodes);
        }

        /**
         * Finds the reaction executions that fired on the eChange.
         *
         * @param node the triggering eChange
         */
        public List<ReactionExecution> executionsTriggeredBy(ChangeNode node) {
            return executions.stream().filter(execution -> execution.trigger() == node).toList();
        }

        /** The longest chain of reactions, e.g. 2 for role -> reaction -> reaction. */
        public int depth() {
            return nodes().mapToInt(ChangeNode::depth).max().orElse(0);
        }
    }

    /**
     * Creates an empty graph.
     *
     * @param scenario the scenario, e.g. "R1", or the replay, e.g. "parallel"
     */
    public EChangeGraph(String scenario) {
        this(scenario, new ArrayList<>());
    }

    /** All eChanges of all commits. */
    public Stream<ChangeNode> nodes() {
        return commits.stream().flatMap(Commit::nodes);
    }

    /**
     * Describes how the eChange came about, from the commit over the reactions to the eChange.
     *
     * <p>Example: "R1 commit 2 > Changed FrontBrakeDisk ventilated false to true >
     * overlapBrakesystemToBom::DiskVentilatedChanged > Changed StringParameterValue of DES-FrontBrakeDisc value solid
     * to vented". An unknown eChange gets " > ?" after the commit.
     *
     * @param node the eChange
     */
    public static String path(ChangeNode node) {
        if (node.cause() == null) { // role or unknown eChange: the start of the path
            return node.commit().scenario() + " commit " + node.commit().number() + (node.origin() == Origin.UNKNOWN ? " > ?" : "")
                    + " > " + node.text();
        }
        // recursion over the trigger of the reaction that made it, back to the commit
        return path(node.cause().trigger()) + " > " + node.cause().reaction() + " > " + node.text();
    }
}
