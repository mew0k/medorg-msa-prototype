# -*- coding: utf-8 -*-
"""Стенд: запуск и остановка сервисов прототипа, переключение способов распространения изменений,
внесение неисправностей, выгрузка журналов замеров."""
import json
import os
import shutil
import signal
import subprocess
import time
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RUN_DIR = os.path.join(ROOT, "run")
LOG_DIR = os.path.join(RUN_DIR, "logs")
DATA_DIR = os.path.join(RUN_DIR, "data")

# Одинаковые параметры JVM для всех сервисов: небольшая куча и один уровень JIT, чтобы на двух ядрах
# сервисы не конкурировали за процессор при компиляции.
JVM_OPTS = ["-Xms64m", "-Xmx256m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1"]

MASTER = "http://localhost:8081"
GATEWAY = "http://localhost:8080"
BROKER_HEALTH = "http://localhost:8090"
CONSUMERS = {
    "portal": 8101,       # корпоративный портал: информационный доступ
    "acs": 8102,          # СКУД: физический доступ
    "directory": 8103,    # телефонный справочник
    "helpdesk": 8104,     # служба технической поддержки
    "accounting": 8105,   # система учёта
}
CONSUMER_ORDER = list(CONSUMERS)
TOKEN = "prototype-token"


def url(name):
    return "http://localhost:%d" % CONSUMERS[name]


def http(method, address, body=None, timeout=20):
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(address, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read()
    return json.loads(raw) if raw else None


def get(address, timeout=20):
    return http("GET", address, timeout=timeout)


def post(address, body=None, timeout=20):
    return http("POST", address, body if body is not None else {}, timeout=timeout)


def jar(module):
    return os.path.join(ROOT, module, "target", "%s-1.0.0.jar" % module)


class Stand:
    def __init__(self):
        self.procs = {}
        self.off = set()      # потребители, выведенные из контура и пропустившие часть изменений

    # ---------- запуск и остановка ----------
    def _spawn(self, name, args, env=None):
        os.makedirs(LOG_DIR, exist_ok=True)
        log = open(os.path.join(LOG_DIR, name + ".log"), "ab")
        full_env = dict(os.environ)
        if env:
            full_env.update(env)
        proc = subprocess.Popen(["java"] + JVM_OPTS + args, stdout=log, stderr=subprocess.STDOUT,
                                env=full_env, cwd=ROOT)
        self.procs[name] = proc
        return proc

    @staticmethod
    def wait_health(address, timeout=90):
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                if get(address + "/health", timeout=2).get("status") == "UP":
                    return time.time()
            except (urllib.error.URLError, ConnectionError, OSError, ValueError):
                pass
            time.sleep(0.1)
        raise RuntimeError("Сервис не поднялся: " + address)

    def start_consumer(self, name, mode="EVENTS", poll_interval_ms=1000, wait=True):
        self._spawn(name, ["-jar", jar("consumer-service"),
                           "--consumer.name=" + name,
                           "--server.port=%d" % CONSUMERS[name],
                           "--consumer.data-dir=" + os.path.join(DATA_DIR, "consumers"),
                           "--consumer.mode=" + mode,
                           "--consumer.poll-interval-ms=%d" % poll_interval_ms])
        if wait:
            return self.wait_health(url(name))
        return None

    def start_all(self):
        """Чистый запуск стенда: все хранилища создаются заново из одного seed."""
        self.stop_all()
        self.off.clear()
        shutil.rmtree(RUN_DIR, ignore_errors=True)
        os.makedirs(DATA_DIR, exist_ok=True)
        self._spawn("broker", ["-jar", jar("broker")], {"BROKER_DATA_DIR": os.path.join(DATA_DIR, "broker")})
        self.wait_health(BROKER_HEALTH)
        self._spawn("employee", ["-jar", jar("employee-service")])
        self._spawn("gateway", ["-jar", jar("gateway")])
        for name in CONSUMER_ORDER:
            self.start_consumer(name, wait=False)
        self.wait_health(MASTER)
        self.wait_health(GATEWAY)
        for name in CONSUMER_ORDER:
            self.wait_health(url(name))
        time.sleep(1.0)

    def kill_consumer(self, name):
        """Аварийное завершение процесса сервиса (SIGKILL)."""
        proc = self.procs.pop(name, None)
        if proc is not None:
            proc.send_signal(signal.SIGKILL)
            proc.wait()

    def stop_all(self):
        for name, proc in list(self.procs.items()):
            proc.terminate()
        for name, proc in list(self.procs.items()):
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
        self.procs.clear()

    # ---------- способы распространения изменений ----------
    def set_mode(self, mode, active, poll_interval_ms=1000):
        """mode: EVENTS | SYNC | POLL; active — имена потребителей, участвующих в контуре."""
        inactive = [n for n in CONSUMER_ORDER if n not in active]
        for name in inactive:
            post(url(name) + "/admin/mode", {"mode": "OFF"})
            self.off.add(name)
        for name in active:
            if name in self.off:
                # ввод сервиса в контур начинается со сверки проекции с единым реестром
                post(url(name) + "/admin/mode", {"mode": "OFF"})
                self.resync(name)
                self.off.discard(name)
        if mode == "EVENTS":
            # сначала подписка потребителей, затем публикация — ни одно событие не теряется
            for name in active:
                post(url(name) + "/admin/mode", {"mode": "EVENTS"})
            post(MASTER + "/admin/mode", {"mode": "EVENTS", "targets": []})
        elif mode == "SYNC":
            for name in active:
                post(url(name) + "/admin/mode", {"mode": "PUSH"})
            post(MASTER + "/admin/mode", {"mode": "SYNC", "targets": [url(n) for n in active]})
        elif mode == "POLL":
            post(MASTER + "/admin/mode", {"mode": "POLL", "targets": []})
            seq = get(MASTER + "/admin/state")["maxSeq"]
            for name in active:
                post(url(name) + "/admin/mode",
                     {"mode": "POLL", "pollIntervalMs": poll_interval_ms, "afterSeq": seq})
        else:
            raise ValueError(mode)
        time.sleep(0.3)

    def set_fault(self, name, delay_ms):
        post(url(name) + "/admin/fault", {"delayMs": delay_ms})

    # ---------- журналы и сверка ----------
    def master_stats(self):
        return get(MASTER + "/admin/stats", timeout=60)

    def applied(self, name):
        return get(url(name) + "/admin/applied", timeout=60)

    def drain_logs(self, names):
        self.master_stats()
        for name in names:
            try:
                self.applied(name)
            except (urllib.error.URLError, ConnectionError, OSError):
                pass

    def mismatches(self, names):
        """Число записей, в которых проекция потребителя расходится с единым реестром."""
        master = get(MASTER + "/admin/versions", timeout=60)
        result = {}
        for name in names:
            projection = get(url(name) + "/admin/versions", timeout=60)
            result[name] = sum(1 for key, value in master.items() if projection.get(key) != value)
        return result

    def resync(self, name):
        post(url(name) + "/admin/resync", timeout=120)

    def cpu_seconds(self):
        """Процессорное время процессов стенда (пользовательское + системное), с."""
        ticks = os.sysconf(os.sysconf_names["SC_CLK_TCK"])
        result = {}
        for name, proc in self.procs.items():
            try:
                with open("/proc/%d/stat" % proc.pid) as f:
                    fields = f.read().rsplit(")", 1)[1].split()
                result[name] = (int(fields[11]) + int(fields[12])) / ticks
            except (OSError, IndexError):
                pass
        return result


def run_loadgen(base, mode, rate, duration, seed, out, token=None, background=False):
    os.makedirs(os.path.dirname(out), exist_ok=True)
    args = ["java", "-Xmx128m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", jar("loadgen"),
            "ru.nir.medorg.loadgen.LoadGenerator", "--base", base, "--mode", mode, "--rate", str(rate),
            "--duration", str(duration), "--seed", str(seed), "--out", out]
    if token:
        args += ["--token", token]
    if background:
        return subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, cwd=ROOT)
    subprocess.run(args, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=ROOT)
    return read_requests(out)


def read_requests(path):
    with open(path, encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]
