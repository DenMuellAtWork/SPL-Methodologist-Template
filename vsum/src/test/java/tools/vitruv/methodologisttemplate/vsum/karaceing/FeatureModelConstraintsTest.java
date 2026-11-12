package tools.vitruv.methodologisttemplate.vsum.karaceing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import UVLPackage.Cardinality;
import UVLPackage.Feature;
import UVLPackage.uvlFactory;
import configurationPackage.Configuration;
import configurationPackage.ConfigurationModel;
import tools.vitruv.methodologisttemplate.consistency.karaceing.KARaceIngUtil;

/**
 * The feature model as VitruvOCL constraints on the configurations of the VSUM (see {@link FeatureModelConstraints}):
 * the initial state satisfies all of them, and every rule detects a configuration that breaks it. The rules are
 * checked against the feature model in the VSUM (tree structure) and against the generated cross-tree constraints.
 */
public class FeatureModelConstraintsTest extends KARaceIngTestBase {

    @BeforeEach
    void loadInitialState(@TempDir Path storageFolder) {
        openInitialState(storageFolder);
    }

    /** Changes the configuration of the car in one view (the configuration model has no reactions of its own). */
    private void changeConfiguration(String car, Consumer<Configuration> modification) {
        change(List.of(ConfigurationModel.class), view -> modification.accept(configuration(view, car)));
    }

    private static void select(Configuration configuration, String feature, boolean selected) {
        configurationPackage.Feature f = configFeature(configuration, feature);
        assertTrue(f != null, feature + " in the configuration");
        f.setIsSelected(selected);
    }

    @Test
    @DisplayName("The initial state satisfies the tree structure and all cross-tree constraints")
    public void initialStateIsValid() {
        FeatureModelConstraints.Report report = checkConfigurations();
        assertTrue(report.notEvaluated().isEmpty(), "all constraints compile and evaluate: " + report.notEvaluated());
        assertEquals(9 + 113, report.constraints().size(), "9 tree / consistency rules + 113 cross-tree constraints (13 of them with a value comparison: presence part only)");
        assertTrue(report.valid(), report.summary() + " " + report.violations());
    }

    @Test
    @DisplayName("T1 detects a configuration without the root feature")
    public void rootFeatureMustBeSelected() {
        changeConfiguration("EV3", c -> select(c, "KARaceIngSPL", false));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertEquals(Set.of("EV3"), report.configurations("T1_RootFeatureSelected"), report.summary());
        assertEquals(List.of("\"KARaceIngSPL\" (the root feature) is not selected in configuration \"EV3\""), report.messages("T1_RootFeatureSelected"));
    }

    @Test
    @DisplayName("T2 detects a selected feature whose parent is not selected")
    public void parentMustBeSelected() {
        // H2Combustion is a child of Hydrogen, which EV3 (electric) does not select
        changeConfiguration("EV3", c -> select(c, "H2Combustion", true));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertEquals(Set.of("EV3"), report.configurations("T2_SelectedFeatureHasSelectedParent"), report.summary());
        assertTrue(report.messages("T2_SelectedFeatureHasSelectedParent").contains("\"H2Combustion\" is selected in configuration \"EV3\", but its parent feature is not"),
                report.messages("T2_SelectedFeatureHasSelectedParent").toString());
    }

    @Test
    @DisplayName("T3 detects a missing feature of a mandatory group")
    public void mandatoryChildMustBeSelected() {
        // HydraulicBrakes is mandatory below BrakeSystem; the violation names the missing feature
        changeConfiguration("EV3", c -> select(c, "HydraulicBrakes", false));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertEquals(Set.of("EV3"), report.configurations("T3_MandatoryChildrenSelected"), report.summary());
        assertTrue(report.messages("T3_MandatoryChildrenSelected").stream().anyMatch(m -> m.startsWith("\"HydraulicBrakes\"") && m.contains("configuration \"EV3\"")),
                report.summary());
    }

    @Test
    @DisplayName("T4 detects two selected alternatives")
    public void alternativesExcludeEachOther() {
        // RuleSet = FS2019 | FS2025; EV3 uses FS2025
        changeConfiguration("EV3", c -> select(c, "FS2019", true));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertEquals(Set.of("EV3"), report.configurations("T4_AlternativeExactlyOne"), report.summary());
        assertTrue(report.messages("T4_AlternativeExactlyOne").stream().anyMatch(m -> m.startsWith("\"RuleSet\"")), report.summary());
        // the cross-tree constraints that depend on the rule set are violated as well (e.g. C001 ForwardEdgeRadius <=> FS2025 holds,
        // but the FS2019-only features are missing)
        assertFalse(report.valid());
    }

    @Test
    @DisplayName("T5 detects an or-group without selected feature")
    public void orGroupNeedsOneFeature() {
        answerNewElementForFeature("RimSizeTen", "Assembly");
        answerNewElementForFeature("RimSizeThirteen", "Assembly");
        answerRemainingDialogsWithDefaults();
        // Wheels (selected in all cars) gets a new or-group; feature2config adds both features unselected
        changeFeatureModel(model -> addFeatures(model, "Wheels", "Or", "RimSizeTen", "RimSizeThirteen"));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertTrue(report.messages("T5_OrAtLeastOne").stream().anyMatch(m -> m.startsWith("\"Wheels\"")), report.summary());
        assertEquals(Set.of("EV3", "CV2", "CV1"), report.configurations("T5_OrAtLeastOne"), "one violation per car: " + report.summary());

        changeConfiguration("EV3", c -> select(c, "RimSizeThirteen", true));
        changeConfiguration("CV2", c -> select(c, "RimSizeTen", true));
        changeConfiguration("CV1", c -> {
            select(c, "RimSizeTen", true);
            select(c, "RimSizeThirteen", true);
        });
        assertFalse(checkConfigurations().violated().contains("T5_OrAtLeastOne"), lastConfigurationCheck.summary());
    }

    @Test
    @DisplayName("T6 detects a group cardinality that is not met")
    public void groupCardinalityIsChecked() {
        answerNewElementForFeature("FrontCamera", "Assembly");
        answerNewElementForFeature("RearCamera", "Assembly");
        answerNewElementForFeature("SideCamera", "Assembly");
        answerRemainingDialogsWithDefaults();
        // [2..2] cameras below Wheels (UVL group cardinality)
        changeFeatureModel(model -> {
            Feature wheels = KARaceIngUtil.findFeature(model, "Wheels");
            Cardinality group = uvlFactory.eINSTANCE.createCardinality();
            group.setLower(2);
            group.setUpper(2);
            for (String name : List.of("FrontCamera", "RearCamera", "SideCamera")) {
                Feature f = uvlFactory.eINSTANCE.createFeature();
                f.setName(name);
                group.getFeature().add(f);
                f.setGroup(group);
            }
            wheels.getChildren().add(group);
        });
        FeatureModelConstraints.Report report = checkConfigurations();
        assertTrue(report.messages("T6_GroupCardinality").stream().anyMatch(m -> m.startsWith("\"Wheels\"")), report.summary());
        assertEquals(Set.of("EV3", "CV2", "CV1"), report.configurations("T6_GroupCardinality"), report.summary());
    }

    @Test
    @DisplayName("C1 and C2 detect configuration features that do not match the feature model")
    public void configurationsMatchTheFeatureModel() {
        changeConfiguration("CV1", c -> configFeature(c, "WetTyres").setName("RainTyres"));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertTrue(report.messages("C1_FeatureInEveryConfiguration").stream().anyMatch(m -> m.contains("WetTyres")), report.summary());
        assertTrue(report.messages("C2_ConfigurationFeatureInFeatureModel").stream().anyMatch(m -> m.contains("RainTyres")), report.summary());
        assertEquals(Set.of("CV1"), report.configurations("C2_ConfigurationFeatureInFeatureModel"), report.summary());
    }

    @Test
    @DisplayName("A generated cross-tree constraint detects a violating configuration")
    public void crossTreeConstraintIsChecked() {
        // C004: AutonomousBrakeHardware <=> Driverless. CV1 is not driverless; selecting Driverless alone is a valid tree
        // (Driverless is optional) but violates C004
        changeConfiguration("CV1", c -> select(c, "Driverless", true));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertTrue(report.violated().contains("C004"), report.summary());
        assertEquals(List.of("Configuration \"CV1\" violates C004: AutonomousBrakeHardware <=> Driverless"), report.messages("C004"));
        assertFalse(report.violated().stream().anyMatch(n -> n.startsWith("T")), "the tree is still valid: " + report.summary());
    }

    @Test
    @DisplayName("C3 detects configurations that cannot be told apart by their name")
    public void configurationNamesAreUnique() {
        changeConfiguration("CV2", c -> c.setName("EV3"));
        FeatureModelConstraints.Report report = checkConfigurations();
        assertEquals(2, report.count("C3_ConfigurationNameUnique"), "both configurations named EV3: " + report.summary());
        assertEquals(Set.of("EV3"), report.configurations("C3_ConfigurationNameUnique"), report.summary());
    }
}
