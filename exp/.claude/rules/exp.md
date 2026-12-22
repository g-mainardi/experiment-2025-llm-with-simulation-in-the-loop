# Feedback matrix

See [Feedback comparison](../../../docs/experiment.md#feedback-comparison) for scheduling, records and retries, and [Experiments](../../../docs/experiments/README.md) for the report template.

- Keep each run in its own agent process. The evaluator reads only completed records. Preserve filenames, CSV columns and compatibility with older records when changing the matrix.
- Keep other Mill calls and code changes out of a running matrix's worktree. Records take their revision from the working tree. Use the server jar, Docker or a separate worktree for the MCP server.
- The preview shows what the agent sends because it runs the agent's code: never rewrite prompts, tools or cells in `preview.html`. It must send nothing to Gemini and have no button that launches runs.
- Run `./mill exp.test` for the offline checks of the retry passes, the report and the preview, and `./mill exp.preview <dir>` after a change to the page or to the agent's logs, which it reads. Compare changes to the summary against an existing matrix in a copy of its directory.

## State

`exp.matrix` selects tasks and cells, resumes completed runs, evaluates records and writes the experiment report. `exp.summary` rebuilds the CSV and the plots offline. `exp.delivery` judges the programs of the answers on copies in `<dir>/delivery/`: it is a second measure, never the success of the matrix. `exp.preview` writes a local page with the requests of each cell, the estimated cost of a matrix, its command, and the runs already done.
