# Feedback comparison on the circle tasks

## Question

Does the feedback of the tools help Gemini Flash Lite fix a ScaFi program that does not do what its task asks? The same tasks run with no tools, with the compiler only, and with the compiler and the simulator, 10 times per cell, and an oracle the agent never sees judges each final program. This is an ablation study of the feedback: the expected outcome was that success grows with it, from `none` to `compile` to `full`, and that the simulation helps most, because its plot shows the formation the program produces.

## Design

- **Model**: `gemini-3.5-flash-lite`, the most recent Flash Lite on 2026-11-13. It ignores the temperature, so the repetitions differ only by its sampling. Each run has a budget of 20 rounds of tool calls (`--max-round-trips=20`, at most 21 model requests).
- **Tasks**: form a circle of radius 0.6 around the leader, starting from a given program in `simulation_agent/src/main/resources/tasks/<task>.scala.txt`. The goal in the prompt is the same for every task and does not reveal the bug.
  - `circle-control` starts from the correct `CircleFormation`.
  - `circle-bug-half` spaces the slots by `math.Pi / n` instead of `2π / n`, so the robots fill half the circle.
  - `circle-bug-maxby` assigns the slots with `maxBy` instead of `minBy`.
  - `circle-bug-absolute` computes the targets without `+ xPos/yPos`, in absolute coordinates instead of relative to the follower.
- **Cells**, named `<prompt>-<condition>`:

  | Cell | Tools | Prompt pieces |
  | --- | --- | --- |
  | `base-none` | none | `goal,procedure-none,scala3,classpath,api` |
  | `base-compile` | `compile_code` | `goal,procedure-compile,scala3,classpath,api` |
  | `base-full` | `compile_code`, `simulate_code` with the plot | `goal,procedure-full,scala3,parameters,classpath,api,simulate-first,stop` |
  | `bare-full` | `compile_code`, `simulate_code` with the plot | none |

  `base-*` is the full information base (the goal, where `ShapeFormation` is, what `ordered` holds) adapted to the condition: the goal says only what the formation must look like, and the `procedure-*` piece says how to check it with the tools at hand. `bare-full` is the original prompt of the upstream repository, `Run the simulation of this:` followed by the program, with no goal or hints and the full feedback. The pieces are in `simulation_agent/src/main/resources/prompts/`.
- **Runs**: 10 per task and cell, 160 in all, run one at a time with the repetitions outermost.
- **Oracle**: `Evaluate` simulates the final program of each run for 6000 time units, with jitter 0.1 on the initial grid, seeds 0-2 and the radius of the task. A run passes if on all three seeds, in the last 500 time units, the radial RMSE stays within 0.15 and the angular gap within 1.5 × 2π/n, and the distance between any two robots over the whole run stays at least 0.16. The records hold it as `evaluation.criterion`: `{"maxRmse": 0.15, "maxAngularGap": 1.5, "minDistance": 0.16, "steadyState": 500.0, "endTime": 6000, "jitter": 0.1, "seeds": 3}`. It has no `minDistanceWindow`: later versions of `Evaluate` measure the minimum distance in the steady state only.

## Data

The run records and the terminal output of each run are on Zenodo, DOI [10.5281/zenodo.25502781](https://doi.org/10.5281/zenodo.25502781), under CC BY 4.0. The license does not cover the starting programs of the tasks, which come from the upstream repository.

| File | Contents | SHA-256 |
| --- | --- | --- |
| `20261113-feedback-comparison.tar.xz` | the 160 run records and `logs/`, the terminal output of each run | `78f4fbb0d8909e80f025b625baae8f8e2d3df085d42a6cc6bb1d6f06be8ac572` |
| `summary.csv` | the summary in this folder | `3ce401160f89f2a41b5f5badeb9daa82120ddcbfdf63b53f4288d41c1b35eb84` |
| `success.png` | the plot of passed runs in this folder | `f8b6cc4caced336bac2071e46f3de8060b6cc1b1d57e14b99e42dcb31c29ef74` |
| `cost.png` | the plot of cost in this folder | `5a54ccc4f845d8218fecb435e560af5c8dd12adb99b5591c4adae2809b2c3f60` |

## Code version and commands

The records predate the `commit` and `dirty` fields. These are the revisions, all on `master`:

- Runs: `scripts/matrix.sh` at `53f11d8`, with the agent as of `8fdfb60`.
- Evaluation: `Evaluate` at `11f1c59`, the first to judge on three seeds instead of ten.
- Eight final programs of `base-none` extracted again from the saved answers with the rule of `5b1679c` and judged again (see [Data notes](#data-notes)).
- File names: the scheme of `512017a`, applied after the runs. The number `rNN` is the order in which the runs of a cell started; `startedAt` has the actual time.

```bash
./mill mcp_server.run                                          # at 53f11d8, in another terminal
scripts/matrix.sh runs/matrix-20261113 10                      # at 53f11d8
./mill mcp_server.runMain it.unibo.llm.mcp.server.Evaluate "$PWD/runs/matrix-20261113"   # at 11f1c59
python3 scripts/summary.py runs/matrix-20261113
```

`./mill exp.summary` writes the same `summary.csv`, byte for byte, up to `1b6895e`, and draws the plots below. Later versions add columns at the end of the file with the runs by seeds passed.

## Results

Passed runs out of 10 per cell, from `evaluation.passed`, with the 95% Wilson interval:

| Task | `base-none` | `base-compile` | `base-full` | `bare-full` |
| --- | ---: | ---: | ---: | ---: |
| `circle-control` | 4 (17–69%) | 6 (31–83%) | 10 (72–100%) | 10 (72–100%) |
| `circle-bug-half` | 9 (60–98%) | 2 (6–51%) | 10 (72–100%) | 0 (0–28%) |
| `circle-bug-maxby` | 2 (6–51%) | 0 (0–28%) | 5 (24–76%) | 0 (0–28%) |
| `circle-bug-absolute` | 1 (2–40%) | 1 (2–40%) | 8 (49–94%) | 0 (0–28%) |
| **all, out of 40** | **16 (26–55%)** | **9 (12–38%)** | **33 (68–91%)** | **10 (14–40%)** |

![Passed runs per task and cell](success.png)

- **With the full information base the simulation helps**: 33/40 against 16/40 without tools. With `full` no task falls below 5/10.
- **Without feedback the model breaks the correct program too**: `circle-control` passes 4/10 with `none` and 6/10 with `compile`. The model "improves" it by rewriting the computation of the target, almost always ending with an RMSE above 1.
- **`compile` does worse than `none` only on `circle-bug-half`** (2 against 9). Over all tasks the difference (9 against 16) is not significant, and neither is the effect of `full` on `circle-bug-maxby` (5 against 2). With 10 runs per cell the interval of a single cell is wide: 5/10 gives 24–76%.
- **The bare prompt with the simulation does not self-correct**. Only `circle-control` passes, returned unchanged. On `circle-bug-half` and `circle-bug-maxby` the model returns the starting program 10 times out of 10: it simulates, sees "a circle" and answers. Without a goal the plot is not enough to tell that the program is wrong.
- **Baseline of Olausson et al. (ICLR 2024)**: the probability that at least one of N independent runs without tools succeeds, `1 - (1 - p)^N`, with p the success rate of `base-none` and N the mean requests of `base-full` on the same task. It gives 0.64 on `circle-control` (N = 2), 1.0 on `circle-bug-half` (N = 4), 0.74 on `circle-bug-maxby` (N = 6) and 0.78 on `circle-bug-absolute` (N = 14.4), against 1.0, 1.0, 0.5 and 0.8 for `base-full`. It is an upper bound: picking the right sample among the N needs a verifier, which is the simulation itself, and p comes from 10 samples.
- **Seeds**: in all 156 records that could be judged, the three seeds gave the same verdict.

### Tests between cells

Fisher's exact test, two-sided, on passed and failed runs:

| Comparison | Tasks | Passed | p |
| --- | --- | --- | ---: |
| `base-full` against `base-none` | all | 33/40 against 16/40 | 0.0002 |
| `base-compile` against `base-none` | `circle-bug-half` | 2/10 against 9/10 | 0.0055 |
| `base-compile` against `base-none` | all | 9/40 against 16/40 | 0.15 |
| `base-full` against `base-none` | `circle-bug-maxby` | 5/10 against 2/10 | 0.35 |

## Cost

| Records | Runs | Model requests | Input tokens | Output tokens | Sum of run durations (s) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Matrix | 160 | 551 | 2297803 | 289969 | 1656.4 |
| Errors | 0 | 0 | 0 | 0 | 0 |
| Pilot | unknown | unknown | unknown | unknown | unknown |

![Model requests and tokens per run](cost.png)

Per cell: `base-none` 40 requests (about 900 input tokens per run), `base-compile` 132, `base-full` 264 (1.82 M input tokens; 14.4 requests and 133k input tokens per run on `circle-bug-absolute`), `bare-full` 115. The runs took about 32 minutes in sequence, from 03:13 to 03:45 on 2026-11-13, and the evaluation about 7 minutes. The trial runs made while designing the matrix are not here (see [Data notes](#data-notes)), so the total cost is higher than the table.

## Data notes

- No run ended in an infrastructure error, so the archive has no `errors/` folder.
- The archive has no `pilot/` folder: the records of the trial runs outside the matrix were lost with the worktree they were in.
- There is no `logs/evaluate.log`: the evaluation output was not saved. `logs/` holds the terminal output of each run, and there are no debug logs.
- `base-compile--circle-bug-half--r04` and `--r05` come from the same invocation: a concurrent Mill command in the same worktree made the script run repetition 4 twice. They are two valid and independent samples of the same cell and both are kept, so the cell has no run of its own for repetition 5.
- The eight records `base-none--circle-bug-absolute--r02`, `r03`, `r05`, `r06`, `r08`, `r10`, `base-none--circle-bug-maxby--r04` and `base-none--circle-control--r06` were first judged on a fragment: the last code block of the answer, where the model repeats the lines it changed. They were judged again on the full program, extracted again from the saved answer with the rule of `5b1679c`. Only `base-none--circle-control--r06` changed verdict, and now passes.
- `base-compile--circle-bug-absolute--r04` fails with "Invalid Action specification ... ShapeFormation": the model redefined `ShapeFormation` before the class of the program, and the simulator took the first class of the source (issue #23). With `compile` the model never simulates, so it could not notice.
- The only run that ended at `limit` is `base-full--circle-bug-absolute--r02`. `limit` does not mean failed: success is read from `evaluation.passed` only.

## Follow-up analyses

### 2026-11-26: the bare prompt and `compile` against `none`

Two checks on the records and logs of this experiment, with no new runs. In both cases the harness does what it should: `finalProgram` is the program of the last simulation, or of the last compilation in a run that never simulates, the plot reaches the model as an image (`<image/png image>` in the logs), and the prompt pieces are those of the cell. The differences come from the behavior of the model.

Corrected on 2026-12-22: this paragraph said that `finalProgram` always matches the last tool call and the program in the answer, which is not true. `base-full--circle-bug-maxby--r01`, `r05` and `r10` simulate the starting program with `maxBy`, then compile a version with `minBy` and deliver it: the judged program fails, the one in the answer passes. [`./mill exp.delivery`](../../experiment.md#feedback-comparison) on the published records finds, in the 80 runs of `base-compile` and `base-full`, 9 answers with a program that differs from the judged one, 4 answers without a program and one run without an answer. On the delivered programs the passed runs of `base-none`, `base-compile` and `base-full` would still be 16, 9 and 33 out of 40, with 3 lost and 3 gained in `base-full`. `bare-full` does not compare: its prompt does not ask to report the program, and 36 answers out of 40 have none. The verdicts and the results of this report stay those of `finalProgram`.

**Bare prompt (`bare-full`): 0/30 on the bugs is expected.**

- The original prompt asks only `Run the simulation of this:`. The model does just that: one simulation, sometimes after a compilation, then a description of the plot ("the devices reorganize themselves into a circular formation"). In 30 runs on the bugs it never tries a fix. On `circle-bug-half` and `circle-bug-maxby` it returns the starting program 20 times out of 20; on `circle-bug-absolute` it adds at most comments or small changes before its only simulation.
- On `circle-bug-half` one run notices a "semi-circle/arc", but without a goal it has no reason to call it wrong.
- So `bare-full` measures that the model follows the instruction, not its ability to self-correct: without a goal there is nothing to correct. The cell is still useful as a control, not as a condition of the ablation.

**`compile` worse than `none`: two mechanisms.**

The difference (9 against 16) lies almost entirely in `circle-bug-half` (2 against 9) and `circle-bug-maxby` (0 against 2); on `circle-control` `compile` does better (6 against 4).

- **`circle-bug-half`: the successful compilation of the starting program comes before any reasoning and leads to a rewrite.** In 10 runs out of 10 the first call compiles the program as it is. After "compilation success" the model fixes the angle but also rewrites the whole computation of the target in textbook polar coordinates (median 28 changed lines, against 11 with `none`), and in 8 runs it gets the sign of the vector towards the leader wrong (`target - (x, y)` instead of `(x, y) + target`, RMSE about 10). With `none` the model keeps the original expression of the target in 6 runs out of 10 and mostly changes the division of the angle.
- **`circle-bug-maxby`: the compilation error becomes the task.** In 9 runs out of 10 the first call compiles the program copied with a transcription error (the return type of `removeDeviceFromId` written twice). The model fixes that error and stops: 6 runs return the starting program, `maxBy` included, saying they "fixed a minor syntax error".
- With `full` the first call is a simulation (the `simulate-first` piece): the plot shows the defect and the fixes are targeted (median 4 changed lines on `circle-bug-half`, 10/10).
- Reading: a successful compilation says nothing about the behavior, and a compilation error moves the attention to the syntax. With 10 runs per cell the overall difference is not significant (p = 0.15); the one on `circle-bug-half` is (p = 0.0055).
- A condition with the simulation only, without `compile_code`, is not in these data. It needed new runs, so it is a new experiment: the [feedback ablation of 2026-12-22](../20261222-feedback-ablation/README.md).

## How to regenerate

From a checkout of `master`, on a copy of the data downloaded from Zenodo:

```bash
curl -L -o 20261113-feedback-comparison.tar.xz https://zenodo.org/api/records/25502781/files/20261113-feedback-comparison.tar.xz/content
echo '78f4fbb0d8909e80f025b625baae8f8e2d3df085d42a6cc6bb1d6f06be8ac572  20261113-feedback-comparison.tar.xz' | sha256sum -c
mkdir <copy> && tar -xJf 20261113-feedback-comparison.tar.xz -C <copy>
./mill mcp_server.runMain it.unibo.llm.mcp.server.Evaluate "$PWD/<copy>" --force   # judge every record again, no model requests
./mill exp.summary <copy>                                                          # write summary.csv and the plots
```

Without `--force`, `Evaluate` skips the records already judged, and `./mill exp.summary` alone writes the summary and the plots from the published verdicts.

Checked on 2026-12-21 at `1b6895e`, on the archive downloaded from Zenodo: `Evaluate --force` gives all 160 records the verdict they have here, although it measures the minimum distance in the steady state only, and `./mill exp.summary` then writes the same `summary.csv` and the same plots, byte for byte. The criterion of the new evaluations gains `"minDistanceWindow": "steadyState"`.

New runs, such as more repetitions per cell, make a new experiment, as described in [Experiments](../README.md).
