# Cross-tree constraints in the UVL model and VitruvOCL

Status: 2026-11-23. The extension below is **applied** to `model/src/main/ecore/UVL.ecore` and `UVL.genmodel`.

## Why

Until 2026-11-23 the UVL metamodel could not store a constraint completely: a `Reference` did not know its `Feature`,
`Negation` and `ParenthesisConst` had no operand, `TermReference` had no feature, `Constant` no value, and the terms of a
`Predicate` were not contained. The 113 constraints of the role models were therefore kept outside the UVL model
(`oclgen.py` wrote them directly as VitruvOCL invariants).

## Extension of UVL.ecore

| Class | Feature | Type |
|---|---|---|
| `Constraint` | `name` | `EString` (invariant name, e.g. `C001`) |
| `Reference` | `feature` | `Feature` [1], non-containment |
| `Negation` | `formula` | `Formula` [1], containment |
| `ParenthesisConst` | `formula` | `Formula` [1], containment |
| `Predicate.connects` | (existing) | now containment |
| `TermReference` | `feature` | `Feature` [1], non-containment |
| `Constant` | `value` | `EDouble` |
| `ParenthesisExpression` | `term` | `Term` [1], containment |
| `BinaryExpression` | `connects` | `Term` [2], containment |
| `Function` | `feature` | `Feature` [0..1], non-containment |
| `has` of `BinaryConst`, `Predicate`, `BinaryExpression` | (existing) | now containment |

The generated code has to be regenerated (`./mvnw clean verify`).

## Where the constraints come from and where they go

* **Initial state:** `karaceing.uvl` contains the 113 constraints `C001` ... `C113` (`UVLModel.constraints`).
  `initstate.py` builds them with `karaceing-generator/uvlconstraints.py`; for the existing initial state,
  `addconstraints.py` added them (662 elements, with UUIDs in `vsum/uuid.uuid`) without regenerating the other models.
* **VitruvOCL:** `UVLConstraintsToVitruvOCL` (consistency module) generates one invariant per constraint on
  `configurationPackage::Configuration`, with the same semantics as `oclgen.py`: a feature means "the feature is selected
  in the configuration"; of a value comparison only the presence part is checked (configurations store no values). For
  the 113 constraints of the initial state the generated OCL expressions are identical to those of `oclgen.py`.
* **Constraint CPRs** (`karaceing/constraints/FeatureConstraintsToVOCL.reactions`, combined with `uvl2uvl` in
  `UvlToUvlKARaceIng.reactions`):
  * a feature is removed: the constraints that name it or a feature below it are deleted (no dialog), and the
    Variability Engineer is notified;
  * a constraint is added or removed: `feature_constraints.ocl` in the constraint store of the VSUM
    (`<folder of karaceing.uvl>/constraints/`) is generated again.
* **Tests:** `ConstraintStore.add` / `remove` (scenarios 2 and 5) change the UVL model through a view and check that the
  constraint CPRs updated the invariant.
