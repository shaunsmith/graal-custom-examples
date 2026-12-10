# Micronaut Hello resource benchmark results

This report contains Linux resource measurements. The benchmark requires Linux
for per-process PSS and USS.

## 2026-12-10T15:31:21-05:00 · 5 instances per variant

- Host: Linux-6.8.0-64-generic-aarch64-with-glibc2.39, 8 logical CPUs, psutil 5.9.8
- Build: `build.dKhvht`
- Workload: 300 seconds, one GET /hello/ per second per process.
- Cohort: 20 live processes, with all selected variants running together.
- Measured window: 300.01 seconds after all processes were ready.
- Successful requests: 6000/6000.
- Samples and server logs: `target/resources.ktz7d2ew`

Memory figures are medians of the per-process medians. CPU figures are medians across processes.

| Image | Median RSS (MiB) | Median USS (MiB) | Median PSS (MiB) | Median CPU (s) | Median CPU (% of one core) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Temurin JVM + fat JAR | 143.85 | 109.02 | 115.86 | 2.120 | 0.707% |
| graal-mn `-Os` + thin JAR | 164.19 | 19.54 | 48.45 | 0.550 | 0.183% |
| graal-mn `-O3` + thin JAR | 208.50 | 18.34 | 56.23 | 0.350 | 0.117% |
| graal-mn `-Os`, Ristretto off + thin JAR | 171.75 | 20.14 | 50.35 | 0.300 | 0.100% |
