package com.assessment.worker.sandbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SandboxStdinBootstrapTest {

    @TempDir
    Path tempDir;

    @Test
    void deliversStdinToScannerBufferedReaderReadAndReadAllBytesWithImmediateEof() throws Throwable {
        Path classesDir = compileMain("""
                import java.io.BufferedReader;
                import java.io.InputStreamReader;
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) throws Exception {
                        String mode = System.getProperty("test.stdin.mode");
                        switch (mode) {
                            case "scanner" -> {
                                Scanner sc = new Scanner(System.in);
                                while (sc.hasNextLine()) {
                                    System.out.println("line=" + sc.nextLine());
                                }
                                System.out.println("eof");
                            }
                            case "reader" -> {
                                BufferedReader br = new BufferedReader(new InputStreamReader(System.in));
                                String line;
                                while ((line = br.readLine()) != null) {
                                    System.out.println("br=" + line);
                                }
                                System.out.println("eof");
                            }
                            case "read" -> {
                                int b;
                                while ((b = System.in.read()) != -1) {
                                    System.out.print((char) b);
                                }
                                System.out.println(":eof");
                            }
                            case "readAllBytes" -> {
                                byte[] all = System.in.readAllBytes();
                                System.out.println("len=" + all.length + ":" + new String(all));
                            }
                            default -> throw new IllegalArgumentException(mode);
                        }
                    }
                }
                """);

        Path inputFile = tempDir.resolve("in");
        byte[] payload = "alpha\nbeta\n".getBytes(StandardCharsets.UTF_8);
        Files.write(inputFile, payload);

        assertEquals("line=alpha\nline=beta\neof\n",
                runCapturingStdout(inputFile, classesDir, "scanner"));
        assertEquals("br=alpha\nbr=beta\neof\n",
                runCapturingStdout(inputFile, classesDir, "reader"));
        assertEquals("alpha\nbeta\n:eof\n",
                runCapturingStdout(inputFile, classesDir, "read"));
        assertEquals("len=" + payload.length + ":alpha\nbeta\n\n",
                runCapturingStdout(inputFile, classesDir, "readAllBytes"));
    }

    @Test
    void loadsMainThroughPlatformParentClassLoaderAndUnwrapsExceptions() throws Throwable {
        Path classesDir = compileMain("""
                public class Main {
                    public static void main(String[] args) {
                        String mode = System.getProperty("test.stdin.mode");
                        if ("classloader".equals(mode)) {
                            ClassLoader cl = Main.class.getClassLoader();
                            System.out.println("parentIsPlatform=" + (cl.getParent() == ClassLoader.getPlatformClassLoader()));
                            try {
                                Class.forName("com.assessment.worker.sandbox.SandboxStdinBootstrap", true, cl);
                                System.out.println("bootstrapVisible=true");
                            } catch (ClassNotFoundException expected) {
                                System.out.println("bootstrapVisible=false");
                            }
                        } else if ("throwRuntime".equals(mode)) {
                            throw new IllegalStateException("boom-unwrapped");
                        } else if ("throwOom".equals(mode)) {
                            throw new OutOfMemoryError("Java heap space");
                        }
                    }
                }
                """);

        Path inputFile = tempDir.resolve("in");
        Files.writeString(inputFile, "x", StandardCharsets.UTF_8);

        String clOutput = runCapturingStdout(inputFile, classesDir, "classloader");
        assertTrue(clOutput.contains("parentIsPlatform=true"));
        assertTrue(clOutput.contains("bootstrapVisible=false"));

        Throwable runtimeEx = assertThrows(IllegalStateException.class,
                () -> runCapturingStdout(inputFile, classesDir, "throwRuntime"));
        assertEquals("boom-unwrapped", runtimeEx.getMessage());

        Throwable oomErr = assertThrows(OutOfMemoryError.class,
                () -> runCapturingStdout(inputFile, classesDir, "throwOom"));
        assertInstanceOf(OutOfMemoryError.class, oomErr);
        assertEquals("Java heap space", oomErr.getMessage());
    }

    @Test
    void failsWhenStagedStdinFileIsMissing() throws Exception {
        Path classesDir = compileMain("public class Main { public static void main(String[] a) {} }");
        Path missing = tempDir.resolve("does-not-exist");

        assertThrows(IllegalStateException.class,
                () -> SandboxStdinBootstrap.run(missing, classesDir, new String[0]));
    }

    @Test
    void preservesBinaryPayloadViaReadAllBytes() throws Throwable {
        Path classesDir = compileMain("""
                public class Main {
                    public static void main(String[] args) throws Exception {
                        byte[] raw = System.in.readAllBytes();
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < raw.length; i++) {
                            if (i > 0) sb.append(',');
                            sb.append(raw[i] & 0xFF);
                        }
                        System.out.println(sb);
                    }
                }
                """);
        byte[] binary = new byte[]{0, 1, 10, 13, 127, (byte) 0xFF};
        Path inputFile = tempDir.resolve("in");
        Files.write(inputFile, binary);

        assertArrayEquals("0,1,10,13,127,255\n".getBytes(StandardCharsets.UTF_8),
                runCapturingStdout(inputFile, classesDir, "binary").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void closesStudentUrlClassLoaderAfterRunCompletes() throws Throwable {
        Path classesDir = compileMain("""
                import java.net.URLClassLoader;
                public class Main {
                    public static void main(String[] args) {
                        URLClassLoader cl = (URLClassLoader) Main.class.getClassLoader();
                        System.setProperty("test.has.resource.during", String.valueOf(cl.findResource("Main.class") != null));
                        System.getProperties().put("test.loader.ref", cl);
                    }
                }
                """);
        Path inputFile = tempDir.resolve("in");
        Files.writeString(inputFile, "x", StandardCharsets.UTF_8);

        try {
            SandboxStdinBootstrap.run(inputFile, classesDir, new String[0]);
            assertEquals("true", System.getProperty("test.has.resource.during"));
            java.net.URLClassLoader closedLoader =
                    (java.net.URLClassLoader) System.getProperties().remove("test.loader.ref");
            assertNotNull(closedLoader);
            // URLClassLoader.close() closes its URLClassPath so subsequent findResource returns null.
            assertEquals(null, closedLoader.findResource("Main.class"));
        } finally {
            System.clearProperty("test.has.resource.during");
            System.getProperties().remove("test.loader.ref");
        }
    }

    private String runCapturingStdout(Path inputFile, Path classesDir, String mode) throws Throwable {
        PrintStream origOut = System.out;
        InputStream origIn = System.in;
        String origProp = System.getProperty("test.stdin.mode");
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setProperty("test.stdin.mode", mode);
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            SandboxStdinBootstrap.run(inputFile, classesDir, new String[0]);
            return captured.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        } finally {
            System.setOut(origOut);
            System.setIn(origIn);
            if (origProp == null) {
                System.clearProperty("test.stdin.mode");
            } else {
                System.setProperty("test.stdin.mode", origProp);
            }
        }
    }

    private Path compileMain(String source) throws Exception {
        Path srcDir = Files.createTempDirectory(tempDir, "src-");
        Path outDir = Files.createTempDirectory(tempDir, "out-");
        Path javaFile = srcDir.resolve("Main.java");
        Files.writeString(javaFile, source, StandardCharsets.UTF_8);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int rc = compiler.run(null, null, null, "-d", outDir.toString(), javaFile.toString());
        assertEquals(0, rc, "Test fixture compilation failed");
        return outDir;
    }
}
