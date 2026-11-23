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
 * Scenario 2: a new constraint is added to the variability model of one domain (concrete instances 2.1-A to 2.1-H).
 * Expected: the configurations that are no longer valid products are detected.
 *
 * <p>The cross-tree constraints are part of the UVL model of the VSUM (since 2026-11-23, see KARACEING.md). A test adds
 * the constraint to the UVL model ({@link ConstraintStore#add}, in the syntax of the role models); the constraint CPRs
 * generate the VitruvOCL invariants in the constraint store of the VSUM again ({@code feature_constraints.ocl} in the
 * storage folder), and the test checks the configurations before and after the change with VitruvOCL. The artefacts
 * affected by a constraint are the artefacts that realise the features it names (shown in the explorer).
 *
 * <p>Constraints that compare values of typed features (2.1-A, 2.1-B, 2.1-C, 2.1-G) are checked for their presence
 * part only: the configurations store no values (decision 2026-10-26), so the new value cannot invalidate a product.
 */
public class Scenario2Test extends KARaceIngTestBase {

    @BeforeEach
    void loadInitialState(@TempDir Path storageFolder) {
        // initial state of the product line: the persisted VSUM in src/test/resources/initialstate
        openInitialState(storageFolder);
    }

    /** Replaces a value constraint and checks before and after: the presence part stays satisfied. */
    private void replaceValueConstraint(String oldId, String newId, String source, String constraint) {
        assertTrue(checkAndRecord("before the change").valid(), "the initial state is valid");
        constraintStore.remove(oldId);
        constraintStore.add(newId, source, constraint);
        FeatureModelConstraints.Report after = checkAndRecord("after the change");
        assertTrue(after.constraints().contains(newId) && !after.constraints().contains(oldId), after.summary());
        assertEquals(0, after.count(newId), "the value part is not checkable on configurations: " + after.summary());
    }

    /** Adds a Boolean constraint and checks that exactly the expected number of configurations violates it. */
    private FeatureModelConstraints.Report addConstraint(String id, String source, String constraint, int violatingConfigurations) {
        assertTrue(checkAndRecord("before the change").valid(), "the initial state is valid");
        constraintStore.add(id, source, constraint);
        FeatureModelConstraints.Report after = checkAndRecord("after the change");
        assertEquals(violatingConfigurations, after.count(id), after.summary());
        assertEquals(violatingConfigurations == 0 ? List.of() : List.of(id), List.copyOf(after.violated()), "only the new constraint is violated");
        return after;
    }

    /**
     * 2.1-A Lower mass target for hydrogen cars (PRJ): {@code prj.Hydrogen => prj.MaxVehicleMass == 220} (C109) is
     * replaced by {@code == 200}. CV2 (220 kg) would no longer be a valid product; the configurations store no values,
     * so only the presence part (MaxVehicleMass is selected) is checked and the difference is not detected.
     */
    @Test
    @DisplayName("2.1-A Lower mass target for hydrogen cars (PRJ)")
    public void scenario21A() {
        replaceValueConstraint("C109", "S21A", "PRJ.uvl", "prj.Hydrogen => prj.MaxVehicleMass == 200");
    }

    /**
     * 2.1-B Lower mass target for non-hydrogen cars (PRJ): {@code !prj.Hydrogen => prj.MaxVehicleMass == 175} (C110)
     * becomes {@code == 170}. EV3 and CV1 (both 175 kg) would be invalid, CV1 unintentionally; only the presence part
     * is checked.
     */
    @Test
    @DisplayName("2.1-B Lower mass target for non-hydrogen cars (PRJ)")
    public void scenario21B() {
        replaceValueConstraint("C110", "S21B", "PRJ.uvl", "!prj.Hydrogen => prj.MaxVehicleMass == 170");
    }

    /**
     * 2.1-C Minimum temperature resistance 100 degC (THERMO): {@code prj.FS2025 => thermo.MinTemperatureResistance == 120}
     * (C069) becomes {@code == 100}. EV3 and CV2 (value 120) would no longer be valid, CV1 (FS2019) not; only the
     * presence part is checked.
     */
    @Test
    @DisplayName("2.1-C Minimum temperature resistance 100 degC (THERMO)")
    public void scenario21C() {
        replaceValueConstraint("C069", "S21C", "KARaceIngSPL.uvl", "prj.FS2025 => thermo.MinTemperatureResistance == 100");
    }

    /**
     * 2.1-D Tank system in the side pod becomes mandatory (DES): {@code prj.Hydrogen => des.SidePodMounting}.
     * CV2 (tank behind the driver) is no longer valid.
     */
    @Test
    @DisplayName("2.1-D Tank system in the side pod becomes mandatory (DES)")
    public void scenario21D() {
        addConstraint("S21D", "DES.uvl", "prj.Hydrogen => des.SidePodMounting", 1);
    }

    /**
     * 2.1-E Water injection becomes mandatory (THERMO): {@code thermo.HydrogenCombustion => thermo.WaterInjection}.
     * CV2 without water injection is no longer valid.
     */
    @Test
    @DisplayName("2.1-E Water injection becomes mandatory (THERMO)")
    public void scenario21E() {
        addConstraint("S21E", "THERMO.uvl", "thermo.HydrogenCombustion => thermo.WaterInjection", 1);
    }

    /**
     * 2.1-F VDC becomes mandatory for electric cars (SIM): {@code prj.Electric => sim.VehicleDynamicsControl}.
     * EV3 derived without VDC is no longer valid.
     */
    @Test
    @DisplayName("2.1-F VDC becomes mandatory for electric cars (SIM)")
    public void scenario21F() {
        addConstraint("S21F", "SIM.uvl", "prj.Electric => sim.VehicleDynamicsControl", 1);
    }

    /**
     * 2.1-G Aero balance target for hydrogen cars (AERO): {@code aero.AeroBalance & prj.Hydrogen => aero.AeroBalance == 65}.
     * No existing product becomes invalid (CV2 has no aero-balance target). A CV2-based product with the target and
     * another value would be invalid, but values are not checkable on configurations: the presence part is
     * always satisfied.
     */
    @Test
    @DisplayName("2.1-G Aero balance target for hydrogen cars (AERO)")
    public void scenario21G() {
        addConstraint("S21G", "AERO.uvl", "aero.AeroBalance & prj.Hydrogen => aero.AeroBalance == 65", 0);
    }

    /**
     * 2.1-H Older rule sets break the FS2019 / FS2025 assumption (CRASH). The rule sets FS2023 and FS2024 of the
     * historic cars EV1 / EV2 are added to the feature model (new sections in the requirements specification, new
     * unselected configuration features), together with {@code prj.FS2023 | prj.FS2024 => crash.MechanicallyAttachedBracing}.
     * The three configurations of the line stay valid. EV1 is not a configuration of the line; deriving it from EV3
     * (rule set FS2023 instead of FS2025, without the bracing) violates the new constraint (and the FS2025 presence
     * conditions of EV3's features).
     */
    @Test
    @DisplayName("2.1-H Older rule sets break the FS2019 / FS2025 assumption (CRASH)")
    public void scenario21H() {
        answerNewElementForFeature("FS2023", "Section");
        answerNewElementForFeature("FS2024", "Section");
        answerRemainingDialogsWithDefaults();
        assertTrue(checkAndRecord("before the change").valid(), "the initial state is valid");

        changeFeatureModel(model -> {
            addFeatureToGroup(model, "RuleSet", 0, "FS2023");
            addFeatureToGroup(model, "RuleSet", 0, "FS2024");
        });
        constraintStore.add("S21H", "CRASH.uvl", "prj.FS2023 | prj.FS2024 => crash.MechanicallyAttachedBracing");
        FeatureModelConstraints.Report after = checkAndRecord("after the change");
        assertTrue(after.valid(), "the configurations of the line do not use the old rule sets: " + after.summary());

        setSelected("EV3", Map.of("FS2025", false, "FS2023", true));
        FeatureModelConstraints.Report ev1 = checkAndRecord("EV1 derived from EV3 (FS2023, no bracing)");
        assertEquals(1, ev1.count("S21H"), ev1.summary());
        assertFalse(ev1.violated().contains("T4_AlternativeExactlyOne"), "the rule set is still exactly one alternative");
    }
}
