package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.describe;
import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.shortReport;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.CompositeChange;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Origin;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ReactionExecution;

/**
 * Verifies that the causal graph ({@link tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.PropagationTracker})
 * contains every eChange of every commit, at the right level of the recursion, independently of how the graph is built:
 * a second listener takes the eChanges the VSUM itself recorded during the propagation (the role's and the consequential
 * changes of all rounds) and their level in the tree of PropagatedChanges (the eChanges of the reactions to a level-n
 * eChange are on level n+1). Per commit the multisets of (level, eChange) of the VSUM and (depth, eChange) of the graph
 * must be equal. It also checks the structure of the graph (every reaction eChange has its reaction execution as cause,
 * one level below its trigger) and prints what was found.
 *
 * Run with
 * ./mvnw -o -pl vsum -am test -Dtest=VerifyCausalGraph -Dsurefire.failIfNoSpecifiedTests=false
 */
class VerifyCausalGraph {

    /** What the VSUM recorded for one commit: per eChange "level: text", and the number of equal detailed descriptions. */
    private record Expected(List<String> eChanges, int maxLevel, int ambiguous) {
    }

    @ParameterizedTest
    @ValueSource(strings = { "R1", "R2", "R3", "R4", "R5", "R6", "R7", "R8", "R9" })
    void graphContainsAllEChangesOfTheVsum(String scenario, @TempDir Path vsumFolder) throws Exception {
        List<Expected> expected = new ArrayList<>();
        RecordingScenarioTest test = ScenarioRunner.record(vsumFolder, scenario,
                recording -> recording.vsum.addChangePropagationListener(new ChangePropagationListener() {
                    @Override
                    public void startedChangePropagation(VitruviusChange<Uuid> change) {
                    }

                    @Override
                    public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                        expected.add(expected(propagated));
                    }
                }));
        CausalGraph graph = test.causalGraph();
        assertEquals(expected.size(), graph.commits().size(), scenario + ": every commit is in the graph");

        System.out.println("\nVerification of the causal graph of " + scenario);
        System.out.printf("  %-6s %13s %14s %9s %20s %10s %10s%n", "commit", "VSUM eChanges", "graph eChanges", "max depth",
                "recursive reactions", "discarded", "ambiguous");
        for (int i = 0; i < expected.size(); i++) {
            Commit commit = graph.commits().get(i);
            List<String> actual = commit.nodes().map(node -> node.depth() + ": " + node.text()).toList();
            assertEquals(sorted(expected.get(i).eChanges()), sorted(actual), scenario + " commit " + (i + 1) + ": (depth, eChange) of graph and VSUM");
            assertTrue(commit.unknownChanges().isEmpty(), scenario + " commit " + (i + 1) + ": every eChange of a reaction is assigned");
            assertEquals(expected.get(i).maxLevel(), commit.depth(), scenario + " commit " + (i + 1) + ": depth of the recursion");
            checkStructure(commit);
            long recursive = commit.executions().stream().filter(execution -> execution.trigger().depth() > 0).count();
            System.out.printf("  %-6d %13d %14d %9d %20d %10d %10d%n", i + 1, expected.get(i).eChanges().size(), actual.size(),
                    commit.depth(), recursive, commit.discardedEffects(), expected.get(i).ambiguous());
        }
    }

    /**
     * The eChanges the VSUM recorded in the propagation with their level: the eChanges of the role (original changes
     * that are no consequential change of an earlier round) on level 0, the consequential changes of a round on the level
     * of its original change + 1. Computed when the propagation is finished, like the graph, so the texts are equal.
     */
    private static Expected expected(Iterable<PropagatedChange> propagated) {
        Map<VitruviusChange<EObject>, Integer> levelOfChange = new IdentityHashMap<>();
        List<String> eChanges = new ArrayList<>();
        List<String> descriptions = new ArrayList<>();
        int maxLevel = 0;
        for (PropagatedChange change : propagated) {
            Integer level = levelOfChange.get(change.getOriginalChange());
            if (level == null) { // a change of the role
                level = 0;
                for (EChange<EObject> eChange : change.getOriginalChange().getEChanges()) {
                    eChanges.add("0: " + shortReport(eChange));
                    descriptions.add(describe(eChange, Set.of()));
                }
            }
            VitruviusChange<EObject> consequential = change.getConsequentialChanges();
            for (EChange<EObject> eChange : consequential.getEChanges()) {
                eChanges.add((level + 1) + ": " + shortReport(eChange));
                descriptions.add(describe(eChange, Set.of()));
                maxLevel = Math.max(maxLevel, level + 1);
            }
            if (consequential instanceof CompositeChange<EObject, ?> composite) {
                for (VitruviusChange<EObject> next : composite.getChanges()) {
                    levelOfChange.put(next, level + 1);
                }
            }
        }
        return new Expected(eChanges, maxLevel, descriptions.size() - new HashSet<>(descriptions).size());
    }

    /** Every reaction execution has a trigger of the commit; every eChange of a reaction has it as cause, one level deeper. */
    private static void checkStructure(Commit commit) {
        Set<ChangeNode> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
        commit.nodes().forEach(nodes::add);
        for (ReactionExecution execution : commit.executions()) {
            assertTrue(nodes.contains(execution.trigger()), "trigger of " + execution + " is an eChange of the commit");
            for (ChangeNode effect : execution.effects()) {
                assertSame(execution, effect.cause(), "cause of " + effect);
                assertEquals(Origin.REACTION, effect.origin(), "origin of " + effect);
                assertEquals(execution.trigger().depth() + 1, effect.depth(), "depth of " + effect);
            }
        }
        commit.roleChanges().forEach(role -> assertEquals(0, role.depth(), "depth of " + role));
    }

    private static List<String> sorted(List<String> list) {
        return list.stream().sorted().toList();
    }
}
