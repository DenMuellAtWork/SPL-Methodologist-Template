package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.ChangeFormatUtil.uuidText;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.CausalGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality.EChangeConflicts;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.values.ConflictLocation.Value;

/**
 * The values of the conflict locations of two scenarios (see {@link ConflictLocation}, found in step 1) in the runs of an
 * experiment:
 * <ul>
 * <li>step 2, replay without transaction manager: the history of every location, i.e. every eChange on it in the order
 * the eChanges were made, with the scenario, commit and reaction that made it (the reactions run again in the replay),</li>
 * <li>step 3, with transaction manager: the value of every location at the end of the run.</li>
 * </ul>
 * Usage: create it with {@link #of}, call {@link #startRun} before and {@link #endRun} after the changes of a run are
 * applied (done by {@code ScenarioRunner.replay} and {@code TransactionManagerIntegration.applyWithTransactionManager}),
 * then print with {@link ValuePrinter}.
 */
public final class ConflictValues {

    private final String pair;
    private final List<ConflictLocation> locations;
    /** The values before the first run (every run starts on a copy of the same initial state). */
    private Map<ConflictLocation, Value> initialValues;
    /** Per run, e.g. "parallel", the values at its end, in the order of the runs. */
    private final Map<String, Map<ConflictLocation, Value>> finalValues = new LinkedHashMap<>();
    /** Per run with history, e.g. "parallel", its replayed commits with their reactions. */
    private final Map<String, CausalGraph> histories = new HashMap<>();

    private ConflictValues(String pair, List<ConflictLocation> locations) {
        this.pair = pair;
        this.locations = locations;
    }

    /**
     * The conflict locations of the scenarios: of the conflicts of their eChanges when recorded alone (step 1).
     *
     * @param a the causal graph of the first scenario recorded alone, e.g. of R1
     * @param b the causal graph of the second scenario recorded alone, e.g. of R7
     */
    public static ConflictValues of(CausalGraph a, CausalGraph b) {
        return new ConflictValues(a.scenario() + " and " + b.scenario(), ConflictLocation.of(EChangeConflicts.find(a, b)));
    }

    /**
     * Call before the changes of a run are applied on target: reads the initial values (in the first run) and, with
     * history, tracks the replayed commits and their reactions.
     *
     * @param target      the test with the VSUM of the run, e.g. the one named "parallel"
     * @param withHistory whether the eChanges on the locations are to be collected (only for replays of recordings: the
     *                    transaction manager applies its transactions without propagation)
     */
    public void startRun(RecordingScenarioTest target, boolean withHistory) {
        if (initialValues == null) {
            initialValues = valuesIn(target);
        }
        if (withHistory) {
            histories.put(target.name(), target.trackReplay());
        }
    }

    /** Call after the changes of a run are applied: reads the values at its end. */
    public void endRun(RecordingScenarioTest target) {
        finalValues.put(target.name(), valuesIn(target));
    }

    /** The scenarios, e.g. "R1 and R7". */
    public String pair() {
        return pair;
    }

    /** The conflict locations, sorted. */
    public List<ConflictLocation> locations() {
        return locations;
    }

    /** The value of the location before the runs. */
    public Value initialValue(ConflictLocation location) {
        return initialValues.get(location);
    }

    /** The runs in their order, e.g. "sequential", "parallel". */
    public List<String> runs() {
        return new ArrayList<>(finalValues.keySet());
    }

    /** The value of the location at the end of the run, e.g. "true". */
    public Value finalValue(String run, ConflictLocation location) {
        return finalValues.get(run).get(location);
    }

    /**
     * The eChanges of the run on the location, in the order they were made: commits in the order they were propagated,
     * in a commit the eChanges of the role and then those of the reactions in the order they ran. Empty if the run has no
     * history.
     */
    public List<ChangeNode> history(String run, ConflictLocation location) {
        CausalGraph graph = histories.get(run);
        if (graph == null) {
            return List.of();
        }
        return graph.commits().stream().flatMap(Commit::nodes).filter(location::isChangedBy).toList();
    }

    /** Whether the run has a history (see {@link #startRun}). */
    public boolean hasHistory(String run) {
        return histories.containsKey(run);
    }

    /** The replayed commits of the run in the order they were propagated, e.g. "R1 c1, R7 c1, R1 c2, R7 c2, R1 c3". */
    public String commitOrder(String run) {
        return String.join(", ", histories.get(run).commits().stream()
                .map(commit -> commit.scenario() + " c" + commit.number()).toList());
    }

    /** E.g. "FrontBrakeDisk.ventilated (des.brakesystem, UUID ord__s31-pWtKcUX1rHAbcYIl6Q)". */
    static String describe(ConflictLocation location) {
        String text = location.toString();
        return text.substring(0, text.length() - 1) + ", UUID " + uuidText(location.element()) + ")";
    }

    private Map<ConflictLocation, Value> valuesIn(RecordingScenarioTest target) {
        Map<ConflictLocation, Value> values = new HashMap<>();
        locations.forEach(location -> values.put(location, location.valueIn(target.vsum)));
        return values;
    }
}
