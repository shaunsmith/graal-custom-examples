package com.example;

import com.sun.tools.javac.launcher.Fault;
import com.sun.tools.javac.launcher.SourceLauncher;
import jdk.internal.misc.MethodFinder;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** GraalVM Custom Runtime entry point for class, jar, and source launches. */
public final class GraalLauncher {
    private static final String USAGE = """
            Usage: graal [options] <mainclass> [args ...]
               or: graal [options] -jar <jarfile> [args ...]
               or: graal [options] <sourcefile.java> [args ...]
               or: graal [options] --source <version> <sourcefile> [args ...]
            Options:
              -Dname[=value]             Set a system property
              -cp, -classpath, --class-path <classpath>
                                        Set the class path (default: CLASSPATH or .)
              -h, -help, --help          Show this help
            """;

    public static void main(String[] args) throws Throwable {
        try {
            Launch launch = parse(args);
            if (launch == null) {
                System.out.print(USAGE);
                return;
            }
            // ClassLoaders must initialize after this property is set. Using
            // the system loader also supports services and manifest Class-Path.
            System.setProperty("java.class.path",
                    launch.mode() == Mode.JAR ? launch.target() : launch.classPath());
            System.setProperty("sun.java.command", launch.target()
                    + (launch.args().length == 0 ? "" : " " + String.join(" ", launch.args())));
            if (System.getProperty("java.home") == null) {
                String javaHome = System.getenv("JAVA_HOME");
                if (javaHome != null && !javaHome.isEmpty()) {
                    System.setProperty("java.home", javaHome);
                }
            }
            Thread.currentThread().setContextClassLoader(ClassLoader.getSystemClassLoader());

            if (launch.mode() == Mode.SOURCE) {
                if (launch.sourceVersion() != null) {
                    System.setProperty("jdk.internal.javac.source", launch.sourceVersion());
                }
                String[] sourceArgs = new String[launch.args().length + 1];
                sourceArgs[0] = launch.target();
                System.arraycopy(launch.args(), 0, sourceArgs, 1, launch.args().length);
                // Pass only compiler-relevant launcher options. Application
                // arguments must never be interpreted as compiler options.
                new SourceLauncher(System.err).run(
                        new String[]{"--class-path", launch.classPath()}, sourceArgs);
            } else {
                String name = launch.mode() == Mode.JAR ? mainClass(launch.target()) : launch.target();
                invokeClass(name, launch.args());
            }
        } catch (LaunchException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        } catch (Fault e) {
            // Javac's source launcher already formats compiler/launcher errors.
            System.err.println(e.getMessage());
            System.exit(1);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Launch parse(String[] args) throws LaunchException {
        String classPath = System.getenv("CLASSPATH");
        if (classPath == null || classPath.isEmpty()) {
            classPath = ".";
        }
        String sourceVersion = null;
        int index = 0;
        // Native Image option parsing is disabled so all arguments following
        // the launch target reach the application unchanged, including -D/-X.
        while (index < args.length) {
            String option = args[index];
            if (option.startsWith("-D")) {
                String property = args[index++].substring(2);
                int equals = property.indexOf('=');
                String name = equals < 0 ? property : property.substring(0, equals);
                if (name.isEmpty()) {
                    throw new LaunchException("Empty system property name");
                }
                System.setProperty(name, equals < 0 ? "" : property.substring(equals + 1));
            } else if (option.equals("-cp") || option.equals("-classpath")
                    || option.equals("--class-path") || option.equals("--source")) {
                if (++index >= args.length) {
                    throw new LaunchException(option + " requires a value\n" + USAGE);
                }
                if (option.equals("--source")) {
                    sourceVersion = args[index++];
                } else {
                    classPath = args[index++];
                }
            } else if (option.startsWith("--class-path=")) {
                classPath = option.substring("--class-path=".length());
                index++;
            } else if (option.startsWith("--source=")) {
                sourceVersion = option.substring("--source=".length());
                index++;
            } else if (option.equals("--help") || option.equals("-h") || option.equals("-help")) {
                return null;
            } else {
                break;
            }
        }
        if (index >= args.length) {
            throw new LaunchException(USAGE);
        }
        boolean jarMode = args[index].equals("-jar");
        if (jarMode && ++index >= args.length) {
            throw new LaunchException("-jar requires a jar file\n" + USAGE);
        }
        if (!jarMode && args[index].startsWith("-")) {
            throw new LaunchException("Unrecognized option: " + args[index] + "\n" + USAGE);
        }
        if (jarMode && sourceVersion != null) {
            throw new LaunchException("--source cannot be used with -jar");
        }
        String target = args[index++];
        Mode mode = jarMode ? Mode.JAR
                : sourceVersion != null || isSourceFile(target) ? Mode.SOURCE : Mode.CLASS;
        return new Launch(mode, target, classPath, sourceVersion,
                Arrays.copyOfRange(args, index, args.length));
    }

    private static boolean isSourceFile(String target) {
        if (!target.endsWith(".java")) {
            return false;
        }
        try {
            return Files.isRegularFile(Path.of(target));
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private static void invokeClass(String name, String[] args) throws Throwable {
        Class<?> entryPoint;
        try {
            entryPoint = Class.forName(name.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException e) {
            throw new LaunchException("Could not find or load main class " + name);
        }
        Method main = MethodFinder.findMainMethod(entryPoint);
        if (main == null) {
            throw new LaunchException("Main method not found in class " + name);
        }
        Object receiver = null;
        if (!Modifier.isStatic(main.getModifiers())) {
            try {
                Constructor<?> constructor = entryPoint.getDeclaredConstructor();
                constructor.setAccessible(true);
                receiver = constructor.newInstance();
            } catch (NoSuchMethodException | InstantiationException | IllegalAccessException e) {
                throw new LaunchException("Cannot instantiate main class " + name
                        + "; an accessible no-argument constructor is required");
            }
        }
        main.setAccessible(true);
        if (main.getParameterCount() == 0) {
            main.invoke(receiver);
        } else {
            main.invoke(receiver, (Object) args);
        }
    }

    private static String mainClass(String path) throws LaunchException {
        try (JarFile jar = new JarFile(path)) {
            Manifest manifest = jar.getManifest();
            String name = manifest == null ? null
                    : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
            if (name == null || name.trim().isEmpty()) {
                throw new LaunchException("no main manifest attribute, in " + path);
            }
            return name.trim().replace('/', '.');
        } catch (IOException e) {
            throw new LaunchException("Unable to read jar file " + path + ": " + e.getMessage());
        }
    }

    private enum Mode { CLASS, JAR, SOURCE }

    private record Launch(Mode mode, String target, String classPath, String sourceVersion, String[] args) {}

    private static final class LaunchException extends Exception {
        LaunchException(String message) {
            super(message);
        }
    }
}
