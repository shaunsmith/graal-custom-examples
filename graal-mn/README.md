# graal-mn

This project builds `graal-mn`, a GraalVM custom runtime containing Micronaut,
Netty, and Micronaut Serialization/Jackson. Applications supply their compiled
classes, resources, and generated Micronaut metadata in an ordinary JAR.
Framework dependency JARs are compiled into the runtime.

The launcher invokes the application's own `public static void main(String[])`
and passes application arguments through unchanged. It supports `-jar`, class
launches with `-cp`, and `-Dname=value` system properties. It does not include
`javac` or support Java source launching.

JRT filesystem access remains enabled so runtime-loaded classes can use JDK
classes from `$JAVA_HOME/lib/modules`. The launcher uses `JAVA_HOME` as
`java.home` unless an explicit `-Djava.home=...` is supplied. This does not embed
`javac` or add source launching to the executable.

The runtime and example use Micronaut Platform **5.2.8**, which manages Micronaut
Core **5.2.25** and Serialization **3.2.6**. Dependencies are released artifacts
available from Maven Central; no Oracle or other private Maven repository is
required. Applications should use the platform-managed versions. Additional
compatible modules can be supplied as application dependencies at launch time.

## Included Micronaut modules

The runtime dependency graph contains these **18 Micronaut artifacts**, including
transitive dependencies. Importing the platform BOM does not include every module
in the platform.

| Maven artifact | Version | Provides |
| --- | --- | --- |
| `io.micronaut:micronaut-aop` | 5.2.25 | Interceptor and proxy APIs |
| `io.micronaut:micronaut-buffer-netty` | 5.2.25 | Netty buffer integration |
| `io.micronaut:micronaut-context` | 5.2.25 | Application context, configuration, events, and runtime startup |
| `io.micronaut:micronaut-context-propagation` | 5.2.25 | Context propagation integrations |
| `io.micronaut:micronaut-core` | 5.2.25 | Core annotations, conversion, reflection, and utilities |
| `io.micronaut:micronaut-core-reactive` | 5.2.25 | Reactive Streams integration |
| `io.micronaut:micronaut-http` | 5.2.25 | HTTP types and annotations |
| `io.micronaut:micronaut-http-netty` | 5.2.25 | Shared Netty HTTP integration |
| `io.micronaut:micronaut-http-server` | 5.2.25 | HTTP server APIs and infrastructure |
| `io.micronaut:micronaut-http-server-netty` | 5.2.25 | Netty HTTP server implementation |
| `io.micronaut:micronaut-inject` | 5.2.25 | Dependency injection and bean definitions |
| `io.micronaut:micronaut-jackson-core` | 5.2.25 | Jackson integration APIs |
| `io.micronaut:micronaut-json-core` | 5.2.25 | JSON mapper APIs and HTTP integration |
| `io.micronaut:micronaut-router` | 5.2.25 | HTTP routing |
| `io.micronaut.serde:micronaut-serde-api` | 3.2.6 | Serialization APIs and annotations |
| `io.micronaut.serde:micronaut-serde-jackson` | 3.2.6 | Jackson-backed JSON serialization |
| `io.micronaut.serde:micronaut-serde-support` | 3.2.6 | Serialization implementations and built-in serializers |
| `io.micronaut.sourcegen:micronaut-sourcegen-annotations` | 2.2.4 | Annotations used by generated code |

The image also includes their runtime dependencies, such as Netty, Reactor,
Jackson, Jakarta Inject/Annotations, and SLF4J with SimpleLogger. The platform
BOM, annotation processors, JUnit, and test-only modules are not bundled runtime
libraries.

To inspect the resolved runtime artifacts, including non-Micronaut libraries:

```sh
mvn dependency:list -DincludeScope=runtime -Dsort=true
```

## Build and test

Requirements:

- Oracle GraalVM JDK 25 with custom-runtime support and `native-image` in `JAVA_HOME`
- Maven
- The application JAR at
  `../examples/mn-hello/target/original-hello-0.1.jar`

Build the example JAR, then the runtime:

```sh
export JAVA_HOME="/path/to/graalvm"
export PATH="$JAVA_HOME/bin:$PATH"
mvn -f ../examples/mn-hello/pom.xml clean package
mvn -Pnative clean package
```

The executable is `target/graal-mn`. The build optimizes for size with `-Os`
and enables Ristretto by default. Micronaut and Netty are compiled into the
executable. Ristretto can compile application bytecode loaded at runtime.

To run dynamically loaded bytecode in the interpreter, disable Ristretto at
build time. Use `-Dgraal-mn.optimization=-O3` to change the ahead-of-time
optimization level.

```sh
mvn -Pnative -Dgraal-mn.runtime-jit=-H:-GraalJITCompileAtRuntime clean package
```

## Build a jlink image with the Hello app

With GraalVM 25i (25.6), Maven, and `curl` available, run this from the
repository root:

```sh
./graal-mn/build-jlink-image.sh
```

The script builds the Hello application and the Native Image runtime, asks
`jdeps` which JDK modules the app and runtime dependencies use, and links those
modules with `jlink`. It places the original application JAR and the
`graal-mn` executable in `graal-mn/target/jlink-image/runtime`, alongside the
linked JDK module image used for JRT class loading. The packaged image keeps
the Native Image library shims and omits the HotSpot launcher, VM, and compiler.
The linked module image supplies JDK class files for code loaded at runtime.
Some of those classes are also compiled into the native executable.
`java.base` remains in every jlink image, as required by the Java module system.

The build script starts the app from that packaged folder and checks
`GET /hello/` returns `Hello from Micronaut`. To choose a different port,
set `MN_JLINK_PORT`. After building the app and native runtime once, set
`MN_JLINK_SKIP_BUILD=1` to recreate the jlink image and repeat the HTTP check
without rebuilding those artifacts. The generated launcher can also be run
directly:

```sh
graal-mn/target/jlink-image/runtime/bin/run-hello --micronaut.server.port=18080
```

The native build runs JUnit 5 tests against the executable. These check the
example JAR and its banner, plus an independent application with its own entry
point, arguments, dependency injection, and JSON serialization. They also check
that source launching is unavailable and startup has no boot-loader warning.
An external-module test also verifies Micronaut Retry, which is not bundled in
the executable. Test fixtures and annotation processors are not included in the
native runtime.

Configure any HTTP proxy in your Maven settings as usual. To test another
example JAR location, pass `-Dmn.hello.jar=/path/to/app.jar`.

## Run the original application JAR

The shared [mn-hello README](../examples/mn-hello/README.md) documents direct
commands for this runtime, the general custom runtime, and the standard JVM
with the appropriate thin or fat JAR for each.

Set the native library path to the runtime directory and the GraalVM JDK
library directory:

```sh
export MN_RUNTIME_DIR="$PWD/target"
export MN_HELLO_JAR="$PWD/../examples/mn-hello/target/original-hello-0.1.jar"

case "$(uname -s)" in
  Darwin)
    export DYLD_LIBRARY_PATH="$MN_RUNTIME_DIR:$JAVA_HOME/lib${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}"
    ;;
  Linux)
    export LD_LIBRARY_PATH="$MN_RUNTIME_DIR:$JAVA_HOME/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    ;;
esac

"$MN_RUNTIME_DIR/graal-mn" -jar "$MN_HELLO_JAR"
```

The application's own `main()` starts Micronaut and displays the standard
Micronaut banner and startup message. The server listens on port 8080. In another
terminal:

```sh
curl --noproxy '*' http://127.0.0.1:8080/hello/
```

Expected response:

```text
Hello from Micronaut
```

The application-only JAR, `original-hello-0.1.jar`, declares
`Main-Class: com.example.Application` in its manifest. Framework libraries are
part of the custom runtime, while application classes and generated metadata
remain in the external JAR. No special runtime property or alternate application
bootstrap is needed.

Choose another port with a system property or a Micronaut application argument:

```sh
"$MN_RUNTIME_DIR/graal-mn" -Dmicronaut.server.port=18080 -jar "$MN_HELLO_JAR"
"$MN_RUNTIME_DIR/graal-mn" -jar "$MN_HELLO_JAR" --micronaut.server.port=18080
```

For a JAR without a `Main-Class` entry, supply an explicit entry point:

```sh
"$MN_RUNTIME_DIR/graal-mn" -cp /path/to/application.jar org.example.Application
```

## Add a compatible external module

Use versions managed by **Micronaut Platform 5.2.8**, rather than assigning the
platform version to every module. For example, the compatible version of
`io.micronaut:micronaut-retry` is **5.2.25**. This module is not in the included
list above.

Supply an additional module and any dependencies not already in the runtime on
the application's class path. For `-jar` launches, declare the external JAR in
the application's manifest, relative to the application JAR:

```text
Main-Class: org.example.Application
Class-Path: lib/micronaut-retry.jar
```

Place the compatible retry JAR at `lib/micronaut-retry.jar` beside the application
JAR, then launch normally with `graal-mn -jar application.jar`. Retry's remaining
runtime dependencies are already included in this image. Avoid shipping a second
copy of the bundled Micronaut Core libraries with a different version.

The [retry test application](src/test/java/runtime/retryprobe/Bootstrap.java)
uses `@Retryable` on an injected service that fails twice and succeeds on the
third attempt. Its counter is new for every HTTP request, so repeated HTTP
polling cannot make the test pass without actual AOP retries.

The integration test first checks that the application fails without the retry
module. It then adds the BOM-managed retry JAR and checks `/retry` returns
`success after 3 attempts`, using the same native executable. The dependency has
Maven `test` scope and is staged separately at
`target/test-libs/micronaut-retry.jar`; it does not enter the native build class
path. No runtime download or special bootstrap is used.

To run the tests against an existing executable without rebuilding it:

```sh
mvn -Pnative -DskipNativeBuild=true package
```

## Runtime service discovery

Micronaut's default Native Image service-loader feature assumes the application
is present when the image is generated. This runtime excludes that feature's
native-image configuration, initializes its discovery cache at runtime, and
preserves framework classes and service resources so Micronaut can discover
applications loaded later. Discovery stays within
Micronaut's normal startup path; the launcher has no application-specific bean
registration or server startup code.
