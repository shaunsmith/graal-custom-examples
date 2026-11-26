# GraalVM Custom Runtime

Build and run `graal`, a custom Java runtime created with GraalVM Native Image.
The same launcher runs compiled classes, executable jars, and Java source files.

The default configuration combines:

- `java.base`, compiled ahead of time into the runtime.
- javac, for compiling source programs into bytecode in memory.
- GraalVM's bytecode interpreter, for executing classes loaded at run time.
- The Ristretto JIT compiler, for compiling runtime-loaded bytecode into native
  machine code.

## Build the runtime

Requirements:

- **GraalVM 25.5 or newer, based on JDK 25**, including `javac` and `native-image`.
  The minimum refers to the GraalVM release version. Check the
  `GraalVM Runtime Environment` line printed by `native-image --version`.
- A native C toolchain. On macOS, install Xcode Command Line Tools with
  `xcode-select --install` if needed. See the [Native Image prerequisites](https://www.graalvm.org/latest/reference-manual/native-image/#prerequisites)
  for other platforms.

From this directory, select your GraalVM installation and build:

```sh
export JAVA_HOME="/path/to/graalvm-25.5-or-newer"
"$JAVA_HOME/bin/native-image" --version
mvn -Pnative package
```

The build creates `target/graal`. See the shared
[examples/README.md](../examples/README.md) for examples and runtime library-path
setup. The examples are a peer of this project, not a subdirectory.

## Set the runtime library path

Use the same GraalVM installation for building and running. `JAVA_HOME` supplies
`java.home` to the launcher and provides JDK classes, compiler system files, and
the shared libraries removed by the build.

From this project directory, locate the executable, its generated shims, and the
shared examples:

```sh
export GRAAL_RUNTIME_DIR="$PWD/target"
export GRAAL="$GRAAL_RUNTIME_DIR/graal"
export EXAMPLES_DIR="$(cd ../examples && pwd)"
```

On macOS the environment variable is **`DYLD_LIBRARY_PATH`**:

```sh
export DYLD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}"
```

The executable's directory comes first so native library dependencies resolve
the runtime's `libjava.dylib` and `libjvm.dylib` shims. The other JDK libraries
are loaded from `$JAVA_HOME/lib`. Retain the generated shims: the JDK versions
of `libjava` and `libjvm` cannot replace them. Set the path again if you move
the runtime.

This path is for `graal` processes. For direct JDK tool invocations, clear it as
well, as shown in the compiled-class example below, or use the per-invocation
form to avoid exporting the path to other tools.

To set the variable for one invocation instead of exporting it:

```sh
DYLD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib" "$GRAAL" "$EXAMPLES_DIR/HelloGraal.java"
```

On Linux, use `LD_LIBRARY_PATH`:

```sh
export LD_LIBRARY_PATH="$GRAAL_RUNTIME_DIR:$JAVA_HOME/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
```

## Use the launcher

With `JAVA_HOME` and the native library path set, the same executable supports
these three launch forms. Arguments after the class, jar, or source file are
passed to the application.

The shared Java programs are in `../examples/`.

### Run a compiled class

Supply the class name without `.class` or `.java`. Compile the included example
first if necessary:

```sh
mkdir -p target/example-classes
env -u DYLD_LIBRARY_PATH -u LD_LIBRARY_PATH "$JAVA_HOME/bin/javac" -d target/example-classes "$EXAMPLES_DIR/HelloGraal.java"
"$GRAAL" -cp target/example-classes HelloGraal
```

Use `-cp` to load classes from other directories or jars, including jars without
a `Main-Class` manifest attribute:

```sh
"$GRAAL" -cp build/classes com.example.Main arg1
"$GRAAL" -cp app.jar:lib/dependency.jar com.example.Main arg1
```

### Run an executable jar

The jar must declare `Main-Class` in `META-INF/MANIFEST.MF`:

```sh
"$GRAAL" -jar /path/to/app.jar arg1 "arg two"
"$GRAAL" -jar "$EXAMPLES_DIR/mn-hello/target/hello-0.1.jar"
```

Jar mode loads dependencies from the manifest's `Class-Path`, resolving entries
relative to the jar. Other class path settings are ignored in jar mode.

For Micronaut Hello, use the **fat** `hello-0.1.jar`. With the runtime library
path configured above, run:

```sh
"$GRAAL" -Djava.home="$JAVA_HOME" \
  -jar "$EXAMPLES_DIR/mn-hello/target/hello-0.1.jar" \
  --micronaut.server.port=18080
```

The [application README](../examples/mn-hello/README.md) also documents commands
for the Micronaut custom runtime and the standard JVM.

### Run Java source

Supply an existing `.java` file. The runtime compiles it in memory and executes
its main method without writing `.class` files:

```sh
"$GRAAL" "$EXAMPLES_DIR/HelloGraal.java" arg1
"$GRAAL" -cp lib/dependency.jar /path/to/Main.java arg1
```

The source launcher also supports dependent source files. `--source N` (or
`--source=N`) chooses a source/API version and enables source mode for files
without a `.java` suffix:

```sh
"$GRAAL" --source 21 "$EXAMPLES_DIR/HelloGraal.java"
"$GRAAL" --source 25 path/to/script
```

## Options and limitations

- `-cp`, `-classpath`, `--class-path`, and `--class-path=...` set the class path
  for class and source mode. Separate entries with `:` on macOS/Linux and list
  jar files explicitly; wildcard expansion is not implemented. The default is
  `CLASSPATH`, or the current directory if it is unset or empty.
- `-Dname=value` or `-Dflag` sets application properties. Put options before the
  launch target. You can explicitly select the JDK with
  `"$GRAAL" -Djava.home="$JAVA_HOME" "$EXAMPLES_DIR/HelloGraal.java"`.
- `"$GRAAL" --help` lists supported options.

Class and jar mode use JDK 25's main-method lookup, including instance and
no-argument main methods. HotSpot JVM flags such as `-Xmx` and `-XX:...`, module
launching, preview flags, argument files, and `JDK_JAVA_OPTIONS` are not
implemented.

Runtime class loading remains experimental. The launcher calls internal JDK 25
APIs; a different JDK major version may require adapting the launcher and build.

## Check the launch modes

With `JAVA_HOME` available, the JUnit 5 launcher verification runs automatically
after the native executable is built:

```sh
mvn -Pnative package
```

The test uses `javac` and `jar` from `JAVA_HOME` only to create temporary
fixtures; every launch assertion runs against `graal` itself. It verifies
application arguments, class/JAR/source modes, launcher options, failure exit
codes, and that source mode leaves no `.class` files behind.

See the [JDK java command](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html)
for launch conventions, the [GraalVM 25.5 release notes](https://www.graalvm.org/release-notes/25.5/)
for the required release line, and GraalVM's [runtime class loading guide](https://github.com/oracle/graal/blob/master/substratevm/docs/runtime-class-loading.md)
for Native Image setup and limitations.

## Customize the precompiled libraries

This project is one possible GraalVM Custom Runtime configuration. Other
configurations can precompile additional JDK modules or application libraries
to suit a workload, while continuing to load other classes at run time.

The build compiles `GraalLauncher.java` and uses Native Image to create
`target/graal`. It preserves `java.base`, includes the javac source launcher,
and enables the interpreter with `-H:+RuntimeClassLoading` and Ristretto with
`-H:+GraalJITCompileAtRuntime`. Native Image options are configured in the
`native` Maven profile in `pom.xml`.

The launcher classes are automatically retained on the build class path. Modules,
packages, and library paths selected with `-H:Preserve` determine which members
are kept for calls from runtime-loaded code. These are build choices; the
application class, jar, or source file is selected later by `graal`.

If an application uses members removed from JDK classes during native image
generation, rebuild with the appropriate additional `-H:Preserve` options.
