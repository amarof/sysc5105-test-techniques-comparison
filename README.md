<!-- AI USE: this README was generated with an AI assistant (Claude). -->

# SYSC 5105 — Project 2: Comparing black-box test design techniques

> **AI USE** — This README was generated with an AI assistant (Claude). See [AI use](#ai-use) for the complete statement.

**Source code:** https://github.com/amarof/sysc5105-test-techniques-comparison

**Video presentation:** https://sysc5105.amarof.net/

## Purpose

This project compares four test design techniques on two Java programs, with the same tools and the same measures:

| Technique | Test classes |
| --- | --- |
| Category-Partition | `QuadraticCategoryPartitionTest`, `DateHelperCategoryPartitionTest` |
| Combinatorial testing, designed by hand (pairwise, 3-wise, higher order) | `QuadraticCombinatorialTest`, `DateHelperCombinatorialTest` |
| Combinatorial testing, generated with Microsoft PICT (2-way, 3-way, all combinations) | `QuadraticCombinatorialPictTest`, `DateHelperCombinatorialPictTest` |
| Metamorphic testing (8 relations per program) | `QuadraticMetamorphicTest`, `DateHelperMetamorphicTest` |

Programs under test:

- `com.solver.Quadratic` — solves ax² + bx + c = 0 and has an interactive `main()`.
- `com.fastaccess.tfl.helper.DateHelper` — formats, parses and subtracts dates.

Each suite is measured for **line and branch coverage** (JaCoCo), **mutation score** (PIT) and **execution time**. The goal is to see which technique detects the most faults, at what cost, and why.

## Project layout

| Path | Content |
| --- | --- |
| `src/main/java` | The two programs under test |
| `src/test/java` | The eight test suites (the design of each suite is in the header comment of its class) |
| `src/test/resources/pict` | PICT models (`quadratic.pict`, `datehelper.pict`) and the generated cases (`generated\`) |
| `tools\pict.exe` | Microsoft PICT 3.7.4.0 |
| `run-analysis.ps1` | Runs the whole analysis and writes `report\` |
| `generate-pict.ps1` | Regenerates the PICT test cases from a model |
| `report\` | Result of the **last** run of `run-analysis.ps1` |
| `pom.xml` | Maven build: JUnit Jupiter 5.10.2, JaCoCo 0.8.16, PIT 1.30.2 |

## Requirements

- Windows with PowerShell 5.1 or later
- A JDK (the results were produced with OpenJDK 25, bytecode level 17)
- Maven (found on the `PATH`, or the one bundled with IntelliJ IDEA)

If PowerShell refuses to run the scripts, allow them for the current session only:

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
```

## PowerShell scripts

### `run-analysis.ps1` — coverage, mutation and timing

For every test class, for every `@Tag` inside it, and for all suites together (`ALL`), the script runs the tests with JaCoCo and PIT, then optionally measures the execution time. Tests tagged `known-bug` are excluded: they fail on purpose because they expose real defects of the programs.

Full analysis, as used for the report (about 40 minutes):

```powershell
.\run-analysis.ps1 -TimingRuns 20
```

Shorter runs:

```powershell
.\run-analysis.ps1
```

Coverage and mutation for everything, without timing.

```powershell
.\run-analysis.ps1 -NoTags -NoAll -TimingRuns 20
```

The eight test classes only (no per-tag targets, no `ALL`), with timing.

```powershell
.\run-analysis.ps1 -Filter QuadraticMetamorphic* -NoAll
```

One suite and its tags.

Main parameters:

| Parameter | Effect |
| --- | --- |
| `-TimingRuns N` | Measure the execution time N times per target (after 1 discarded warm-up run), each in a fresh JVM without JaCoCo or PIT. `0` (default) skips timing |
| `-Filter <pattern>` | Only the test classes matching the pattern (default `*`) |
| `-NoTags` | Skip the per-tag targets |
| `-NoAll` | Skip the `ALL` target (all suites together) |
| `-NoClasses` | Skip the class-level targets |
| `-TimingOnly` | Timing only, no JaCoCo or PIT |
| `-SkipTags` | Tags to exclude (default `known-bug`) |
| `-ReportDir` | Output folder (default `report`) |

Run `Get-Help .\run-analysis.ps1 -Full` for the complete description.

### `generate-pict.ps1` — PICT test cases

Runs PICT on a model at orders 2, 3 and max, checks the generated files (same columns on every row, never two invalid `~` values in one case) and writes a `README.txt` with the PICT version, the SHA-256 of the model, the commands and the counts. Generation is deterministic: the same model and the same PICT version give the same cases.

```powershell
.\generate-pict.ps1
```

Regenerates the `Quadratic` cases (16, 33 and 60 cases).

```powershell
.\generate-pict.ps1 -Model src\test\resources\pict\datehelper.pict -OutDir src\test\resources\pict\generated\datehelper
```

Regenerates the `DateHelper` cases (14, 38 and 81 cases).

The generated `.tsv` files are already in the project, so this script is only needed after changing a model.

## Results

**All results of this project are based on the execution reports in the `report\` folder.** The folder is overwritten by every run of `run-analysis.ps1`, so it always describes one run only: the last one.

| Path | Content |
| --- | --- |
| `report\result.md` | Start here. Run settings and tool versions, summary table (tests, coverage, mutation per target), timing table (mean, SD, median, IQR), then for each target the JaCoCo and PIT tables per class and the list of undetected mutants |
| `report\<TestClass>\all-tags\jacoco`, `pit` | JaCoCo and PIT HTML reports of one test class (`index.html`) |
| `report\<TestClass>\tag-<tag>\jacoco`, `pit` | The same for one tag of that class |
| `report\ALL\jacoco`, `pit` | The same for all suites together |

Test counts, coverage and mutation scores are deterministic and are regenerated exactly. Execution times are re-measured at every run, so they vary slightly from one run and one machine to another.


## AI use

**AI USE** — an AI assistant (Claude) was used to generate:

- this `README.md`
- `run-analysis.ps1`
- `generate-pict.ps1`

**AI ASSIST** — an AI assistant (Claude) assisted in writing the code of the PICT suites:

- `src/test/java/com/solver/QuadraticCombinatorialPictTest.java`
- `src/test/java/com/fastaccess/tfl/helper/DateHelperCombinatorialPictTest.java`

Each of these files carries an AI notice on its first line.
