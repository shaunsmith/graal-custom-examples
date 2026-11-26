package com.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class GraalLauncherTest {

    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(60);

    @Test
    void launcherModes() throws Exception {
        Path project = Path.of(System.getProperty("project.basedir", System.getProperty("user.dir")))
                .toAbsolutePath();
        Path graal = project.resolve("target/graal").toAbsolutePath();
        assertTrue(Files.isExecutable(graal), "Native launcher is missing: " + graal);

        Path javaHome = Path.of(System.getenv().getOrDefault("JAVA_HOME", System.getProperty("java.home")))
                .toAbsolutePath();
        Map<String, String> environment = graalEnvironment(project, javaHome);
        int passed = 0;

        Path root = Files.createTempDirectory("graal-launch-test-");
        try {
            createFixtures(root, javaHome, environment);

            List<String> forwarded = List.of("one", "two words", "-Ddemo=application-argument", "-cp", "ignored",
                    "--source", "8");
            String helloWithArgs = "property|[one, two words, -Ddemo=application-argument, -cp, ignored, --source, 8]\n";
            String helloDefault = "unset|[]\n";
            String jarOutput = "manifest dependency and service\njar resource\n";

            passed += success("class launch and verbatim application arguments", graal, root, environment,
                    concat(List.of("-Ddemo=property", "-cp", "classes", "Hello"), forwarded), helloWithArgs);
            for (String flag : List.of("-classpath", "--class-path")) {
                passed += success(flag, graal, root, environment, List.of(flag, "classes", "Hello"), helloDefault);
            }
            passed += success("class path equals syntax", graal, root, environment,
                    List.of("--class-path=classes", "Hello"), helloDefault);
            passed += success("CLASSPATH environment", graal, root,
                    withEnvironment(environment, Map.of("CLASSPATH", "classes")), List.of("Hello"), helloDefault);
            passed += success("jar manifest, dependencies, services, and resources", graal, root, environment,
                    List.of("-jar", "app.jar"), jarOutput);
            passed += success("jar ignores other class paths", graal, root,
                    withEnvironment(environment, Map.of("CLASSPATH", "also-absent")),
                    List.of("-cp", "absent", "-jar", "app.jar"), jarOutput);
            passed += success("explicit main from jar without Main-Class", graal, root, environment,
                    List.of("-cp", "lib/library.jar", "Hello"), helloDefault);

            passed += success("source launch and verbatim application arguments", graal, root, environment,
                    concat(List.of("-Ddemo=property", "source/Hello.java"), forwarded), helloWithArgs);
            passed += success("source with dependent source file", graal, root, environment,
                    List.of("source/Multi.java"), "dependent source\n");
            String classPath = String.join(java.io.File.pathSeparator, "lib/api.jar", "lib/provider.jar", "source");
            passed += success("source with class path jars, service, and resource", graal, root, environment,
                    List.of("-cp", classPath, "source/UsesJar.java"), jarOutput);
            passed += success("source CLASSPATH environment", graal, root,
                    withEnvironment(environment, Map.of("CLASSPATH", classPath)),
                    List.of("source/UsesJar.java"), jarOutput);
            passed += success("explicit source release", graal, root, environment,
                    List.of("--source", "21", "source/Hello.java"), helloDefault);
            passed += success("source release equals syntax", graal, root, environment,
                    List.of("--source=25", "source/Hello.java"), helloDefault);

            Files.copy(root.resolve("source/Hello.java"), root.resolve("source/script"), StandardCopyOption.REPLACE_EXISTING);
            passed += success("extensionless source file", graal, root, environment,
                    List.of("--source", "25", "source/script"), helloDefault);
            Files.copy(root.resolve("source/Hello.java"), root.resolve("source/file with spaces"),
                    StandardCopyOption.REPLACE_EXISTING);
            passed += success("source path with spaces", graal, root, environment,
                    List.of("--source", "25", "source/file with spaces"), helloDefault);

            Map<String, String> mainOutputs = Map.of(
                    "NoArgs", "no arguments\n",
                    "Instance", "instance|argument\n",
                    "Compact", "compact source\n");
            for (String name : List.of("NoArgs", "Instance", "Compact")) {
                passed += success(name + " bytecode main", graal, root, environment,
                        List.of("-cp", "classes", name, "argument"), mainOutputs.get(name));
                passed += success(name + " source main", graal, root, environment,
                        List.of("source/" + name + ".java", "argument"), mainOutputs.get(name));
            }

            for (String mode : List.of("bytecode", "source")) {
                boolean source = mode.equals("source");
                List<String> target = source ? List.of() : List.of("-cp", "classes");
                String sourcePrefix = source ? "source/" : "";
                String suffix = source ? ".java" : "";
                CheckResult exception = checkFailure(mode + " application exception", graal, root, environment,
                        concat(target, List.of(sourcePrefix + "Throws" + suffix)));
                assertTrue(exception.result().stderr().contains("java.lang.IllegalStateException: application-error"),
                        exception.result().stderr());
                assertFalse(exception.result().stderr().contains("InvocationTargetException"),
                        exception.result().stderr());
                passed += exception.passed();
                passed += checkFailure(mode + " application exit code", graal, root, environment,
                        concat(target, List.of(sourcePrefix + "Exit" + suffix)), 7).passed();
            }

            for (String option : List.of("--help", "-h", "-help")) {
                passed += successContains("help " + option, graal, root, environment, List.of(option), "Usage: graal ");
            }
            passed += failureContains("missing launch target", graal, root, environment, List.of(), "Usage: graal ");
            passed += failureContains("missing class path value", graal, root, environment, List.of("-cp"),
                    "-cp requires a value");
            passed += failureContains("unrecognized launcher option", graal, root, environment, List.of("--unknown"),
                    "Unrecognized option: --unknown");
            passed += failureContains("source and jar are mutually exclusive", graal, root, environment,
                    List.of("--source", "25", "-jar", "app.jar"), "--source cannot be used with -jar");

            write(root, "source/Invalid.java",
                    "class Invalid { public static void main(String[] args) { invalid java! } }\n");
            passed += failure("source compilation diagnostics", graal, root, environment,
                    List.of("source/Invalid.java"));
            passed += failure("invalid source release diagnostic", graal, root, environment,
                    List.of("--source", "999", "source/Hello.java"));
            passed += failure("missing source file", graal, root, environment,
                    List.of("--source", "25", "missing.java"));
            passed += failure("missing class", graal, root, environment, List.of("MissingClass"));
            passed += failure("jar without Main-Class diagnostic", graal, root, environment,
                    List.of("-jar", "lib/library.jar"));
            passed += failure("missing jar operand", graal, root, environment, List.of("-jar"));

            try (Stream<Path> classFiles = Files.walk(root.resolve("source"))) {
                assertTrue(classFiles.noneMatch(path -> path.toString().endsWith(".class")),
                        "Source mode must not write .class files");
            }
            System.out.println(passed + " launcher checks passed; source compilation wrote no .class files.");
        } finally {
            deleteTree(root);
        }
    }

    private static void createFixtures(Path root, Path javaHome, Map<String, String> environment) throws Exception {
        write(root, "source/Hello.java", """
                import java.util.Arrays;
                public class Hello {
                    public static void main(String[] args) {
                        System.out.println(System.getProperty("demo", "unset") + "|" + Arrays.toString(args));
                    }
                }
                """);
        write(root, "source/NoArgs.java", """
                public class NoArgs {
                    static void main() { System.out.println("no arguments"); }
                }
                """);
        write(root, "source/Instance.java", """
                public class Instance {
                    void main(String[] args) { System.out.println("instance|" + String.join(",", args)); }
                }
                """);
        write(root, "source/Compact.java", "void main() { System.out.println(\"compact source\"); }\n");
        write(root, "source/Throws.java", """
                public class Throws {
                    public static void main(String[] args) { throw new IllegalStateException("application-error"); }
                }
                """);
        write(root, "source/Exit.java", """
                public class Exit {
                    public static void main(String[] args) { System.exit(7); }
                }
                """);
        write(root, "source/Helper.java", "class Helper { static String text() { return \"dependent source\"; } }\n");
        write(root, "source/Multi.java", """
                public class Multi {
                    public static void main(String[] args) { System.out.println(Helper.text()); }
                }
                """);
        write(root, "support/api/Greeting.java", "package api; public interface Greeting { String text(); }\n");
        write(root, "support/provider/GreetingProvider.java", """
                package provider;
                public class GreetingProvider implements api.Greeting {
                    public String text() { return "manifest dependency and service"; }
                }
                """);
        write(root, "source/UsesJar.java", """
                import api.Greeting;
                import java.util.ServiceLoader;
                public class UsesJar {
                    public static void main(String[] args) throws Exception {
                        System.out.println(ServiceLoader.load(Greeting.class).findFirst().orElseThrow().text());
                        try (var stream = UsesJar.class.getResourceAsStream("/payload.txt")) {
                            System.out.println(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim());
                        }
                    }
                }
                """);
        write(root, "jar/JarMain.java", """
                package app;
                import api.Greeting;
                import java.util.ServiceLoader;
                public class JarMain {
                    public static void main(String[] args) throws Exception {
                        System.out.println(ServiceLoader.load(Greeting.class).findFirst().orElseThrow().text());
                        try (var stream = JarMain.class.getResourceAsStream("/payload.txt")) {
                            System.out.println(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim());
                        }
                    }
                }
                """);
        Files.createDirectories(root.resolve("classes"));
        Files.createDirectories(root.resolve("lib"));

        tool(javaHome, environment, root, List.of("javac", "-d", "api-classes", "support/api/Greeting.java"));
        tool(javaHome, environment, root,
                List.of("jar", "--create", "--file", "lib/api.jar", "-C", "api-classes", "."));
        tool(javaHome, environment, root, List.of("javac", "-cp", "lib/api.jar", "-d", "provider-classes",
                "support/provider/GreetingProvider.java"));
        write(root, "provider-classes/META-INF/services/api.Greeting", "provider.GreetingProvider\n");
        tool(javaHome, environment, root, List.of("jar", "--create", "--file", "lib/provider.jar", "-C",
                "provider-classes", "."));

        List<String> sources;
        try (Stream<Path> paths = Files.list(root.resolve("source"))) {
            sources = paths.filter(path -> path.toString().endsWith(".java"))
                    .sorted()
                    .map(Path::toString)
                    .toList();
        }
        tool(javaHome, environment, root,
                concat(List.of("javac", "-cp", "lib/api.jar", "-d", "classes"), sources));
        Path jarClasses = root.resolve("jar-classes");
        tool(javaHome, environment, root, List.of("javac", "-cp", "lib/api.jar", "-d", "jar-classes",
                "jar/JarMain.java"));
        write(root, "jar-classes/payload.txt", "jar resource\n");
        write(root, "source/payload.txt", "jar resource\n");
        write(root, "manifest.mf", "Manifest-Version: 1.0\nMain-Class: app.JarMain\nClass-Path: lib/api.jar lib/provider.jar\n\n");
        tool(javaHome, environment, root, List.of("jar", "--create", "--file", "app.jar", "--manifest", "manifest.mf",
                "-C", "jar-classes", "."));
        tool(javaHome, environment, root,
                List.of("jar", "--create", "--file", "lib/library.jar", "-C", "classes", "."));
    }

    private static int success(String name, Path graal, Path root, Map<String, String> environment,
            List<String> args, String expectedStdout) {
        RunResult result = run(graal, root, environment, args);
        assertEquals(0, result.exitCode(), name + ": " + result.stderr());
        assertEquals(expectedStdout, result.stdout(), name + ": " + result.stdout());
        return 1;
    }

    private static int successContains(String name, Path graal, Path root, Map<String, String> environment,
            List<String> args, String expectedStdout) {
        RunResult result = run(graal, root, environment, args);
        assertEquals(0, result.exitCode(), name + ": " + result.stderr());
        assertTrue(result.stdout().contains(expectedStdout), name + ": " + result.stdout());
        return 1;
    }

    private static int failure(String name, Path graal, Path root, Map<String, String> environment, List<String> args) {
        RunResult result = run(graal, root, environment, args);
        assertNotEquals(0, result.exitCode(), name);
        return 1;
    }

    private static int failureContains(String name, Path graal, Path root, Map<String, String> environment,
            List<String> args, String expectedStderr) {
        RunResult result = run(graal, root, environment, args);
        assertNotEquals(0, result.exitCode(), name);
        assertTrue(result.stderr().contains(expectedStderr), name + ": " + result.stderr());
        return 1;
    }

    private static CheckResult checkFailure(String name, Path graal, Path root, Map<String, String> environment,
            List<String> args) {
        RunResult result = run(graal, root, environment, args);
        assertNotEquals(0, result.exitCode(), name);
        return new CheckResult(result, 1);
    }

    private static CheckResult checkFailure(String name, Path graal, Path root, Map<String, String> environment,
            List<String> args, int expectedExitCode) {
        RunResult result = run(graal, root, environment, args);
        assertEquals(expectedExitCode, result.exitCode(), name + ": " + result.stderr());
        return new CheckResult(result, 1);
    }

    private static RunResult run(Path graal, Path root, Map<String, String> environment, List<String> args) {
        ProcessBuilder builder = new ProcessBuilder(concat(List.of(graal.toString()), args));
        builder.directory(root.toFile());
        builder.environment().clear();
        builder.environment().putAll(environment);
        try {
            Process process = builder.start();
            CompletableFuture<String> stdout = CompletableFuture.supplyAsync(() -> read(process.getInputStream()));
            CompletableFuture<String> stderr = CompletableFuture.supplyAsync(() -> read(process.getErrorStream()));
            if (!process.waitFor(COMMAND_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("Timed out launching " + args);
            }
            return new RunResult(process.exitValue(), stdout.join(), stderr.join());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted launching " + args, exception);
        }
    }

    private static void tool(Path javaHome, Map<String, String> environment, Path root, List<String> args) {
        List<String> command = new ArrayList<>();
        command.add(javaHome.resolve("bin").resolve(args.getFirst()).toString());
        command.addAll(args.subList(1, args.size()));
        ProcessBuilder builder = new ProcessBuilder(command).directory(root.toFile());
        builder.environment().clear();
        builder.environment().putAll(environment);
        builder.environment().remove("DYLD_LIBRARY_PATH");
        builder.environment().remove("LD_LIBRARY_PATH");
        try {
            Process process = builder.start();
            CompletableFuture<String> stdout = CompletableFuture.supplyAsync(() -> read(process.getInputStream()));
            CompletableFuture<String> stderr = CompletableFuture.supplyAsync(() -> read(process.getErrorStream()));
            if (!process.waitFor(COMMAND_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("Timed out running " + command);
            }
            assertEquals(0, process.exitValue(), "Tool failed: " + command + "\n" + stdout.join() + stderr.join());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted running " + command, exception);
        }
    }

    private static Map<String, String> graalEnvironment(Path project, Path javaHome) {
        Map<String, String> environment = new HashMap<>(System.getenv());
        environment.put("JAVA_HOME", javaHome.toString());
        environment.remove("CLASSPATH");
        environment.remove("JDK_JAVA_OPTIONS");
        environment.remove("JAVA_TOOL_OPTIONS");

        String pathVariable = isMac() ? "DYLD_LIBRARY_PATH" : "LD_LIBRARY_PATH";
        String libraryPath = project.resolve("target") + java.io.File.pathSeparator
                + javaHome.resolve("lib") + java.io.File.pathSeparator
                + environment.getOrDefault(pathVariable, "");
        if (isMac()) {
            environment.put("DYLD_LIBRARY_PATH", libraryPath);
        } else if (!isWindows()) {
            environment.put("LD_LIBRARY_PATH", libraryPath);
        } else {
            environment.put("PATH", project.resolve("target").resolve("bin") + java.io.File.pathSeparator
                    + environment.getOrDefault("PATH", ""));
        }
        return environment;
    }

    private static Map<String, String> withEnvironment(Map<String, String> environment,
            Map<String, String> overrides) {
        Map<String, String> result = new HashMap<>(environment);
        result.putAll(overrides);
        return result;
    }

    private static String read(InputStream stream) {
        try (stream) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void write(Path root, String name, String contents) throws IOException {
        Path path = root.resolve(name);
        Files.createDirectories(path.getParent());
        Files.writeString(path, contents.stripIndent().stripLeading());
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted((left, right) -> right.getNameCount() - left.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static List<String> concat(List<String> first, List<String> second) {
        List<String> result = new ArrayList<>(first);
        result.addAll(second);
        return result;
    }

    private static boolean isMac() {
        return System.getProperty("os.name").toLowerCase().contains("mac");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    private record RunResult(int exitCode, String stdout, String stderr) {
    }

    private record CheckResult(RunResult result, int passed) {
    }
}
