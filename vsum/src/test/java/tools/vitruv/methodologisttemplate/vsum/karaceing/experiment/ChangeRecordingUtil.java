package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.eclipse.emf.ecore.ENamedElement;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.methodologisttemplate.vsum.karaceing.InitialStateLoader;
import tools.vitruv.methodologisttemplate.vsum.karaceing.ReportScenarioTest;
import tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.RecordingScenarioTest.RecordedChange;

/** Records, prints and replays the changes of the scenarios of {@link ReportScenarioTest} with a ChangeRecorder. */
public final class ChangeRecordingUtil {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /** The scenarios of {@link ReportScenarioTest} by their name in the report (R10 is disabled there). */
    public static final Map<String, Consumer<ReportScenarioTest>> SCENARIOS = Map.of(
            "R1", ReportScenarioTest::reportScenario1VentedBrakeDisc,
            "R2", ReportScenarioTest::reportScenario2TwoPieceCaliper,
            "R3", ReportScenarioTest::reportScenario3PistonSupplierChange,
            "R4", ReportScenarioTest::reportScenario4BrakePedalMaterial,
            "R5", ReportScenarioTest::reportScenario5ScatterShieldRemoval,
            "R6", ReportScenarioTest::reportScenario6IntegratedAbsBots,
            "R7", ReportScenarioTest::reportScenario7WearTracking,
            "R8", ReportScenarioTest::reportScenario8IntermediateTyre,
            "R9", ReportScenarioTest::reportScenario9BotsSensor);

    // ------------------------------------------------------------------ record, replay

    /** Runs the scenario (e.g. "R1") on its own copy of the initial state in vsumFolder/name, printing and recording its changes. */
    public static RecordingScenarioTest record(Path vsumFolder, String name) throws Exception {
        return record(vsumFolder, name, test -> {
        });
    }

    /** As {@link #record(Path, String)}; beforeScenario is called with the loaded VSUM, e.g. to add a listener. */
    public static RecordingScenarioTest record(Path vsumFolder, String name, Consumer<RecordingScenarioTest> beforeScenario) throws Exception {
        Consumer<ReportScenarioTest> scenario = SCENARIOS.get(name);
        if (scenario == null) {
            throw new IllegalArgumentException("Unknown scenario");
        }
        RecordingScenarioTest test = new RecordingScenarioTest(name);
        test.loadInitialState(Files.createDirectories(vsumFolder.resolve(name)));
        beforeScenario.accept(test);
        scenario.accept(test);
        test.vsum.dispose();
        return test;
    }

    /**
     * Replays both recordings without transaction manager on a fresh copy of the initial state in vsumFolder/sequential
     * (a, then b) or vsumFolder/parallel (one thread each), prints the resulting state and returns the time in ms.
     */
    public static long replayScenarios(Path vsumFolder, boolean parallel, RecordingScenarioTest a, RecordingScenarioTest b) throws Exception {
        String mode = parallel ? "parallel" : "sequential";
        RecordingScenarioTest target = new RecordingScenarioTest(mode);
        target.loadInitialState(Files.createDirectories(vsumFolder.resolve(mode)));
        target.answerAs(List.of(a, b));

        long start = System.nanoTime();
        if (parallel) {
            Thread threadA = new Thread(() -> applyAllChanges(target, a));
            Thread threadB = new Thread(() -> applyAllChanges(target, b));
            threadA.start();
            threadB.start();
            threadA.join();
            threadB.join();
        } else {
            applyAllChanges(target, a);
            applyAllChanges(target, b);
        }
        long millis = (System.nanoTime() - start) / 1_000_000;

        log(mode, "state: artefacts without feature " + target.artefactsWithoutFeature() + ", configurations "
                + target.checkConfigurations().summary());
        target.vsum.dispose();
        return millis;
    }

    /** Replays the changes of the recording one after another; a failing change is logged and the next one is applied. */
    private static void applyAllChanges(RecordingScenarioTest target, RecordingScenarioTest recording) {
        String label = target.name() + " " + recording.name();
        List<RecordedChange> changes = recording.changes();
        for (int i = 0; i < changes.size(); i++) {
            log(label, "change " + (i + 1) + "/" + changes.size() + " started");
            try {
                target.applyChange(recording, changes.get(i));
                log(label, "change " + (i + 1) + "/" + changes.size() + " done");
            } catch (RuntimeException e) {
                log(label, "change " + (i + 1) + "/" + changes.size() + " FAILED: " + e);
            }
        }
    }

    // ------------------------------------------------------------------ printing

    /** Prints the message with the current time, e.g. "10:12:03.123 [R1] change 1: ...". */
    public static void log(String label, String message) {
        System.out.println(LocalTime.now().format(TIME) + " [" + label + "] " + message);
    }

    /**
     * One line per atomic change, e.g. ReplaceSingleValuedEAttribute(affectedFeature=EAttribute radius,
     * affectedElement=new des.cad Cylinder DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc/FrontBrakeDiscHole1, newValue=0.008).
     * Elements are written as {@link #element}; elements in {@code created} (created by the scenario) are marked "new".
     */
    public static String describe(VitruviusChange<EObject> change, Set<String> created) {
        return change.getEChanges().stream().map(e -> "  " + describe(e, created)).collect(Collectors.joining("\n"));
    }

    public static String describe(EChange<EObject> change, Set<String> created) {
        return change.eClass().getName() + change.eClass().getEAllStructuralFeatures().stream()
                .filter(change::eIsSet)
                .map(feature -> feature.getName() + "=" + value(change.eGet(feature), created))
                .collect(Collectors.joining(", ", "(", ")"));
    }

    private static String value(Object value, Set<String> created) {
        if (value instanceof ENamedElement metamodelElement) {
            return metamodelElement.eClass().getName() + " " + metamodelElement.getName();   // e.g. EAttribute radius
        }
        if (value instanceof EObject object) {
            String element = element(object);
            return created.contains(element) ? "new " + element : element;
        }
        return String.valueOf(value);
    }

    /**
     * A model element by its file, class and path from the root of the model, e.g.
     * "des.cad Cylinder DES/BrakeSystem/HydraulicBrakes/FrontBrakeDisc/FrontBrakeDiscBody". This is how the scenarios find
     * elements (root by name, then the element by name). Elements without name are given by their position in the
     * containing list, e.g. "karaceing.bom StringParameterValue KA-RaceIng BOM/DES-FrontBrakeDisc/@parameterValues.1".
     */
    public static String element(EObject object) {
        String file = object.eResource() == null ? "?" : object.eResource().getURI().lastSegment();
        return file + " " + object.eClass().getName() + " " + path(object);
    }

    private static String path(EObject object) {
        String segment = InitialStateLoader.nameOf(object);
        EStructuralFeature feature = object.eContainingFeature();
        if (segment == null) {
            segment = feature == null ? object.eClass().getName()
                    : "@" + feature.getName() + (feature.isMany() ? "." + ((List<?>) object.eContainer().eGet(feature)).indexOf(object) : "");
        }
        return object.eContainer() == null ? segment : path(object.eContainer()) + "/" + segment;
    }
}
