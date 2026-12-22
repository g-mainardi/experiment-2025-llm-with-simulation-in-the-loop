# Experiments

Each experiment whose results the project reports has a folder here, `docs/experiments/<yyyymmdd>-<name>/`, dated by the day its runs started. The folder holds a README that reports the question, the design and the findings, the summary and its plots. The data needed to check the results without sending a single model request, the run records and the terminal output of each run, are in a record on [Zenodo](https://zenodo.org) that the README cites by its DOI. This page describes the method and indexes the experiments.

## Index

One row per experiment: folder, question in one sentence, number of runs.

| Folder | Question | Runs |
| --- | --- | ---: |
| [`20261113-feedback-comparison`](20261113-feedback-comparison/README.md) | Does the feedback of compilation and simulation help Gemini Flash Lite fix a circle formation program with a bug? | 160 |
| [`20261222-feedback-ablation`](20261222-feedback-ablation/README.md) | With the same prompt in every cell, is the simulation alone enough to fix the program, or does the compiler next to it help? | 160 |

## Folder contents

- `README.md`: the report, following the [template](#readme-template).
- `summary.csv`: the summary per task and cell written by `./mill exp.summary <dir>`.
- `success.png` and `cost.png`: the plots drawn from the records by `./mill exp.summary <dir>`.
- `delivery.csv`, when the report uses it: the programs delivered in the answers against the ones the matrix judged, written by [`./mill exp.delivery <dir>`](../experiment.md#feedback-comparison).

## Data on Zenodo

Each experiment has a Zenodo record of type Dataset, under CC BY 4.0, with `summary.csv`, the two plots and an archive `<yyyymmdd>-<name>.tar.xz` that holds:

- `<cell>--<task>--rNN.json`: one [run record](../experiment.md#run-records) per run, judged by [`Evaluate`](../experiment.md#offline-evaluation).
- `logs/<cell>--<task>--rNN.log`: the terminal output of each run (tool calls with their arguments, tool results, final answer), and `logs/evaluate.log`.
- `errors/`: the records of runs that ended in an infrastructure error and were run again. They stay out of the summary but count in the cost.
- `pilot/`: the records of the trial runs made while designing the experiment, outside the matrix. They count in the cost.

The debug logs (`logs/*.debug.log`) stay out: they hold the raw HTTP traffic, with every plot in base64, and outweigh everything else. When the data quote code from another repository, such as the starting programs of the tasks from the upstream repository, the description of the record says that the license does not cover it. `.gitignore` keeps records, logs and archives out of `docs/experiments/`.

The records are data: never edit them by hand. A correction, such as extracting a final program again or judging the records with a new oracle, is made by code in the repository and listed in the README's data notes with its commit. Zenodo does not change the files of a published record: the corrected data become a new version of the record, with its own DOI, which the README cites.

## Process

1. Run the experiment under `runs/`, which git ignores, for example `./mill exp.matrix runs/matrix-<date>`. Put the trial records in `pilot/` before the matrix finishes so that the generated README includes their cost.
2. When `Evaluate` has judged every record and `summary.csv` is written, pack the data without the debug logs and `pending/`, and compute the checksums:

   ```bash
   cd runs/matrix-<date>
   tar --exclude='*.debug.log' --sort=name --owner=0 --group=0 --numeric-owner -cJf ../<date>-<name>.tar.xz *--*.json logs $(ls -d errors pilot 2>/dev/null)
   sha256sum ../<date>-<name>.tar.xz summary.csv success.png cost.png
   ```

3. Create a draft record on Zenodo with the archive, `summary.csv` and the plots, reserve its DOI, and check that the files it serves have the same SHA-256.
4. Copy `README.md`, `summary.csv` and the plots into `docs/experiments/<date>-<name>/`, complete the README with the DOI and the checksums, and open a pull request. Publish the Zenodo record before the merge, so that the DOI in the README resolves on `master`.

## README template

In English, with these sections in this order:

- **Question**: what the experiment asks, and the expected outcome.
- **Design**: model, tasks with their starting programs, cells (feedback condition and prompt pieces), runs per cell, round-trip budget, and the oracle criterion (`evaluation.criterion`).
- **Data**: the DOI of the Zenodo record and the SHA-256 of each of its files.
- **Code version and commands**: the commits in the records (`commit` and `evaluation.commit`), any `dirty` record and why, and the exact commands that produced the data.
- **Results**: passed runs per task and cell, taken from `evaluation.passed` and never from `outcome`, with a confidence interval per cell (Wilson) and a test for every comparison the text claims (Fisher's exact test). Plots go here. The generated table of the seeds passed, also in the last columns of `summary.csv`, shows the programs that work only from some initial layouts, which `evaluation.passed` counts as failed. The seeds of a program are not independent runs: keep them out of the intervals and the tests.
- **Cost**: model requests, input and output tokens, and time, including `errors/` and `pilot/`.
- **Data notes**: anomalies, repeated runs, and records judged or extracted again, with the commit that did it.
- **Follow-up analyses**: later checks on the same data, each with its date. New runs make a new experiment.
- **How to regenerate**: the commands that download the archive and check it, rebuild `evaluation` and `summary.csv` from the records, and the ones that would extend the experiment.

## Code version

Each record names the code that produced it: `commit` is the commit checked out in the worktree when the run ended, and `dirty` says whether the worktree had changes git does not ignore. `evaluation` holds the same two fields for the code that judged the record. Both come from the worktree, not from the build. A matrix builds once at the start, so don't commit or edit files in its worktree while it runs. Records written before these fields existed lack them, and their README states the commits instead.
