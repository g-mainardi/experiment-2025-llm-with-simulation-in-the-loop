# Feedback ablation with one prompt on the circle tasks

## Question

Is the simulation alone enough for Gemini Flash Lite to fix a ScaFi program that does not do what its task asks, or does the compiler next to it help? The [first comparison](../20261113-feedback-comparison/README.md) could not tell, because its only useful cell with the simulator had the compiler too, and because its prompt changed with the tools. Here four cells read the same prompt and differ only in the tools: none, compiler, simulator, both. The expected outcome was that the simulation does most of the work and that the compiler adds little, because a successful compilation says nothing about the behavior of the program.

## Design

- **Model**: `gemini-3.5-flash-lite`, the most recent Flash Lite on 2026-12-21. It ignores the temperature, so the repetitions differ only by its sampling. Each run has a budget of 20 rounds of tool calls (`--max-round-trips=20`, at most 21 model requests).
- **Tasks**: form a circle of radius 0.6 around the leader, starting from a given program in `simulation_agent/src/main/resources/tasks/<task>.scala.txt`. The goal in the prompt is the same for every task and does not say whether there is a bug.
  - `circle-control` starts from the correct `CircleFormation`.
  - `circle-bug-half` spaces the slots by `math.Pi / n` instead of `2π / n`, so the robots fill half the circle.
  - `circle-bug-maxby` assigns the slots with `maxBy` instead of `minBy`.
  - `circle-bug-absolute` computes the targets without `+ xPos/yPos`, in absolute coordinates instead of relative to the follower.
- **Cells**:

  | Cell | Tools |
  | --- | --- |
  | `base-none` | none |
  | `base-compile` | `compile_code` |
  | `base-simulate` | `simulate_code`, which compiles the program first and returns the compilation errors, or the plot |
  | `base-full` | `compile_code` and `simulate_code` |

- **Prompt**: the pieces `goal,scala3,classpath,api,procedure` of `simulation_agent/src/main/resources/prompts/`, then `Here is the program:` and the starting program. There is no system message. No piece names a tool. The last one says how to work:

  > Before changing anything, check the program exactly as given, with the tools you have or, if you have none, by reasoning on the code. If a tool returns a plot, compare its last snapshot with the goal (each snapshot has its own axis scale: read the numbers on the axes). If the program does not meet the goal, change its code, not the scenario parameters, and check it again. As soon as a check shows that the goal is met, stop: do not call any more tools to improve, tidy, comment or double-check the program, and give your final answer. The program you report must be exactly the last one you checked.

- **Runs**: 10 per task and cell, 160 in all, 8 at a time with the repetitions outermost. They were 5 per cell at first and became 10 after seeing the first results (see [Data notes](#data-notes)).
- **Oracle**: `Evaluate` simulates the final program of each run for 6000 time units, with jitter 0.1 on the initial grid, seeds 0-2 and the radius of the task. A run passes if on all three seeds, in the last 500 time units, the radial RMSE stays within 0.15, the angular gap within 1.5 × 2π/n and the distance between any two robots at least 0.16. The records hold it as `evaluation.criterion`: `{"maxRmse": 0.15, "maxAngularGap": 1.5, "minDistance": 0.16, "minDistanceWindow": "steadyState", "steadyState": 500.0, "endTime": 6000, "jitter": 0.1, "seeds": 3}`. The final program is the last one simulated, or the last one compiled if the run never simulates, or the one in the answer without tools.

## Data

The run records and the terminal output of each run are on Zenodo, DOI [10.5281/zenodo.25510082](https://doi.org/10.5281/zenodo.25510082), under CC BY 4.0. The license does not cover the starting programs of the tasks, which come from the upstream repository.

| File | Contents | SHA-256 |
| --- | --- | --- |
| `20261222-feedback-ablation.tar.xz` | the 160 run records, `logs/` with the terminal output of each run and of the evaluation, and `pilot/` with the records of the 12 trial runs | `dbdc2861e9d8317dbc2c245ddeb7eed48aa2e992f52e3bd3a3b1de9fd698b762` |
| `summary.csv` | the summary in this folder | `546205ebaefa0b7a9143df243de21d6ee81bda564173a900631b1aed098c59dc` |
| `success.png` | the plot of passed runs in this folder | `b4d2d14d0dc4e83a83d9147373fed368a7c10d51788f0dc55539a570a539f478` |
| `cost.png` | the plot of cost in this folder | `a3ced4f5368d3ecb5d4ac537d8c0dd420513ac3469e157a217f1322e3ef2b89a` |

## Code version and commands

All 160 runs and their evaluations are at `3acfacc`, on `master`, and no record is `dirty`. The trial runs in `pilot/` are at `33ddcf7` (`simulate--*`), `0dc6090` (`prompt--*`) and `3acfacc` (`stop--*`).

```bash
./mill mcp_server.assembly
java -Dsun.java2d.opengl=false -jar out/mcp_server/assembly.dest/out.jar    # in another terminal
./mill exp.matrix runs/matrix-20261222 -k 5 --jobs 8
./mill exp.matrix runs/matrix-20261222 -k 10 --jobs 8                       # adds r06-r10, skips the runs already done
```

## Results

Passed runs out of 10 per cell, from `evaluation.passed`, with the 95% Wilson interval:

| Task | `base-none` | `base-compile` | `base-simulate` | `base-full` |
| --- | ---: | ---: | ---: | ---: |
| `circle-control` | 8 (49–94%) | 8 (49–94%) | 10 (72–100%) | 10 (72–100%) |
| `circle-bug-half` | 10 (72–100%) | 2 (6–51%) | 10 (72–100%) | 9 (60–98%) |
| `circle-bug-maxby` | 1 (2–40%) | 3 (11–60%) | 10 (72–100%) | 8 (49–94%) |
| `circle-bug-absolute` | 0 (0–28%) | 0 (0–28%) | 9 (60–98%) | 6 (31–83%) |
| **all, out of 40** | **19 (33–63%)** | **13 (20–48%)** | **39 (87–100%)** | **33 (68–91%)** |

![Passed runs per task and cell](success.png)

- **The simulation is what makes the model correct itself**: 39/40 with the simulator only and 33/40 with both tools, against 19/40 without tools and 13/40 with the compiler only.
- **The compiler next to the simulator brings no benefit here**: `base-full` passes 6 runs fewer than `base-simulate` and costs about 1.6 times the model requests and input tokens. The difference in passed runs is not significant (p = 0.057), and it shrinks if the program in the answer is judged instead of the last one simulated ([below](#is-the-program-in-the-answer-the-one-that-was-checked)): the data do not show that the compiler does harm.
- **The compiler alone does not help**: 13/40 against 19/40 is not a significant difference overall. On `circle-bug-half` it is: 2/10 against 10/10.
- **Without a simulation the model can break a correct program**: `circle-control` passes 8/10 with `base-none` and 8/10 with `base-compile`, against 20/20 in the two cells that simulate.
- **Baseline of Olausson et al. (ICLR 2024)**: the probability that at least one of N independent runs without tools succeeds, `1 - (1 - p)^N`, with p the success rate of `base-none` and N the mean requests of `base-full` on the same task. It gives 0.97 on `circle-control` (N = 2.2), 1.0 on `circle-bug-half` (N = 5.2), 0.60 on `circle-bug-maxby` (N = 8.6) and 0 on `circle-bug-absolute` (N = 12.2), against 1.0, 0.9, 0.8 and 0.6 for `base-full`. On `circle-bug-absolute` no number of attempts without feedback would do, as far as 10 samples can tell.
- **Seeds**: the three seeds give the same verdict in 159 runs. `base-full--circle-bug-half--r03` passes on one seed only and counts as failed.

### Tests between cells

Fisher's exact test, two-sided, on passed and failed runs, with no correction for the number of tests:

| Comparison | Tasks | Passed | p |
| --- | --- | --- | ---: |
| `base-simulate` against `base-none` | all | 39/40 against 19/40 | 0.0000004 |
| `base-simulate` against `base-compile` | all | 39/40 against 13/40 | 0.0000000003 |
| `base-simulate` against `base-full` | all | 39/40 against 33/40 | 0.057 |
| `base-full` against `base-none` | all | 33/40 against 19/40 | 0.002 |
| `base-full` against `base-compile` | all | 33/40 against 13/40 | 0.00001 |
| `base-compile` against `base-none` | all | 13/40 against 19/40 | 0.25 |
| `base-compile` against `base-none` | `circle-bug-half` | 2/10 against 10/10 | 0.0007 |

## Cost

| Records | Runs | Model requests | Input tokens | Output tokens | Sum of run durations (s) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Matrix | 160 | 592 | 3680716 | 315496 | 3742.1 |
| Errors | 0 | 0 | 0 | 0 | 0 |
| Pilot | 12 | 54 | 453939 | 29799 | 379.5 |
| Total | 172 | 646 | 4134655 | 345295 | 4121.6 |

![Model requests and tokens per run](cost.png)

Mean per run: `base-none` 1 request and 1.0k input tokens, `base-compile` 2.3 and 3.3k, `base-simulate` 4.5 and 33.1k, `base-full` 7.1 and 54.6k. `circle-bug-absolute` takes most of it, with about 110k input tokens per run in both cells that simulate. The two invocations of the matrix, evaluation included, took about 7 minutes each.

## Data notes

- **The repetitions went from 5 to 10 after seeing the first results.** With 5 per cell the passed runs were 9, 8, 20 and 17 out of 20 (`none`, `compile`, `simulate`, `full`), and `base-simulate` against `base-full` gave p = 0.23. The final number was set to 10 before starting the new runs, whatever the outcome. Looking at the data before adding runs still makes the p-values somewhat optimistic. The new runs alone give 10, 5, 19 and 16 out of 20.
- No run ended in an infrastructure error or was retried, so the archive has no `errors/` folder.
- Two runs ended at `limit`, both on `circle-bug-absolute`: `base-simulate--r06`, which passes because its last simulation is of a correct program, and `base-full--r09`, which fails. `limit` does not mean failed: success is read from `evaluation.passed` only.
- In the logs of the archive the absolute path of the worktree was removed from the line `Run record: ...`. The records are as the agent and `Evaluate` wrote them.
- **The trial runs changed the prompt.** In the first trial of the shared prompt `base-simulate` fixed `circle-bug-half` at its second simulation, changed it in 18 more and ended at the limit on a program that fails. The sentence on when to stop was then made explicit (`3acfacc`, "do not call any more tools") and six more trial runs passed.
- The results are not directly comparable with those of 2026-11-13, whose prompt changed with the condition. The picture is the same: 16/40 with `none`, 9/40 with `compile` and 33/40 with `full` there.

## Follow-up analyses

### 2026-12-22: what the model does with each feedback

These checks use the records and the logs of this experiment, with no new runs. They were made after seeing the results and compare small groups, so they suggest explanations and do not prove them. To follow the runs that simulate, the oracle also judged every program they simulated. In the sequences below each letter is a simulation: `P` a program that passes the oracle, `f` one that fails, `E` a compilation error.

#### How can a correct program fail?

The four failures of `circle-control` are programs the model rewrote. Nothing in the prompt says that the program is already correct, and without a plot the model can only reason on the code.

| Cell | Left as it was | Changed, still passes | Changed and broken |
| --- | ---: | ---: | ---: |
| `base-none` | 8 | 0 | 2 |
| `base-compile` | 7 | 1 | 2 |
| `base-simulate` | 10 | 0 | 0 |
| `base-full` | 10 | 0 | 0 |

- In three of them (`base-none--r08`, `base-compile--r09` and `r10`) the sign of the movement is wrong. `(x, y)` is the vector from the follower to the leader, so the movement is `target + (x, y)`, as in the starting program. The model writes `target - (x, y)`, the usual "target minus position", and the robots move away (RMSE about 10).
- In `base-none--r04` the movement is right, but the robot for each slot is chosen with a distance that has the wrong sign (RMSE about 0.3).
- The starting program holds a decoy: `nearestFromPoint`, which nothing calls and which has a suspicious `minBy(_._1)`. `base-none--r04` names it as the bug.
- The two broken programs of `base-compile` compile, and the model returns them as correct.

With the simulator the model sees the circle in the first plot and stops: 20 runs out of 20.

#### Why does the compiler alone not help?

- **A successful compilation is taken as the check.** The first call compiles the starting program as it is in 38 runs out of 40 (the other two copy it with a syntax error). On the tasks with a bug 24 answers out of 30 return the starting program and say that nothing needed changing, 14 of them mentioning that it compiles. On `circle-bug-absolute` it is 10 out of 10.
- **It takes the place of the reasoning.** On `circle-bug-half` the model without tools finds the bug 10 times out of 10 and always with the same one-line fix. With the compiler it returns the bug in 6 runs and fixes it in 2. In the last 2 it sees the bug but writes the fix only in the answer, without compiling it, so the oracle does not judge it.
- The prompt may add to this, because it asks to check the program with the tools and to stop as soon as a check shows that the goal is met. In the first comparison, with another prompt, the same cell also passed 2/10, but by rewriting the program with the wrong sign.
- Without tools the model misses the other two bugs as well: it says that nothing needed changing in 9 runs out of 10 on `circle-bug-maxby` and in 6 on `circle-bug-absolute`.

#### Where does the model lose runs when it has both tools?

`base-full` fails 7 runs: 4 on `circle-bug-absolute`, 2 on `circle-bug-maxby`, 1 on `circle-bug-half`.

- **Compiling first.** On `circle-bug-maxby` the two failures are the only two runs whose first call is a compilation. They then simulate once and return the bug, one of them saying that the simulation shows "an evenly spaced circle of radius 0.6 around the leader". The plot shows a cluster of robots, and it is the same image, byte for byte, that led the other eight runs to a fix.
- **Larger changes.** On `circle-bug-half` and `circle-bug-maxby` the final program differs from the starting one by more than 10 lines, added and removed, in 9 runs out of 20, against 1 out of 20 with `base-simulate`, which almost always changes 4 or 5. The rewrites bring in new errors: on `circle-bug-maxby` `base-simulate` always needs two simulations (`fP`), while four runs of `base-full` need from 4 to 18.
- **Going on after a correct program.** On the tasks with a bug, of the 25 runs that simulate a correct program 21 stop there, against 28 out of 29 with `base-simulate`. Two of the others lose it: `circle-bug-absolute--r05` (`ffffPfPEf`) and `r09` (`fEEEfffffffffffPff`) see the plot of the circle and then flip the sign of the movement back to the wrong one.
- **Playing with the scenario.** The prompt says to change the code and not the scenario parameters. `base-full` sets `parameters` in 34 of its 163 simulations, in 7 runs, 3 of which fail: another seed, another radius or spacing, or the default values written out. `base-simulate` never does in 138 simulations, although the tool and its schema are the same.

The only failure of `base-simulate` is `circle-bug-absolute--r10`: 13 simulations, none of a correct program. Its last plot shows the robots moving away, and the answer says that the bug is fixed.

#### Is the program in the answer the one that was checked?

Not always, although the prompt asks for it. The oracle judges the last program simulated or compiled, and in 10 of the 120 runs with tools the answer holds a different one. In 5 of them the verdict would change:

| Run | Last program checked | Program in the answer |
| --- | --- | --- |
| `base-simulate--circle-bug-maxby--r01` | passes | fails: `maxBy` is back |
| `base-simulate--circle-bug-absolute--r03` | passes | fails: the sign of the movement is wrong again |
| `base-compile--circle-bug-maxby--r07` | passes | fails: it is the starting program, "nothing needed changing" |
| `base-compile--circle-bug-half--r02` and `r09` | fails: it is the starting program | passes: the fix was never compiled |

Judged on the answer, the passed runs would be 19, 14, 37 and 33 out of 40 (`none`, `compile`, `simulate`, `full`), or 36 for `simulate` counting as failed the run that ended at the limit without an answer. The simulation still wins by far (p = 0.00002 against `none`, and less against `compile`), while `base-simulate` against `base-full` goes from p = 0.057 to 0.31. The rule of the oracle was set before the runs and the results above keep it: it measures what the model reached with the feedback, not whether it copies it well in the answer.

The text of the answer is not evidence either. `base-full--circle-bug-absolute--r06` ends with "Nothing needed changing." and no program, after 12 simulations and none of a correct one.

#### Why is `circle-bug-absolute` the hardest task?

The fix takes two changes: the movement must become relative to the follower, and with the right sign, which follows from the direction of `(x, y)`. The prompt states it, but it goes against the usual "target minus position". In the two cells that simulate, 114 simulations are of a changed program that still fails. In 50 of them the model corrects only the distance that assigns the slots and still returns the absolute target (RMSE 5 to 6), and in 48 the movement is relative with the sign wrong and the robots move away (RMSE about 10). The plot shows that something is wrong, not what. The runs that pass get there in 4 to 20 simulations with `base-simulate` and in 3 to 6 with `base-full`. The model also makes typing errors when it copies the program into a call, such as `filternost` or `RADIUS_SENSOSING`: `simulate_code` returned a compilation error 9 times, all on this task.

#### What these data do not say

- They cover one formation, one model and three bugs of one or two lines, so they do not say how the result extends to other programs.
- The feedback of the simulation is an image. Whether the same information as text, such as distances and angles, would work as well needs a new experiment.
- Whether `base-full` is really worse than `base-simulate` needs more runs, planned in advance, or harder tasks.

## How to regenerate

From a checkout of `master`, on a copy of the data downloaded from Zenodo:

```bash
curl -L -o 20261222-feedback-ablation.tar.xz https://zenodo.org/api/records/25510082/files/20261222-feedback-ablation.tar.xz/content
echo 'dbdc2861e9d8317dbc2c245ddeb7eed48aa2e992f52e3bd3a3b1de9fd698b762  20261222-feedback-ablation.tar.xz' | sha256sum -c
mkdir <copy> && tar -xJf 20261222-feedback-ablation.tar.xz -C <copy>
./mill mcp_server.runMain it.unibo.llm.mcp.server.Evaluate "$PWD/<copy>" --force   # judge every record again, no model requests
./mill exp.summary <copy>                                                          # write summary.csv and the plots
```

Without `--force`, `Evaluate` skips the records already judged, and `./mill exp.summary` alone writes the summary and the plots from the published verdicts.

Checked on 2026-12-22 at `3acfacc`, on the archive of the Zenodo record: `Evaluate --force` gives all 160 records the same verdict and the same measures, and `./mill exp.summary` then writes the same `summary.csv`, byte for byte, and plots with the same pixels.

New runs, such as more repetitions per cell, make a new experiment, as described in [Experiments](../README.md).
