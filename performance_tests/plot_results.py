


    
  
"""Plot the measured (not simulated) Part C results.

Usage (from performance_tests/):
  python plot_results.py
  python plot_results.py --run results/20261201_120000_seed4292026

Requires matplotlib: python -m pip install matplotlib
"""
import argparse
import csv
import statistics
from collections import defaultdict
from pathlib import Path

import matplotlib.pyplot as plt

FIELDS = [
    ("mean_ms", "Mean request latency (ms)", "transaction_time_vs_objects.png", "Transaction times"),
    ("mean_system_cpu_percent", "Mean system CPU (%)", "cpu_vs_objects.png", "System CPU utilization"),
    ("mean_used_memory_mib", "Mean system memory used (MiB)", "memory_used_vs_objects.png", "System memory used"),
    ("mean_available_memory_mib", "Mean free physical memory (MiB)", "available_memory_vs_objects.png", "Free physical memory"),
]


def main():
    parser = argparse.ArgumentParser(description="Plot ECSE429 Part C benchmark CSV data")
    parser.add_argument("--run", help="Folder containing summary.csv; defaults to most recent results run")
    args = parser.parse_args()
    folder = Path(args.run) if args.run else latest_run(Path("results"))
    csv_path = folder / "summary.csv"
    if not csv_path.is_file():
        parser.error(f"File not found: {csv_path}")
    with csv_path.open(newline="", encoding="utf-8") as src:
        rows = list(csv.DictReader(src))
    if not rows:
        parser.error("No measured data in summary.csv")

    for field, y_label, filename, chart_title in FIELDS:
        excluded = 0
        series = defaultdict(lambda: defaultdict(list))
        for row in rows:
            # Ignore resource phases with too few samples to give a stable mean.
            if field != "mean_ms" and int(row.get("monitor_samples", 0)) < 3:
                excluded += 1
                continue
            if row[field] != "":
                series[row["operation"]][int(row["workload_objects"])].append(float(row[field]))
        if not any(series.values()):
            print(f"Skipping {filename}: the OS did not supply any values for {field}")
            continue
        plt.figure(figsize=(8, 5))
        for operation in ("create", "update", "delete"):
            counts = series[operation]
            if not counts:
                continue
            x = sorted(counts)
            y = [statistics.mean(counts[n]) for n in x]
            plt.plot(x, y, marker="o", label=operation.capitalize())
        plt.xlabel("Background benchmark Todo objects (N)")
        plt.ylabel(y_label)
        plt.title(chart_title + " vs number of objects")
        plt.grid(True, alpha=0.3)
        plt.legend(title="Operation")
        plt.tight_layout()
        output = folder / filename
        plt.savefig(output, dpi=180)
        plt.close()
        print(f"Saved: {output}")
        if excluded:
            print(f"  Omitted {excluded} under-sampled resource phase(s) (<3 OS readings).")
    print("Note: CPU/memory are SYSTEM-WIDE measurements, not Todo JVM process-only metrics.")
    print("Values represent the mean of repeated phase measurements; inspect summary.csv for variation.")
    print("OS free physical memory is not the same as Windows Available memory (which includes reclaimable standby cache).")


def latest_run(parent: Path) -> Path:
    found = sorted((folder for folder in parent.iterdir()
                    if folder.is_dir() and (folder / "summary.csv").exists()), reverse=True)
    if not found:
        raise SystemExit("No results folder found. Run the Java benchmark first.")
    return found[0]


if __name__ == "__main__":
    main()