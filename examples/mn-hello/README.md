# Micronaut Hello

A Micronaut Platform 5.2.8 REST application exposing:

```text
GET /hello/  ->  Hello from Micronaut
```

It runs on the peer [Micronaut custom runtime](../../graal-mn/README.md), the
[general custom runtime](../../graal-custom-runtime/README.md), or the standard
JVM in the selected GraalVM JDK.

## Build

From this directory, use the GraalVM JDK 25 selected in `JAVA_HOME`, matching
the JDK used to build the custom runtimes:

```sh
: "${JAVA_HOME:?Set JAVA_HOME to the GraalVM JDK used to build the custom runtimes}"
export PATH="$JAVA_HOME/bin:$PATH"
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH mvn package
```

Maven produces two executable JARs. Both declare
`Main-Class: com.example.Application`:

| JAR | Contents | Use with |
| --- | --- | --- |
| `target/original-hello-0.1.jar` | Application classes, resources, and generated Micronaut metadata | `graal-mn` |
| `target/hello-0.1.jar` | Application plus all framework runtime dependencies | `graal` and `java` |

Build the desired native runtime using its linked README before selecting that
mode. Java mode needs only the fat JAR and the GraalVM JDK.

Each build recreates the application JAR before shading, keeping
`original-hello-0.1.jar` free of framework classes even when building repeatedly
without `clean`. The fat JAR merges service descriptors, Netty version metadata,
documentation, licenses, and notices. Dependency module descriptors and unused
Spring IDE metadata are excluded; versioned dependency classes are retained.

Warnings about Jansi native access or Guava `Unsafe` calls come from older Maven
installations, such as Maven 3.8.5, running on JDK 25. Micronaut Platform 5.2.8
also emits three duplicate dependency-management warnings from its published
BOM. These warnings are separate from shading; the project keeps Micronaut
versions aligned with `graal-mn`.

## Run

From this `mn-hello` directory, locate the peer runtimes:

```sh
: "${JAVA_HOME:?Set JAVA_HOME to the GraalVM JDK used to build the custom runtimes}"
export WORKSPACE_ROOT="$(cd ../.. && pwd)"
export MN_RUNTIME_DIR="$WORKSPACE_ROOT/graal-mn/target"
export GRAAL_RUNTIME_DIR="$WORKSPACE_ROOT/graal-custom-runtime/target"
```

Keep each executable beside its generated `libjava` and `libjvm` shims. The
native commands below set both library-path variables to the selected runtime's
directory and `$JAVA_HOME/lib`, so they work across the supported platforms.
These settings affect only the launched process. For a custom installation,
change `MN_RUNTIME_DIR` or `GRAAL_RUNTIME_DIR` to the directory containing that
runtime and its matching shims.

Choose one of the following commands.

### Micronaut custom runtime

Use only the application JAR; the framework libraries are already in `graal-mn`:

```sh
env DYLD_LIBRARY_PATH="$MN_RUNTIME_DIR:$JAVA_HOME/lib" \
    LD_LIBRARY_PATH="$MN_RUNTIME_DIR:$JAVA_HOME/lib" \
    "$MN_RUNTIME_DIR/graal-mn" -Djava.home="$JAVA_HOME" \
    -jar target/original-hello-0.1.jar \
    --micronaut.server.port=18080
```

### General custom runtime

Use the fat JAR containing the application and framework libraries:

```sh
env DYLD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib" \
    LD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib" \
    "$GRAAL_RUNTIME_DIR/graal" -Djava.home="$JAVA_HOME" \
    -jar target/hello-0.1.jar \
    --micronaut.server.port=18080
```

### Standard JVM

Use the fat JAR with `java` from the selected GraalVM JDK. Clear custom runtime
library paths so the JVM uses its own libraries:

```sh
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH \
    "$JAVA_HOME/bin/java" -jar target/hello-0.1.jar \
    --micronaut.server.port=18080
```

All three commands invoke the application's own `main()` and display the
standard Micronaut banner. Application arguments follow the JAR name. The port
defaults to 8080 when no port argument is supplied. Stop a server with `Ctrl-C`
before starting another on the same port.

In another terminal:

```sh
curl --noproxy '*' http://127.0.0.1:18080/hello/
```

Expected response: `Hello from Micronaut`.

## Build a jlink image for the fat JAR

From this directory, set `JAVA_HOME` to the same GraalVM 25.6 JDK used for
the [graal-mn image](../../graal-mn/README.md#build-a-jlink-image-with-the-hello-app).
Then build and run the image.

```sh
./build-jlink-image.sh
target/jlink-image/runtime/bin/run-hello --micronaut.server.port=18080
```

The script builds the fat JAR, finds its JDK module dependencies with `jdeps`,
and packages it with the linked JVM. The launcher uses the image's own
`bin/java` and `app/hello.jar`.

After building both images, compare their full directory sizes in KiB. Both
directories include the app. Both use `--compress=zip-0` to keep JDK module
resources uncompressed for startup.

```sh
du -sk target/jlink-image/runtime ../../graal-mn/target/jlink-image/runtime
```

## Verify all three runtimes

After building both peer native runtimes, run:

```sh
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH mvn -Pruntime-tests verify
```

The normal Micronaut unit tests run first. After packaging, a JAR-content check
verifies that the original JAR contains only application classes and that the
fat JAR retains its main class, multi-release flag, and merged Netty metadata.
Three integration tests invoke the executables directly and check the real
HTTP endpoint and banner on each runtime. Each launch test stages only its
required thin or fat JAR in a directory with spaces and configures library
paths as shown above. The Java test clears custom runtime library paths before
launching the JVM.

## Logging and versions

Logs use SLF4J SimpleLogger and go to standard error. Configure the log level and
format in `src/main/resources/simplelogger.properties`. Logging does not use an
XML configuration or initialize a SAX parser.

The application uses Micronaut Platform 5.2.8 from Maven Central, matching
`graal-mn`. This platform manages Micronaut Core 5.2.25.

- [User Guide](https://docs.micronaut.io/5.2.25/guide/index.html)
- [API Reference](https://docs.micronaut.io/5.2.25/api/index.html)
- [Configuration Reference](https://docs.micronaut.io/5.2.25/guide/configurationreference.html)
- [Micronaut Guides](https://guides.micronaut.io/index.html)
- [Micronaut Maven Plugin](https://micronaut-projects.github.io/micronaut-maven-plugin/latest/)
- [Micronaut Serialization](https://micronaut-projects.github.io/micronaut-serialization/latest/guide/)
