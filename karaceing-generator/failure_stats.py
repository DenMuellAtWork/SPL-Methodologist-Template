#!/usr/bin/env python3
"""Average failed changes and violated postconditions per scenario combination and mode.

Reads the result files of RunParallelWithC2PL and RunParallelWithS2PL (written by ResultCsv, in
vsum/target/experiment-results), per protocol (c2pl, s2pl) and combination (R1-R7, R2-R3, R6-R9):

  <protocol>-<A>-<B>-sequential-<A>-<B>.csv   mode  A->B   (one scenario after the other)
  <protocol>-<A>-<B>-sequential-<B>-<A>.csv   mode  B->A
  <protocol>-<A>-<B>-parallel.csv             mode  parallel (the protocol's own mode: "S2PL" / "C2PL")
  each with  -postconditions.csv  (one row per violated check)

Per run:
  failed changes          the changes of the main file with pass = 0 (aborted or not applicable); a change counts once
  violated postconditions the rows of the postconditions file: every violated check of the postconditions of A and B counts, not
                          only the first one of a scenario

The output has the averages over the runs of the main file, the number of those runs, and the number of runs with at
least one violated postcondition. A run without row in the postconditions file had no violation.

Usage:
  python3 karaceing-generator/failure_stats.py [RESULT_DIR] [OUTPUT] [--last N]
  default RESULT_DIR vsum/target/experiment-results
  default OUTPUT     failure_stats.csv in RESULT_DIR
  --last N           only the last N runs of each file (default: all runs)
"""
import argparse
import csv
import sys
from collections import Counter
from pathlib import Path

COMBINATIONS = [("R1", "R7"), ("R2", "R3"), ("R6", "R9")]
PROTOCOLS = ["s2pl", "c2pl"]


def read(path):
    with open(path, newline="") as file:
        return list(csv.DictReader(file))


def stats(directory, name, last):
    """(runs, avg failed changes, avg violated postconditions, runs with a violation) for the files of one mode, or None."""
    main = directory / f"{name}.csv"
    if not main.exists():
        return None
    rows = read(main)
    runs = sorted({int(row["run"]) for row in rows})
    if last:
        runs = runs[-last:]
    if not runs:
        return None
    failed = Counter(int(row["run"]) for row in rows if row["pass"] == "0" and int(row["run"]) in runs)
    violated = Counter()
    postconditions = directory / f"{name}-postconditions.csv"
    if postconditions.exists():
        violated.update(int(row["run"]) for row in read(postconditions) if int(row["run"]) in runs)
    else:
        print(f"warning: {postconditions} is missing, no violations counted", file=sys.stderr)
    return (len(runs), sum(failed.values()) / len(runs), sum(violated.values()) / len(runs), sum(1 for run in runs if violated[run]))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("directory", nargs="?", type=Path, default=Path("vsum/target/experiment-results"))
    parser.add_argument("output", nargs="?", type=Path)
    parser.add_argument("--last", type=int, default=0, help="only the last N runs of each file (default: all)")
    args = parser.parse_args()
    output = args.output or args.directory / "failure_stats.csv"

    with open(output, "w", newline="") as file:
        writer = csv.writer(file)
        writer.writerow(["combination", "protocol", "mode", "runs", "avg_failed_changes", "avg_violated_postconditions",
                         "runs_with_violated_postconditions"])
        for a, b in COMBINATIONS:
            for protocol in PROTOCOLS:
                prefix = f"{protocol}-{a}-{b}"
                for mode, name in ((f"{a}->{b}", f"{prefix}-sequential-{a}-{b}"), (f"{b}->{a}", f"{prefix}-sequential-{b}-{a}"),
                                   (protocol.upper() + " parallel", f"{prefix}-parallel")):
                    result = stats(args.directory, name, args.last)
                    if result is None:
                        print(f"warning: no runs in {name}.csv", file=sys.stderr)
                        continue
                    runs, failed, violated, with_violation = result
                    writer.writerow([f"{a}-{b}", protocol, mode, runs, f"{failed:.3f}", f"{violated:.3f}", with_violation])
    print(f"wrote {output}")


if __name__ == "__main__":
    main()
