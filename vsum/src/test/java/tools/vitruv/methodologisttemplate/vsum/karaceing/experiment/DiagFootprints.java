package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.ScenarioRunner.openInitialState;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.vitruv.dsls.reactions.runtime.access.AccessSummary;
import tools.vitruv.dsls.reactions.runtime.access.ReactionsPropagationFootprints;
import tools.vitruv.dsls.reactions.runtime.reactions.Reaction;

/** TEMPORARY diagnostic: which reactions of the template have res/corr keys in their footprint. To be deleted. */
public class DiagFootprints {
    @Test
    void footprints(@TempDir Path folder) throws Exception {
        RecordingScenarioTest target = openInitialState(folder, "fp");
        var footprints = new ReactionsPropagationFootprints(target.vsum.getChangePropagationSpecifications());
        List<Reaction> reactions = footprints.allReactions();
        int persists = 0, corrReads = 0, corrWrites = 0, unknownWrite = 0, unknownRead = 0, unknownDelete = 0;
        Set<String> persistingReactions = new TreeSet<>();
        Set<String> corrWriteKeys = new TreeSet<>();
        for (Reaction reaction : reactions) {
            AccessSummary s = footprints.summaryOf(reaction);
            if (s.persistsResources()) { persists++; persistingReactions.add(reaction.getClass().getName()); }
            if (!s.getCorrespondenceReads().isEmpty()) corrReads++;
            if (!s.getCorrespondenceWrites().isEmpty()) { corrWrites++; corrWriteKeys.addAll(s.getCorrespondenceWrites()); }
            if (s.hasUnknownWrite()) unknownWrite++;
            if (s.hasUnknownRead()) unknownRead++;
            if (s.hasUnknownDelete()) unknownDelete++;
        }
        System.out.println("DIAGFP reactions=" + reactions.size() + " persistsResources=" + persists + " corrReads=" + corrReads
                + " corrWrites=" + corrWrites + " unknownRead=" + unknownRead + " unknownWrite=" + unknownWrite
                + " unknownDelete=" + unknownDelete);
        persistingReactions.stream().limit(10).forEach(r -> System.out.println("DIAGFP persists: " + r));
        corrWriteKeys.stream().limit(8).forEach(k -> System.out.println("DIAGFP corrWriteKey: " + k));
        target.vsum.dispose();
    }
}
