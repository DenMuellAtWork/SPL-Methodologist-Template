package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario;

import static tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EChangeToTextUtil.uuidText;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.ChangeNode;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph.EChangeGraph.Commit;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.scenario.ConflictDetection.EChangeConflict;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.util.EObjectToTextUtil;

/**
 * The conflict of two scenarios: the {@link Location}s where they can get in each other's way (found in step 1 from the
 * eChange conflicts of both scenarios recorded alone, see {@link ConflictDetection#find}) and their values in the runs of
 * the experiment: the initial value, the value at the end of every run and, for the replays without transaction manager
 * (step 2), the history: every eChange on a location in the order they were made, with scenario, commit and reaction.
 *
 * <p>Usage: create it with {@link #of}, call {@link #startRun} before and {@link #endRun} after the changes of a run are
 * applied (done by {@link ScenarioRunner#replay} and {@code TransactionManagerIntegration.applyWithTransactionManager}),
 * then print with {@code ValuePrinter}.
 */
public final class Conflict {

    /**
     * A place where the scenarios can get in each other's way: a feature of an element of the initial state that an eChange
     * of an eChange conflict changes, e.g. FrontBrakeDisk.ventilated (des.brakesystem).
     *
     * @param element     the UUID of the element; the same in every copy of the initial state, so it is found in every run
     * @param elementName e.g. "FrontBrakeDisk"
     * @param model       e.g. "des.brakesystem"
     * @param feature     e.g. "ventilated"; null for the element itself (an eChange created or deleted it)
     */
    public record Location(Uuid element, String elementName, String model, String feature) {

        /** Whether the feature of the element (null: the element itself) is this location. */
        public boolean isAt(Uuid element, String feature) {
            return this.element.equals(element) && Objects.equals(this.feature, feature);
        }

        /**
         * The current value in the VSUM in short form, e.g. "true" or "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]"; "exists"
         * for the element itself; {@link #DELETED} if the element is not in the VSUM.
         */
        public Value valueIn(InternalVirtualModel vsum) {
            UuidResolver resolver = vsum.getUuidResolver();
            EObject object = resolver.hasEObject(element) ? resolver.getEObject(element) : null;
            if (object == null || object.eResource() == null) {
                return new Value(DELETED, null);
            }
            if (feature == null) {
                return new Value("exists", null);
            }
            EStructuralFeature structuralFeature = object.eClass().getEStructuralFeature(feature);
            Object value = structuralFeature == null ? "?" : object.eGet(structuralFeature);
            List<String> elements = value instanceof Collection<?> list ? list.stream().map(EObjectToTextUtil::shortValue).toList() : null;
            return new Value(EObjectToTextUtil.shortValue(value), elements);
        }

        /** E.g. "FrontBrakeDisk.ventilated (des.brakesystem)", "FrontCaliperHousing (karaceing.bom)" for the element itself. */
        @Override
        public String toString() {
            return elementName + (feature == null ? "" : "." + feature) + " (" + model + ")";
        }

        /** E.g. "FrontBrakeDisk.ventilated (des.brakesystem, UUID ord__s31-pWtKcUX1rHAbcYIl6Q)". */
        public String withUuid() {
            String text = toString();
            return text.substring(0, text.length() - 1) + ", UUID " + uuidText(element) + ")";
        }
    }

    /**
     * The value of a location at one point in time.
     *
     * @param text     e.g. "true", "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]", "exists", {@link #DELETED}
     * @param elements for a list feature the short forms of its elements in their order; null otherwise
     */
    public record Value(String text, List<String> elements) {
    }

    /** The value of a location whose element does not exist (any more). */
    public static final String DELETED = "(deleted)";

    private final String pair;
    private final List<Location> locations;
    /** The values before the first run (every run starts on a copy of the same initial state). */
    private Map<Location, Value> initialValues;
    /** Per run, e.g. "parallel", the values at its end, in the order of the runs. */
    private final Map<String, Map<Location, Value>> finalValues = new LinkedHashMap<>();
    /** Per run with history, e.g. "parallel", its replayed commits with their reactions. */
    private final Map<String, EChangeGraph> histories = new HashMap<>();

    private Conflict(String pair, List<Location> locations) {
        this.pair = pair;
        this.locations = locations;
    }

    /**
     * The conflict of the scenarios: one location per element and feature of their eChange conflicts, sorted by text.
     *
     * @param pair      the scenarios, e.g. "R1 and R7"
     * @param conflicts their eChange conflicts when recorded alone (see {@link ConflictDetection#find})
     */
    public static Conflict of(String pair, List<EChangeConflict> conflicts) {
        Map<List<Object>, Location> locations = new LinkedHashMap<>();
        for (EChangeConflict conflict : conflicts) {
            for (ChangeNode node : List.of(conflict.a(), conflict.b())) {
                locations.putIfAbsent(Arrays.asList(node.element(), node.feature()),
                        new Location(node.element(), node.elementName(), node.model(), node.feature()));
            }
        }
        return new Conflict(pair,
                locations.values().stream().sorted(Comparator.comparing(Location::toString)).toList());
    }

    /**
     * Call before the changes of a run are applied on target: reads the initial values (in the first run) and, with
     * history, tracks the replayed commits and their reactions (only for replays: the transaction manager applies its
     * transactions without propagation).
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

    public List<Location> locations() {
        return locations;
    }

    public Value initialValue(Location location) {
        return initialValues.get(location);
    }

    /** The runs in their order, e.g. "sequential", "parallel". */
    public List<String> runs() {
        return new ArrayList<>(finalValues.keySet());
    }

    public Value finalValue(String run, Location location) {
        return finalValues.get(run).get(location);
    }

    /**
     * The eChanges of the run on the location in the order they were made: commits in the order they were propagated, in a
     * commit those of the role, then those of the reactions in the order they ran. Empty if the run has no history.
     */
    public List<ChangeNode> history(String run, Location location) {
        EChangeGraph graph = histories.get(run);
        return graph == null ? List.of()
                : graph.commits().stream().flatMap(Commit::nodes).filter(node -> location.isAt(node.element(), node.feature())).toList();
    }

    /** The replayed commits of the run in the order they were propagated, e.g. "R1 c1, R7 c1, R1 c2, R7 c2, R1 c3". */
    public String commitOrder(String run) {
        return String.join(", ", histories.get(run).commits().stream().map(commit -> commit.scenario() + " c" + commit.number()).toList());
    }

    private Map<Location, Value> valuesIn(RecordingScenarioTest target) {
        Map<Location, Value> values = new HashMap<>();
        locations.forEach(location -> values.put(location, location.valueIn(target.vsum)));
        return values;
    }
}
