#!/usr/bin/env python3
"""Boot a prepared production server, run every HeapHammer workload once and check the reports.

Usage: production_smoke.py SERVER_DIR [--jar fabric-server-launch.jar]

A directory where the NeoForge installer ran is started through its own argument file.

Exit code 0 means the server booted and stopped cleanly and every workload really did its work:
the report exists, no warning says that operations were refused, the clean server got a PASS and
the built-in leak fixture did not.
"""
import argparse
import json
import queue
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

SMALL = "--iterations=6 --warmup=2 --settle=20 --hold=10"
# (command, verdicts that are right for it)
CLEAN = {"PASS", "INCONCLUSIVE"}
RUNS = [
    ("hh run chunks --batch=9 " + SMALL, CLEAN),
    ("hh run entities --batch=20 " + SMALL, CLEAN),
    ("hh run entities --batch=20 --profile=persistent " + SMALL, CLEAN),
    ("hh run blockentities --batch=20 " + SMALL, CLEAN),
    ("hh run players --logins-per-cycle=2 --actions=join,respawn,teleport,quit " + SMALL, CLEAN),
    ("hh run players --cohort=true --logins-per-cycle=3 " + SMALL, CLEAN),
]
LOG_ERRORS = re.compile(
    r"(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError).*(slf4j|gson|heaphammer)"
    r"|Exception in server tick|Unknown or incomplete command")
RUN_ENDED = re.compile(
    r"Report saved successfully: (?P<report>.+\.json)|Failed to start|Invalid param|Failed to save|already in progress")


class Server:
    def __init__(self, directory, jar):
        self.log = open(directory / "server.log", "w", encoding="utf-8")
        self.lines = queue.Queue()
        neoforge = sorted(directory.glob("libraries/net/neoforged/neoforge/*/unix_args.txt"))
        start = ["@" + str(neoforge[-1].relative_to(directory))] if neoforge else ["-jar", jar]
        self.process = subprocess.Popen(
            ["java", "-Xms1G", "-Xmx2G", *start, "nogui"], cwd=directory, text=True, errors="replace",
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, bufsize=1)
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.process.stdout:
            self.log.write(line)
            self.log.flush()
            self.lines.put(line)
        self.lines.put(None)

    def send(self, command):
        print("> " + command, flush=True)
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def wait_for(self, pattern, seconds):
        deadline = time.time() + seconds
        while time.time() < deadline:
            try:
                line = self.lines.get(timeout=1)
            except queue.Empty:
                continue
            if line is None:
                return None
            match = pattern.search(line)
            if match:
                return match
        return None


class ServerStopped(Exception):
    pass


def print_crash(directory):
    """The job log then names the cause, without a download of the server log."""
    reports = sorted((directory / "crash-reports").glob("*.txt"))
    source = reports[-1] if reports else directory / "server.log"
    lines = source.read_text(encoding="utf-8", errors="replace").splitlines()
    print(f"--- {source.name}\n" + "\n".join(lines[:60] if reports else lines[-60:]), flush=True)


def check_run(server, directory, command, verdicts):
    server.send(command)
    ended = server.wait_for(RUN_ENDED, 300)
    if server.process.poll() is not None:
        raise ServerStopped(f"{command}: the server stopped during this run (exit code {server.process.returncode})")
    if ended is None or not ended.group("report"):
        return [f"{command}: no report ({ended.group(0) if ended else 'timed out'})"]
    report = json.loads((directory / ended.group("report").strip()).read_text(encoding="utf-8"))
    verdict = report["detection"]["classification"]
    heap = [round(c["metrics"]["heapUsedBytes"] / 1048576, 1) for c in report["checkpoints"]]
    warnings = report.get("warnings") or []
    print(f"  {report['status']} {verdict} {heap}\n  {report['detection']['rationale']}\n  warnings: {warnings}", flush=True)
    problems = []
    if report["status"] != "COMPLETED":
        problems.append(f"{command}: ended as {report['status']}")
    if verdict not in verdicts:
        problems.append(f"{command}: verdict {verdict}, expected one of {sorted(verdicts)}")
    if any("Not one operation" in text for text in [report["detection"]["rationale"]]) or (
            "players" in command and warnings):
        problems.append(f"{command}: the workload did not do its work: {warnings}")
    return problems


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server_dir", type=Path)
    parser.add_argument("--jar", default="fabric-server-launch.jar")
    args = parser.parse_args()

    server = Server(args.server_dir, args.jar)
    problems = []
    if server.wait_for(re.compile(r"Done \("), 600) is None:
        server.process.kill()
        print("::error::server did not reach Done")
        return 1
    for command in ("hh version", "hh doctor", "hh status"):
        server.send(command)
        time.sleep(2)
    # With pause-when-empty-seconds set low, the first run has to wake a server that paused.
    server.wait_for(re.compile(r"Server empty for \d+ seconds, pausing"), 10)
    try:
        for command, verdicts in RUNS:
            problems += check_run(server, args.server_dir, command, verdicts)

        server.send("hh fixture leak 25")
        time.sleep(1)
        problems += check_run(server, args.server_dir, "hh run chunks --batch=9 " + SMALL, {"SUSPICIOUS"})
    except (ServerStopped, BrokenPipeError) as error:
        print_crash(args.server_dir)
        print("::error::" + str(error))
        return 1
    server.send("hh fixture off")

    server.send("stop")
    try:
        if server.process.wait(120) != 0:
            problems.append(f"server exited with code {server.process.returncode}")
    except subprocess.TimeoutExpired:
        server.process.kill()
        problems.append("server did not stop")

    log = (args.server_dir / "server.log").read_text(encoding="utf-8", errors="replace")
    if "Initializing HeapHammer" not in log:
        problems.append("HeapHammer's own log line did not reach the server log")
    problems += [line.strip() for line in log.splitlines() if LOG_ERRORS.search(line)]
    for problem in problems:
        print("::error::" + problem)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
