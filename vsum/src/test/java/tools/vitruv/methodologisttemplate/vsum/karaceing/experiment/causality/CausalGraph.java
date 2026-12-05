package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import tools.vitruv.change.atomic.uuid.Uuid;

/**
 * The causal graph of a scenario: for every commit the atomic changes (eChanges) of the role and, for every reaction that
 * fired, the eChange that triggered it and the eChanges it made. Built by {@link PropagationTracker} while the scenario is
 * recorded. Example (R1, commit 2):
 * <pre>
 * commit 2
 *   [role] Changed FrontBrakeDisk ventilated false to true
 *     -> reaction brakesystem2bom::BrakeDiskChanged
 *          [1] Changed StringParameterValue of DES-FrontBrakeDisc value solid to vented
 *            -> reaction bom2cad::ParameterValueChanged
 *                 [2] Create FrontBrakeDiscVented
 * </pre>
 * The graph is a forest: every eChange of a reaction has exactly one cause, the reaction execution that made it, and
 * every reaction execution has exactly one trigger, the eChange it reacted to.
 */
public final class CausalGraph {

    /** Who made an eChange. */
    public enum Origin {
        /** The role, in a view: the eChange was committed. */
        ROLE,
        /** A reaction, as consequence of another eChange. */
        REACTION,
        /** The VSUM recorded it during the propagation, but it could not be assigned to a reaction execution. */
        UNKNOWN
    }

    /**
     * One eChange in the VSUM.
     *
     * @param id          unique in the graph of the scenario, e.g. "R1.c2.n5"
     * @param commit      the commit that caused it, directly or by reactions
     * @param origin      who made it
     * @param cause       the reaction execution that made it; null for the eChanges of the role and unknown ones
     * @param depth       0 for the eChanges of the role, n for the eChanges of the n-th reaction in a chain
     * @param text        the short form, e.g. "Changed FrontBrakeDisk ventilated false to true"
     * @param element     the UUID of the changed element, null if it has none (created and deleted in the same commit)
     * @param elementName the name of the changed element, e.g. "FrontBrakeDisk"
     * @param feature     the name of the changed feature, e.g. "ventilated"; null for creating, deleting and root changes
     * @param model       the file of the changed element, e.g. "des.brakesystem"; "?" if unknown (element created and
     *                    deleted in the same commit)
     */
    public record ChangeNode(String id, Commit commit, Origin origin, ReactionExecution cause, int depth, String text,
            Uuid element, String elementName, String feature, String model) {

        /** Identity: two eChanges with the same values are still two nodes (and cause would recurse). */
        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }

        /** E.g. "R1.c2.n1 Changed FrontBrakeDisk ventilated false to true". */
        @Override
        public String toString() {
            return id + " " + text;
        }
    }

    /**
     * One execution of a reaction: it reacted to the trigger and made the effects (possibly none, if its routines changed
     * nothing).
     *
     * @param id       unique in the graph of the scenario, e.g. "R1.c2.x3"
     * @param trigger  the eChange the reaction reacted to
     * @param reaction the reactions file and the reaction, e.g. "brakesystem2bom::BrakeDiskChanged"
     * @param effects  the eChanges the reaction made, in their order
     */
    public record ReactionExecution(String id, ChangeNode trigger, String reaction, List<ChangeNode> effects) {

        /** Identity, as for {@link ChangeNode} (the effects refer back to this execution). */
        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }

        /** E.g. "R1.c2.x1 brakesystem2bom::BrakeDiskChanged". */
        @Override
        public String toString() {
            return id + " " + reaction;
        }
    }

    /** One commit of a view of the scenario and everything it caused. */
    public static final class Commit {
        private final String scenario;
        private final int number;
        final List<ChangeNode> roleChanges = new ArrayList<>();
        final List<ReactionExecution> executions = new ArrayList<>();
        final List<ChangeNode> unknownChanges = new ArrayList<>();
        int discardedEffects;

        Commit(String scenario, int number) {
            this.scenario = scenario;
            this.number = number;
        }

        /** The scenario, e.g. "R1". */
        public String scenario() {
            return scenario;
        }

        /** The number of the commit in the scenario, starting with 1 (= the number of the change in the report). */
        public int number() {
            return number;
        }

        /** E.g. "R1.c2"; the prefix of the IDs of its nodes. */
        public String id() {
            return scenario + ".c" + number;
        }

        /** The eChanges committed by the role, in their order. */
        public List<ChangeNode> roleChanges() {
            return roleChanges;
        }

        /** The executions of reactions, in the order they ran. */
        public List<ReactionExecution> executions() {
            return executions;
        }

        /** The eChanges the VSUM recorded that could not be assigned to a reaction execution (normally none). */
        public List<ChangeNode> unknownChanges() {
            return unknownChanges;
        }

        /**
         * How many eChanges the tracker recorded for reactions that the VSUM did not record, so they are not in the graph
         * (e.g. a DeleteEObject for an element one reaction removes and another adds again); normally 0.
         */
        public int discardedEffects() {
            return discardedEffects;
        }

        /** All eChanges of the commit: of the role, of the reactions and unknown ones. */
        public Stream<ChangeNode> nodes() {
            return Stream.of(roleChanges.stream(), executions.stream().flatMap(execution -> execution.effects().stream()),
                    unknownChanges.stream()).flatMap(nodes -> nodes);
        }

        /** The executions triggered by the eChange, e.g. the reactions to "Changed FrontBrakeDisk ventilated false to true". */
        public List<ReactionExecution> executionsTriggeredBy(ChangeNode node) {
            return executions.stream().filter(execution -> execution.trigger() == node).toList();
        }

        /** The length of the longest chain of reactions, e.g. 2 for role -> reaction -> reaction; 0 if no reaction changed anything. */
        public int depth() {
            return nodes().mapToInt(ChangeNode::depth).max().orElse(0);
        }

        /** The files changed by the role, e.g. "des.brakesystem". */
        public List<String> roleModels() {
            return roleChanges.stream().map(ChangeNode::model).distinct().sorted().toList();
        }
    }

    private final String scenario;
    private final List<Commit> commits = new ArrayList<>();

    /** @param scenario the scenario, e.g. "R1" */
    public CausalGraph(String scenario) {
        this.scenario = scenario;
    }

    /** The scenario, e.g. "R1". */
    public String scenario() {
        return scenario;
    }

    /** The commits in their order. */
    public List<Commit> commits() {
        return commits;
    }

    /** All eChanges of all commits. */
    public Stream<ChangeNode> nodes() {
        return commits.stream().flatMap(Commit::nodes);
    }

    /**
     * How the eChange came about, from the commit to the eChange, e.g.
     * "R1 commit 2 > Changed FrontBrakeDisk ventilated false to true > brakesystem2bom::BrakeDiskChanged > Changed ...".
     */
    public static String path(ChangeNode node) {
        if (node.cause() == null) {
            return node.commit().scenario() + " commit " + node.commit().number() + (node.origin() == Origin.UNKNOWN ? " > ?" : "")
                    + " > " + node.text();
        }
        ReactionExecution cause = node.cause();
        return path(cause.trigger()) + " > " + cause.reaction() + " > " + node.text();
    }

    void add(Commit commit) {
        commits.add(commit);
    }
}
