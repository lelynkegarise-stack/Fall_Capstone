import matplotlib.pyplot as plt
import matplotlib.patches as mpatches
import numpy as np

# Data from your table
datasets = ["d1", "d2", "d3"]
greedy_timeslots = [9, 10, 13]
cpsat_timeslots = [7, 9, 12]

greedy_wasted = [519, 736, 957]
cpsat_wasted = [53, 66, 88]

# Colors: orange = Greedy, blue = CP-SAT
COLOR_GREEDY = "#E67E22"
COLOR_CPSAT = "#2980B9"

# Backdrop rectangle colors per metric group
BG_TIMESLOTS = "#EAF6EE"   # soft mint tint behind Timeslots
BG_WASTED = "#F4EEF8"      # soft lavender tint behind Wasted Seats


def draw_grouped_panel(ax, greedy_vals, cpsat_vals, y_label, title, bg_color, group_label):
    n_datasets = len(datasets)
    bar_width = 0.34
    gap_between_pairs = 0.14
    gap_between_datasets = 0.75

    # Position each dataset's [Greedy, CP-SAT] pair along x
    step = (2 * bar_width) + gap_between_pairs + gap_between_datasets
    centers = np.arange(n_datasets) * step

    x_greedy = centers - (bar_width / 2) - (gap_between_pairs / 2)
    x_cpsat = centers + (bar_width / 2) + (gap_between_pairs / 2)

    bars_g = ax.bar(
        x_greedy, greedy_vals, width=bar_width,
        color=COLOR_GREEDY, edgecolor="black", linewidth=0.7, zorder=3,
        label="Greedy"
    )
    bars_c = ax.bar(
        x_cpsat, cpsat_vals, width=bar_width,
        color=COLOR_CPSAT, edgecolor="black", linewidth=0.7, zorder=3,
        label="CP-SAT"
    )

    # Value labels above each bar
    for bar in list(bars_g) + list(bars_c):
        h = bar.get_height()
        ax.text(
            bar.get_x() + bar.get_width() / 2,
            h + (ax.get_ylim()[1] if ax.get_ylim()[1] > 1 else max(greedy_vals + cpsat_vals)) * 0.02,
            f"{int(h)}",
            ha="center", va="bottom", fontsize=8.5, fontweight="bold", zorder=4
        )

    ax.set_xticks(centers)
    ax.set_xticklabels(datasets, fontsize=10, fontweight="bold")
    ax.set_ylabel(y_label, fontsize=10, fontweight="bold")
    ax.set_title(title, fontsize=11, fontweight="bold", pad=10)
    ax.grid(axis="y", linestyle="--", alpha=0.45, zorder=1)
    ax.spines["top"].set_visible(False)
    ax.spines["right"].set_visible(False)

    # Set y-limits first so the backdrop rectangle spans cleanly from 0 to top
    max_val = max(greedy_vals + cpsat_vals)
    ax.set_ylim(0, max_val * 1.18)
    y_min, y_max = ax.get_ylim()

    # Draw a bigger rectangle behind each dataset group to represent the metric category
    pad_x = bar_width + gap_between_pairs + 0.22
    for idx, cx in enumerate(centers):
        rect = mpatches.FancyBboxPatch(
            (cx - pad_x / 2, y_min),
            width=pad_x,
            height=(y_max - y_min) * 0.96,
            boxstyle="round,pad=0.02,rounding_size=0.08",
            facecolor=bg_color,
            edgecolor=bg_color,
            alpha=0.85,
            zorder=0
        )
        ax.add_patch(rect)

        # Small category tag inside the top of each group's backdrop box
        ax.text(
            cx, y_max * 0.91, group_label,
            ha="center", va="top", fontsize=7.5, style="italic",
            color="#444444", zorder=2
        )

    # Refresh bar value label heights after y-limit is finalized
    for txt in list(ax.texts):
        if txt.get_fontweight() == "bold":
            txt.remove()
    for bar in list(bars_g) + list(bars_c):
        h = bar.get_height()
        ax.text(
            bar.get_x() + bar.get_width() / 2,
            h + y_max * 0.015,
            f"{int(h)}",
            ha="center", va="bottom", fontsize=8.5, fontweight="bold", zorder=4
        )


fig, (ax1, ax2) = plt.subplots(1, 2, figsize=(12, 4.8))

draw_grouped_panel(
    ax1, greedy_timeslots, cpsat_timeslots,
    y_label="Timeslots",
    title="Timeslots by Dataset",
    bg_color=BG_TIMESLOTS,
    group_label="Timeslots"
)

draw_grouped_panel(
    ax2, greedy_wasted, cpsat_wasted,
    y_label="Wasted Seats",
    title="Wasted Seats by Dataset",
    bg_color=BG_WASTED,
    group_label="Wasted Seats"
)

# Shared legend for Greedy (orange) vs. CP-SAT (blue)
legend_handles = [
    mpatches.Patch(facecolor=COLOR_GREEDY, edgecolor="black", label="Greedy"),
    mpatches.Patch(facecolor=COLOR_CPSAT, edgecolor="black", label="CP-SAT"),
    mpatches.Patch(facecolor=BG_TIMESLOTS, edgecolor="#888888", label="Timeslots Backdrop"),
    mpatches.Patch(facecolor=BG_WASTED, edgecolor="#888888", label="Wasted Seats Backdrop"),
]
fig.legend(
    handles=legend_handles,
    loc="upper center",
    ncol=4,
    frameon=True,
    bbox_to_anchor=(0.5, 1.03),
    fontsize=9
)

plt.tight_layout(rect=[0, 0, 1, 0.94])
plt.savefig("exam_schedule_comparison.png", dpi=300, bbox_inches="tight")
plt.show()