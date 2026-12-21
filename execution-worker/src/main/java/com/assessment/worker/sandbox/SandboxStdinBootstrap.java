package com.assessment.worker.sandbox;

import java.io.BufferedInputStream;
import java.io.FileDescriptor;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Trusted execution bootstrap staged read-only under {@code /sandbox-io/bootstrap} (UID/GID {@code 65533:65533})
 * and launched under the unprivileged sandbox identity {@code 65534:65534}.
 *
 * <p>Rebinds {@link System#in} to the staged per-test input file {@code /sandbox-io/in} and loads compiled
 * student {@code Main} from {@code /workspace/out} via a {@link URLClassLoader} whose parent is
 * {@link ClassLoader#getPlatformClassLoader()}, preventing student code from seeing worker classes.</p>
 *
 * <p><b>Known limitation:</b> Native or low-level code reading directly from {@link FileDescriptor#in}
 * (OS file descriptor 0) bypasses the {@link System#setIn(InputStream)} replacement and observes
 * {@code /dev/null} because {@code docker exec} runs with {@code attachStdin=false}.</p>
 */
public final class SandboxStdinBootstrap {

    static final Path DEFAULT_STDIN_FILE = Path.of("/sandbox-io/in");
    static final Path DEFAULT_CLASSES_DIR = Path.of("/workspace/out");
    static final String MAIN_CLASS_NAME = "Main";

    private SandboxStdinBootstrap() {
    }

    public static void main(String[] args) throws Throwable {
        run(DEFAULT_STDIN_FILE, DEFAULT_CLASSES_DIR, args != null ? args : new String[0]);
    }

    static void run(Path stdinFile, Path classesDir, String[] studentArgs) throws Throwable {
        Objects.requireNonNull(stdinFile, "stdinFile must not be null");
        Objects.requireNonNull(classesDir, "classesDir must not be null");
        Objects.requireNonNull(studentArgs, "studentArgs must not be null");

        if (!Files.isRegularFile(stdinFile) || Files.isSymbolicLink(stdinFile)) {
            throw new IllegalStateException("Staged stdin file is missing or invalid.");
        }

        URL classesUrl = classesDir.toUri().toURL();
        Thread currentThread = Thread.currentThread();
        ClassLoader previousTccl = currentThread.getContextClassLoader();
        try (URLClassLoader studentLoader = new URLClassLoader(
                new URL[]{classesUrl},
                ClassLoader.getPlatformClassLoader()
        );
             InputStream stagedIn = new BufferedInputStream(Files.newInputStream(stdinFile))) {
            currentThread.setContextClassLoader(studentLoader);
            System.setIn(stagedIn);
            Class<?> mainClass = Class.forName(MAIN_CLASS_NAME, true, studentLoader);
            Method mainMethod = mainClass.getMethod("main", String[].class);
            if (!Modifier.isStatic(mainMethod.getModifiers())) {
                throw new NoSuchMethodException("Main.main(String[]) must be static");
            }
            mainMethod.setAccessible(true);
            try {
                mainMethod.invoke(null, (Object) studentArgs);
            } catch (InvocationTargetException ex) {
                Throwable target = ex.getCause();
                throw target != null ? target : ex;
            }
        } finally {
            currentThread.setContextClassLoader(previousTccl);
        }
    }
}
