package tools.vitruv.methodologisttemplate.vsum.karaceing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Scenario 5: a constraint is removed from the variability model of one domain (concrete instances 5.1-A to 5.1-G).
 * Expected: configurations that were invalid because of the constraint become valid.
 *
 * <p>The constraints are part of the UVL model (since 2026-11-23); their VitruvOCL invariants are in the constraint store
 * of the VSUM, which the constraint CPRs generate again when a constraint is removed ({@link ConstraintStore#remove}). Each test
 * derives the product variant the scenario talks about (a configuration change), checks that the constraint rejects
 * it, removes the constraint from the store and checks again: the violation disappears. Other rules may still reject
 * the variant; the tests show which. Constraints with a value comparison (5.1-E, 5.1-F, 5.1-G) are checked for their
 * presence part only (configurations store no values, decision 2026-10-26).
 */
public class Scenario5Test extends KARaceIngTestBase {

    @BeforeEach
    void loadInitialState(@TempDir Path storageFolder) {
        // initial state of the product line: the persisted VSUM in src/test/resources/initialstate
        openInitialState(storageFolder);
    }

    /**
     * Derives the variant, checks that the constraints reject it, removes them and checks that they no longer do;
     * returns the report after the removal.
     */
    private FeatureModelConstraints.Report removeConstraints(String car, Map<String, Boolean> variant, String label, List<String> rejecting,
            String... ids) {
        assertTrue(checkAndRecord("initial state").valid(), "the initial state is valid");
        setSelected(car, variant);
        FeatureModelConstraints.Report before = checkAndRecord(label + " - before the removal");
        for (String id : rejecting) {
            assertEquals(1, before.count(id), id + " rejects the variant: " + before.summary());
        }
        for (String id : ids) {
            constraintStore.remove(id);
        }
        FeatureModelConstraints.Report after = checkAndRecord(label + " - after the removal");
        for (String id : ids) {
            assertFalse(after.constraints().contains(id), id + " is no longer in the store");
            assertFalse(after.violated().contains(id), id + " no longer rejects the variant");
        }
        return after;
    }

    /**
     * 5.1-A {@code prj.Hydrogen => prj.FS2025} (C107, PRJ) is removed. A hydrogen product for the new rule set FS2026
     * was invalid because of this constraint; the violation disappears. (FS2026 is added to the rule sets first; the
     * FS2025 presence conditions of CV2's features still reject the variant.)
     */
    @Test
    @DisplayName("5.1-A Hydrogen => FS2025 (PRJ)")
    public void scenario51A() {
        answerNewElementForFeature("FS2026", "Section");
        answerRemainingDialogsWithDefaults();
        changeFeatureModel(model -> addFeatureToGroup(model, "RuleSet", 0, "FS2026"));
        removeConstraints("CV2", Map.of("FS2025", false, "FS2026", true), "CV2 with rule set FS2026", List.of("C107"), "C107");
    }

    /**
     * 5.1-B {@code aero.ActiveAirDevice => prj.FS2025} (C033, AERO) is removed. A product with an active air device
     * under another rule set (here CV1 with FS2019) is no longer invalid because of it.
     */
    @Test
    @DisplayName("5.1-B aero.ActiveAirDevice => prj.FS2025 (AERO)")
    public void scenario51B() {
        answerRemainingDialogsWithDefaults();
        FeatureModelConstraints.Report after = removeConstraints("CV1", Map.of("ActiveAirDevice", true), "CV1 with an active air device",
                List.of("C033"), "C033");
        assertTrue(after.valid(), "the variant is valid now: " + after.summary());
    }

    /**
     * 5.1-C FS2025-only presence conditions in DES ({@code des.ForwardEdgeRadius <=> prj.FS2025} C001,
     * {@code des.RubberLineFittings <=> des.ReinforcedRubberLine & prj.FS2025} C011) are removed. A CV1 variant with the
     * forward edge radius becomes valid.
     */
    @Test
    @DisplayName("5.1-C FS2025-only presence conditions in DES")
    public void scenario51C() {
        answerRemainingDialogsWithDefaults();
        FeatureModelConstraints.Report after = removeConstraints("CV1", Map.of("ForwardEdgeRadius", true), "CV1 with the forward edge radius",
                List.of("C001"), "C001", "C011");
        assertTrue(after.valid(), "the variant is valid now: " + after.summary());
    }

    /**
     * 5.1-D Conversion preconditions (DES, THERMO) are removed: {@code des.TankSystemIntegration => prj.Conversion}
     * (C016) and {@code thermo.EngineConversionToHydrogen => prj.Conversion} (C038). A new-development hydrogen product
     * with these goals (CV2 as a new development) becomes valid.
     */
    @Test
    @DisplayName("5.1-D Conversion preconditions (DES, THERMO)")
    public void scenario51D() {
        answerRemainingDialogsWithDefaults();
        FeatureModelConstraints.Report after = removeConstraints("CV2", Map.of("Conversion", false, "NewDevelopment", true),
                "CV2 as a new development", List.of("C016", "C038"), "C016", "C038");
        assertTrue(after.valid(), "the variant is valid now: " + after.summary());
    }

    /**
     * 5.1-E Upright mass value constraints (KIN) are removed ({@code !prj.Petrol => kin.UprightMassReduction == 10} C063,
     * {@code prj.Petrol => kin.UprightMassReduction == 5} C062). A product without upright mass reduction (value 0):
     * only the presence part can be checked; it is rejected by C063 before the removal, but the feature tree keeps
     * rejecting it afterwards (UprightMassReduction is mandatory below Suspension).
     */
    @Test
    @DisplayName("5.1-E Upright mass value constraints (KIN)")
    public void scenario51E() {
        answerRemainingDialogsWithDefaults();
        FeatureModelConstraints.Report after = removeConstraints("EV3", Map.of("UprightMassReduction", false), "EV3 without upright mass reduction",
                List.of("C063"), "C062", "C063");
        assertTrue(after.violated().contains("T3_MandatoryChildrenSelected"), "still rejected by the mandatory group: " + after.summary());
    }

    /**
     * 5.1-F Hydrogen mass constraint (PRJ) {@code prj.Hydrogen => prj.MaxVehicleMass == 220} (C109) is removed (to be
     * replaced later); any hydrogen mass value is temporarily valid. Values are not checkable on configurations, so
     * the test shows the presence part: CV2 without a mass target is rejected by C109 before and by the mandatory group
     * of the project goals after the removal.
     */
    @Test
    @DisplayName("5.1-F Hydrogen mass constraint replaced (PRJ)")
    public void scenario51F() {
        answerRemainingDialogsWithDefaults();
        FeatureModelConstraints.Report after = removeConstraints("CV2", Map.of("MaxVehicleMass", false), "CV2 without a mass target",
                List.of("C109"), "C109");
        assertTrue(after.violated().contains("T3_MandatoryChildrenSelected"), after.summary());
    }

    /**
     * 5.1-G FS2019 value constraints (PRJ) are removed ({@code prj.FS2019 => des.ScatterShieldMinThickness == 1} C066,
     * {@code prj.FS2019 => elec.LVMaxACVoltage == 25} C071, {@code prj.FS2019 => thermo.MinTemperatureResistance == 125}
     * C068). CV1 is no longer checked against its values: a CV1 variant with other values becomes valid. Values are not
     * checkable on configurations; the presence part is shown with a CV1 variant without the scatter-shield thickness.
     */
    @Test
    @DisplayName("5.1-G FS2019 value constraints (PRJ)")
    public void scenario51G() {
        answerRemainingDialogsWithDefaults();
        removeConstraints("CV1", Map.of("ScatterShieldMinThickness", false), "CV1 without scatter-shield thickness", List.of("C066"),
                "C066", "C071", "C068");
    }
}
