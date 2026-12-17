# -*- coding: utf-8 -*-
"""Статистическая обработка серий и построение графиков.

Для каждой конфигурации по пяти запускам считаются среднее, стандартное отклонение (СКО, n-1)
и полуширина 95 %-ного доверительного интервала по распределению Стьюдента.
Результат: results/summary.json, results/key_numbers.json и рисунки results/fig_*.png.

Запуск: python3 experiments/analyze.py
"""
import json
import math
import os
from collections import defaultdict

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
import matplotlib.ticker  # noqa: E402
from scipy import stats  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RESULTS = os.path.join(ROOT, "results")

# Цвета рядов: первые три слота проверенной категориальной палитры (различимы при дальтонизме);
# дополнительно ряды различаются маркером и подписью, чтобы график читался в чёрно-белой печати.
COLORS = {"EVENTS": "#257de0", "SYNC": "#f47230", "POLL": "#00b894"}
MARKERS = {"EVENTS": "o", "SYNC": "s", "POLL": "^"}
LABELS = {"EVENTS": "События через брокер", "SYNC": "Синхронные вызовы", "POLL": "Опрос раз в 1 с"}
INK, INK2, GRID = "#191919", "#666666", "#e3e3e3"

plt.rcParams.update({
    "font.family": "DejaVu Sans", "font.size": 10, "axes.edgecolor": INK2, "axes.labelcolor": INK,
    "xtick.color": INK2, "ytick.color": INK2, "text.color": INK, "axes.spines.top": False,
    "axes.spines.right": False, "axes.grid": True, "grid.color": GRID, "grid.linewidth": 0.8,
    "axes.axisbelow": True, "figure.dpi": 100, "savefig.dpi": 220, "legend.frameon": False,
})


def load():
    with open(os.path.join(RESULTS, "runs.jsonl"), encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]


def agg(values):
    values = [v for v in values if v is not None]
    n = len(values)
    if n == 0:
        return {"n": 0, "mean": None, "sd": None, "ci95": None}
    mean = sum(values) / n
    if n < 2:
        return {"n": n, "mean": mean, "sd": 0.0, "ci95": 0.0}
    sd = math.sqrt(sum((v - mean) ** 2 for v in values) / (n - 1))
    ci = stats.t.ppf(0.975, n - 1) * sd / math.sqrt(n)
    return {"n": n, "mean": mean, "sd": sd, "ci95": ci, "min": min(values), "max": max(values)}


def group(runs, keys):
    result = defaultdict(list)
    for r in runs:
        result[tuple(r.get(k) for k in keys)].append(r)
    return result


def fmt(v):
    """Число для подписи на графике: три значащие цифры, десятичная запятая."""
    if v >= 100:
        s = "%.0f" % v
    elif v >= 10:
        s = "%.1f" % v
    else:
        s = "%.2f" % v
    return s.replace(".", ",")


# ---------- Э1 ----------
def summarize_e1(runs):
    metrics = ["handler_p50_ms", "handler_p95_ms", "client_p50_ms", "client_p95_ms", "delay_p50_ms",
               "delay_p95_ms", "window_mean_ms", "window_p50_ms", "window_p95_ms", "window_max_ms",
               "spread_p50_ms", "spread_p95_ms", "cpu_master_ms_per_event", "cpu_broker_ms_per_event",
               "cpu_total_ms_per_event"]
    rows = []
    for (mode, rate, poll), rs in sorted(group([r for r in runs if r["exp"] == "E1"],
                                               ["mode", "rate", "poll_ms"]).items(),
                                         key=lambda kv: (kv[0][1], kv[0][0], kv[0][2] or 0)):
        row = {"mode": mode, "rate": rate, "poll_ms": poll, "consumers": rs[0]["consumers"],
               "events": sum(r["events"] for r in rs), "undelivered": sum(r["undelivered"] for r in rs),
               "mismatch": sum(r["mismatch"] for r in rs)}
        for m in metrics:
            row[m] = agg([r[m] for r in rs])
        if mode == "POLL":
            # теоретическая оценка для опроса: окно — максимум из N равномерных величин на [0, Δ]
            n, delta = row["consumers"], poll
            row["theory"] = {"window_mean_ms": delta * n / (n + 1), "window_p50_ms": delta * 0.5 ** (1 / n),
                             "window_p95_ms": delta * 0.95 ** (1 / n), "spread_mean_ms": delta / 3}
        rows.append(row)
    return rows


def figure_e1(rows):
    fig, ax = plt.subplots(figsize=(7.2, 3.9))
    rates = sorted({r["rate"] for r in rows})
    offsets = {"EVENTS": -0.12, "SYNC": 0.0, "POLL": 0.12}
    for mode in ("EVENTS", "SYNC", "POLL"):
        xs, ys, es = [], [], []
        for i, rate in enumerate(rates):
            row = next((r for r in rows if r["mode"] == mode and r["rate"] == rate
                        and (r["poll_ms"] in (None, 1000))), None)
            if row is None:
                continue
            xs.append(i + offsets[mode])
            ys.append(row["window_p95_ms"]["mean"])
            es.append(row["window_p95_ms"]["ci95"])
        ax.errorbar(xs, ys, yerr=es, fmt=MARKERS[mode], color=COLORS[mode], markersize=8, capsize=4,
                    elinewidth=1.4, markeredgecolor="white", markeredgewidth=1.2, label=LABELS[mode], zorder=3)
        for x, y in zip(xs, ys):
            ax.annotate(fmt(y), (x, y), textcoords="offset points", xytext=(9, -3), fontsize=9, color=INK)
    ax.set_yscale("log")
    ax.set_ylim(3, 3000)
    ax.set_xlim(-0.5, len(rates) - 0.35)
    ax.set_xticks(range(len(rates)))
    ax.set_xticklabels(["%d" % r for r in rates])
    ax.set_xlabel("Интенсивность кадровых событий, событий/с")
    ax.set_ylabel("Окно рассогласования, 95-й перцентиль, мс")
    ax.set_yticks([10, 100, 1000])
    ax.set_yticklabels(["10", "100", "1000"])
    ax.grid(axis="x", visible=False)
    ax.legend(loc="center left", bbox_to_anchor=(0.0, 0.62), fontsize=9)
    fig.tight_layout()
    fig.savefig(os.path.join(RESULTS, "fig_window.png"))
    plt.close(fig)


# ---------- Э2 ----------
def summarize_e2(runs):
    rows = []
    for (mode, k), rs in sorted(group([r for r in runs if r["exp"] == "E2"], ["mode", "consumers"]).items()):
        row = {"mode": mode, "consumers": k, "rate": rs[0]["rate"]}
        for m in ("handler_p50_ms", "handler_p95_ms", "handler_mean_ms", "client_p50_ms", "client_p95_ms",
                  "window_p50_ms", "window_p95_ms", "cpu_master_ms_per_event", "cpu_total_ms_per_event"):
            row[m] = agg([r[m] for r in rs])
        row["mismatch"] = sum(r["mismatch"] for r in rs)
        rows.append(row)
    fit = {}
    for mode in ("EVENTS", "SYNC"):
        pts = [(r["consumers"], r["handler_p50_ms"]) for r in runs if r["exp"] == "E2" and r["mode"] == mode]
        if len(pts) >= 3:
            res = stats.linregress([p[0] for p in pts], [p[1] for p in pts])
            fit[mode] = {"slope_ms_per_consumer": res.slope, "intercept_ms": res.intercept,
                         "r2": res.rvalue ** 2, "p_value": res.pvalue}
    return rows, fit


def figure_e2(rows, fit):
    fig, ax = plt.subplots(figsize=(7.2, 3.9))
    for mode in ("SYNC", "EVENTS"):
        pts = sorted([r for r in rows if r["mode"] == mode], key=lambda r: r["consumers"])
        xs = [r["consumers"] for r in pts]
        ys = [r["handler_p50_ms"]["mean"] for r in pts]
        es = [r["handler_p50_ms"]["ci95"] for r in pts]
        ax.errorbar(xs, ys, yerr=es, fmt=MARKERS[mode] + "-", color=COLORS[mode], linewidth=2, markersize=8,
                    capsize=4, markeredgecolor="white", markeredgewidth=1.2, zorder=3)
        if mode == "SYNC":
            ax.annotate(LABELS[mode], (xs[-1], ys[-1]), textcoords="offset points", xytext=(-14, 16),
                        ha="right", fontsize=9.5, color=INK)
            for x, y in zip(xs, ys):
                ax.annotate(fmt(y), (x, y), textcoords="offset points", xytext=(9, -13), fontsize=9, color=INK)
        else:
            ax.annotate(LABELS[mode], (3, ys[2]), textcoords="offset points", xytext=(0, 22), ha="center",
                        fontsize=9.5, color=INK)
            for x, y in zip(xs, ys):
                ax.annotate(fmt(y), (x, y), textcoords="offset points", xytext=(0, 8), ha="center", fontsize=9,
                            color=INK)
    ax.set_xticks([1, 2, 3, 4, 5])
    ax.set_xlim(0.7, 5.6)
    ax.set_ylim(0, 23)
    ax.set_yticks([0, 5, 10, 15, 20])
    ax.set_xlabel("Число сервисов-потребителей")
    ax.set_ylabel("Время записи в реестр, медиана, мс")
    ax.grid(axis="x", visible=False)
    fig.tight_layout()
    fig.savefig(os.path.join(RESULTS, "fig_consumers.png"))
    plt.close(fig)


# ---------- Э3 ----------
def summarize_e3(runs, exp):
    rows = []
    for (mode,), rs in group([r for r in runs if r["exp"] == exp], ["mode"]).items():
        row = {"mode": mode, "fault": rs[0]["fault"], "runs": len(rs)}
        for phase in ("before", "during", "after"):
            for m in ("handler_p50_ms", "handler_p95_ms", "healthy_delay_p50_ms", "healthy_delay_p95_ms",
                      "faulty_delay_p50_ms", "faulty_delay_max_ms"):
                row["%s_%s" % (phase, m)] = agg([r[phase][m] for r in rs])
        for m in ("outage_events", "faulty_lost_events", "faulty_mismatch", "healthy_mismatch", "failed_targets",
                  "startup_s", "recovery_s", "events"):
            row[m] = agg([r[m] for r in rs])
        rows.append(row)
    order = {"EVENTS": 0, "SYNC": 1, "POLL": 2}
    return sorted(rows, key=lambda r: order[r["mode"]])


def plain_log_axis(ax):
    """Логарифмическая ось с обычными числами вместо степеней десяти."""
    ax.set_yscale("log")
    ax.yaxis.set_major_formatter(matplotlib.ticker.FuncFormatter(
        lambda v, _pos: ("%g" % v).replace(".", ",") if v < 10000 else "%d 000" % (v // 1000)))
    ax.yaxis.set_minor_formatter(matplotlib.ticker.NullFormatter())


def figure_timeline(exp, name, note=None):
    """Ход запуска (первая повторность): время записи и задержка у неисправного потребителя по секундам."""
    data = {}
    for mode in ("EVENTS", "SYNC", "POLL"):
        path = os.path.join(RESULTS, "timeline_%s_%s.json" % (exp, mode))
        if os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                data[mode] = json.load(f)
    if not data:
        return
    fig, axes = plt.subplots(2, 1, figsize=(7.2, 5.4), sharex=True)
    any_mode = next(iter(data.values()))
    for ax in axes:
        ax.axvspan(any_mode["fault_s"], any_mode["recover_s"], color="#efefef", zorder=0)
        plain_log_axis(ax)
        ax.grid(axis="x", visible=False)
    nan = float("nan")
    for mode, d in data.items():
        ts = [r["t"] + 0.5 for r in d["rows"]]
        handler = [r["handler_p50_ms"] if r["handler_p50_ms"] is not None else nan for r in d["rows"]]
        faulty = [r["faulty_delay_p50_ms"] if r["faulty_delay_p50_ms"] is not None else nan for r in d["rows"]]
        axes[0].plot(ts, handler, MARKERS[mode] + "-", color=COLORS[mode], linewidth=1.8, markersize=4.5,
                     label=LABELS[mode])
        axes[1].plot(ts, faulty, MARKERS[mode] + "-", color=COLORS[mode], linewidth=1.8, markersize=4.5)
    axes[0].set_ylabel("Время записи\nв реестр, мс")
    axes[1].set_ylabel("Задержка у неисправного\nпотребителя, мс")
    axes[1].set_xlabel("Время от начала запуска, с")
    middle = (any_mode["fault_s"] + any_mode["recover_s"]) / 2
    axes[0].text(middle, 3.0, "неисправность\nпотребителя", ha="center", va="center", fontsize=9, color=INK2,
                 linespacing=1.25)
    if note:
        axes[1].text(note[0], note[1], note[2], ha="center", va="center", fontsize=8.6, color=INK2,
                     linespacing=1.25)
    axes[0].legend(loc="upper left", fontsize=8.5, ncol=3, bbox_to_anchor=(0.0, 1.22), columnspacing=1.2,
                   handletextpad=0.4)
    fig.tight_layout()
    fig.savefig(os.path.join(RESULTS, name))
    plt.close(fig)


# ---------- Э4 ----------
def summarize_e4(runs):
    rows = []
    for (mode,), rs in sorted(group([r for r in runs if r["exp"] == "E4"], ["mode"]).items()):
        rows.append({"mode": mode, "rate": rs[0]["rate"],
                     "client_p50_ms": agg([r["client_p50_ms"] for r in rs]),
                     "client_p95_ms": agg([r["client_p95_ms"] for r in rs]),
                     "ok": sum(r["client_ok"] for r in rs), "sent": sum(r["client_sent"] for r in rs)})
    return rows


def main():
    runs = load()
    e1 = summarize_e1(runs)
    e2, fit = summarize_e2(runs)
    e3a = summarize_e3(runs, "E3a")
    e3b = summarize_e3(runs, "E3b")
    e4 = summarize_e4(runs)
    summary = {"runs_total": len(runs), "E1": e1, "E2": e2, "E2_fit": fit, "E3a": e3a, "E3b": e3b, "E4": e4}
    with open(os.path.join(RESULTS, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=1)

    def pick(rows, **kw):
        return next((r for r in rows if all(r.get(k) == v for k, v in kw.items())), None)

    key = {}
    ev, sy, po = (pick(e1, mode=m, rate=50, poll_ms=p) for m, p in (("EVENTS", None), ("SYNC", None), ("POLL", 1000)))
    if ev and sy and po:
        key["E1_rate50_window_p95_ms"] = {"EVENTS": ev["window_p95_ms"]["mean"], "SYNC": sy["window_p95_ms"]["mean"],
                                          "POLL_1s": po["window_p95_ms"]["mean"]}
        key["E1_rate50_poll_over_events"] = po["window_p95_ms"]["mean"] / ev["window_p95_ms"]["mean"]
        key["E1_rate50_handler_p50_ms"] = {"EVENTS": ev["handler_p50_ms"]["mean"], "SYNC": sy["handler_p50_ms"]["mean"],
                                           "POLL_1s": po["handler_p50_ms"]["mean"]}
    e2e = {r["consumers"]: r["handler_p50_ms"]["mean"] for r in e2 if r["mode"] == "EVENTS"}
    e2s = {r["consumers"]: r["handler_p50_ms"]["mean"] for r in e2 if r["mode"] == "SYNC"}
    if 1 in e2e and 5 in e2e and 1 in e2s and 5 in e2s:
        key["E2_events_change_1_to_5_pct"] = 100.0 * (e2e[5] - e2e[1]) / e2e[1]
        key["E2_sync_growth_1_to_5_times"] = e2s[5] / e2s[1]
        key["E2_sync_over_events_at_5"] = e2s[5] / e2e[5]
    key["E2_fit"] = fit
    for name, rows in (("E3a", e3a), ("E3b", e3b)):
        key[name] = {r["mode"]: {"handler_p50_before": r["before_handler_p50_ms"]["mean"],
                                 "handler_p50_during": r["during_handler_p50_ms"]["mean"],
                                 "healthy_p95_before": r["before_healthy_delay_p95_ms"]["mean"],
                                 "healthy_p95_during": r["during_healthy_delay_p95_ms"]["mean"],
                                 "lost_events": r["faulty_lost_events"]["mean"],
                                 "mismatch": r["faulty_mismatch"]["mean"],
                                 "recovery_s": r["recovery_s"]["mean"]} for r in rows}
    with open(os.path.join(RESULTS, "key_numbers.json"), "w", encoding="utf-8") as f:
        json.dump(key, f, ensure_ascii=False, indent=1)

    if e1:
        figure_e1(e1)
    if e2:
        figure_e2(e2, fit)
    figure_timeline("E3a", "fig_slow_consumer.png")
    figure_timeline("E3b", "fig_crash_consumer.png",
                    note=(15.0, 55.0, "синхронные вызовы:\nизменения потеряны"))
    print(json.dumps(key, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
