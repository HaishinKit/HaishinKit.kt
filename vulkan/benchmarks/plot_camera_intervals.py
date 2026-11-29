"""Render committed numeric camera and synthetic measurements. Requires matplotlib 3.9.4.

Run: python3 vulkan/benchmarks/plot_camera_intervals.py
"""
import gzip
import json
from pathlib import Path
from statistics import median

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np

ROOT = Path(__file__).resolve().parent
COLORS = {"OpenGL": "#0072B2", "Vulkan": "#D55E00"}
STAGES = [("inputCompleteIntervals", "Surface call return"),
          ("outputArrivalIntervals", "Encoded output received"),
          ("outputPtsIntervals", "Encoded output PTS")]


def intervals(trial, key):
    if key == "inputCompleteIntervals":
        times = sorted(row[1] for row in trial["input"]
                       if trial["beginBootNs"] <= row[1] < trial["endBootNs"])
        scale = 1e6
    else:
        column = 0 if key == "outputArrivalIntervals" else 1
        times = [row[column] for row in trial["output"]]
        scale = 1e6 if column == 0 else 1e3
    return np.diff(times) / scale


def save(fig, name):
    fig.savefig(ROOT / name, dpi=160, facecolor="white")
    plt.close(fig)


def main():
    documents = []
    for path in sorted(ROOT.glob("*-camera-intervals.json.gz")):
        with gzip.open(path, "rt") as stream:
            doc = json.load(stream)
        assert doc["complete"]
        assert doc["captureSize"] == [1920, 1080] and doc["targetFps"] == 30
        doc["recordingDate"] = path.name[:10]
        documents.append(doc)
    assert documents, "No complete camera recordings"
    plt.rcParams.update({"font.size": 10, "axes.spines.top": False,
                         "axes.spines.right": False, "svg.hashsalt": "haishinkit"})
    fig, axes = plt.subplots(len(documents), 3, figsize=(13, 3.4 * len(documents)),
                             squeeze=False, sharex="col", constrained_layout=True)
    maxima = [0.0] * len(STAGES)
    minima = [0.0] * len(STAGES)
    for row, doc in enumerate(documents):
        for column, (key, label) in enumerate(STAGES):
            ax = axes[row, column]
            for backend, color in COLORS.items():
                trials = [t for t in doc["results"] if t["backend"] == backend]
                samples = np.sort(np.concatenate([intervals(t, key) for t in trials]))
                maxima[column] = max(maxima[column], float(samples[-1]))
                minima[column] = min(minima[column], float(samples[0]))
                # Validate that the plotted samples reproduce the stored per-trial p99.
                for trial in trials:
                    actual = np.quantile(intervals(trial, key), .99, method="inverted_cdf")
                    assert abs(actual - trial["statistics"][key]["p99Ms"]) < 1e-7
                ax.step(samples, np.arange(1, len(samples) + 1) * 100 / len(samples),
                        where="post", label=backend, color=color)
            ax.axvline(1000 / 30, color="#666666", linestyle=":", linewidth=1)
            conditions = f'{doc["repetitions"]} × {doc["measurementSeconds"]} s'
            ax.set(title=f'{doc["device"]} ({doc["recordingDate"]})\n{label} · {conditions}', xlabel="Frame interval (ms)",
                   ylabel="Cumulative share (%)", ylim=(0, 101))
            ax.grid(alpha=.2)
            ax.legend(loc="lower right")
    for column, maximum in enumerate(maxima):
        minimum = minima[column]
        left = minimum - (maximum - minimum) * .04 if minimum < 0 else 0
        axes[0, column].set_xlim(left, max(maximum * 1.04, .04))
    fig.suptitle("1080p / 30 fps camera — pooled interval distributions\n"
                 "Recorded trials pooled per backend; dotted line = 33.333 ms", fontsize=13)
    save(fig, "camera-interval-distributions.png")

    fig, axes = plt.subplots(1, 3, figsize=(13, 4.4), constrained_layout=True)
    p99_top = np.ceil(max(t["statistics"][key]["p99Ms"] for d in documents
                          for t in d["results"] for key, _ in STAGES) * 1.1 / 10) * 10
    for ax, (key, label) in zip(axes, STAGES):
        for i, doc in enumerate(documents):
            for offset, (backend, color) in zip((-.12, .12), COLORS.items()):
                values = [t["statistics"][key]["p99Ms"] for t in doc["results"]
                          if t["backend"] == backend]
                mid = median(values)
                ax.errorbar(i + offset, mid, yerr=[[mid - min(values)], [max(values) - mid]],
                            fmt="o", capsize=4, color=color,
                            label=backend if i == 0 else None)
        ax.axhline(1000 / 30, color="#666666", linestyle=":", linewidth=1)
        ax.set(title=label, ylabel="Frame interval p99 (ms)", ylim=(0, p99_top),
               xlim=(-.5, len(documents) - .5),
               xticks=range(len(documents)),
               xticklabels=[f'{d["device"]}\n{d["recordingDate"]}' for d in documents])
        ax.grid(axis="y", alpha=.2)
        ax.legend()
    fig.suptitle("Median of per-trial p99; whiskers = trial minimum–maximum\n"
                 "Different devices / Android builds; uncontrolled scene and automatic exposure", fontsize=13)
    save(fig, "camera-interval-p99.png")

    synthetic = json.loads((ROOT / "2026-11-28-pixel8.json").read_text())
    cases = [(1280, 720, 60), (1920, 1080, 30), (1920, 1080, 60), (3840, 2160, 60)]
    fig, ax = plt.subplots(figsize=(9, 4.6), constrained_layout=True)
    for offset, (backend, color) in zip((-.18, .18), COLORS.items()):
        values = [[t["outputFps"] for t in synthetic["results"]
                   if t["backend"] == backend and
                   (t["width"], t["height"], t["targetFps"]) == case] for case in cases]
        mids = [median(v) for v in values]
        ax.bar(np.arange(len(cases)) + offset, mids, width=.36, label=backend, color=color,
               yerr=[[m - min(v) for m, v in zip(mids, values)],
                     [max(v) - m for m, v in zip(mids, values)]], capsize=4)
        for i, value in enumerate(mids):
            ax.text(i + offset, max(values[i]) + 1.8, f"{value:.1f}", ha="center", fontsize=9)
    ax.set(title="Pixel 8 — synthetic five-layer scene (no camera)\n"
                 "Median output fps; whiskers = three-trial minimum–maximum",
           ylabel="Encoded output (frames/s)", ylim=(0, 72), xticks=range(len(cases)),
           xticklabels=[f"{h}p / {fps} fps" for _, h, fps in cases])
    ax.grid(axis="y", alpha=.2)
    ax.set_axisbelow(True)
    ax.legend(loc="upper right")
    save(fig, "synthetic-throughput.png")


if __name__ == "__main__":
    main()
