# MCP server

How it works: [Architecture](../../../docs/experiment.md#architecture) and [Simulation pipeline](../../../docs/experiment.md#simulation-pipeline). The oracle has its own rule (`.claude/rules/oracle.md`), the formations and the scenario too (`.claude/rules/swarm-model.md`).

- Check with `./mill mcp_server.compile`, and after a change to the pipeline or the tools run `SimulationProbe` (the command is in CI): it fails when `simulate_code` stops running the submitted code.
- The tool descriptions and the input schemas in `resources/schemas/` are what the agent reads, so their wording is part of the experiment like the prompt pieces: say in the PR when a change rewords them.
- `simulate_code` must simulate the submitted code, never a class compiled into the server: keep the unique package clause per simulation and the fresh `ResourceLoader`. `run()` stays on the caller thread, which owns the loader; the timeout stops the simulation from a timer thread.
- Compiler messages reach the agent as `<SEVERITY>: <message> at line <n>`, with 1-based lines: keep that format.
- While `./mill mcp_server.run` is up, Mill can't recompile `mcp_server` or format: stop the server first.

## State

The server runs on Jetty (port 8080 or the one given as argument, endpoint `/mcp`, Streamable HTTP) with two tools: `compile_code`, and `simulate_code` with the scenario `parameters`, a `timeout` and the plot as a PNG (the class name comes from the source with comments and literals blanked out, picking the first concrete class that extends `ShapeFormation`, else the last concrete one). The offline oracle judges circles (radius RMSE, angular gap, minimum distance in the steady state) and slot shapes (`line`, `square`, `v`: Hausdorff distance to the ideal follower slots relative to the leader up to 2D rotation and reflection, minimum distance in the steady state), and `Evaluate` judges run records in parallel, simulating identical programs and targets once, and writes in each evaluation the commit that judged it. `SimulationProbe` runs in CI, and CI also judges `CircleFormation` from the server jar.
