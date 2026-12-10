#!/usr/bin/env python3
"""Sample process resources on Linux under a fixed Micronaut HTTP workload."""

import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
import csv
from datetime import datetime
import http.client
import os
from pathlib import Path
import platform
import socket
import statistics
import subprocess
import tempfile
import time
from zoneinfo import ZoneInfo

import psutil

from run import BENCHMARK_DIR, EXPECTED_BODY, VARIANTS, launch_environment


def hello(port):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=0.75)
    try:
        conn.request("GET", "/hello/")
        response = conn.getresponse()
        return response.status == 200 and response.read() == EXPECTED_BODY
    except (OSError, http.client.HTTPException):
        return False
    finally:
        conn.close()


def stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


class Instance:
    def __init__(self, stack, launcher, variant, number, directory, env, port):
        self.variant = variant
        self.number = number
        self.port = port
        self.log_path = directory / f"{variant}-{number}.log"
        log = stack.enter_context(self.log_path.open("wb"))
        self.child = subprocess.Popen(
            [str(launcher), "--micronaut.server.host=127.0.0.1",
             f"--micronaut.server.port={self.port}"],
            cwd=directory, env=env, stdout=log, stderr=subprocess.STDOUT,
        )
        stack.callback(stop, self.child)
        self.process = psutil.Process(self.child.pid)
        self.can_read_full_memory = True

    def wait_until_ready(self):
        deadline = time.monotonic() + 60
        while self.child.poll() is None and time.monotonic() < deadline:
            if hello(self.port):
                return
            time.sleep(0.05)
        raise RuntimeError(f"Server failed to start. See {self.log_path}")

    def cpu_seconds(self):
        times = self.process.cpu_times()
        return times.user + times.system

    def sample(self):
        ok = hello(self.port)
        try:
            with self.process.oneshot():
                try:
                    memory = (self.process.memory_full_info() if self.can_read_full_memory
                              else self.process.memory_info())
                except psutil.AccessDenied:
                    self.can_read_full_memory = False
                    memory = self.process.memory_info()
                cpu = self.cpu_seconds()
            return {"variant": self.variant, "instance": self.number, "pid": self.child.pid,
                    "http_ok": int(ok), "rss_bytes": memory.rss,
                    "uss_bytes": getattr(memory, "uss", None),
                    "pss_bytes": getattr(memory, "pss", None), "cpu_seconds": cpu}
        except (psutil.NoSuchProcess, psutil.AccessDenied) as error:
            raise RuntimeError(f"Cannot sample PID {self.child.pid}. See {self.log_path}") from error


def reserve_port(stack):
    sock = stack.enter_context(socket.socket())
    sock.bind(("127.0.0.1", 0))
    return sock


def exercise(images, count, seconds, directory):
    env = launch_environment()
    with ExitStack() as stack, ExitStack() as ports:
        pending = [(variant, launcher, number, reserve_port(ports))
                   for variant, launcher in images.items() for number in range(1, count + 1)]
        instances = []
        for variant, launcher, number, sock in pending:
            port = sock.getsockname()[1]
            sock.close()
            instances.append(Instance(stack, launcher, variant, number, directory, env, port))
        for instance in instances:
            instance.wait_until_ready()

        samples = []
        with ThreadPoolExecutor(max_workers=len(instances)) as executor:
            initial = [instance.cpu_seconds() for instance in instances]
            start = time.monotonic()
            for tick in range(seconds):
                time.sleep(max(0, start + tick - time.monotonic()))
                elapsed = time.monotonic() - start
                rows = list(executor.map(Instance.sample, instances))
                for row in rows:
                    row.update(tick=tick, elapsed_seconds=round(elapsed, 6))
                samples.extend(rows)
                if (tick + 1) % 60 == 0 or tick + 1 == seconds:
                    print(f"{count} per variant: {tick + 1}/{seconds} request rounds", flush=True)
            time.sleep(max(0, start + seconds - time.monotonic()))
            final = [instance.cpu_seconds() for instance in instances]
            elapsed = time.monotonic() - start
    return instances, samples, [end - begin for begin, end in zip(initial, final)], elapsed


def mib(value):
    return f"{value / 2**20:.2f}"


def median_mib(process_samples, metric):
    medians = []
    for samples in process_samples:
        values = [row[metric] for row in samples if row[metric] is not None]
        if values:
            medians.append(statistics.median(values))
    return mib(statistics.median(medians)) if medians else "n/a"


def variant_table(rows, cpu_by_pid, elapsed):
    samples_by_variant = defaultdict(lambda: defaultdict(list))
    for row in rows:
        samples_by_variant[row["variant"]][row["pid"]].append(row)

    lines = [
        "| Image | Median RSS (MiB) | Median USS (MiB) | Median PSS (MiB) | Median CPU (s) | Median CPU (% of one core) |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
    ]
    for variant, processes in samples_by_variant.items():
        rss, uss, pss = (median_mib(processes.values(), metric)
                         for metric in ("rss_bytes", "uss_bytes", "pss_bytes"))
        cpu = statistics.median(cpu_by_pid[pid] for pid in processes)
        lines.append(f"| {VARIANTS[variant]} | {rss} | {uss} | {pss} | "
                     f"{cpu:.3f} | {100 * cpu / elapsed:.3f}% |")
    return lines


def save_results(args, build, directory, instances, rows, cpu_usage, elapsed):
    csv_path = directory / "samples.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as csv_file:
        writer = csv.DictWriter(csv_file, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)

    timestamp = datetime.now(ZoneInfo("America/Toronto")).isoformat(timespec="seconds")
    kind = "instance" if args.instances == 1 else "instances"
    lines = [
        f"## {timestamp} · {args.instances} {kind} per variant",
        "",
        f"- Host: {platform.platform()}, {os.cpu_count()} logical CPUs, psutil {psutil.__version__}",
        f"- Build: `{build.name}`",
        f"- Workload: {args.seconds} seconds, one GET /hello/ per second per process.",
        f"- Cohort: {len(instances)} live processes, with all selected variants running together.",
        f"- Measured window: {elapsed:.2f} seconds after all processes were ready.",
        f"- Successful requests: {sum(row['http_ok'] for row in rows)}/{len(rows)}.",
        f"- Samples and server logs: `{directory.relative_to(BENCHMARK_DIR)}`",
        "",
        "Memory figures are medians of the per-process medians. CPU figures are medians across processes.",
        "",
    ]
    cpu_by_pid = {instance.child.pid: cpu for instance, cpu in zip(instances, cpu_usage)}
    lines.extend(variant_table(rows, cpu_by_pid, elapsed))
    if not any(row["pss_bytes"] is not None for row in rows):
        lines += ["", "PSS is unavailable on this host. The report leaves it blank in the CSV."]
    if not any(row["uss_bytes"] is not None for row in rows):
        lines += ["", "The OS denied USS sampling. The report leaves it blank in the CSV."]
    with args.results.open("a", encoding="utf-8") as output:
        if output.tell() == 0:
            output.write("# Micronaut Hello resource benchmark results\n")
        output.write("\n" + "\n".join(lines) + "\n")
    print(f"Results appended to {args.results.resolve()}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--instances", type=int, choices=(1, 5), required=True,
                        help="Number of simultaneous processes for each selected image")
    parser.add_argument("--seconds", type=int, default=300, help="Workload duration (default: 300)")
    parser.add_argument("--variant", action="append", choices=VARIANTS,
                        help="Select an image (repeatable, defaults to all)")
    parser.add_argument("--build-dir", type=Path, help="Use a specific directory from build.sh")
    parser.add_argument("--results", type=Path, default=BENCHMARK_DIR / "resource-results.md",
                        help="Append to this Markdown file")
    args = parser.parse_args()
    if platform.system() != "Linux":
        parser.error("Run the resource benchmark on Linux to collect per-process PSS and USS.")
    if args.seconds < 1:
        parser.error("--seconds must be positive")
    target = BENCHMARK_DIR / "target"
    latest = target / "latest-build"
    if args.build_dir is None and not latest.is_file():
        parser.error("Build the images with benchmark/build.sh first")
    build = (args.build_dir or target / latest.read_text().strip()).resolve()
    selected = args.variant or [name for name in VARIANTS if (build / "images" / name).is_dir()]
    images = {name: build / "images" / name / "bin/run-hello" for name in selected}
    if not images:
        parser.error(f"No packaged images under {build / 'images'}")
    for launcher in images.values():
        if not os.access(launcher, os.X_OK):
            parser.error(f"Missing packaged launcher: {launcher}")

    directory = Path(tempfile.mkdtemp(prefix="resources.", dir=target))
    print(f"Logs and samples: {directory}", flush=True)
    instances, rows, cpu_usage, elapsed = exercise(images, args.instances, args.seconds, directory)
    save_results(args, build, directory, instances, rows, cpu_usage, elapsed)
    if any(not row["http_ok"] for row in rows):
        parser.exit(1, "Some requests failed. See the report and server logs.\n")


if __name__ == "__main__":
    main()
