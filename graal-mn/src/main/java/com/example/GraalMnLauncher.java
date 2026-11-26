package com.example;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.jar.Attributes;
import java.util.jar.JarFile;

/** Launches an application's main method using the libraries in this runtime. */
public final class GraalMnLauncher {
    private static final String USAGE = """
            Usage: graal-mn [options] <mainclass> [args ...]
               or: graal-mn [options] -jar <jarfile> [args ...]
            Options:
              -Dname[=value]             Set a system property
              -cp, -classpath, --class-path <classpath>
                                        Set the class path (default: CLASSPATH or .)
              -h, -help, --help          Show this help
            """;

    private GraalMnLauncher() {
    }

    public static void main(String[] args) throws Throwable {
        try {
            launch(args);
        } catch (LaunchException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static void launch(String[] args) throws Exception {
        String classPath = System.getenv("CLASSPATH");
        if (classPath == null || classPath.isBlank()) {
            classPath = ".";
        }
        int index = 0;
        while (index < args.length) {
            String option = args[index];
            if (option.equals("--help") || option.equals("-help") || option.equals("-h")) {
                System.out.print(USAGE);
                return;
            } else if (option.startsWith("-D")) {
                String property = option.substring(2);
                int equals = property.indexOf('=');
                String name = equals < 0 ? property : property.substring(0, equals);
                if (name.isEmpty()) {
                    throw new LaunchException("Empty system property name");
                }
                System.setProperty(name, equals < 0 ? "" : property.substring(equals + 1));
                index++;
            } else if (option.equals("-cp") || option.equals("-classpath") || option.equals("--class-path")) {
                if (++index == args.length) {
                    throw new LaunchException(option + " requires a value");
                }
                classPath = args[index++];
            } else if (option.startsWith("--class-path=")) {
                classPath = option.substring("--class-path=".length());
                index++;
            } else {
                break;
            }
        }
        if (index == args.length) {
            throw new LaunchException(USAGE);
        }
        String target = args[index++];
        String mainClass = target;
        if (target.equals("-jar")) {
            if (index == args.length) {
                throw new LaunchException("-jar requires a jar file");
            }
            target = args[index++];
            classPath = target;
            mainClass = jarMainClass(target);
        } else if (target.startsWith("-")) {
            throw new LaunchException("Unrecognized option: " + target);
        } else if (target.endsWith(".java")) {
            throw new LaunchException("Java source launching is not supported; compile the application first");
        }

        // Initialize the application loader only after the launch class path is set.
        System.setProperty("java.class.path", classPath);
        String[] applicationArgs = Arrays.copyOfRange(args, index, args.length);
        System.setProperty("sun.java.command", target
                + (applicationArgs.length == 0 ? "" : " " + String.join(" ", applicationArgs)));
        if (System.getProperty("java.home") == null && System.getenv("JAVA_HOME") != null) {
            System.setProperty("java.home", System.getenv("JAVA_HOME"));
        }
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        Thread.currentThread().setContextClassLoader(loader);
        Class<?> application;
        try {
            application = Class.forName(mainClass.replace('/', '.'), false, loader);
        } catch (ClassNotFoundException e) {
            throw new LaunchException("Could not find or load main class " + mainClass);
        }
        var main = application.getMethod("main", String[].class);
        if (!Modifier.isStatic(main.getModifiers()) || main.getReturnType() != void.class) {
            throw new LaunchException("Expected public static void main(String[]) in " + mainClass);
        }
        main.invoke(null, (Object) applicationArgs);
    }

    private static String jarMainClass(String path) throws LaunchException {
        try (JarFile jar = new JarFile(path)) {
            var manifest = jar.getManifest();
            String main = manifest == null ? null : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
            if (main == null || main.isBlank()) {
                throw new LaunchException("no main manifest attribute, in " + path);
            }
            return main.trim();
        } catch (IOException e) {
            throw new LaunchException("Unable to read jar file " + path + ": " + e.getMessage());
        }
    }

    private static final class LaunchException extends Exception {
        private LaunchException(String message) {
            super(message);
        }
    }
}
