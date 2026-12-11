#!/usr/bin/env python3
"""Statistics of the elapsed times in application_times.csv (written by RunApplicationTimes).

Takes the last N runs (default 15), only the column elapsed_ms, and writes per combination and mode
min, max, median, average and standard deviation (sample standard deviation, n - 1) to a CSV file.

elapsed_ms is the time of the whole application of both scenarios, so it is the same in the two rows
(one per scenario) of a run, combination and mode; it is counted once.

Usage:
  python3 karaceing-generator/application_times_stats.py [INPUT] [OUTPUT] [--last N]
  default INPUT  vsum/target/experiment-results/application_times.csv
  default OUTPUT application_times_stats.csv next to the input
"""
import argparse
import csv
import statistics
import sys
from collections import defaultdict
from pathlib import Path

DEFAULT_INPUT = Path("vsum/target/experiment-results/application_times.csv")


def read_elapsed(path):
    """{(combination, mode): {run: elapsed_ms}}, one value per run (the rows of a run's scenarios agree)."""
    elapsed = defaultdict(dict)
    with open(path, newline="") as file:
        for row in csv.DictReader(file):
            key = (row["combination"], row["mode"])
            run = int(row["run"])
            value = float(row["elapsed_ms"])
            if run in elapsed[key] and elapsed[key][run] != value:
                sys.exit(f"{path}: different elapsed_ms for run {run} of {key}")
            elapsed[key][run] = value
    return elapsed


def statistics_of(values):
    return {
        "min_ms": min(values),
        "max_ms": max(values),
        "median_ms": statistics.median(values),
        "avg_ms": statistics.mean(values),
        "stdev_ms": statistics.stdev(values) if len(values) > 1 else 0.0,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("input", nargs="?", type=Path, default=DEFAULT_INPUT)
    parser.add_argument("output", nargs="?", type=Path)
    parser.add_argument("--last", type=int, default=15, help="number of runs to take, counted from the highest run number (default 15)")
    args = parser.parse_args()
    output = args.output or args.input.with_name("application_times_stats.csv")

    elapsed = read_elapsed(args.input)
    with open(output, "w", newline="") as file:
        writer = csv.writer(file)
        writer.writerow(["combination", "mode", "runs", "first_run", "last_run", "min_ms", "max_ms", "median_ms", "avg_ms", "stdev_ms"])
        for (combination, mode), by_run in elapsed.items():
            runs = sorted(by_run)[-args.last:]
            if len(runs) < args.last:
                print(f"warning: {combination} {mode} has only {len(runs)} runs", file=sys.stderr)
            stats = statistics_of([by_run[run] for run in runs])
            writer.writerow([combination, mode, len(runs), runs[0], runs[-1]]
                            + [f"{stats[name]:.3f}" for name in ("min_ms", "max_ms", "median_ms", "avg_ms", "stdev_ms")])
    print(f"wrote {output}")


if __name__ == "__main__":
    main()
