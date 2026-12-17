# -*- coding: utf-8 -*-
"""Серии экспериментов Э1–Э4. Каждая строка results/runs.jsonl — один запуск.

Э1  Окно рассогласования и время записи для трёх способов распространения изменений.
Э2  Время записи в зависимости от числа потребителей.
Э3а Замедление одного потребителя (деградация сервиса).
Э3б Аварийное завершение одного потребителя и его возвращение.
Э4  Накладные расходы шлюза в синхронном контуре чтения.

Запуск: python3 experiments/run_experiments.py [--only E1,E2] [--quick]
"""
import argparse
import datetime
import json
import os
import platform
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from stand import (CONSUMER_ORDER, GATEWAY, MASTER, ROOT, RUN_DIR, TOKEN, Stand, get, read_requests,  # noqa: E402
                   run_loadgen, url)

RESULTS = os.path.join(ROOT, "results")
RUNS = os.path.join(RESULTS, "runs.jsonl")
JOURNAL = os.path.join(RESULTS, "journal.log")
TMP = os.path.join(RUN_DIR, "tmp")
FAULTY = "directory"          # потребитель, в который вносится неисправность
RUNS_PER_CONFIG = 5


# ---------- статистика одного запуска ----------
def pct(values, q):
    """Перцентиль методом ближайшего ранга."""
    if not values:
        return None
    s = sorted(values)
    k = max(0, min(len(s) - 1, int(round(q / 100.0 * len(s) + 0.5)) - 1))
    return s[k]


def r3(value):
    return None if value is None else round(value, 3)


def now_micros():
    return int(time.time() * 1_000_000)


def journal(text):
    line = "%s  %s" % (datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S"), text)
    print(line, flush=True)
    with open(JOURNAL, "a", encoding="utf-8") as f:
        f.write(line + "\n")


def save(record):
    record["ts"] = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    with open(RUNS, "a", encoding="utf-8") as f:
        f.write(json.dumps(record, ensure_ascii=False) + "\n")


def wait_drain(names, expected, timeout):
    """Ждёт, пока каждый потребитель применит expected событий (или истечёт время)."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            if all(get(url(n) + "/admin/state")["appliedInLog"] >= expected for n in names):
                return True
        except OSError:
            pass
        time.sleep(0.1)
    return False


def delays(stats, applied_by_consumer):
    """Задержка распространения: момент применения у потребителя минус момент фиксации в реестре, мс."""
    committed = {e["eventId"]: e["committedMicros"] for e in stats}
    per_consumer = {}
    for name, entries in applied_by_consumer.items():
        d = {}
        for a in entries:
            c = committed.get(a["eventId"])
            if c is not None and a["eventId"] not in d:
                d[a["eventId"]] = (a["appliedMicros"] - c) / 1000.0
        per_consumer[name] = d
    return committed, per_consumer


def warmup(stand, active, rate, seconds, poll_ms=1000):
    out = os.path.join(TMP, "warmup.jsonl")
    reqs = run_loadgen(MASTER, "write", rate, seconds, 999, out)
    wait_drain(active, sum(1 for r in reqs if r["status"] == 200), poll_ms / 1000.0 + 5)
    stand.drain_logs(active)


def initial_warmup(stand, quick):
    """Общий прогрев после чистого запуска стенда: все три пути кода проходят под нагрузкой."""
    if quick:
        return
    for mode in ("EVENTS", "SYNC", "POLL"):
        stand.set_mode(mode, CONSUMER_ORDER, 1000)
        warmup(stand, CONSUMER_ORDER, 50, 10)


# ---------- установившийся режим (Э1, Э2) ----------
def steady_run(stand, exp, mode, rate, duration, active, run_idx, seed, poll_ms=None):
    stand.drain_logs(active)
    cpu0 = stand.cpu_seconds()
    out = os.path.join(TMP, "requests.jsonl")
    reqs = run_loadgen(MASTER, "write", rate, duration, seed, out)
    ok = [r for r in reqs if r["status"] == 200]
    wait_drain(active, len(ok), (poll_ms or 0) / 1000.0 + 6)
    cpu1 = stand.cpu_seconds()
    stats = stand.master_stats()
    applied = {n: stand.applied(n) for n in active}
    committed, per_consumer = delays(stats, applied)

    all_delays = [v for d in per_consumer.values() for v in d.values()]
    # окно рассогласования события: время, за которое изменение применили все потребители
    windows = []
    for event_id in committed:
        got = [per_consumer[n][event_id] for n in active if event_id in per_consumer[n]]
        if len(got) == len(active):
            windows.append(max(got))
    # расхождение информационного (портал) и физического (СКУД) контуров доступа
    spread = []
    if "portal" in per_consumer and "acs" in per_consumer:
        for event_id, t_portal in per_consumer["portal"].items():
            if event_id in per_consumer["acs"]:
                spread.append(abs(t_portal - per_consumer["acs"][event_id]))
    handler = [e["handlerMicros"] / 1000.0 for e in stats]
    client = [r["lat_ms"] for r in ok]
    delivered = sum(len(d) for d in per_consumer.values())
    mismatch = stand.mismatches(active)
    n = max(1, len(stats))
    cpu = {k: cpu1.get(k, 0) - cpu0.get(k, 0) for k in cpu1}
    record = {
        "exp": exp, "mode": mode, "rate": rate, "duration_s": duration, "consumers": len(active),
        "poll_ms": poll_ms, "run": run_idx, "seed": seed,
        "events": len(stats), "client_ok": len(ok), "client_sent": len(reqs),
        "handler_p50_ms": r3(pct(handler, 50)), "handler_p95_ms": r3(pct(handler, 95)),
        "handler_mean_ms": r3(sum(handler) / n),
        "client_p50_ms": r3(pct(client, 50)), "client_p95_ms": r3(pct(client, 95)),
        "delay_p50_ms": r3(pct(all_delays, 50)), "delay_p95_ms": r3(pct(all_delays, 95)),
        "delay_max_ms": r3(max(all_delays) if all_delays else None),
        "window_p50_ms": r3(pct(windows, 50)), "window_p95_ms": r3(pct(windows, 95)),
        "window_mean_ms": r3(sum(windows) / len(windows) if windows else None),
        "window_max_ms": r3(max(windows) if windows else None),
        "spread_p50_ms": r3(pct(spread, 50)), "spread_p95_ms": r3(pct(spread, 95)),
        "delivered": delivered, "undelivered": len(stats) * len(active) - delivered,
        "failed_targets": sum(e["failedTargets"] for e in stats),
        "mismatch": sum(mismatch.values()),
        "cpu_master_ms_per_event": r3(1000.0 * cpu.get("employee", 0) / n),
        "cpu_broker_ms_per_event": r3(1000.0 * cpu.get("broker", 0) / n),
        "cpu_total_ms_per_event": r3(1000.0 * sum(cpu.values()) / n),
    }
    save(record)
    journal("%s %-6s rate=%-3d k=%d poll=%s run=%d seed=%d: handler p50/p95 %.2f/%.2f ms, "
            "window p50/p95 %s/%s ms, undelivered %d, mismatch %d"
            % (exp, mode, rate, len(active), poll_ms, run_idx, seed, record["handler_p50_ms"],
               record["handler_p95_ms"], record["window_p50_ms"], record["window_p95_ms"],
               record["undelivered"], record["mismatch"]))
    return record


def exp1(stand, quick):
    """Э1: способы распространения × интенсивность событий, пять потребителей."""
    duration = 5 if quick else 15
    runs = 2 if quick else RUNS_PER_CONFIG
    rates = [50] if quick else [20, 50, 100]
    active = CONSUMER_ORDER
    stand.start_all()
    journal("Э1: стенд запущен заново, потребителей %d" % len(active))
    initial_warmup(stand, quick)
    for rate in rates:
        configs = [("EVENTS", None), ("SYNC", None), ("POLL", 1000)]
        if rate == 50:
            configs.append(("POLL", 5000))
        for mode, poll in configs:                       # прогрев каждого способа, в зачёт не идёт
            stand.set_mode(mode, active, poll or 1000)
            warmup(stand, active, rate, 3 if quick else 5, poll or 1000)
        for run_idx in range(1, runs + 1):               # способы чередуются внутри повторности
            for ci, (mode, poll) in enumerate(configs):
                stand.set_mode(mode, active, poll or 1000)
                seed = 100000 + rate * 100 + ci * 10 + run_idx
                steady_run(stand, "E1", mode, rate, duration, active, run_idx, seed, poll)


def exp2(stand, quick):
    """Э2: время записи при числе потребителей от 1 до 5, 50 событий/с."""
    duration = 5 if quick else 10
    runs = 2 if quick else RUNS_PER_CONFIG
    rate = 50
    stand.start_all()
    journal("Э2: стенд запущен заново")
    initial_warmup(stand, quick)
    for k in ([1, 5] if quick else [1, 2, 3, 4, 5]):
        active = CONSUMER_ORDER[:k]
        for mode in ("EVENTS", "SYNC"):
            stand.set_mode(mode, active)
            warmup(stand, active, rate, 3 if quick else 5)
        for run_idx in range(1, runs + 1):
            for ci, mode in enumerate(("EVENTS", "SYNC")):
                stand.set_mode(mode, active)
                seed = 200000 + k * 100 + ci * 10 + run_idx
                steady_run(stand, "E2", mode, rate, duration, active, run_idx, seed)


# ---------- неисправность потребителя (Э3а, Э3б) ----------
def phase_stats(stats, per_consumer, healthy, start_us, end_us):
    events = [e for e in stats if start_us <= e["committedMicros"] < end_us]
    handler = [e["handlerMicros"] / 1000.0 for e in events]
    healthy_delays = [per_consumer[n][e["eventId"]] for e in events for n in healthy
                      if e["eventId"] in per_consumer[n]]
    faulty_delays = [per_consumer[FAULTY][e["eventId"]] for e in events if e["eventId"] in per_consumer[FAULTY]]
    return {
        "events": len(events),
        "handler_p50_ms": r3(pct(handler, 50)), "handler_p95_ms": r3(pct(handler, 95)),
        "healthy_delay_p50_ms": r3(pct(healthy_delays, 50)), "healthy_delay_p95_ms": r3(pct(healthy_delays, 95)),
        "faulty_delay_p50_ms": r3(pct(faulty_delays, 50)), "faulty_delay_max_ms": r3(max(faulty_delays) if faulty_delays else None),
    }


def timeline(stats, per_consumer, healthy, t0_us, seconds):
    """Посекундные медианы для графика хода эксперимента."""
    rows = []
    for s in range(seconds):
        lo, hi = t0_us + s * 1_000_000, t0_us + (s + 1) * 1_000_000
        events = [e for e in stats if lo <= e["committedMicros"] < hi]
        handler = [e["handlerMicros"] / 1000.0 for e in events]
        hd = [per_consumer[n][e["eventId"]] for e in events for n in healthy if e["eventId"] in per_consumer[n]]
        fd = [per_consumer[FAULTY][e["eventId"]] for e in events if e["eventId"] in per_consumer[FAULTY]]
        rows.append({"t": s, "events": len(events), "handler_p50_ms": r3(pct(handler, 50)),
                     "healthy_delay_p50_ms": r3(pct(hd, 50)), "faulty_delay_p50_ms": r3(pct(fd, 50)),
                     "faulty_applied": len(fd)})
    return rows


def fault_run(stand, exp, mode, run_idx, seed, quick, crash):
    """Ход запуска: норма -> неисправность потребителя directory -> восстановление."""
    rate = 50
    t_fault, t_recover = (4, 8) if quick else (10, 20)
    duration = (16 if crash else 12) if quick else (36 if crash else 30)
    poll_ms = 1000
    active = CONSUMER_ORDER
    healthy = [n for n in active if n != FAULTY]
    consumer_mode = {"EVENTS": "EVENTS", "SYNC": "PUSH", "POLL": "POLL"}[mode]

    stand.set_mode(mode, active, poll_ms)
    stand.drain_logs(active)
    out = os.path.join(TMP, "requests.jsonl")
    start_us = now_micros()
    t_start = time.time()
    proc = run_loadgen(MASTER, "write", rate, duration, seed, out, background=True)

    faulty_log = []
    time.sleep(max(0, t_start + t_fault - time.time()))
    if crash:
        faulty_log += stand.applied(FAULTY)             # журнал живёт в памяти процесса — забираем до останова
        stand.kill_consumer(FAULTY)
    else:
        stand.set_fault(FAULTY, 200)
    fault_us = now_micros()

    time.sleep(max(0, t_start + t_recover - time.time()))
    recover_cmd_us = now_micros()
    if crash:
        stand.start_consumer(FAULTY, consumer_mode, poll_ms, wait=True)
    else:
        stand.set_fault(FAULTY, 0)
    ready_us = now_micros()

    proc.wait()
    end_us = now_micros()
    time.sleep(4.0)                                      # дочитывание накопленного после конца нагрузки

    reqs = read_requests(out)
    stats = stand.master_stats()
    applied = {n: stand.applied(n) for n in healthy}
    applied[FAULTY] = faulty_log + stand.applied(FAULTY)
    committed, per_consumer = delays(stats, applied)
    mismatch = stand.mismatches(active)

    before = phase_stats(stats, per_consumer, healthy, start_us + 2_000_000, fault_us)
    during = phase_stats(stats, per_consumer, healthy, fault_us + 500_000, recover_cmd_us)
    after = phase_stats(stats, per_consumer, healthy, ready_us + 3_000_000, end_us)

    # события, зафиксированные за время неисправности и до готовности потребителя
    outage = [e for e in stats if fault_us <= e["committedMicros"] < ready_us]
    applied_ids = {a["eventId"]: a["appliedMicros"] for a in applied[FAULTY]}
    lost = [e for e in stats if e["eventId"] not in applied_ids and e["committedMicros"] >= fault_us]
    catch_up = [applied_ids[e["eventId"]] for e in outage if e["eventId"] in applied_ids]
    recovery_s = (max(catch_up) - recover_cmd_us) / 1e6 if catch_up else None

    record = {
        "exp": exp, "mode": mode, "rate": rate, "duration_s": duration, "consumers": len(active),
        "poll_ms": poll_ms if mode == "POLL" else None, "run": run_idx, "seed": seed,
        "fault": "crash" if crash else "slow_200ms",
        "events": len(stats), "client_ok": sum(1 for r in reqs if r["status"] == 200),
        "client_sent": len(reqs),
        "before": before, "during": during, "after": after,
        "outage_events": len(outage),
        "faulty_lost_events": len(lost),
        "faulty_mismatch": mismatch[FAULTY],
        "healthy_mismatch": sum(mismatch[n] for n in healthy),
        "failed_targets": sum(e["failedTargets"] for e in stats),
        "startup_s": r3((ready_us - recover_cmd_us) / 1e6) if crash else None,
        "recovery_s": r3(recovery_s),
    }
    save(record)
    journal("%s %-6s run=%d seed=%d: handler p50 до/во время/после %s/%s/%s ms; исправные p95 %s/%s/%s ms; "
            "потеряно %d, расхождений %d, восстановление %s с"
            % (exp, mode, run_idx, seed, before["handler_p50_ms"], during["handler_p50_ms"], after["handler_p50_ms"],
               before["healthy_delay_p95_ms"], during["healthy_delay_p95_ms"], after["healthy_delay_p95_ms"],
               len(lost), mismatch[FAULTY], record["recovery_s"]))
    if run_idx == 1:
        path = os.path.join(RESULTS, "timeline_%s_%s.json" % (exp, mode))
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"fault_s": (fault_us - start_us) / 1e6, "recover_s": (recover_cmd_us - start_us) / 1e6,
                       "ready_s": (ready_us - start_us) / 1e6,
                       "rows": timeline(stats, per_consumer, healthy, start_us, duration)}, f, ensure_ascii=False)
    if mismatch[FAULTY] > 0:
        stand.resync(FAULTY)                             # приводим проекцию в порядок перед следующим запуском
        journal("%s %s run=%d: проекция %s сверена с реестром принудительно" % (exp, mode, run_idx, FAULTY))
    return record


def exp3(stand, quick, crash):
    exp = "E3b" if crash else "E3a"
    runs = 1 if quick else RUNS_PER_CONFIG
    stand.start_all()
    journal("%s: стенд запущен заново" % exp)
    initial_warmup(stand, quick)
    for mode in ("EVENTS", "SYNC", "POLL"):
        stand.set_mode(mode, CONSUMER_ORDER, 1000)
        warmup(stand, CONSUMER_ORDER, 50, 3 if quick else 5)
    for run_idx in range(1, runs + 1):
        for ci, mode in enumerate(("EVENTS", "SYNC", "POLL")):
            seed = (320000 if crash else 310000) + ci * 10 + run_idx
            fault_run(stand, exp, mode, run_idx, seed, quick, crash)


# ---------- шлюз (Э4) ----------
def exp4(stand, quick):
    """Э4: чтение карточки сотрудника напрямую и через шлюз, 100 запросов/с."""
    duration = 4 if quick else 10
    runs = 2 if quick else RUNS_PER_CONFIG
    rate = 100
    stand.start_all()
    journal("Э4: стенд запущен заново")
    targets = [("DIRECT", MASTER, None), ("GATEWAY", GATEWAY + "/api", TOKEN)]
    out = os.path.join(TMP, "requests.jsonl")
    for label, base, token in targets:
        run_loadgen(base, "read", rate, 3 if quick else 5, 998, out, token)
    for run_idx in range(1, runs + 1):
        for ci, (label, base, token) in enumerate(targets):
            seed = 400000 + ci * 10 + run_idx
            reqs = run_loadgen(base, "read", rate, duration, seed, out, token)
            lat = [r["lat_ms"] for r in reqs if r["status"] == 200]
            record = {"exp": "E4", "mode": label, "rate": rate, "duration_s": duration, "run": run_idx,
                      "seed": seed, "client_sent": len(reqs), "client_ok": len(lat),
                      "client_p50_ms": r3(pct(lat, 50)), "client_p95_ms": r3(pct(lat, 95)),
                      "client_mean_ms": r3(sum(lat) / max(1, len(lat)))}
            save(record)
            journal("E4 %-7s run=%d: p50/p95 %.2f/%.2f ms, ok %d/%d"
                    % (label, run_idx, record["client_p50_ms"], record["client_p95_ms"], len(lat), len(reqs)))


def write_environment():
    java = subprocess.run(["java", "-version"], capture_output=True, text=True).stderr
    java = [line for line in java.splitlines() if "Picked up" not in line]
    cpu = "?"
    with open("/proc/cpuinfo") as f:
        for line in f:
            if line.startswith("model name"):
                cpu = line.split(":", 1)[1].strip()
                break
    with open("/proc/meminfo") as f:
        mem_kb = int(f.readline().split()[1])
    lines = [
        "date: " + datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "os: %s %s" % (platform.system(), platform.release()),
        "cpu: %s, logical cores: %d" % (cpu, os.cpu_count()),
        "ram_gb: %.1f" % (mem_kb / 1024 / 1024),
        "java: " + (java[0] if java else "?"),
        "python: " + platform.python_version(),
        "jvm_opts (each service): -Xms64m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1",
        "spring_boot: 4.0.10, spring_cloud: 2025.1.5 (gateway server webmvc)",
        "broker: ActiveMQ Artemis embedded (Spring Boot BOM), persistent journal on disk",
        "storage: H2 2.4 (employee-service in-memory; consumers file-based, WRITE_DELAY=0)",
        "registry: 5000 synthetic employees, seed 42",
    ]
    with open(os.path.join(RESULTS, "environment.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", default="E1,E2,E3a,E3b,E4")
    parser.add_argument("--quick", action="store_true", help="короткая проверочная серия")
    args = parser.parse_args()
    os.makedirs(RESULTS, exist_ok=True)
    selected = args.only.split(",")
    stand = Stand()
    try:
        write_environment()
        for name in selected:
            os.makedirs(TMP, exist_ok=True)
            if name == "E1":
                exp1(stand, args.quick)
            elif name == "E2":
                exp2(stand, args.quick)
            elif name == "E3a":
                exp3(stand, args.quick, crash=False)
            elif name == "E3b":
                exp3(stand, args.quick, crash=True)
            elif name == "E4":
                exp4(stand, args.quick)
            os.makedirs(TMP, exist_ok=True)
        journal("Серии завершены: " + args.only)
    finally:
        stand.stop_all()


if __name__ == "__main__":
    main()
