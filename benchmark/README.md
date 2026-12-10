# Micronaut Hello benchmark

This benchmark compares four self-contained jlink packages of the same
Micronaut Hello app.

| Package | App | Execution |
| --- | --- | --- |
| Temurin `25.0.5.1+2-tem` | Fat JAR | HotSpot with default tiered compilation and C2 at level 4 |
| Oracle GraalVM `25.6.5.1-graal`, `-Os` | Thin JAR | Native Image custom runtime with runtime class loading and Graal JIT |
| Oracle GraalVM `25.6.5.1-graal`, `-O3` | Thin JAR | Same custom runtime with a different build optimization level |
| Oracle GraalVM `25.6.5.1-graal`, `-Os`, Ristretto off | Thin JAR | Same custom runtime with interpreted execution of runtime-loaded bytecode |

Install both SDKMAN JDKs and have Maven, a Native Image C toolchain, `curl`,
`rg`, and Python 3.9 or newer available. From the repository root, run these
commands.

```sh
./benchmark/build.sh
python3 benchmark/run.py
```

The build uses the SDKMAN installation paths directly. Set `BENCH_GRAAL_JDK`
or `BENCH_TEMURIN_JDK` to use the same toolchains from other locations. The
script builds the app JARs once using Temurin, then builds the three native
executables with Oracle GraalVM. Each build has a separate directory under
`benchmark/target/` for its images, logs, and copied source files. The normal
project outputs and SDKMAN's active JDK stay in place. Allow time and memory
for three full Native Image builds. To extend a previous three-package build,
run `./benchmark/build.sh --reuse-build benchmark/target/build.ID`. This reuses
the existing packages and exact app JARs and builds the new variant.
Use `--native os-no-jit` to build only Temurin and the interpreter variant.
Repeat `--native` to add `os` or `o3`.

The runner uses the latest successful build by default. Use `--build-dir` to
select an earlier one and `--results` to write to a different Markdown file.
By default it appends a timestamped entry to
[benchmark-results.md](benchmark-results.md).

Each variant starts a fresh process for three warmups and 24 measured runs.
The runner varies the order to balance which variant runs first, and measures
wall time from launching `bin/run-hello` to receiving the expected
`GET /hello/` response on localhost. Use `--runs` and `--warmups` to adjust
the sample counts. OS caches stay in their normal state. The startup
comparison includes the launchers and packaged code. It does not measure
steady-state C2 or Graal JIT performance.

All images use uncompressed jlink modules. The sizes include the bundled
application and sum the bytes of regular files. The native executable size
is also reported separately. `-Os` and `-O3` control how the custom runtime
is built ahead of time. The benchmark sets both the optimization level and
Ristretto flag for each variant. The `-Os` variant with Ristretto enabled
matches the standard `graal-mn` build.

## Five-minute resource benchmark (Linux only)

Run these commands from the repository root on a Linux machine or inside a
Linux VM. Install the Linux versions of both JDKs and the build tools listed
above. Build the images inside Linux so they match the host OS and
architecture. If SDKMAN isn't managing those JDKs, set `BENCH_GRAAL_JDK` and
`BENCH_TEMURIN_JDK` to their Linux installation paths before building.

```sh
./benchmark/build.sh
python3 -m venv benchmark/target/venv
benchmark/target/venv/bin/python -m pip install -r benchmark/requirements.txt
benchmark/target/venv/bin/python benchmark/resources.py --instances 1
benchmark/target/venv/bin/python benchmark/resources.py --instances 5
```

Run either instance count or both. For each selected package, the script
makes one `GET /hello/` request per second to each process for 300 seconds
after all servers are ready. All images from the latest build run together
by default.
Use `--variant native-os-no-jit`, for example, to measure a single package
in isolation. Repeat `--variant` to select several packages, use `--build-dir`
to select an earlier Linux build, or use `--seconds` to adjust the duration.

The script reads per-process RSS, USS, PSS, and CPU time. PSS and USS require
read access to the processes' Linux `/proc/<pid>/smaps_rollup` or
`/proc/<pid>/smaps`. RSS counts all resident pages, USS counts pages unique
to the process, and PSS includes its proportional share of shared pages.
CPU time combines user and system time. The report shows it in seconds and
as a percentage of one core averaged over the run.

Each timestamped table in [resource-results.md](resource-results.md) has one
median row per variant. Memory figures use the median of each process's
samples, then the median across processes. CPU figures use the median across
processes.
Each run also saves its per-second CSV and server logs under
`benchmark/target/resources.*`. Pass `--results` to use another report file.
