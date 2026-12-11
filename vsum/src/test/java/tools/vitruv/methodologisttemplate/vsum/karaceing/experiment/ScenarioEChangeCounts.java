package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.propagation.ChangePropagationListener;

/**
 * Counts the changes and EChanges of the scenarios of the experiments, by recording the scenario ({@link ScenarioRunner#record})
 * with a listener on the VSUM. Per change of a scenario (one {@code change(...)} call, which is one propagation):
 * <ul>
 * <li>initial EChanges: the atomic changes (EChanges) of the change of the role, as the VSUM receives it (the original change of the
 * first propagation round),</li>
 * <li>final EChanges: the initial ones plus all EChanges made by the reactions (the consequential changes of all propagation rounds; the
 * original change of a later round is the consequential change of the round before, so nothing is counted twice), i.e. everything that
 * was applied to the VSUM for this change.</li>
 * </ul>
 * Files (in the folder of {@link ResultCsv}'s property {@code experiment.results.dir}, by default target/experiment-results):
 * {@code scenario_echange_counts.csv} with {@code scenario,changes,initial_echanges,final_echanges} per scenario and
 * {@code scenario_echange_counts_per_change.csv} with {@code scenario,change,initial_echanges,final_echanges} per change.
 */
public final class ScenarioEChangeCounts {

    /** The scenarios of the evaluation. */
    public static final List<String> SCENARIOS = List.of("R1", "R2", "R3", "R6", "R7", "R9");

    /** The EChanges of one change of a scenario: those of the role (initial) and all those after the propagation (final). */
    public record ChangeCount(int initial, int finalCount) {
    }

    /** The counts of a scenario: one entry per change, in the order of the scenario. */
    public record ScenarioCount(String scenario, List<ChangeCount> changes) {
        /** The number of changes of the scenario. */
        public int numberOfChanges() {
            return changes.size();
        }

        /** The sum of the initial EChanges of all changes. */
        public int initial() {
            return changes.stream().mapToInt(ChangeCount::initial).sum();
        }

        /** The sum of the final EChanges of all changes. */
        public int finalCount() {
            return changes.stream().mapToInt(ChangeCount::finalCount).sum();
        }
    }

    private ScenarioEChangeCounts() {
    }

    /**
     * Records the scenario on its own copy of the initial state and counts the EChanges of each of its changes.
     *
     * @param vsumFolder the folder for the VSUM copy, e.g. a JUnit {@code @TempDir}
     * @param name       the scenario, a key of {@link ScenarioRunner#SCENARIOS}, e.g. "R1"
     */
    public static ScenarioCount count(Path vsumFolder, String name) throws Exception {
        List<ChangeCount> counts = new ArrayList<>();
        RecordingScenarioTest test = ScenarioRunner.record(vsumFolder, name, scenario -> scenario.vsum.addChangePropagationListener(new ChangePropagationListener() {
            @Override
            public void startedChangePropagation(tools.vitruv.change.composite.description.VitruviusChange<tools.vitruv.change.atomic.uuid.Uuid> change) {
            }

            @Override
            public void finishedChangePropagation(Iterable<PropagatedChange> propagated) {
                int initial = -1;
                int total = 0;
                // counting only the consequential changes is right if they are the same EChanges (same objects) as the original
                // changes of the rounds after the first, over the whole propagation (not round by round: one round's consequential
                // changes can be split over several later rounds)
                Set<Object> consequential = Collections.newSetFromMap(new IdentityHashMap<>());
                Set<Object> laterOriginals = Collections.newSetFromMap(new IdentityHashMap<>());
                boolean first = true;
                for (PropagatedChange round : propagated) {
                    consequential.addAll(round.getConsequentialChanges().getEChanges());
                    if (!first) {
                        laterOriginals.addAll(round.getOriginalChange().getEChanges());
                    }
                    first = false;
                }
                if (!consequential.equals(laterOriginals)) {
                    throw new IllegalStateException("The consequential changes of the rounds are not the original changes of the later rounds ("
                            + consequential.size() + " vs " + laterOriginals.size() + "), the final count would be wrong");
                }
                for (PropagatedChange round : propagated) {
                    if (initial < 0) {
                        initial = round.getOriginalChange().getEChanges().size();
                        total = initial;
                    }
                    total += round.getConsequentialChanges().getEChanges().size();
                }
                counts.add(new ChangeCount(Math.max(initial, 0), total));
            }
        }));
        if (counts.size() != test.changes().size()) {
            throw new IllegalStateException(name + ": " + test.changes().size() + " changes, but " + counts.size() + " propagations");
        }
        return new ScenarioCount(name, counts);
    }

    /** Counts all given scenarios, each on its own copy of the initial state in vsumFolder. */
    public static List<ScenarioCount> countAll(Path vsumFolder, List<String> scenarios) throws Exception {
        List<ScenarioCount> result = new ArrayList<>();
        for (String scenario : scenarios) {
            result.add(count(vsumFolder, scenario));
        }
        return result;
    }

    /** Writes both CSV files for the counts to the folder (created if missing). */
    public static void write(Path folder, List<ScenarioCount> counts) throws IOException {
        Files.createDirectories(folder);
        try (CSVPrinter printer = new CSVPrinter(Files.newBufferedWriter(folder.resolve("scenario_echange_counts.csv")),
                CSVFormat.DEFAULT.builder().setHeader("scenario", "changes", "initial_echanges", "final_echanges").get())) {
            for (ScenarioCount count : counts) {
                printer.printRecord(count.scenario(), count.numberOfChanges(), count.initial(), count.finalCount());
            }
        }
        try (CSVPrinter printer = new CSVPrinter(Files.newBufferedWriter(folder.resolve("scenario_echange_counts_per_change.csv")),
                CSVFormat.DEFAULT.builder().setHeader("scenario", "change", "initial_echanges", "final_echanges").get())) {
            for (ScenarioCount count : counts) {
                for (int i = 0; i < count.changes().size(); i++) {
                    printer.printRecord(count.scenario(), i + 1, count.changes().get(i).initial(), count.changes().get(i).finalCount());
                }
            }
        }
    }
}
