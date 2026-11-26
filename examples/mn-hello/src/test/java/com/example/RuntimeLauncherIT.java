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
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeLauncherIT {
    private final Path example = Path.of(System.getProperty("example.basedir")).toAbsolutePath().normalize();
    private final Path workspace = example.getParent().getParent();

    @TempDir Path temporary;

    @Test
    void packagedJarsKeepApplicationClassesSeparate() throws Exception {
        try (JarFile thin = new JarFile(example.resolve("target/original-hello-0.1.jar").toFile());
             JarFile fat = new JarFile(example.resolve("target/hello-0.1.jar").toFile())) {
            assertNotNull(thin.getJarEntry("com/example/Application.class"));
            var frameworkClasses = thin.stream().map(entry -> entry.getName())
                    .filter(name -> name.endsWith(".class") && !name.startsWith("com/example/"))
                    .toList();
            assertTrue(frameworkClasses.isEmpty(),
                    () -> "The original JAR must contain only application classes: " + frameworkClasses);
            assertEquals("com.example.Application", thin.getManifest().getMainAttributes().getValue("Main-Class"));
            assertEquals("com.example.Application", fat.getManifest().getMainAttributes().getValue("Main-Class"));
            assertEquals("true", fat.getManifest().getMainAttributes().getValue("Multi-Release"));
            assertNotNull(fat.getJarEntry("io/micronaut/runtime/Micronaut.class"));
            assertFalse(fat.stream().anyMatch(entry -> entry.getName().equals("module-info.class")
                    || entry.getName().endsWith("/module-info.class")));
            Properties nettyVersions = new Properties();
            try (var versions = fat.getInputStream(fat.getJarEntry("META-INF/io.netty.versions.properties"))) {
                nettyVersions.load(versions);
            }
            assertNotNull(nettyVersions.getProperty("netty-common.version"));
            assertNotNull(nettyVersions.getProperty("netty-handler.version"));
            assertNotNull(nettyVersions.getProperty("netty-codec-http.version"));
        }
    }

    @Test
    void micronautRuntimeUsesOnlyTheThinJar() throws Exception {
        launch("graal-mn", "original-hello-0.1.jar");
    }

    @Test
    void generalRuntimeUsesOnlyTheFatJar() throws Exception {
        launch("graal", "hello-0.1.jar");
    }

    @Test
    void standardJavaUsesOnlyTheFatJarAndNoNativeShims() throws Exception {
        launch("java", "hello-0.1.jar");
    }

    private void launch(String mode, String jarName) throws Exception {
        Path stagedExample = Files.createDirectories(temporary.resolve("examples with spaces/mn-hello"));
        Path target = Files.createDirectories(stagedExample.resolve("target"));
        // Launch with only the intended application JAR, including spaces in its path.
        Path applicationJar = Files.copy(example.resolve("target").resolve(jarName), target.resolve(jarName));
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Path log = temporary.resolve(mode + ".log");
        String javaHome = System.getenv().getOrDefault("JAVA_HOME", System.getProperty("java.home"));
        Path runtimeDirectory = switch (mode) {
            case "graal-mn" -> workspace.resolve("graal-mn/target");
            case "graal" -> workspace.resolve("graal-custom-runtime/target");
            case "java" -> null;
            default -> throw new IllegalArgumentException("Unknown runtime: " + mode);
        };
        Path executable = runtimeDirectory == null
                ? Path.of(javaHome, "bin", "java") : runtimeDirectory.resolve(mode);
        var command = new ArrayList<String>();
        command.add(executable.toString());
        if (runtimeDirectory != null) {
            command.add("-Djava.home=" + javaHome);
        }
        command.add("-jar");
        command.add(applicationJar.toString());
        command.add("--micronaut.server.port=" + port);
        ProcessBuilder builder = new ProcessBuilder(command).directory(stagedExample.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("JAVA_HOME", javaHome);
        builder.environment().remove("DYLD_LIBRARY_PATH");
        builder.environment().remove("LD_LIBRARY_PATH");
        if (runtimeDirectory != null) {
            String libraries = runtimeDirectory + File.pathSeparator + Path.of(javaHome, "lib");
            builder.environment().put("DYLD_LIBRARY_PATH", libraries);
            builder.environment().put("LD_LIBRARY_PATH", libraries);
        }
        Process process = builder.start();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/hello/"))
                    .timeout(Duration.ofSeconds(2)).GET().build();
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (System.nanoTime() < deadline) {
                assertTrue(process.isAlive(), () -> output(log));
                try {
                    var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    if (response.statusCode() == 200) {
                        assertEquals("Hello from Micronaut", response.body(), output(log));
                        assertTrue(output(log).contains("__  __ _"), output(log));
                        return;
                    }
                } catch (java.io.IOException ignored) {
                    // Startup has not bound the port yet.
                }
                Thread.sleep(100);
            }
            fail("No successful response from " + mode + ":\n" + output(log));
        } finally {
            process.destroy();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
            }
        }
    }

    private static String output(Path log) {
        try {
            return Files.readString(log);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
