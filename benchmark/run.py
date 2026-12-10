#!/usr/bin/env python3
"""Measure fresh process startup of the packaged Micronaut Hello variants."""

import argparse
import hashlib
import http.client
import itertools
import os
import platform
import random
import re
import socket
import statistics
import subprocess
import tempfile
import time
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo


BENCHMARK_DIR = Path(__file__).resolve().parent
VARIANTS = {
    "temurin-c2": "Temurin JVM + fat JAR",
    "native-os": "graal-mn `-Os` + thin JAR",
    "native-o3": "graal-mn `-O3` + thin JAR",
    "native-os-no-jit": "graal-mn `-Os`, Ristretto off + thin JAR",
}
POLL_S = 0.002
TIMEOUT_S = 30
EXPECTED_BODY = b"Hello from Micronaut"


def launch_environment():
    env = os.environ.copy()
    for name in ("JAVA_HOME", "CLASSPATH", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS",
                 "_JAVA_OPTIONS", "LD_LIBRARY_PATH", "DYLD_LIBRARY_PATH"):
        env.pop(name, None)
    return env


def check_temurin(image, env):
    flags = subprocess.check_output(
        [str(image / "bin/java"), "-XX:+PrintFlagsFinal", "-version"],
        env=env,
        stderr=subprocess.STDOUT,
        text=True,
    )
    if ("Temurin-25.0.5.1+2" not in flags
            or not re.search(r"\bTieredCompilation\s*=\s*true\b", flags)
            or not re.search(r"\bTieredStopAtLevel\s*=\s*4\b", flags)
            or not re.search(r"\bUseCompiler\s*=\s*true\b", flags)
            or re.search(r"\bUseJVMCICompiler\s*=\s*true\b", flags)):
        raise RuntimeError("Expected Temurin 25.0.5.1+2 with its default tiered C2 configuration")


def time_to_hello(launcher, work_dir, env):
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]

    command = [str(launcher), "--micronaut.server.host=127.0.0.1",
               f"--micronaut.server.port={port}"]
    with tempfile.TemporaryFile() as log:
        start = time.perf_counter()
        process = subprocess.Popen(command, cwd=work_dir, env=env,
                                   stdout=log, stderr=subprocess.STDOUT)
        try:
            while process.poll() is None and time.perf_counter() - start < TIMEOUT_S:
                connection = http.client.HTTPConnection("127.0.0.1", port, timeout=0.25)
                try:
                    connection.request("GET", "/hello/")
                    response = connection.getresponse()
                    if response.status == 200 and response.read() == EXPECTED_BODY:
                        return (time.perf_counter() - start) * 1000
                except (OSError, http.client.HTTPException):
                    pass
                finally:
                    connection.close()
                time.sleep(POLL_S)
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()
        log.seek(0)
        raise RuntimeError(f"{launcher} failed to serve /hello/\n{log.read().decode(errors='replace')}")


def image_size(image):
    return sum(file.stat().st_size for file in image.rglob("*")
               if not file.is_symlink() and file.is_file())


def native_build_config(build, variant, level, jit=True):
    log = (build / f"{variant}.log").read_text(errors="replace")
    config = re.search(r"^\s*- Graal compiler: (.+)$", log, re.MULTILINE)
    jit_flag = f"-H:{'+' if jit else '-'}GraalJITCompileAtRuntime"
    if (config is None or not config[1].startswith(f"optimization level: {level},")
            or jit_flag not in log):
        raise RuntimeError(f"Expected {jit_flag} and optimization level {level} in {variant}.log")
    return config[1]


def format_results(build, images, samples, warmups):
    timestamp = datetime.now(ZoneInfo("America/Toronto")).isoformat(timespec="seconds")
    temurin_version = (build / "temurin-version.txt").read_text().splitlines()[1]
    graal_version = (build / "graal-version.txt").read_text().splitlines()[1]
    jar_hash = hashlib.sha256((images["temurin-c2"] / "app/hello.jar").read_bytes()).hexdigest()
    host = platform.platform()
    native_configs = []
    for name, label, level, jit in (
        ("native-os", "`-Os`", "s", True),
        ("native-o3", "`-O3`", "3", True),
        ("native-os-no-jit", "`-Os`, Ristretto off", "s", False),
    ):
        if name in images:
            native_configs.append(f"  - {label}: {native_build_config(build, name, level, jit)}")
    lines = [
        f"## {timestamp}",
        "",
        f"- Host: {host}, {os.cpu_count()} logical CPUs",
        f"- JVM: {temurin_version}. Default tiered C1/C2 compilation, with level 4 enabled.",
        f"- Native Image: {graal_version}. All variants enable runtime class loading.",
        *native_configs,
        "- Packaging: uncompressed jlink module images with the app bundled.",
        f"- Fat JAR SHA-256: `{jar_hash}`",
        f"- Runs: {len(samples['temurin-c2'])} measured starts and {warmups} warmup starts per variant.",
        "",
        "| Image | Total (MiB) | Native executable (MiB) | Median startup (ms) | Range (ms) |",
        "| --- | ---: | ---: | ---: | ---: |",
    ]
    for name, image in images.items():
        native_size = f"{(image / 'bin/graal-mn').stat().st_size / 2**20:.2f}" if name.startswith("native-") else "—"
        timings = samples[name]
        lines.append(
            f"| {VARIANTS[name]} | {image_size(image) / 2**20:.2f} | {native_size} | "
            f"{statistics.median(timings):.1f} | {min(timings):.1f}–{max(timings):.1f} |"
        )
    lines += [
        "",
        "Startup runs from process launch to the first successful `GET /hello/` with the expected body.",
        "Each sample starts a new process. OS caches are left in their normal state.",
        "Size is the sum of regular file sizes in the packaged image, excluding symlinks.",
        "These measurements cover startup and do not compare steady-state JIT throughput.",
        "",
        "<details>",
        "<summary>Individual startup times in ms</summary>",
        "",
    ]
    for name, timings in samples.items():
        lines.append(f"- {VARIANTS[name]}: {', '.join(f'{elapsed:.1f}' for elapsed in timings)}")
    lines += ["", "</details>", ""]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-dir", type=Path, help="Use a specific output directory from build.sh")
    parser.add_argument("--runs", type=int, default=24, help="Measured starts per image (default: 24)")
    parser.add_argument("--warmups", type=int, default=3, help="Discarded starts per image (default: 3)")
    parser.add_argument("--results", type=Path, default=BENCHMARK_DIR / "benchmark-results.md",
                        help="Append to this Markdown file")
    args = parser.parse_args()
    if args.runs < 1 or args.warmups < 0:
        parser.error("--runs must be positive and --warmups cannot be negative")

    target = BENCHMARK_DIR / "target"
    latest = target / "latest-build"
    if args.build_dir is None and not latest.is_file():
        parser.error("Build the images with benchmark/build.sh first")
    build = (args.build_dir or target / latest.read_text().strip()).resolve()
    images = {name: build / "images" / name for name in VARIANTS
              if (build / "images" / name).is_dir()}
    if "temurin-c2" not in images:
        parser.error(f"Missing Temurin image under {build / 'images'}")
    for image in images.values():
        if not os.access(image / "bin/run-hello", os.X_OK):
            parser.error(f"Missing packaged launcher in {image}")
    env = launch_environment()
    check_temurin(images["temurin-c2"], env)

    randomizer = random.Random(25)
    orders = list(itertools.permutations(images))
    samples = {name: [] for name in images}
    with tempfile.TemporaryDirectory(prefix="mn-benchmark-") as directory:
        for phase, count in (("warmup", args.warmups), ("sample", args.runs)):
            for number in range(count):
                if number % len(orders) == 0:
                    randomizer.shuffle(orders)
                timings = {}
                for name in orders[number % len(orders)]:
                    timings[name] = time_to_hello(images[name] / "bin/run-hello", directory, env)
                    if phase == "sample":
                        samples[name].append(timings[name])
                print(f"{phase} {number + 1:2d} " +
                      ", ".join(f"{name} {timings[name]:.1f} ms" for name in images), flush=True)

    report = format_results(build, images, samples, args.warmups)
    with args.results.open("a", encoding="utf-8") as output:
        if output.tell() == 0:
            output.write("# Micronaut Hello benchmark results\n")
        output.write("\n" + report)
    print(f"Results appended to {args.results.resolve()}")


if __name__ == "__main__":
    main()
