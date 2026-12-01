
# ECSE 429 Software Validation — Parts A and B

## Overview

This repository contains the source code and supporting materials for Part A of ECSE 429 Software Validation. The project focuses on exploratory testing and automated unit testing of the supplied Todo Manager REST API.

The deliverables cover API capability demonstrations, exploratory-testing documentation, and a Java-based automated test suite using JUnit 5, Gradle, and REST Assured.

Part B extends the project through automated story testing of the same Todo Manager REST API. It uses Gherkin scenario outlines, Cucumber-JVM, and reusable Java step definitions to verify user stories through normal, alternate, and error flows.

## Repository Structure

- `capability_scripts/` — PowerShell scripts demonstrating API operations and behaviors explored during testing.
- `session_notes/` — Documentation for the three exploratory-testing sessions.
- `unit_tests/` — Gradle-based Java unit test suite, build configuration, Gradle Wrapper, JUnit random-order configuration, and test-specific instructions.
- `story_tests/` — Part B Cucumber story test suite, including Gherkin feature files, reusable Java step definitions, API utilities, and Gradle configuration.
- `bug_report_template.md` — Template for documenting potential defects and their reproduction steps.

## Prerequisites

- Java Development Kit (JDK) 21.
- The supplied Todo Manager REST API JAR, `runTodoManagerRestAPI-1.5.5.jar`.
- An internet connection for the initial Gradle dependency download.

Gradle does not need to be installed separately because the Gradle Wrapper is included in `unit_tests/`.

## Starting the API

1. Open PowerShell in the directory containing the supplied API JAR.
2. Start the application:

   ```powershell
   java -jar .\runTodoManagerRestAPI-1.5.5.jar
   ```

3. Keep the terminal open while testing. The API should be available at `http://localhost:4567`.

The application stores its data in memory. Restarting the JAR resets the data to its default state.

## Running the Automated Tests

With the API running, open a second PowerShell terminal in the repository root and execute:

```powershell
.\unit_tests\gradlew.bat -p .\unit_tests test --rerun-tasks
```

The command forces Gradle to rerun the test task. The JUnit configuration randomizes both test-class and test-method execution order.

The suite contains 35 tests across eight test classes. The verified successful execution produced 35 passed tests, zero failures, and zero skipped tests. Actual results may depend on the state and availability of the API.

For additional details about the test modules and test design, see `unit_tests/README.md`.

## Capability Scripts

The PowerShell scripts in `capability_scripts/` demonstrate the API operations and behaviors examined during exploratory testing, including:

- Retrieving Todos in JSON and XML.
- Creating Todos using JSON and XML.
- Updating and deleting Todos.
- Testing validation rules and input boundaries.
- Testing malformed payloads and nonexistent resources.
- Demonstrating the HEAD request.

Consult the README in `capability_scripts/` for script-specific usage instructions and safety considerations.

## Exploratory Testing

The `session_notes/` directory contains the documentation for three exploratory-testing sessions. These records describe the testing activities, observations, and behaviors examined during the project.

## Part B — Story Testing

Part B focuses on acceptance testing through five user stories related to the Todo Manager REST API.

The five stories cover:

1. **Create a Todo:** Create new tasks with valid details using JSON or XML and verify that invalid requests are rejected.
2. **Complete a Todo:** Mark an existing task as completed using POST or PUT and verify that invalid completion statuses are rejected.
3. **Edit a Todo:** Modify the title and description of an existing task using POST or PUT and verify that nonexistent tasks cannot be updated.
4. **Find a Todo:** Retrieve an existing task by ID or search for tasks using a title filter, including handling requests for nonexistent tasks.
5. **Delete a Todo:** Delete existing or completed tasks and verify that requests to delete nonexistent tasks are handled correctly.

Each user story includes normal, alternate, and error flows implemented as Gherkin Scenario Outlines with parameterized Examples tables.

The automated suite contains 15 scenario outlines and 30 executable scenarios across five feature files.

### Story Test Implementation

The story tests use Cucumber-JVM with Java and REST Assured to execute HTTP requests and verify API behavior.

Reusable step definitions implement common operations such as:

- Checking API availability.
- Creating temporary Todos.
- Retrieving, updating, searching, and deleting Todos.
- Verifying HTTP response codes and returned data.
- Checking error responses and unintended side effects.

Cucumber hooks manage test setup and cleanup. Before each scenario, the original Todo collection is recorded. After each scenario, temporary records are removed and the resulting collection is compared against the original snapshot.

This design allows scenarios to execute independently and in different orders without permanently modifying the API's existing data.

### Running the Story Tests

With the Todo Manager API running, open PowerShell in the repository root and execute:

```powershell
.\unit_tests\gradlew.bat -p .\story_tests cucumber --rerun-tasks
```

By default, Cucumber automatically randomizes the scenario execution order each time the suite runs.

To reproduce specific execution orders, an explicit random seed can be provided:

```powershell
.\unit_tests\gradlew.bat -p .\story_tests cucumber -Pseed=12345 --rerun-tasks
```

```powershell
.\unit_tests\gradlew.bat -p .\story_tests cucumber -Pseed=67890 --rerun-tasks
```

The `-Pseed` parameter specifies a reproducible random order, while `--rerun-tasks` forces Gradle to execute the suite again instead of reusing previous build results.

### Story Test Execution Results

The complete suite was executed successfully using two different random seeds.

| Execution | Scenarios Passed | Steps Passed | Failures |
|---|---|---|---|
| Seed 12345 | 30/30 | 150/150 | 0 |
| Seed 67890 | 30/30 | 150/150 | 0 |

Both executions completed successfully with different scenario orders.

Additional verification confirmed that:

- The test suite fails when the Todo Manager API is unavailable.
- Temporary Todos are removed after each scenario.
- The original Todo collection is restored after test execution.
- A manual PowerShell comparison of the API collection before and after a complete test run confirmed that the collection remained unchanged.

These results demonstrate successful story execution, test independence, service readiness verification, and restoration of the original system state.

The two recorded verification runs used explicit random seeds (12345 and 67890), and all 30 scenarios and 150 steps passed in both executions.

The demonstration video instead uses the default command without an explicit seed. Cucumber automatically randomizes the scenario execution order for each run, demonstrating that the suite can execute successfully without relying on a predetermined order.

## Additional Deliverables

The final written report and unit-test demonstration video for Part A are submitted separately through myCourses. The video demonstrates the test suite running in the selected development environment, including randomized execution order.

For Part B, the written report and story-test demonstration video are also submitted separately. The Part B report documents the user stories, test suite structure, implementation, source-code repository, and execution results. The video demonstrates the automated Cucumber scenarios running in different execution orders.

## Part C — Non-Functional Testing

Part C evaluates the Todo Manager REST API through performance testing and static analysis. Performance testing measures transaction times and system resource usage as the number of Todo objects increases. Static analysis examines the Thingifier 1.5.5 Java source code using SonarQube.

### Performance Test Implementation

The benchmark uses Java 21 and Gradle to measure create, update, and delete operations through the Todo Manager REST API.

Randomized Todos are generated to establish increasing collection sizes. Each operation is timed independently, excluding setup, request pacing, and cleanup. Temporary objects are removed after each repetition, and the original collection is restored.

The default benchmark configuration is:

| Parameter | Value |
|---|---|
| Workload sizes | 50, 100, 250, 500 Todos |
| Repetitions | 3 per workload |
| Timed requests | 30 per operation |
| Operations | Create, update, delete |
| Random seed | 4292026 |
| Request pacing | 50 ms |
| Resource sampling interval | 100 ms |

### Running the Performance Tests

Start the Thingifier 1.5.5 API on `http://localhost:4567`.

From the repository root, run:

```powershell
.\unit_tests\gradlew.bat -p .\performance_tests benchmark --rerun-tasks
```

For a shorter verification run:

```powershell
.\unit_tests\gradlew.bat -p .\performance_tests benchmark '-PbenchmarkArgs=--sizes=5,10 --repeats=1 --ops=5' --rerun-tasks
```

### Performance Results

Each benchmark execution generates a timestamped directory under `performance_tests/results/` to preserve individual runs.

Each results directory contains:

- `run_info.txt` — Execution configuration and environment.
- `transactions.csv` — Individual request durations and HTTP status codes.
- `summary.csv` — Aggregated timing and resource measurements.
- `system_samples.csv` — CPU and memory measurements collected during execution.

The recorded final run is `20261201_012404_seed4292026`, containing 1,080 successful API transactions across 36 operation phases.

| Todos | Create (ms) | Update (ms) | Delete (ms) |
|---:|---:|---:|---:|
| 50 | 5.067 | 4.278 | 3.001 |
| 100 | 3.116 | 3.439 | 2.464 |
| 250 | 2.396 | 2.348 | 1.825 |
| 500 | 1.847 | 1.969 | 1.968 |

Values represent mean transaction times across three repetitions.

CPU utilization and physical memory measurements are collected at the system level rather than for the Thingifier process alone. The report discusses the effects of background resource usage and other experimental limitations.

### Generating Performance Graphs

The `performance_tests/plot_results.py` script generates transaction-time, CPU-usage, and memory-usage graphs from the recorded CSV files.

From the `performance_tests/` directory, run:

```powershell
python -m pip install matplotlib
python .\plot_results.py --run .\results\20261201_012404_seed4292026
```

Generated figures are saved in the selected results directory:

- `transaction_time_vs_objects.png`
- `cpu_vs_objects.png`
- `memory_used_vs_objects.png`
- `available_memory_vs_objects.png`

The final graph reports free physical memory, rather than the broader Windows Available Memory metric. Resource phases with insufficient samples are excluded from resource graphs.

### Static Analysis

Static analysis was performed using SonarQube Community Edition 9.9.8 and SonarScanner CLI 5.0.1.

The analysis used the Thingifier 1.5.5 source code from the [official repository](https://github.com/eviltester/thingifier), checked out at tag `1.5.5`.

Four Java source modules were analyzed:

- `ercoremodel`
- `thingifier`
- `examplemodels`
- `standAloneTodoListManagerRestApi`

The analysis used the Sonar way Java quality profile, Java 8 source compatibility, and compiled bytecode from the Thingifier 1.5.5 executable JAR.

### Static Analysis Results

| Metric | Result |
|---|---:|
| Files analyzed | 100 |
| Classes | 106 |
| Functions | 670 |
| Lines of code | 6,829 |
| Statements | 3,332 |
| Cyclomatic complexity | 1,387 |
| Cognitive complexity | 1,203 |
| Bugs | 7 |
| Vulnerabilities | 0 |
| Security hotspots | 6 |
| Code smells | 420 |
| Technical debt | 4 days, 3 hours |
| Duplicated blocks | 0 |
| Reliability rating | D |
| Security rating | A |
| Maintainability rating | A |
| Quality gate | Passed |

The analysis identified several potential improvements:

- **`AcceptHeaderParser.java`:** Replace Boolean `&` with short-circuit `&&` when checking nullable values.
- **`SimpleQuery.java`:** Refactor the `performQuery()` method, which has a cognitive complexity of 68 against the configured threshold of 15.
- **`RelationshipCreation.java`:** Improve null handling and error reporting to prevent possible `NullPointerException`s.
- **`MainImplementation.java`:** Correct the ignored return value from `format()`.
- **Todo Manager model classes:** Replace frequently repeated string literals with named constants where appropriate.

The identified issues and proposed changes are discussed in the Part C report. SonarQube findings are potential issues rather than confirmed runtime defects.

### Part C Deliverables

The Part C submission includes the performance-testing implementation, recorded results, a performance-test demonstration video, and a written report.

The report presents transaction-time, CPU-usage, and memory-usage graphs, discusses observed performance risks, and summarizes the static-analysis findings and recommended source-code improvements.
