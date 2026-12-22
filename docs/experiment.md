# Experiment internals

## Overview

Experiment where an LLM acts as "programmer in the loop": it writes ScaFi aggregate programs (robot swarm formations) and validates them by compiling and simulating them in Alchemist through an MCP server.

## Running the experiment

Build tool is Mill (`./mill`, version pinned in `.mill-version`). Scala 3.10.0, the version the Alchemist ScaFi incarnation is built with (it is Scala 3 only since Alchemist 45). `./mill exp.test` checks the retry passes of the matrix, its summary, its report, the measure of the delivered programs and the data of its preview. `mcp_server.test` holds the dev-only `SimulationProbe` (`./mill mcp_server.test.runMain it.unibo.llm.mcp.server.SimulationProbe <abs path to CircleFormation.scala>`), which checks that `simulate_code` runs the submitted code (also with `class` in comments and strings and a redefined `ShapeFormation`), that `FormationOracle` accepts the given program and rejects the three `circle-bug-*` mutants, and that `LineFormation`, `SquareFormation`, `VFormation` (the files next to the given one) and a rotated `VFormation` (`+π/4`) each pass their own slot shape and no other while the given `CircleFormation` fails them all, on one seed. It exits with 1 when a check fails, and CI runs it as a smoke test. CI also builds the server jar and judges `CircleFormation` with `Evaluate` from it, because the jar merges every dependency into one file and can lose what the Mill classpath has: the assembly keeps the lines of all the `META-INF/services` files the dependencies share, such as the Scala, Groovy and Kotlin script engines (the scenario formulas need Groovy).

```bash
./mill mcp_server.compile                 # compile a module
./mill mcp_server.run                     # start MCP server (ServerMain, Jetty on :8080 or on the port given as argument, endpoint /mcp)
./mill mcp_server.assembly                # fat jar -> out/mcp_server/assembly.dest/out.jar
java -jar out/mcp_server/assembly.dest/out.jar
docker compose up                         # server via server.Dockerfile

./mill simulation_agent.run gemini-3.5-flash-lite circle-control [--pieces=a,b] [--condition=full] [--max-round-trips=20]   # Scala agent; server must already be running
./mill mcp_server.runMain it.unibo.llm.mcp.server.Evaluate "$PWD/runs" [--force] [--threads=n]   # judge the final programs of the run records
./mill exp.preview [dir]                  # local page to configure a matrix before launching it and to browse the runs in dir (default runs)
./mill exp.matrix runs/control -k 1 --jobs 2 --tasks circle-control --cells base-none,base-full
./mill exp.summary runs/control            # regenerate the CSV and plots from evaluated records
```

- Model name starting with `gemini` uses Google AI (needs `GOOGLE_API_KEY`, kept in `.env`); anything else goes to Ollama at `localhost:11434`. For `simulation_agent.run`, run `set -a; . ./.env; set +a` first, or Gemini answers "Permission denied on the service".
- Gemini runs use the most recent Flash Lite (`gemini-3.5-flash-lite` as of 2026-11; check the models list of the API for a newer one), never Flash or Pro: the experiment is whether the smallest model works.
- Agent logs (logback, `simulation_agent/src/main/resources/logback.xml`): the terminal shows INFO, i.e. each tool call with its arguments, the tool result and the final answer; `/tmp/simulation_agent.log` (or `$AGENT_LOG`) gets everything at DEBUG, including the raw MCP and model HTTP traffic, and is overwritten at each run.
- Agent tasks (`simulation_agent/.../Tasks.scala`): id, goal, starting program and target formation. `circle-control` starts from the correct `CircleFormation`, the `circle-bug-*` tasks from copies with one bug each and the same goal, which does not reveal the bug. Starting programs are `simulation_agent/src/main/resources/tasks/<id>.scala.txt` (the suffix keeps IDE and compiler from treating it as a source). An unknown task, piece or option prints an error with the usage.
- The prompt is made of pieces, one paragraph each: the pieces named on the command line, in their order (`--pieces`, comma separated, e.g. `--pieces=goal,scala3,classpath,api,procedure`; `goal` stands for the task's goal, e.g. `circle-goal`), then the line `Here is the program:` and the starting program. The default is no pieces, i.e. the original prompt of the upstream repository, without goal or hints: `Run the simulation of this:` (`Here is the program:` with `compile` and `none`) and the program. Pieces are `simulation_agent/src/main/resources/prompts/<name>.txt`; a new piece is just a new file.
- The goal says only what the formation must look like, and `procedure` how to check it with whatever tools the model has, without naming any. The full information base is `goal,scala3,classpath,api,procedure` for every condition, so two conditions differ only in their tools.
- The other pieces are those of the [first comparison](experiments/20261113-feedback-comparison/README.md#design), whose prompt changed with the condition: `procedure-full`, `procedure-compile` and `procedure-none` name the tools of their condition, and `parameters`, `simulate-first` and `stop` fit only `simulate` and `full`. To repeat that comparison use its revision, because the line before the program changed too.
- `--condition` sets the feedback, i.e. the tools the model gets: `full` (default) `compile_code` and `simulate_code`, `simulate` only `simulate_code` and `compile` only `compile_code` (`McpToolProvider.filterToolNames`), `none` no tools and no MCP connection, so the model answers in one request. With `simulate` the compilation errors still reach the model, because `simulate_code` compiles the program first: what it lacks is a tool that only answers that the program compiles.
- Each run has a budget of `--max-round-trips` rounds of tool calls (default 20, i.e. at most 21 model requests without retries): a run that is still calling tools after that stops without a final answer. Failed compilations and simulations reach the model as tool errors, as do wrong tool arguments; any other tool failure (MCP server down) ends the run.

## Run records

Each run writes a flat JSON record to `runs/<yyyyMMdd-HHmmss>-<task>-<model>.json` (ignored by git; `--record=path` elsewhere), also when it fails ([`RunRecord.scala`](../simulation_agent/src/main/scala/it/unibo/llm/agent/RunRecord.scala)). The exit code is 1 for `error`, 0 otherwise. Fields, in the order of the record:

- `model`: the model name given on the command line.
- `temperature`: null for Gemini, which ignores it.
- `maxRoundTrips`: the round-trip budget of the run.
- `task`: the task id.
- `target`: the formation the task asks for: `{"shape": "circle", "radius": 0.6}`, or a slot shape `{"shape": "line", "spacing": 0.4}`, likewise `square` and `v`.
- `pieces`: the prompt pieces, `[]` for the default.
- `condition`: `none`, `compile`, `simulate` or `full`.
- `startedAt`: ISO-8601 with offset.
- `commit`: the commit checked out in the worktree when the record is written (`git rev-parse HEAD`); null outside a git checkout, missing in older records.
- `dirty`: whether the worktree had changes git doesn't ignore (`git status --porcelain`); null and missing like `commit`.
- `durationSeconds`: the time from the start of the run to the record.
- `outcome`: `answered`, `limit` when the round trips ran out, or `error`.
- `error`: the message, else null.
- `compileCalls`: the `compile_code` calls.
- `compileFailures`: the `compile_code` calls whose tool returned an error.
- `simulateCalls`: the `simulate_code` calls.
- `simulateFailures`: the `simulate_code` calls whose tool returned an error, compilation errors included.
- `simulateParameters`: the `parameters` argument of each `simulate_code` call, null when absent: shows whether the agent changed the scenario instead of the program.
- `finalProgram`: the `program` argument of the last `simulate_code`, or of the last `compile_code` if it never simulated, else null. With `none`, the last code block tagged `scala` or untagged in the answer that defines a class, else the last such block: the model often repeats the changed lines in a block after the full program.
- `answer`: the final answer, null unless `answered`.
- `inputTokens`: the input tokens of the answered requests.
- `outputTokens`: the output tokens of the answered requests.
- `modelRequests`: requests sent to the model, retries included: the unit of the quota.
- `retries`: how many of those requests were retries.

## Offline evaluation

[`Evaluate`](../mcp_server/src/main/scala/it/unibo/llm/mcp/server/Evaluate.scala) runs offline with zero model requests and adds an `evaluation` object to each record that has none (`--force`: to all, e.g. after a threshold change), keeping the other fields. The agent never sees these numbers: the oracle is the acceptance criterion, not a feedback.

It simulates `finalProgram` with `FormationOracle`, ignoring the agent's `simulateParameters`, with the YAML defaults except:

- `radius` for a circle: the record's `target`, else the YAML default with a warning;
- `jitter` 0.1 and `endTime` 6000;
- seeds 0-2. They were 0-9 until 2026-11-13: the 13 records judged then had the same verdict on every seed, and three take a third of the time, at the cost of letting through a borderline program that a rarer seed would fail.

The simulations run in parallel on `--threads` threads (default: half the logical cores, as fast as all of them on a 20-thread laptop), and records with the same `finalProgram` and target (shape and radius or spacing) are simulated once; without `--force` a program already judged in the dir is not simulated again. The results are identical to a sequential evaluation (checked on the oracle branch records). Compilations are serialized, because each loads the whole classpath and twenty at once ran out of memory.

A slot shape (`line`, `square`, `v`) is judged on its ideal follower positions relative to the leader, spacing apart, in closed form and up to 2D rotation around the leader:

- `line`: through the leader, with 7 and 8 followers on the two sides;
- `square`: a full 4×4 grid with the leader in a corner;
- `v`: the leader at the apex and 90° arms of 7 and 8 followers.

The extra robot can be on either side and the leader in any corner, which together with 2D rotations also covers all reflections. For both circle and slot shapes `minDistance` is checked in the steady state only, because transient crossings on the way to the formation (down to 0.088 on the reference line) come from the soft repulsion of `ShapeFormation`. Any other shape gets `unsupported target shape`.

Fields of `evaluation`:

- `passed`: every seed passed.
- `reason`: null, or why the program could not be judged (no final program, compilation or simulation error, unsupported shape); then `passed` is false.
- `radius`: the circle radius; a slot shape has `spacing` instead.
- `commit`: the commit of the code that judged the record, read like the record's own. It doesn't stop an evaluation from being reused.
- `dirty`: whether that worktree had changes, like the record's own.
- `criterion`: the thresholds used; an evaluation is reused only with the same criterion.
  - `maxRmse`: circle only.
  - `maxAngularGap`: circle only.
  - `maxHausdorff`: slot shapes only, 0.5 × spacing.
  - `minDistance`: the smallest distance allowed between two robots.
  - `minDistanceWindow`: `"steadyState"`, distinguishing evaluations that measure `minDistance` in the steady state from earlier whole-run ones.
  - `steadyState`: the time units at the end of the run where the worst values are taken.
  - `endTime`: the length of each simulation.
  - `jitter`: the jitter of the initial grid.
  - `seeds`: the number of seeds; missing in the records judged on ten.
- `seeds`: one object per seed.
  - `seed`: the seed of this simulation.
  - `passed`: every threshold held on this seed.
  - `meanRadius`: circle only, at the end.
  - `rmse`: circle only, worst in the last `steadyState` time units.
  - `angularGap`: circle only, worst in the last `steadyState` time units.
  - `hausdorff`: slot shapes only, worst Hausdorff distance between followers and slots, nearest variant and rotation, in the steady state.
  - `minDistance`: worst in the steady state.
  - `convergence`: first time from which the RMSE stays within `maxRmse` (for a slot shape, the Hausdorff distance within `maxHausdorff`), or null.

## Feedback comparison

`./mill exp.matrix [dir]` loads `.env` when present and runs the comparison on Flash Lite with `--max-round-trips=20`. It defaults to `runs/matrix-YYYYMMDD`. Start the MCP server separately for any condition that uses tools, for example with the server jar or Docker. Publish the results under `docs/experiments/` as described in [Experiments](experiments/README.md).

- `--tasks` selects comma-separated IDs from the agent's task registry (default `all`). `--cells` selects comma-separated `<prompt>-<condition>` pairs (defaults `base-none,base-compile,base-simulate,base-full`). `base` uses the full information base, the same prompt for every condition, and `bare` supplies no pieces. `bare-full` is not among the defaults: without a goal the model has nothing to correct, as the [first comparison](experiments/20261113-feedback-comparison/README.md#follow-up-analyses) showed.
- `-k` sets the repetitions per task and cell (default 5). `--jobs` limits concurrent agents (default 8). The outer loop schedules repetitions first to keep an interrupted matrix balanced.
- One Mill command builds the agent and evaluator and launches them as child processes. Keep other Mill clients out of that worktree until the command exits.
- Each attempt writes under `pending/` and moves its completed record to `<cell>--<task>--rNN.json`. Terminal output and debug logs go under `logs/`. Rerunning the command skips completed filenames.
- **Errors**: a run that ends in `error` (infrastructure, not the model) goes to `errors/`, out of `Evaluate`'s reach, and is run again in a second and third pass, which start only the runs still without a record.
- During agent runs, `Evaluate` judges arriving records on four threads. The matrix stops that process before starting its final evaluation with the evaluator's default thread count.
- `./mill exp.summary <dir>` regenerates `summary.csv` per task and cell (plus `all`): success from `evaluation.passed`, outcomes, mean round trips, requests, tool calls, tokens and time, totals, and for `base-none` the Olausson baseline `1 - (1 - p)^N`, N the mean requests of `base-full` on the same task. The last columns count the runs by the seeds their final program passes (`seeds0of3` to `seeds3of3`) and those that could not be judged (`notJudged`, with a `reason` in the evaluation). `durationSeconds` of parallel runs includes some contention on the server. It also draws `success.png`, the success rate per task and cell with its 95% Wilson interval, and `cost.png`, the mean model requests, input tokens and output tokens per run. A directory without records gets only the header of `summary.csv` and no plots.
- `./mill exp.delivery <dir>` is a second, separate measure on the same records, offline: whether the program the model delivers in its `answer` passes. The matrix judges `finalProgram`, the last one simulated or compiled, and the model can write another one in the answer, or none.
  - It copies the records to `<dir>/delivery/`, with the program of the answer as `finalProgram`, and runs `Evaluate` there: same oracle, target and seeds. The records, their evaluations and `summary.csv` do not change. A copy whose program is the same, blank lines and trailing spaces aside, keeps its evaluation.
  - The program is the code block the agent picks for `none` or, in an answer without code blocks, the source from its `package` line to the last closing brace that starts a line.
  - A run without an answer (`noAnswer`, for example at `limit`) and an answer without a program (`noProgram`) count as not passed.
  - `delivery/delivery.csv` has one row per task and cell, then `bugs` for the tasks that start from a program with a bug and `all`: what the answers hold, the runs passed with the checked and with the delivered program, and how many verdicts are `lost` and `gained` from the first to the second. The command also prints every run whose answer does not hold the checked program.
- After the final evaluation the matrix also creates `README.md` if absent. It records the design, run and evaluation revisions, per-cell Wilson intervals, how many runs pass on 0, 1, 2 or all 3 seeds, and the costs of matrix, error and pilot records, and links the two plots. Complete the question, cell comparisons, data notes and follow-up analyses by hand.

### Preview

`./mill exp.preview [dir]` writes a self-contained HTML page (`out/exp/preview.dest/index.html`, replaced at each call) and prints its URL. It has three views, for a new matrix, the tools and the completed runs, and explains each control when the pointer or the focus is on it. It sends no request to Gemini and needs neither the API key nor a running MCP server. The page can't launch anything: a matrix starts only from the terminal, with the command copied from it. `dir` (default `runs`) is where it looks for the runs already done, in every subfolder except `pending/` and `delivery/`, for example `runs/matrix-20261222`.

- **New matrix**: tasks, prompts (`base` or `bare`), tools (the condition), repetitions, parallel agents and directory give the number of runs, the estimated model requests and tokens, and the `./mill exp.matrix` command, starting from its defaults, after the command that starts the MCP server when a cell needs it. The cells are every selected prompt with every selected set of tools: for another mix, such as the `base` cells with only `bare-full`, edit `--cells` in the command. The estimate multiplies the mean cost of the runs in `dir` with the same model, task, condition and prompt pieces, leaving out those that ended in `error`. It compares the names of the pieces, not their text, so runs made before a piece was reworded count too. For a combination without runs the page gives the most requests the round-trip budget allows.
- **What the model receives**, in the same view: the prompt of each task and cell with the file each part comes from, the names of its tools, the raw request, and the differences between two cells. [`Preview`](../exp/src/main/scala/it/unibo/llm/exp/Preview.scala) runs the agent's own code (`AgentTask` with the Gemini client of `Main`) against an MCP server it starts on a free port, with an HTTP client that keeps the first request instead of sending it. What it shows is therefore the body Gemini would receive, after the conversions of LangChain4j: for example, the default value of `timeout` in the schema of `simulate_code` doesn't reach the model.
- **Tools**: which tools each condition gives and, for each tool, the description and the parameters declared to the model, taken from the same requests, with an answer that worked and one that failed from the logs of the completed runs.
- **Completed runs**: a table with the runs passed for each task and cell, which also filters the list, and for each record the tool calls with the changes to the submitted code, the result and the plots, the final program and answer, the cost and the verdict of the oracle. It starts from the folder of the latest run. Changes are against the previous call or, for the first call and the final program, against the starting program of the current checkout. The calls come from `logs/<name>.log` and the plots from `logs/<name>.debug.log`, so they are the ones the model received, not new simulations. The data published on Zenodo have no debug logs: their plots are missing from the page. A run without logs shows only its final program. A record copied to other folders, such as the trials put in `pilot/`, appears in each of them but counts once in the estimates and in the whole list.

## Architecture

[`build.mill`](../build.mill) defines three top-level modules.

- **`mcp_server`**: MCP server exposing two tools. `ServerMain` → `ScafiMcpServer`, which uses the plain MCP Java SDK 2.x (Jackson 3, mapper from `McpJsonDefaults`) with a Streamable HTTP servlet transport on Jetty. Tool input schemas are JSON files in `resources/schemas/`. `Main.scala` runs the scenario with `CircleFormation` in the Alchemist GUI, slowed down, for debugging. `FormationOracle` holds the circle and slot shape metrics and the acceptance thresholds used by `Evaluate` and `SimulationProbe`, on positions from `ScafiTestUtils.simulate` (the `simulate_code` pipeline without the plot).
- **`simulation_agent`**: Scala agent on LangChain4j 1.23: an `AiServices` assistant with the server's tools from `McpToolProvider`, which runs the tool loop. No dependency on `mcp_server`. Ollama models can't receive images in tool results (LangChain4j raises `UnsupportedFeatureException`), Gemini can.
- **`exp`**: runs the feedback matrix, uses the task registry from `simulation_agent` and launches `Evaluate`, and the server for the [preview](#preview), with the server's own classpath.

The agent and server communicate over Streamable HTTP at `/mcp`. The agent uses `StreamableHttpMcpTransport` and the server uses `HttpServletStreamableServerTransportProvider`. The legacy HTTP SSE transport (`/mcp/sse` + `/mcp/message`) is deprecated by the MCP spec and no longer in recent LangChain4j releases.

### Simulation pipeline

[`ScafiTestUtils.scala`](../mcp_server/src/main/scala/it/unibo/llm/mcp/server/utils/ScafiTestUtils.scala) implements the pipeline. [`swarmSimulation.yml`](../mcp_server/src/main/resources/swarmSimulation.yml) defines the scenario.

1. **Compile**: `ScafiTestUtils.compile` runs the Scala 3 compiler in process (`dotty.tools.dotc.Driver`, `-usejavacp`, output to a temp dir), so submitted code is Scala 3 and compiles against the server's own classpath, including the formation classes in `it.unibo.scafi`. Its reporter returns `<SEVERITY>: <message> at line <n>`, the text the agent reads: dotc lines are 0-based and get +1, and the "N errors found" summary is dropped.
2. **Load**: package clauses and class name are extracted by regex from the source with comments and literals blanked out; the class is the first concrete one that extends `ShapeFormation`, else the last concrete one. Each simulation appends a unique chained package clause (`; package runN`, same line so compiler line numbers are unchanged) and points Alchemist's `ResourceLoader` (`org.kaikikm.threadresloader`, the per-thread loader `RunScafiProgram` uses to resolve the class name) at the output dir with a fresh loader (`setURLs`), closed and reset (`setDefault`) when the simulation ends, so classes from earlier simulations don't pile up. The loader delegates to the server classpath first, so without the unique package the class compiled into the server (e.g. `it.unibo.scafi.CircleFormation`) would be simulated instead of the submitted code.
3. **Simulate**: `resources/swarmSimulation.yml` is the only source of the scenario parameters, declared as Alchemist `variables` (grid, jitter, range, speed, seed, `endTime`, the molecules programs `sense`) with default and allowed values; the terminator and the export interval derive from them. The optional `parameters` tool argument overrides them through `Loader.getWith`; the server validates names and values first (`getWith` only checks names), and the tool description lists the variables, read from the YAML at startup. `{{ }}` (program class) and `{{EXPORT_DIR}}` stay template placeholders, not variables, because the CSV exporter puts every variable value in the file name. The `timeout` argument stops the simulation with `terminate()` from a timer thread (`run()` must stay on the caller thread, which owns the `ResourceLoader`); the partial plot comes back with a note.
4. **Plot**: the CSV exporter output (the only `.csv` in the export dir, named after the variable values; space-delimited, time + node positions) is parsed and plotted with nspl into a grid of snapshots. The PNG is returned base64-encoded as MCP `ImageContent`, so the agent LLM must be multimodal.

### Swarm model

- `it.unibo.scafi`: `BaseFormation` (ScaFi `AggregateProgram` + blocks) → `ShapeFormation` (leader election, local goal, collision avoidance) → concrete shapes that override `calculateSuggestion` (Circle, Line, Square, V, ...). Programs write an `Actuation` (`Rotation`/`Forward`/`NoOp`/`Stop`) to the `actuation` molecule.
- `it.unibo.alchemist.action`: custom Alchemist extensions. `DirectionalRobotProperty` (a `Capability`, listed under `capabilities` in the YAML) holds the node orientation, and `DifferentialRobotMovement` (an `AbstractMoveNode` built from the `NodeReaction` hosting it, inside a `GenericReaction`) reads the `actuation` molecule and moves the node. The YAML template wires both, plus the `leader`, `stabilityThreshold` and `collisionArea` molecules the programs `sense`.
- Runtime needs `-Dsun.java2d.opengl=false` (set in `forkArgs` and in Docker).
