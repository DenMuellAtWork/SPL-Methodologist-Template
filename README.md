# Methodologist Template Project

This project is a template for the methodologists who are creating a V-SUM.

## Parallel Change Experiment

The scenario pairs R1 + R7, R2 + R3 and R6 + R9 of `ReportScenarioTest` are recorded and then applied in parallel,
once without and once with the Transaction Manager (code in
`vsum/src/test/java/tools/vitruv/methodologisttemplate/vsum/karaceing/experiment/`).

### Code structure

All in `vsum/src/test/java/tools/vitruv/methodologisttemplate/vsum/karaceing/experiment/`:

| Folder | Content |
|---|---|
| `.` (top level) | the tests to run: `RunParallelWithoutTransactionManager` (steps 1 + 2), `RunParallelWithTransactionManager` (steps 1 + 3), both based on `RunScenarioPairs` (the three scenario pairs and step 1); `RunR1` (records R1 only and prints its changes) |
| `scenario/` | running the scenarios: each alone on its own copy of the initial state (recorded), the recordings replayed on one VSUM, a fresh copy for the Transaction Manager (`RecordingScenarioTest`, `ScenarioRunner`); looking up the UUIDs of the elements (`UuidLookup`); finding and printing the eChange conflicts of two scenarios (`ConflictDetection`); the conflict locations and their values in the runs (`Conflict`) |
| `graph/` | the eChange graph (which reaction made which eChange): recording it (`EChangeGraphRecorder`, `ReactionLog`), printing it (`EChangeGraphPrinter`), writing it as graph and CSV (`EChangeGraphExporter`); the graphs of the Transaction Manager runs (`TransactionGraphExporter`); value history and final values of the conflict locations (`ValuePrinter`) |
| `transaction/` | applying the recordings with the Transaction Manager (`TransactionManagerIntegration`), recording what happens to every transaction (`TransactionRecorder`, `Transaction`) |
| `util/` | eChanges and model elements as text (`EChangeToTextUtil`, `EObjectToTextUtil`), what an eChange changes (`EChangeUtil`), logging and the VSUM |

### Prerequisites

- **Transaction Manager** (only for `RunParallelWithTransactionManager`): it is not on Maven Central. Install it once
  into the local Maven repository:

  ```bash
  git clone -b implement-transactions https://github.com/vitruv-tools/Transaction-Manager.git
  cd Transaction-Manager
  ./mvnw -pl management -am install -Dmaven.test.skip=true -Dvitruv.version=4.0.0
  ```

- **Graphviz** (optional): if `dot` is installed, the graphs are rendered to `.svg` and `.pdf`; otherwise only the
  `.dot` files are written (render them later with e.g. `dot -Tsvg R1_R7.dot -o R1_R7.svg`).

### How to run

Run the commands in the root folder of this repository. Add `-o` (offline) if all dependencies are already downloaded.

| What | Command |
|---|---|
| Steps 1 + 2: without Transaction Manager | `./mvnw -pl vsum -am test -Dtest='RunParallelWithoutTransactionManager' -Dsurefire.failIfNoSpecifiedTests=false` |
| Steps 1 + 3: with Transaction Manager | `./mvnw -pl vsum -am test -Dtest='RunParallelWithTransactionManager' -Dsurefire.failIfNoSpecifiedTests=false` |
| Both | `./mvnw -pl vsum -am test -Dtest='RunParallelWithoutTransactionManager,RunParallelWithTransactionManager' -Dsurefire.failIfNoSpecifiedTests=false` |
| One pair only | replace the test by e.g. `-Dtest='RunParallelWithTransactionManager#r6AndR9'` (`r1AndR7`, `r2AndR3`, `r6AndR9`) |

In IntelliJ the test classes can also be run directly (green arrow next to the class or a single pair).

### What the experiment does

1. **Each scenario alone** (both tests): every scenario is recorded on its own copy of the initial state. After every
   commit the test prints which reactions fired and which eChanges they made (as tree); at the end it prints the
   eChange conflicts of the pair (both change the same element of the initial state) with the commits and reactions that
   caused them. The changed features of these elements are the *conflict locations*.
2. **Both in parallel, without Transaction Manager** (`RunParallelWithoutTransactionManager`): the recordings are
   replayed on one VSUM, once one after the other and once in two threads: the change of the role is propagated with
   the UUIDs of its elements (so it changes the same elements even if the other scenario moved them in a list), the
   reactions run again. Printed: the
   *value history* of every conflict location in the parallel run (which scenario, commit, reaction and eChange set which
   value, in their order) and the final values of both runs (`*` = differs from the sequential run).
3. **Both in parallel, with Transaction Manager** (`RunParallelWithTransactionManager`): the recorded eChanges (of the
   role and the reactions) are applied as transactions, once with one thread (`tm-sequential`) and once with two
   (`tm-parallel`). Printed: which transactions were blocked or aborted (with the eChange that failed and why), and the
   final values of the conflict locations of both runs. Each run is also drawn as graph (see below).

Lists are printed as their difference to the initial value, e.g. `+ANF-R06, +ANF-R09` (added elements in their order in
the list, removed ones with `-`).

### Where to find the graphs

All files are written to **`vsum/target/graphs/`**, one set per scenario pair (the full paths are also printed in the
console). Shown here for R1 + R7, likewise `R2_R3*` and `R6_R9*`:

| File | Written by | Content |
|---|---|---|
| `R1_R7.svg` / `.pdf` / `.dot` | both tests (step 1) | eChange graph of both scenarios: the conflicts (red lines) and their causes; other eChanges are summarized |
| `R1_R7_full.svg` / `.pdf` / `.dot` | both tests (step 1) | the same with all eChanges, nothing summarized |
| `R1_R7.csv` | both tests (step 1) | all eChanges as table (cause, reaction, model, UUID, conflicts) |
| `R1_R7_tm-sequential.svg` / `.pdf` / `.dot` | `RunParallelWithTransactionManager` (step 3) | the run with one thread, see below |
| `R1_R7_tm-parallel.svg` / `.pdf` / `.dot` | `RunParallelWithTransactionManager` (step 3) | the run with two threads, see below |
| `R1_R7_tm-sequential_full.*`, `R1_R7_tm-parallel_full.*` | `RunParallelWithTransactionManager` (step 3) | the same runs with every eChange of every transaction as row, nothing summarized |

The `tm-*` graphs read from top to bottom: the initial values of the conflict locations, then per round its transactions
and the values after the round; the last table holds the final values. A transaction is green if it committed and red if
it aborted; it lists its eChanges on conflict locations (yellow), the eChange that failed with the reason and the
eChanges undone by the rollback. A dashed orange arrow means "blocked by"; values that changed in a round are yellow.

The value history of step 2 is only printed in the console (no graph). The folder is overwritten by every run and
deleted by `./mvnw clean`, so copy graphs you want to keep.

## Getting Started

The Methodologist Template can be executed using the Maven build system. The project comes with a maven wrapper, so you can run it without installing Maven.
To build the project you can run the following command:

```bash
./mvnw clean verify
```

Verify that all tests are passing. The tests are located in the `vsum` folder.
Now you can start to modify the project to your needs. Or jump to the [Tutorial](#tutorial) section to get a quick start. First we will explain what tests are run and what they are testing.

### Tests

The tests test the vsum and its reactions.
The goal is to ensure that the reactions are keeping the model consistent.
Consider the following example taken from the `VSUMExampleTest.java` file:

```java
@Test
  void systemInsertionAndPropagationTest(@TempDir Path tempDir) {
    VirtualModel vsum = createDefaultVirtualModel(tempDir);
    addSystem(vsum, tempDir);
    // assert that the directly added System is present
    Assertions.assertEquals(1, getDefaultView(vsum, List.of(System.class)).getRootObjects().size());
    // as well as the Root that should be created by the Reactions, see templateReactions.reactions#14
    Assertions.assertEquals(1, getDefaultView(vsum, List.of(Root.class)).getRootObjects().size());
  }
```

In this testcase a system is added to the vsum. The test checks that the system is present in the view and that a root object is created by the reaction. The reaction is defined in the `consistency` folder.

## Tutorial

To dive into the project, we recommend to follow the [Tutorial](./tutorial.md) that is provided in this repository. The tutorial will guide you through the process of creating a V-SUM, adding systems, and defining reactions. It will also explain how to use the provided tools and features effectively.

## Model

The `model` folder contains the meta-model in the ecore format. Note that each ecore file is accompanied by a genmodel. The genmodel is used to generate the code. If you update the ecore model, you need to update the genmodel. You can easily edit ecore models with the Eclipse Modeling Framework (EMF) in Eclipse. There you can also automatically update the genmodel. For more information on how to do that please refer to [this Tutorial by Lars Vogel](https://www.vogella.com/tutorials/EclipseEMF/article.html) on EMF and ecore.

## Consistency

This folder contains the consistency specifications, like reactions.

## ViewType

This folder contains the definition of the view types. These are necessary to create views of the vsum.

## Vsum

This folder contains the VSUM

## Useful Links

Details about the build process and configurations can be found in the readmes of the relevant projects.

- <https://github.com/vitruv-tools/Maven-Build-Parent/blob/main/readme.md>
- <https://github.com/vitruv-tools/EMF-Template/blob/main/readme.md>

## KA-RaceIng case study

The KA-RaceIng product line (initial state, Feature CPRs per stakeholder role, overlap and configuration reactions, and the 51 evolution-scenario tests) is described in [KARACEING.md](KARACEING.md).
