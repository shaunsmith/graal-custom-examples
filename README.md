# GraalVM Custom Runtime Examples

This project explores GraalVM custom runtimes that load application classes
after their native executables are built. Select a folder's README for its
requirements, build commands, and examples.

| Folder | Contents |
| --- | --- |
| [graal-mn](graal-mn/README.md) | A class/JAR launcher with Micronaut, Netty, and serialization libraries compiled into `target/graal-mn`. Applications can supply compatible additional modules. |
| [graal-custom-runtime](graal-custom-runtime/README.md) | The general `target/graal` launcher for compiled classes, executable JARs, and Java source. Includes javac, the bytecode interpreter, and runtime JIT compilation. |
| [examples](examples/README.md) | Shared Java programs and the Micronaut Hello REST application, runnable on the Micronaut runtime, general runtime, or standard JVM. |
| [benchmark](benchmark/README.md) | Repeatable builds and benchmarks for Micronaut Hello on Temurin and `graal-mn`. |

## Build the runtimes and Micronaut example

Use a GraalVM JDK 25 with custom-runtime support, Maven, and the native C toolchain
required by Native Image. The runtime READMEs provide detailed prerequisites.

From the `graal-custom-examples` directory:

```sh
export JAVA_HOME="/path/to/graalvm-25.5-or-newer"
export PATH="$JAVA_HOME/bin:$PATH"

env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
  mvn -f examples/mn-hello/pom.xml package
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
  mvn -f graal-custom-runtime/pom.xml -Pnative package
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
  mvn -f graal-mn/pom.xml -Pnative package
```

The native executables and their generated `libjava`/`libjvm` shims stay in their
respective projects' `target` directories. Keep those shims with each executable
and use the same GraalVM JDK for building and running.

See [examples/README.md](examples/README.md) for instructions on running the
Java programs and Micronaut application.

## Benchmark Micronaut Hello

The benchmarks compare a jlink image running the fat JAR on Temurin with
`graal-mn` images running the thin JAR. The native variants use `-Os` with
Ristretto on or off, and `-O3` with Ristretto on.

- Follow the [benchmark build and run instructions](benchmark/README.md).
- See the [image size and startup results](benchmark/benchmark-results.md).
- See the [Linux resource results](benchmark/resource-results.md) for median
  RSS, USS, PSS, and CPU. This benchmark requires Linux and sends one HTTP
  request per second per process for five minutes.
