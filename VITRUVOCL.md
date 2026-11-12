# Feature-model constraints as VitruvOCL constraints

The configurations of the KA-RaceIng VSUM (`karaceing.config`: EV3, CV2, CV1) are checked against the feature model
with VitruvOCL. Two kinds of constraint are checked: the **tree structure** of the feature model (root, parent and
child, group kinds) and the **cross-tree constraints** of the stakeholder-role feature models. Integration follows
the Methodologist Template (`README.md`, section "Constraints with VitruviusOCL").

Decisions (Fabian, 2026-10-26):
- the branch is upgraded to Vitruvius 4.0, like the upstream template;
- the tree structure is checked by generic constraints that read the feature tree in the VSUM;
- constraints that compare values of typed features cannot be checked on configurations; they are skipped and
  documented;
- the tests assert validity: the initial state must be valid, and the result after every scenario test is recorded.

Decision (Fabian, 2026-10-27): `Configuration` gets a `name` (`configurationsMM.ecore`), the car (EV3, CV2, CV1), so
that every violation names the configuration it occurs in, and a configuration feature refers to its configuration
(`Feature.configuration`).

---

## 1. How VitruvOCL is integrated (as in the Methodologist Template)

| Template convention | Here |
|---|---|
| Constraints in OCL# syntax, in `.ocl` files next to the reactions | `consistency/src/main/constraints/tools/vitruv/methodologisttemplate/consistency/karaceing/feature_tree.ocl` and `feature_constraints.ocl` |
| Maven dependency `tools.vitruv.dsls:vitruvocl-language` (versioned independently of Vitruvius) | `vsum/pom.xml`, `0.1.0-SNAPSHOT` |
| `VitruvOCL.registerVSUM(vsum)`, then `VitruvOCL.evaluateConstraints(path)` returns a `BatchValidationResult` | `FeatureModelConstraints.check(vsum)` (vsum tests) evaluates both files and turns the result into a report (violated constraints, severity, message) |
| Evaluation manually after `commitChanges()` (as in `VSUMExampleTest`), or in a `ChangePropagationListener` (as in `VSUMExample`) | manually: the tests check the configurations after every evolution step (section 4) |
| JDK 21 | required for building and running the tests |

OCL# as used here: `context <Package>::<Class> inv <Name>:`, `@severity`, `@message` with `{self.name}`,
`allInstances()`, `exists`, `forAll`, `select`, `size`, `includes`, `let … in`, `implies`, `oclIsKindOf` /
`oclAsType`, and the correspondence operator `~` (`collection.exists(~)`). The packages are the namespaces of the
metamodels: `UVLPackage` (feature model) and `configurationPackage` (configurations).

### Vitruvius 4.0

The upstream template moved to Vitruvius 4.0.0, and VitruvOCL is built against it, so the branch was upgraded
(`pom.xml`: parent `tools.vitruv:parent:4.0.0`, `vitruv.version` 4.0.0). Changes needed:
- `VirtualModelBuilder.buildAndInitialize()` declares `IOException` since 4.0: `VsumBuilding.build(...)` wraps it
  (used by `VSUMExample`, `TestUtil`, `VSUMExampleTest`, `InitialStateLoader`);
- an unanswered dialog now arrives as a `RuntimeException` wrapping the `AssertionError` of the test user
  interaction (`Cad2BrakeDiskTest`);
- `tools.vitruv.change.correspondence` is managed in the parent pom (VitruvOCL uses it), JUnit 6.1.0;
- `consistency/pom.xml` has the property `reactions.codegen.version` (default: `vitruv.version`) for the version of
  the Reactions language that generates the Java code of the reactions.

**Build note.** In Claude's environment Maven Central is not reachable, and the 4.0.0 Reactions *language* could
not be rebuilt offline (its grammar generation needs a download). The local build therefore generated the reactions
with the 3.2.3 language (`-Dreactions.codegen.version=3.2.3`). Between 3.2.3 and 4.0.0 the language differs only in
three formatter lines, so the generated code is the same. Runtime, framework and VitruvOCL are 4.0.0. On a machine
with Maven Central, the default (4.0.0 everywhere) applies; that combination could not be run here.

---

## 2. Tree structure – `feature_tree.ocl` (hand-written, generic)

The constraints read the feature tree as it is stored in the VSUM (`UVLPackage::Feature`, its `children` groups and
their kinds), so they stay correct when the feature model evolves (scenarios S1 and S4 add and remove features).
"X is selected in configuration c" is `c.feature.exists(f | f.name == X.name and f.isSelected)`.

**Which configuration and which feature.** The tree rules are stated per configuration feature
(`configurationPackage::Feature`), i.e. per decision "feature X in configuration c", so every violation is reported
once per configuration and feature. The configuration of `self` is `self.configuration` (the reference of a
configuration feature to its configuration, the opposite of `Configuration.feature`). The message names the feature
with `{self.name}` and the configuration with `{self.configuration}`: OCL# interpolates features of `self` but no
paths (`{self.configuration.name}` is not supported), so VitruvOCL prints the configuration object
(`configurationPackage.impl.ConfigurationImpl@… (name: EV3, PLVersion: 1)`), and `FeatureModelConstraints` shortens it
to the quoted name. Constraints stated on a configuration (C3, the cross-tree
constraints) print its name directly with `{self.name}`. Every message thus contains `configuration "<name>"`;
`FeatureModelConstraints` stores the name in `Violation.configuration` (`configuration` in `ocl.json`;
`Report.configurations(rule)` lists the violating configurations). Example:
`"H2Combustion" is selected in configuration "EV3", but its parent feature is not`.

| Constraint | Context | Rule | Feature named |
|---|---|---|---|
| `T1_RootFeatureSelected` | `configurationPackage::Feature` | the root feature is selected in every configuration | the root feature |
| `T2_SelectedFeatureHasSelectedParent` | `configurationPackage::Feature` | a selected feature has a selected parent (the feature whose groups contain it) | the selected feature |
| `T3_MandatoryChildrenSelected` | `configurationPackage::Feature` | all children of a `Mandatory` group of a selected feature are selected | the missing mandatory feature |
| `T4_AlternativeExactlyOne` | `configurationPackage::Feature` | exactly one child of an `Alternative` group of a selected feature is selected | the parent of the group |
| `T5_OrAtLeastOne` | `configurationPackage::Feature` | at least one child of an `Or` group of a selected feature is selected | the parent of the group |
| `T6_GroupCardinality` | `configurationPackage::Feature` | the number of selected children of a `Cardinality` group is within `[lower..upper]` (not used by the KA-RaceIng model; keeps the check complete for the UVL metamodel) | the parent of the group |
| `C1_FeatureInEveryConfiguration` | `UVLPackage::Feature` | every feature has a corresponding configuration feature, with its name, in every configuration (`~`) | the feature (the configuration cannot be named: the missing configuration feature has no instance) |
| `C2_ConfigurationFeatureInFeatureModel` | `configurationPackage::Feature` | every configuration feature corresponds to the feature of that name (`~`) | the configuration feature |
| `C3_ConfigurationNameUnique` | `configurationPackage::Configuration` | every configuration has a non-empty name that no other configuration has | – (the configuration) |

Groups that became empty (a feature was removed; `KARACEING.md`, open question 2) impose nothing. Optional groups
impose nothing beyond T2. A feature missing from a configuration is reported by C1 (the tree rules are stated on the
configuration features that exist).

*Why names inside T2–T6 and the correspondence operator only in C1/C2:* `feature2config` names every configuration
feature after its feature (names are unique in the feature model), and C1/C2 check that this naming and the
correspondences agree. Using `~` inside the per-feature rules gives the same result, but the correspondence lookup
scans the whole correspondence model (about 5,400 correspondences) for each call, which made one evaluation take
minutes instead of about two seconds.

*Alternative considered:* one generated constraint per group (e.g. `RuleSet` has exactly one of `FS2019`,
`FS2025`). Easier to read, but the file would have to be regenerated after every feature-model change, while the
VSUM itself already holds the tree.

---

## 3. Cross-tree constraints – `feature_constraints.ocl` (generated)

`karaceing-generator/oclgen.py` reads the 113 constraints of the role models (`SPL_FeatureModels_v2_Stakeholders`)
and writes one invariant per constraint on `configurationPackage::Configuration`, numbered `C001` … `C113` like in
`initstate.py` (the overlaps derived from constraints refer to these numbers). A feature reference becomes
"the feature is selected in this configuration"; `!`, `&`, `|`, `=>` and `<=>` become `not`, `and`, `or`,
`implies` and two implications. The message names the configuration (`{self.name}`), e.g.
`Configuration "CV1" violates C004: AutonomousBrakeHardware <=> Driverless`.

```
-- C004 (KARaceIngSPL.uvl): des.AutonomousBrakeHardware <=> prj.Driverless
context configurationPackage::Configuration inv C004:
    @severity CRITICAL
    @message "Configuration {self.name} violates C004: AutonomousBrakeHardware <=> Driverless"
    ((self.feature.exists(f | f.name == "AutonomousBrakeHardware" and f.isSelected) implies
        self.feature.exists(f | f.name == "Driverless" and f.isSelected)) and ...)
```

- All **113** constraints are checked.
- **13** of them compare values of typed features (e.g. `prj.FS2025 => des.ScatterShieldMinThickness == 2`,
  `prj.Hydrogen => prj.MaxVehicleMass == 220`): C062–C069, C071, C072, C109–C111. The configuration metamodel stores
  only `name` and `isSelected` per configuration feature (no values), so only their **presence part** is checked (a value comparison
  `X == 220` counts as "X is selected"); the value comparison is noted at the constraint and listed at the end of the
  file. (First they were skipped entirely; since scenarios 2 and 5 became executable, the presence part is checked,
  decision 2026-10-26.)
- The cross-tree constraints cannot be stored in the UVL model in the VSUM (`KARACEING.md`, "Metamodels"), so this
  file is their only representation in the Vitruvius project. After a change of the role models, regenerate it:
  `KARACEING_SPL=<path> python3 karaceing-generator/oclgen.py`.

Data finding: `C112` (`elec.RemoteEmergencySystem => elec.RemoteEmergencySystem`, `ELEC.uvl` line 80) is a
tautology in the source model. It is generated like all others and is always satisfied.

---

## 4. Evaluation in the tests

| Where | What |
|---|---|
| `FeatureModelConstraints` (vsum tests) | registers the VSUM, evaluates both files, returns a `Report` (constraints, not evaluable ones, violations with severity and message, time) |
| `FeatureModelConstraintsTest` (10 tests) | the initial state satisfies all 122 constraints, all evaluate; each tree rule (T1–T6, C1–C3) and a generated cross-tree constraint detects a configuration that breaks it, and the violation names the configuration |
| `ConstraintStore` | every test works on copies of the two files in the storage folder of its VSUM (`<storage>/constraints`): the constraint store, which scenarios 2 and 5 change (add / remove invariants; new constraints in the syntax of the role models are translated like `oclgen.py`) |
| `Scenario2Test`, `Scenario5Test` | executable (section 5) |
| `KARaceIngTestBase` | after every KA-RaceIng test the configurations are checked; the summary is printed (`[VitruvOCL] …`) and written as `ocl.json` into the snapshot (`-Dkaraceing.snapshotDir`); `-Dkaraceing.ocl=false` switches it off |
| explorer (`docs/initial_state_explorer.html`) | panel "Feature-model constraints checked with VitruvOCL": all 122 constraints with their OCL#, filter (tree structure / cross-tree / violated in a scenario), links from feature names to the instances and from violations to the scenarios, the 13 value comparisons that are not checked and the results of `FeatureModelConstraintsTest`; every scenario shows its check result, and scenarios that leave an invalid configuration are marked ⚠; scenarios 2 and 5 show the constraint change (OCL#), the configurations it rejects, the checks before and after, and the affected artefacts |

One evaluation of all 122 constraints takes about two seconds on the initial state.

### Results of the scenario tests

After 60 executed scenario tests the configurations satisfy all constraints in 42 of them. 18 scenarios leave at least one configuration that is no longer a valid product of the evolved feature model (none of these is a test failure: the tests record the result; in scenarios 2 and 5 the violation is the point of the scenario):

| Scenario | Violated | Configurations | Message |
|---|---|---|---|
| 1.1-B Tank lifting device in DES | T3_MandatoryChildrenSelected | CV2 | "TankLiftingDevice" is mandatory, but not selected in configuration "CV2", in which its parent feature is selected |
| 1.4-A Two-tank system in DES and tank-valve relay in ELEC | T4_AlternativeExactlyOne | CV2 | "HydrogenTank" is selected in configuration "CV2", but not exactly one feature of its alternative group is |
| 2.1-D Tank system in the side pod becomes mandatory (DES) | S21D | CV2 | Configuration "CV2" violates S21D: Hydrogen => SidePodMounting |
| 2.1-E Water injection becomes mandatory (THERMO) | S21E | CV2 | Configuration "CV2" violates S21E: HydrogenCombustion => WaterInjection |
| 2.1-F VDC becomes mandatory for electric cars (SIM) | S21F | EV3 | Configuration "EV3" violates S21F: Electric => VehicleDynamicsControl |
| 2.1-H Older rule sets break the FS2019 / FS2025 assumption (CRASH) | C001, C002, C003, C013, C017, C019, C020, C021, C022, C024, C025, C026, C027, C028, C035, C044, C055, S21H | EV3 | Configuration "EV3" violates C001: ForwardEdgeRadius <=> FS2025; Configuration "EV3" violates C002: NumberOrientation <=> FS2025; Configuration "EV3" violates C003: BrakeSealingAndEnvelope <=> FS2025; Configuration "EV3" violates C013: SplitScatterShield <=> FS2025; Configuration "EV3" violates C017: GasPressureLimits <=> FS2025; Configuration "EV3" violates C019: RetainingRings <=> FS2025; Configuration "EV3" violates C020: AdhesiveJoints <=> FS2025; Configuration "EV3" violates C021: AsymmetricLaminate <=> FS2025; Configuration "EV3" violates C022: FrontHoopAttachmentEquivalence <=> FS2025; Configuration "EV3" violates C024: OtherImpactStructures <=> FS2025; Configuration "EV3" violates C025: RearImpactClearance <=> FS2025; Configuration "EV3" violates C026: BoltedJointDetailing <=> FS2025; Configuration "EV3" violates C027: AttenuatorHeightAndBonding <=> FS2025; Configuration "EV3" violates C028: HarnessMountBolting <=> FS2025; Configuration "EV3" violates C035: CoolantCoverShielding <=> FS2025; Configuration "EV3" violates C044: SystemStatusLight <=> FS2025; Configuration "EV3" violates C055: DigitalSignalLatency <=> FS2025; Configuration "EV3" violates S21H: FS2023 | FS2024 => MechanicallyAttachedBracing |
| 3.3-A New accumulator attachment (DES) | T3_MandatoryChildrenSelected | EV3 | "AccumulatorMounting" is mandatory, but not selected in configuration "EV3", in which its parent feature is selected |
| 3.4-A Merged CarPC/MCU (ELEC) and software deployment (SIM) | T3_MandatoryChildrenSelected | EV3, CV2, CV1 | "ComputePlatform" is mandatory, but not selected in configuration "EV3", in which its parent feature is selected; "ComputePlatform" is mandatory, but not selected in configuration "CV2", in which its parent feature is selected; "ComputePlatform" is mandatory, but not selected in configuration "CV1", in which its parent feature is selected |
| 4.1-A Upright mass reduction dropped for the hydrogen car (KIN) | C062, C063 | CV1, EV3, CV2 | Configuration "CV1" violates C062: Petrol => UprightMassReduction == 5 (presence part); Configuration "EV3" violates C063: !Petrol => UprightMassReduction == 10 (presence part); Configuration "CV2" violates C063: !Petrol => UprightMassReduction == 10 (presence part) |
| 4.2-A Backfire protection removed (THERMO / DES) | C039 | CV2 | Configuration "CV2" violates C039: BackfireProtection <=> Hydrogen & Combustion |
| 4.2-B Mechanically attached bracing removed (CRASH / DES) | C023 | CV1 | Configuration "CV1" violates C023: MechanicallyAttachedBracing <=> FS2019 |
| 4.4-A Conversion development type removed (PRJ / DES) | C038 | CV2 | Configuration "CV2" violates C038: EngineConversionToHydrogen => Conversion |
| 4.4-B Retiring the FS2019 rule set (PRJ / CRASH) | T4_AlternativeExactlyOne, C018, C032 | CV1 | "RuleSet" is selected in configuration "CV1", but not exactly one feature of its alternative group is; Configuration "CV1" violates C018: BoltShortening <=> FS2019; Configuration "CV1" violates C032: PoweredUnderbodyFanBan <=> FS2019 |
| 5.1-A Hydrogen => FS2025 (PRJ) | T2_SelectedFeatureHasSelectedParent, C001, C002, C003, C006, C008, C009, C010, C011, C013, C017, C019, C020, C021, C022, C024, C025, C026, C027, C028, C035, C044, C055 | CV2 | "HydrogenClassRules" is selected in configuration "CV2", but its parent feature is not; Configuration "CV2" violates C001: ForwardEdgeRadius <=> FS2025; Configuration "CV2" violates C002: NumberOrientation <=> FS2025; Configuration "CV2" violates C003: BrakeSealingAndEnvelope <=> FS2025; Configuration "CV2" violates C006: IntakeMountingMaterials <=> Combustion & FS2025; Configuration "CV2" violates C008: FuelContactMaterials <=> Combustion & FS2025; Configuration "CV2" violates C009: TankContactClearance <=> Combustion & FS2025; Configuration "CV2" violates C010: FuelLineDetailing <=> Combustion & FS2025; Configuration "CV2" violates C011: RubberLineFittings <=> ReinforcedRubberLine & FS2025; Configuration "CV2" violates C013: SplitScatterShield <=> FS2025; Configuration "CV2" violates C017: GasPressureLimits <=> FS2025; Configuration "CV2" violates C019: RetainingRings <=> FS2025; Configuration "CV2" violates C020: AdhesiveJoints <=> FS2025; Configuration "CV2" violates C021: AsymmetricLaminate <=> FS2025; Configuration "CV2" violates C022: FrontHoopAttachmentEquivalence <=> FS2025; Configuration "CV2" violates C024: OtherImpactStructures <=> FS2025; Configuration "CV2" violates C025: RearImpactClearance <=> FS2025; Configuration "CV2" violates C026: BoltedJointDetailing <=> FS2025; Configuration "CV2" violates C027: AttenuatorHeightAndBonding <=> FS2025; Configuration "CV2" violates C028: HarnessMountBolting <=> FS2025; Configuration "CV2" violates C035: CoolantCoverShielding <=> FS2025; Configuration "CV2" violates C044: SystemStatusLight <=> FS2025; Configuration "CV2" violates C055: DigitalSignalLatency <=> FS2025 |
| 5.1-E Upright mass value constraints (KIN) | T3_MandatoryChildrenSelected | EV3 | "UprightMassReduction" is mandatory, but not selected in configuration "EV3", in which its parent feature is selected |
| 5.1-F Hydrogen mass constraint replaced (PRJ) | T3_MandatoryChildrenSelected | CV2 | "MaxVehicleMass" is mandatory, but not selected in configuration "CV2", in which its parent feature is selected |
| 5.1-G FS2019 value constraints (PRJ) | T3_MandatoryChildrenSelected | CV1 | "ScatterShieldMinThickness" is mandatory, but not selected in configuration "CV1", in which its parent feature is selected |
| 6.3-A Backfire relief analysis (THERMO) | C039 | CV2 | Configuration "CV2" violates C039: BackfireProtection <=> Hydrogen & Combustion |

Causes:
- **New features are added unselected** (1.1-B, 1.4-A, 3.3-A, 3.4-A): `feature2config` adds every new feature as not
  selected. A new mandatory child of a selected feature (T3), or a new alternative where the selected one was moved or
  removed (T4), makes the configuration incomplete until somebody decides.
- **Removed features are still named by cross-tree constraints** (4.1-A, 4.2-A, 4.2-B, 4.4-A, 4.4-B, 6.3-A): the
  generated constraints come from the role models and do not evolve with the feature model in the VSUM. When a scenario
  removes a feature that a constraint requires for a car (e.g. `BackfireProtection <=> Hydrogen & Combustion` for CV2),
  the constraint can no longer be satisfied. Retiring FS2019 (4.4-B) also leaves CV1 without a rule set.
- **Scenarios 2 and 5** (section 5): a new constraint rejects a configuration (2.1-D, 2.1-E, 2.1-F, 2.1-H), or the
  variant derived in 5.1-x is still rejected by other rules after the removal (5.1-A: FS2025 presence conditions;
  5.1-E/F/G: mandatory groups).

---

## 5. Scenarios 2 and 5: adding and removing constraints

Scenarios 2 (a constraint is added) and 5 (a constraint is removed) are executable now. The constraint store is the
place where the cross-tree constraints of the product line live in the VSUM, so the tests change it:

- **2.1-x:** the new constraint is added to the store (2.1-A/B/C replace an existing value constraint); the
  configurations are checked before and after. The artefacts affected are the artefacts that realise the features
  the constraint names (correspondences tag ""), in all models.
- **5.1-x:** the test derives the product variant the scenario talks about (a configuration change), checks that the
  constraint rejects it, removes the constraint from the store and checks again.

| Instance | Change | Result |
|---|---|---|
| 2.1-A / 2.1-B / 2.1-C | value constraint replaced (`MaxVehicleMass == 200` / `== 170`, `MinTemperatureResistance == 100`) | presence part satisfied; the new value cannot be checked (no values in configurations) |
| 2.1-D | `prj.Hydrogen => des.SidePodMounting` added | CV2 violates it |
| 2.1-E | `thermo.HydrogenCombustion => thermo.WaterInjection` added | CV2 violates it |
| 2.1-F | `prj.Electric => sim.VehicleDynamicsControl` added | EV3 violates it |
| 2.1-G | `aero.AeroBalance & prj.Hydrogen => aero.AeroBalance == 65` added | no configuration violates it (as expected; the value part is not checkable) |
| 2.1-H | rule sets FS2023 / FS2024 added to the feature model, `prj.FS2023 \| prj.FS2024 => crash.MechanicallyAttachedBracing` added | the configurations stay valid; EV1 derived from EV3 (FS2023, no bracing) violates it |
| 5.1-A | C107 `prj.Hydrogen => prj.FS2025` removed (CV2 with the new rule set FS2026) | C107 no longer rejects CV2; the FS2025 presence conditions of CV2's features still do |
| 5.1-B | C033 `aero.ActiveAirDevice => prj.FS2025` removed (CV1 with an active air device) | CV1 variant valid |
| 5.1-C | C001, C011 removed (CV1 with the forward edge radius) | CV1 variant valid |
| 5.1-D | C016, C038 removed (CV2 as a new development) | CV2 variant valid |
| 5.1-E / 5.1-F / 5.1-G | value constraints removed (presence part shown with a variant without the typed feature) | the removed constraint no longer rejects the variant; the mandatory group still does |

Every violation names the configuration it occurs in (section 2); the explorer computes the violating configurations
from the configurations after the test. The tests assert the number of violating configurations.

---

## 6. Open points

1. **Scenarios that leave invalid configurations** (section 4). For new features: should a ConfigCPR select a new
   mandatory feature automatically where its parent is selected, ask the user, or should the scenario tests make the
   configuration decision explicitly? For removed features: should the constraints that name a removed feature be
   removed or adapted together with it (a reaction that changes the constraint store)?
2. **Typed-feature values** (13 constraints, and 2.1-A/B/C/G, 5.1-E/F/G) need values per configuration, which the
   configuration metamodel does not have.
3. **C112** is a tautology in `ELEC.uvl`; remove it from the source model?
