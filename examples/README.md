# Examples

Shared applications for the peer [general custom runtime](../graal-custom-runtime/README.md)
and [Micronaut custom runtime](../graal-mn/README.md):

```text
graal-custom-examples/
├── examples/
├── graal-custom-runtime/
└── graal-mn/
```

The top-level Java programs demonstrate class and source launching on `graal`.
The [mn-hello REST application](mn-hello/README.md) runs on `graal-mn`, `graal`,
or the standard JVM in the selected GraalVM JDK.

Before running examples on the custom runtimes, build
[`graal-custom-runtime`](../graal-custom-runtime/README.md) and
[`graal-mn`](../graal-mn/README.md). Follow their READMEs for prerequisites and
build commands. These builds generate the executables and required library
shims in each project's `target` directory.

## Java example setup

`JAVA_HOME` must already point to the GraalVM JDK used to build the custom
runtime. The check below reports an error if it is unset or empty.

From this `examples` directory, locate the runtime executable and library shims:

```sh
: "${JAVA_HOME:?Set JAVA_HOME to the GraalVM JDK used to build the custom runtime before continuing}"

export EXAMPLES_DIR="$PWD"
export WORKSPACE_ROOT="$(cd .. && pwd)"
export GRAAL_RUNTIME_DIR="$WORKSPACE_ROOT/graal-custom-runtime/target"
export GRAAL="$GRAAL_RUNTIME_DIR/graal"
export MN_RUNTIME_DIR="$WORKSPACE_ROOT/graal-mn/target"
export GRAAL_MN="$MN_RUNTIME_DIR/graal-mn"
export MN_LIBRARY_PATH="$MN_RUNTIME_DIR:$JAVA_HOME/lib"

test -x "$GRAAL"
test -x "$JAVA_HOME/bin/java"
```

Set the native library paths so `graal` loads its own `libjava`/`libjvm` shims
and finds the other JDK libraries. Both variables are shown for portability.
Clear them when invoking JDK tools, as in the commands below:

```sh
export DYLD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib"
export LD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib"
```

## Compile and run the Java examples

Compile the top-level sources into this directory's ignored `target` folder:

```sh
mkdir -p "$EXAMPLES_DIR/target/classes"
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
  "$JAVA_HOME/bin/javac" -d "$EXAMPLES_DIR/target/classes" "$EXAMPLES_DIR"/*.java
"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" HelloGraal
```

| Program | Demonstrates | Run command |
| --- | --- | --- |
| `BF` | Brainf**k interpreter and an instance `main` method | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" BF` |
| `Donut` | Continuous ANSI ASCII-art animation | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" Donut` |
| `Grabbit` | Text blocks, Unicode output, and a static `main` | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" Grabbit` |
| `HelloGraal` | Basic execution and runtime identification | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" HelloGraal` |
| `Mandelbrot` | CPU-intensive ASCII fractal generation | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" Mandelbrot` |
| `Rainbow` | ANSI true-color terminal animation | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" Rainbow` |
| `Sieve` | Prime-number computation and timing | `"$GRAAL" -cp "$EXAMPLES_DIR/target/classes" Sieve` |

`Donut` runs until interrupted with `Ctrl-C`. `Rainbow` runs for 200 frames.
You can also launch source directly on the general runtime:

```sh
"$GRAAL" "$EXAMPLES_DIR/HelloGraal.java"
```

`graal-mn` supports compiled classes and JARs, not source launching.

## Micronaut REST application

Complete [Java example setup](#java-example-setup) first. The commands below
reuse its executable and library-path variables. Build the application, then
choose one launch mode:

The build uses `-U` to retry missing dependencies even if Maven cached a previous
download failure.

```sh
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
  mvn -U -f "$EXAMPLES_DIR/mn-hello/pom.xml" package

env DYLD_LIBRARY_PATH="$MN_LIBRARY_PATH" \
    LD_LIBRARY_PATH="$MN_LIBRARY_PATH" \
    "$GRAAL_MN" -Djava.home="$JAVA_HOME" \
    -jar "$EXAMPLES_DIR/mn-hello/target/original-hello-0.1.jar" \
    --micronaut.server.port=18080
# Or:
"$GRAAL" -Djava.home="$JAVA_HOME" \
    -jar "$EXAMPLES_DIR/mn-hello/target/hello-0.1.jar" \
    --micronaut.server.port=18080
# Or:
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
    "$JAVA_HOME/bin/java" -jar "$EXAMPLES_DIR/mn-hello/target/hello-0.1.jar" \
    --micronaut.server.port=18080
```

| Mode | Application JAR | Runtime |
| --- | --- | --- |
| `graal-mn` | `original-hello-0.1.jar`; applications classes only, no Micronaut modules, ~10k | `$GRAAL_MN`; A custom JVM with Crema bytecode interpreter and Ristretto JIT in addition to AOT compiled core Micronaut modules |
| `graal` | `hello-0.1.jar`; uber JAR with application classes and all Micronaut dependencies, ~12MB | `$GRAAL`; A custom JVM with Crema bytecode interpreter and Ristretto JIT that includes AOT compiled java.base, javac, and other core features |
| `java` | `hello-0.1.jar`; uber JAR with application classes and all Micronaut dependencies, ~12MB | `$JAVA_HOME/bin/java` standard HotSpot-based GraalVM with Graal JIT |

Run one server at a time on a given port. In another terminal:

```sh
curl --noproxy '*' http://127.0.0.1:18080/hello/
```

Expected response: `Hello from Micronaut`.

`graal` uses the library paths exported in the setup section. The `graal-mn`
command overrides them with `MN_LIBRARY_PATH` for that process so it loads its
own shims.
The Java command clears inherited native runtime library paths.
See [mn-hello/README.md](mn-hello/README.md) for build, configuration, and
three-runtime integration-test commands.
