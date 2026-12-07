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
 * The places where two scenarios can get in each other's way and their values in the runs of the experiment.
 *
 * <p>The {@link Location}s are found in step 1 from the eChange conflicts of both scenarios recorded alone (see
 * {@link ConflictDetection#find}). Per location it keeps the initial value, the value at the end of every run and, for
 * the replays without transaction manager (step 2), the history: every eChange on the location in the order they were
 * made, with scenario, commit and reaction.
 *
 * <p>Usage: create it with {@link #of}, call {@link #startRun} before and {@link #endRun} after the changes of a run are
 * applied (done by {@link ScenarioRunner#replay} and {@code TransactionManagerIntegration.applyWithTransactionManager}),
 * then print with {@code ValuePrinter}.
 */
public final class Conflict {

    /**
     * A place where the scenarios can get in each other's way, e.g. FrontBrakeDisk.ventilated (des.brakesystem).
     *
     * <p>It is a feature of an element of the initial state that an eChange of an eChange conflict changes, or the element
     * itself if that eChange creates or deletes it.
     *
     * @param element     the UUID of the element; the same in every copy of the initial state, so it is found in every run
     * @param elementName e.g. "FrontBrakeDisk"
     * @param model       e.g. "des.brakesystem"
     * @param feature     e.g. "ventilated"; null for the element itself (an eChange created or deleted it)
     */
    public record Location(Uuid element, String elementName, String model, String feature) {

        /**
         * Checks whether the feature of the element is this location.
         *
         * @param element the UUID of the element
         * @param feature the name of the feature, e.g. "ventilated"; null for the element itself
         */
        public boolean isAt(Uuid element, String feature) {
            return this.element.equals(element) && Objects.equals(this.feature, feature);
        }

        /**
         * Reads the current value of this location in the VSUM in short form.
         *
         * <p>Examples: "true", "[FrontBrakeDiscHole1, FrontBrakeDiscHole2]"; "exists" for the element itself;
         * {@link #DELETED} if the element is not in the VSUM; "?" if its class has no such feature.
         *
         * @param vsum the VSUM of a run, e.g. the one of the replay "parallel"
         */
        public Value valueIn(InternalVirtualModel vsum) {
            UuidResolver resolver = vsum.getUuidResolver();
            EObject object = resolver.hasEObject(element) ? resolver.getEObject(element) : null;
            // the element is not in the VSUM: unknown to the resolver or removed from its model (no resource)
            if (object == null || object.eResource() == null) {
                return new Value(DELETED, null);
            }
            if (feature == null) { // the location is the element itself: it is enough that it exists
                return new Value("exists", null);
            }
            EStructuralFeature structuralFeature = object.eClass().getEStructuralFeature(feature);
            Object value = structuralFeature == null ? "?" : object.eGet(structuralFeature);
            // the feature value; a list additionally element by element, to compare the runs element-wise
            List<String> elements = value instanceof Collection<?> list ? list.stream().map(EObjectToTextUtil::shortValue).toList() : null;
            return new Value(EObjectToTextUtil.shortValue(value), elements);
        }

        /**
         * Returns the location as text, e.g. "FrontBrakeDisk.ventilated (des.brakesystem)", or "FrontCaliperHousing
         * (karaceing.bom)" for the element itself.
         */
        @Override
        public String toString() {
            return elementName + (feature == null ? "" : "." + feature) + " (" + model + ")";
        }

        /**
         * Returns the location as text with the UUID, e.g. "FrontBrakeDisk.ventilated (des.brakesystem, UUID
         * ord__s31-pWtKcUX1rHAbcYIl6Q)".
         */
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

    /** The scenarios, e.g. "R1 and R7". */
    private final String pair;
    /** The locations, sorted by their text. */
    private final List<Location> locations;
    /** The values before the first run (every run starts on a copy of the same initial state). */
    private Map<Location, Value> initialValues;
    /** Per run, e.g. "parallel", the values at its end, in the order of the runs. */
    private final Map<String, Map<Location, Value>> finalValues = new LinkedHashMap<>();
    /** Per run with history, e.g. "parallel", its replayed commits with their reactions. */
    private final Map<String, EChangeGraph> histories = new HashMap<>();

    /**
     * Creates the conflict without values; use {@link #of}.
     *
     * @param pair      the scenarios, e.g. "R1 and R7"
     * @param locations the locations, sorted by their text
     */
    private Conflict(String pair, List<Location> locations) {
        this.pair = pair;
        this.locations = locations;
    }

    /**
     * Creates the conflict of two scenarios from their eChange conflicts.
     *
     * <p>There is one location per element and feature of the eChanges of the conflicts, sorted by their text.
     *
     * @param pair      the scenarios, e.g. "R1 and R7"
     * @param conflicts their eChange conflicts when recorded alone (see {@link ConflictDetection#find})
     */
    public static Conflict of(String pair, List<EChangeConflict> conflicts) {
        // key (element, feature); Arrays.asList as the feature may be null (List.of rejects null)
        Map<List<Object>, Location> locations = new LinkedHashMap<>();
        for (EChangeConflict conflict : conflicts) {
            for (ChangeNode node : List.of(conflict.a(), conflict.b())) {
                // the first node of an (element, feature) gives the name and model of the location
                locations.putIfAbsent(Arrays.asList(node.element(), node.feature()),
                        new Location(node.element(), node.elementName(), node.model(), node.feature()));
            }
        }
        return new Conflict(pair,
                locations.values().stream().sorted(Comparator.comparing(Location::toString)).toList());
    }

    /**
     * Starts a run; call it before the changes of the run are applied on target.
     *
     * <p>Reads the initial values (in the first run) and, with history, tracks the replayed commits and their reactions
     * (only for replays: the transaction manager applies its transactions without propagation).
     *
     * @param target      the test with the VSUM of the run, e.g. the one named "parallel"
     * @param withHistory whether the eChanges on the locations are tracked during the run
     */
    public void startRun(RecordingScenarioTest target, boolean withHistory) {
        if (initialValues == null) { // only in the first run: all runs start on a copy of the same initial state
            initialValues = valuesIn(target);
        }
        if (withHistory) {
            histories.put(target.name(), target.trackReplay());
        }
    }

    /**
     * Ends a run by reading the values at its end; call it after the changes of the run are applied.
     *
     * @param target the test with the VSUM of the run, e.g. the one named "parallel"
     */
    public void endRun(RecordingScenarioTest target) {
        finalValues.put(target.name(), valuesIn(target));
    }

    /** Returns the scenarios, e.g. "R1 and R7". */
    public String pair() {
        return pair;
    }

    /** Returns the locations, sorted by their text. */
    public List<Location> locations() {
        return locations;
    }

    /**
     * Returns the value of the location before the first run.
     *
     * @param location one of {@link #locations()}
     */
    public Value initialValue(Location location) {
        return initialValues.get(location);
    }

    /** Returns the names of the runs in their order, e.g. "sequential", "parallel". */
    public List<String> runs() {
        return new ArrayList<>(finalValues.keySet());
    }

    /**
     * Returns the value of the location at the end of the run.
     *
     * @param run      the name of the run, e.g. "parallel"
     * @param location one of {@link #locations()}
     */
    public Value finalValue(String run, Location location) {
        return finalValues.get(run).get(location);
    }

    /**
     * Returns the eChanges of the run on the location in the order they were made.
     *
     * <p>Commits in the order they were propagated; in a commit those of the role, then those of the reactions in the order
     * they ran, then unknown ones. Empty if the run has no history.
     *
     * @param run      the name of the run, e.g. "parallel"
     * @param location one of {@link #locations()}
     */
    public List<ChangeNode> history(String run, Location location) {
        EChangeGraph graph = histories.get(run);
        // only the eChanges on exactly this element and feature (feature null: those creating/deleting the element)
        return graph == null ? List.of()
                : graph.commits().stream().flatMap(Commit::nodes).filter(node -> location.isAt(node.element(), node.feature())).toList();
    }

    /**
     * Returns the replayed commits of the run in the order they were propagated, e.g. "R1 c1, R7 c1, R1 c2, R7 c2, R1 c3".
     *
     * @param run the name of a run with history, e.g. "parallel"
     */
    public String commitOrder(String run) {
        return String.join(", ", histories.get(run).commits().stream().map(commit -> commit.scenario() + " c" + commit.number()).toList());
    }

    /**
     * Reads the current values of all locations in the VSUM of the test.
     *
     * @param target the test with the VSUM of the run
     */
    private Map<Location, Value> valuesIn(RecordingScenarioTest target) {
        Map<Location, Value> values = new HashMap<>();
        locations.forEach(location -> values.put(location, location.valueIn(target.vsum)));
        return values;
    }
}
