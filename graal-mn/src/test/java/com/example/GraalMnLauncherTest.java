package com.example;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.File;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import static org.junit.jupiter.api.Assertions.*;

class GraalMnLauncherTest {
    private final Path project = Path.of(System.getProperty("project.basedir")).toAbsolutePath();
    @TempDir Path temporary;

    @Test
    void originalExampleJarRunsWithBanner() throws Exception {
        Path jar = Path.of(System.getProperty("mn.hello.jar"));
        assertTrue(Files.isRegularFile(jar), "Build examples/mn-hello first: " + jar);
        int port = unusedPort();
        try (Running app = start(List.of("-Dmicronaut.server.port=" + port, "-jar", jar.toString()))) {
            awaitResponse(app, port, "/hello/", "Hello from Micronaut");
            assertTrue(app.output().contains("__  __ _"), app.output());
            assertTrue(app.output().contains("Startup completed"), app.output());
        }
    }

    @Test
    void unrelatedJarUsesItsOwnMainArgumentsBeansAndJsonMetadata() throws Exception {
        int port = unusedPort();
        List<String> args = List.of("--micronaut.server.port=" + port, "--probe.message=from application main");
        List<String> command = new ArrayList<>(List.of("-jar", probeJar().toString()));
        command.addAll(args);
        try (Running app = start(command)) {
            awaitResponse(app, port, "/probe", "{\"message\":\"from application main\"}");
            assertTrue(app.output().contains("PROBE_MAIN=" + args), app.output());
        }
    }

    @Test
    void classPathLaunchAndSourceExclusion() throws Exception {
        int port = unusedPort();
        try (Running app = start(List.of("-Dmicronaut.server.port=" + port,
                "-cp", probeJar().toString(), "runtime.probe.Bootstrap", "--probe.message=classpath"))) {
            awaitResponse(app, port, "/probe", "{\"message\":\"classpath\"}");
        }
        assertFailure(List.of("Hello.java"), "Java source launching is not supported");
        assertFailure(List.of("--source", "25", "Hello.java"), "Unrecognized option: --source");
    }

    @Test
    void compatibleRetryModuleCanBeAddedAfterTheRuntimeWasBuilt() throws Exception {
        Path jar = fixtureJar("runtime.retryprobe", "retry application.jar", "lib/micronaut-retry.jar");
        assertFailure(List.of("-jar", jar.toString()),
                "ClassNotFoundException: io.micronaut.retry.annotation.Retryable");

        Path externalModule = project.resolve("target/test-libs/micronaut-retry.jar");
        assertTrue(Files.isRegularFile(externalModule), "External module was not staged: " + externalModule);
        Path libraries = Files.createDirectories(temporary.resolve("lib"));
        Files.copy(externalModule, libraries.resolve("micronaut-retry.jar"));

        int port = unusedPort();
        try (Running app = start(List.of("-Dmicronaut.server.port=" + port, "-jar", jar.toString()))) {
            awaitResponse(app, port, "/retry", "success after 3 attempts");
        }
    }

    private Path probeJar() throws Exception {
        return fixtureJar("runtime.probe", "unrelated application.jar", null);
    }

    private Path fixtureJar(String packageName, String fileName, String classPath) throws Exception {
        Path classes = project.resolve("target/test-classes");
        Path jar = temporary.resolve(fileName);
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, packageName + ".Bootstrap");
        if (classPath != null) {
            manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath);
        }
        String packagePath = packageName.replace('.', '/') + "/";
        try (var output = new JarOutputStream(Files.newOutputStream(jar), manifest);
             var paths = Files.walk(classes)) {
            output.putNextEntry(new JarEntry("META-INF/micronaut/"));
            output.closeEntry();
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                String name = classes.relativize(path).toString().replace(File.separatorChar, '/');
                String provider = name.substring(name.lastIndexOf('/') + 1);
                if (name.startsWith(packagePath)
                        || (name.startsWith("META-INF/micronaut/") && provider.startsWith(packageName + "."))) {
                    output.putNextEntry(new JarEntry(name));
                    Files.copy(path, output);
                    output.closeEntry();
                }
            }
        }
        return jar;
    }

    private Running start(List<String> args) throws Exception {
        Path executable = project.resolve("target/graal-mn");
        assertTrue(Files.isExecutable(executable), "Missing runtime: " + executable);
        List<String> command = new ArrayList<>(List.of(executable.toString()));
        command.addAll(args);
        Path log = Files.createTempFile(temporary, "runtime-", ".log");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        String javaHome = System.getenv().getOrDefault("JAVA_HOME", System.getProperty("java.home"));
        builder.environment().put("JAVA_HOME", javaHome);
        for (String variable : List.of("DYLD_LIBRARY_PATH", "LD_LIBRARY_PATH")) {
            String existing = builder.environment().getOrDefault(variable, "");
            builder.environment().put(variable, project.resolve("target") + File.pathSeparator
                    + Path.of(javaHome, "lib") + (existing.isEmpty() ? "" : File.pathSeparator + existing));
        }
        return new Running(builder.start(), log);
    }

    private void assertFailure(List<String> args, String message) throws Exception {
        try (Running app = start(args)) {
            assertTrue(app.process().waitFor(30, TimeUnit.SECONDS), "Launcher did not exit");
            assertNotEquals(0, app.process().exitValue(), app.output());
            assertTrue(app.output().contains(message), app.output());
        }
    }

    private static void awaitResponse(Running app, int port, String path, String body) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(2)).GET().build();
            long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
            while (System.nanoTime() < deadline) {
                assertTrue(app.process().isAlive(), app.output());
                try {
                    var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    if (response.statusCode() == 200) {
                        assertEquals(body, response.body(), app.output());
                        assertFalse(app.output().contains("The boot class loader is unavailable"), app.output());
                        return;
                    }
                } catch (java.io.IOException ignored) {
                    // The server has not bound its port yet.
                }
                Thread.sleep(100);
            }
            fail("Server did not return the expected response:\n" + app.output());
        }
    }

    private static int unusedPort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private record Running(Process process, Path log) implements AutoCloseable {
        String output() throws Exception {
            return Files.readString(log);
        }

        @Override
        public void close() throws Exception {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
            }
        }
    }
}
