# Micronaut Hello benchmark results

## 2026-12-10T14:15:30-05:00

- Host: macOS-26.7.2-arm64-arm-64bit-Mach-O, 10 logical CPUs
- JVM: OpenJDK Runtime Environment Temurin-25.0.5.1+2 (build 25.0.5.1+2-LTS). Default tiered C1/C2 compilation, with level 4 enabled.
- Native Image: GraalVM Runtime Environment Oracle GraalVM 25.6.5.1+4.1 (build 25.0.5.1+4-LTS-jvmci-25.6-b29). Both builds enable runtime class loading and the Graal JIT.
  - `-Os`: optimization level: s, target machine: armv8.1-a, PGO: off
  - `-O3`: optimization level: 3, target machine: armv8.1-a, PGO: ML-inferred
- Packaging: uncompressed jlink module images with the app bundled.
- Fat JAR SHA-256: `28be53175f346d9ba106bbfd0dc188679a54c3a55f45bc703cca7ee2ccedd657`
- Runs: 24 measured starts and 3 warmup starts per variant.

| Image | Total (MiB) | Native executable (MiB) | Median startup (ms) | Range (ms) |
| --- | ---: | ---: | ---: | ---: |
| Temurin JVM + fat JAR | 95.28 | — | 731.0 | 703.3–759.3 |
| graal-mn `-Os` + thin JAR | 400.98 | 337.17 | 149.5 | 132.7–204.3 |
| graal-mn `-O3` + thin JAR | 637.59 | 573.77 | 151.2 | 127.1–172.3 |

Startup runs from process launch to the first successful `GET /hello/` with the expected body.
Each sample starts a new process. OS caches are left in their normal state.
Size is the sum of regular file sizes in the packaged image, excluding symlinks.
These measurements cover startup and do not compare steady-state JIT throughput.

<details>
<summary>Individual startup times in ms</summary>

- Temurin JVM + fat JAR: 726.1, 759.3, 718.4, 743.6, 720.7, 729.6, 732.5, 722.0, 739.2, 725.9, 724.3, 709.2, 726.7, 744.9, 735.4, 736.6, 727.0, 710.6, 750.3, 754.3, 743.7, 703.3, 750.2, 749.6
- graal-mn `-Os` + thin JAR: 141.5, 156.2, 142.9, 151.1, 140.9, 184.3, 204.3, 132.7, 150.0, 143.8, 139.7, 151.8, 149.1, 153.5, 148.8, 153.4, 168.4, 143.4, 136.6, 169.6, 151.6, 169.5, 144.5, 140.2
- graal-mn `-O3` + thin JAR: 162.9, 148.6, 160.6, 146.5, 151.8, 156.9, 136.9, 132.9, 135.1, 135.7, 133.6, 151.6, 138.5, 127.1, 164.8, 150.9, 172.3, 139.0, 162.0, 158.8, 160.2, 141.4, 161.3, 151.7

</details>

## 2026-12-10T14:56:22-05:00

- Host: macOS-26.7.2-arm64-arm-64bit-Mach-O, 10 logical CPUs
- JVM: OpenJDK Runtime Environment Temurin-25.0.5.1+2 (build 25.0.5.1+2-LTS). Default tiered C1/C2 compilation, with level 4 enabled.
- Native Image: GraalVM Runtime Environment Oracle GraalVM 25.6.5.1+4.1 (build 25.0.5.1+4-LTS-jvmci-25.6-b29). All variants enable runtime class loading.
  - `-Os`: optimization level: s, target machine: armv8.1-a, PGO: off
  - `-O3`: optimization level: 3, target machine: armv8.1-a, PGO: ML-inferred
  - `-Os`, Ristretto off: optimization level: s, target machine: armv8.1-a, PGO: off
- Packaging: uncompressed jlink module images with the app bundled.
- Fat JAR SHA-256: `28be53175f346d9ba106bbfd0dc188679a54c3a55f45bc703cca7ee2ccedd657`
- Runs: 24 measured starts and 3 warmup starts per variant.

| Image | Total (MiB) | Native executable (MiB) | Median startup (ms) | Range (ms) |
| --- | ---: | ---: | ---: | ---: |
| Temurin JVM + fat JAR | 95.28 | — | 720.7 | 695.2–796.5 |
| graal-mn `-Os` + thin JAR | 400.98 | 337.17 | 141.7 | 124.0–184.4 |
| graal-mn `-O3` + thin JAR | 637.59 | 573.77 | 140.6 | 117.4–175.1 |
| graal-mn `-Os`, Ristretto off + thin JAR | 358.14 | 294.32 | 140.7 | 126.1–160.1 |

Startup runs from process launch to the first successful `GET /hello/` with the expected body.
Each sample starts a new process. OS caches are left in their normal state.
Size is the sum of regular file sizes in the packaged image, excluding symlinks.
These measurements cover startup and do not compare steady-state JIT throughput.

<details>
<summary>Individual startup times in ms</summary>

- Temurin JVM + fat JAR: 708.9, 717.1, 706.8, 726.1, 709.5, 698.4, 725.0, 764.1, 721.4, 713.5, 796.5, 754.7, 720.0, 732.2, 760.6, 726.4, 795.7, 700.6, 695.2, 731.8, 715.0, 746.1, 719.7, 706.2
- graal-mn `-Os` + thin JAR: 142.0, 137.5, 159.3, 184.4, 136.5, 156.5, 148.8, 140.3, 133.0, 135.0, 147.5, 137.6, 136.6, 149.5, 137.5, 157.4, 124.0, 145.3, 150.6, 139.4, 161.6, 139.1, 141.4, 150.4
- graal-mn `-O3` + thin JAR: 145.0, 175.1, 139.1, 130.0, 164.7, 122.3, 140.4, 129.0, 128.0, 150.4, 148.5, 135.2, 125.5, 146.5, 148.5, 148.8, 127.5, 134.9, 141.7, 143.0, 140.8, 134.3, 141.3, 117.4
- graal-mn `-Os`, Ristretto off + thin JAR: 151.1, 139.0, 135.6, 138.5, 157.2, 152.6, 160.1, 147.3, 134.2, 140.5, 135.4, 132.2, 141.9, 155.4, 154.1, 126.1, 127.3, 157.1, 150.0, 134.0, 140.8, 149.1, 137.7, 138.6

</details>
