package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.uuidText;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.LoggingUtil.log;

import java.util.List;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ReactionExecution;

/**
 * Prints the causal tree of a commit: the eChanges of the role, below each of them the reactions it triggered and below
 * each reaction the eChanges it made, and so on. Example:
 * <pre>
 * 10:12:03.456 [R1] commit 2: 1 eChange of the role, 3 reactions fired, 4 eChanges by reactions, depth 2
 *   [role] Changed FrontBrakeDisk ventilated false to true   (des.brakesystem, UUID ord__s31-pWtKcUX1rHAbcYIl6Q)
 *    └─▶ brakesystem2bom::BrakeDiskChanged
 *         ├─ [1] Changed StringParameterValue of DES-FrontBrakeDisc value solid to vented   (karaceing.bom, UUID ...)
 *         │   └─▶ bom2cad::ParameterValueChanged
 *         │        └─ [2] Create FrontBrakeDiscVented   (des.cad, UUID ...)
 *         └─ [1] ...
 * </pre>
 * [n] is the depth: the number of reactions between the commit and the eChange. Reactions that fired but changed
 * nothing are counted in the first line, not printed.
 */
public final class CausalTreePrinter {

    /** Only static methods. */
    private CausalTreePrinter() {
    }

    /** Logs the summary line of the commit and prints its causal tree. */
    public static void print(Commit commit) {
        log(commit.scenario(), "commit " + commit.number() + ": " + summary(commit));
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
     * E.g. "1 eChange of the role, 3 reactions fired (2 without change), 4 eChanges by reactions, depth 2"; with
     * ", 1 eChange not assigned" if the VSUM recorded eChanges that could not be assigned to a reaction.
     */
    public static String summary(Commit commit) {
        long withoutChange = commit.executions().stream().filter(execution -> execution.effects().isEmpty()).count();
        long byReactions = commit.executions().stream().mapToLong(execution -> execution.effects().size()).sum();
        return commit.roleChanges().size() + " eChange(s) of the role, " + commit.executions().size() + " reactions fired ("
                + withoutChange + " without change), " + byReactions + " eChanges by reactions, depth " + commit.depth()
                + (commit.unknownChanges().isEmpty() ? "" : ", " + commit.unknownChanges().size() + " eChanges not assigned")
                + (commit.discardedEffects() == 0 ? "" : ", " + commit.discardedEffects() + " recorded eChanges not in the VSUM");
    }

    /** The reactions triggered by the node that changed something, each with its effects, as subtree. */
    private static void appendReactions(StringBuilder out, Commit commit, ChangeNode trigger, String indent) {
        List<ReactionExecution> reactions = commit.executionsTriggeredBy(trigger).stream()
                .filter(execution -> !execution.effects().isEmpty()).toList();
        for (int i = 0; i < reactions.size(); i++) {
            boolean lastReaction = i == reactions.size() - 1;
            ReactionExecution reaction = reactions.get(i);
            out.append(indent).append(lastReaction ? " └─▶ " : " ├─▶ ").append(reaction.reaction()).append('\n');
            String reactionIndent = indent + (lastReaction ? "      " : " │    ");
            List<ChangeNode> effects = reaction.effects();
            for (int j = 0; j < effects.size(); j++) {
                boolean lastEffect = j == effects.size() - 1;
                out.append(reactionIndent).append(lastEffect ? "└─ " : "├─ ").append(line(effects.get(j))).append('\n');
                appendReactions(out, commit, effects.get(j), reactionIndent + (lastEffect ? "   " : "│  "));
            }
        }
    }

    /** E.g. "[role] Changed FrontBrakeDisk ventilated false to true   (des.brakesystem, UUID ord__s31-pWtKcUX1rHAbcYIl6Q)". */
    private static String line(ChangeNode node) {
        String level = node.depth() == 0 ? "[role]" : "[" + node.depth() + "]";
        String uuid = node.element() == null ? "" : ", UUID " + uuidText(node.element());
        return level + " " + node.text() + "   (" + node.model() + uuid + ")";
    }
}
