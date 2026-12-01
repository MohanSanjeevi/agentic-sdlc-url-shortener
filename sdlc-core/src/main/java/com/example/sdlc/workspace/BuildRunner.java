package com.example.sdlc.workspace;

import com.sun.source.util.JavacTask;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Validation tooling:
 * <ul>
 *   <li>{@code parse}: syntax check of every Java file using the JDK compiler front-end (no dependencies needed)</li>
 *   <li>{@code maven}: real {@code mvn -B test} in the sandbox (compile + unit + integration tests)</li>
 *   <li>{@code auto}: parse, then maven when Maven is on the PATH</li>
 * </ul>
 */
public final class BuildRunner {

    public enum Mode { PARSE, MAVEN, AUTO }

    public record Result(String tool, boolean passed, List<String> errors, String outputTail) {
    }

    private BuildRunner() {
    }

    public static Result syntaxCheck(Workspace ws) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return new Result("javac-parse", false, List.of("No system Java compiler: run on a JDK, not a JRE"), "");
        }
        List<Path> files = new ArrayList<>();
        for (String rel : ws.listFiles(".java")) files.add(ws.root().resolve(rel));
        if (files.isEmpty()) return new Result("javac-parse", true, List.of(), "no java files");
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diags, Locale.ROOT, null)) {
            JavacTask task = (JavacTask) compiler.getTask(null, fm, diags, List.of("--release", "17"), null,
                    fm.getJavaFileObjectsFromPaths(files));
            task.parse();
        }
        List<String> errors = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            if (d.getKind() == Diagnostic.Kind.ERROR) {
                String src = d.getSource() == null ? "?" : ws.root().relativize(Path.of(d.getSource().toUri())).toString();
                errors.add(src + ":" + d.getLineNumber() + ": " + d.getMessage(Locale.ROOT));
            }
        }
        return new Result("javac-parse", errors.isEmpty(), errors, "parsed " + files.size() + " files");
    }

    public static boolean mavenAvailable() {
        try {
            Process p = new ProcessBuilder(mvnCommand(), "-v").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    public static Result mavenTest(Workspace ws, int timeoutMinutes) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(mvnCommand(), "-B", "-q", "test")
                .directory(ws.root().toFile())
                .redirectErrorStream(true)
                .start();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread pump = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                in.transferTo(buf);
            } catch (IOException ignored) {
                // process ended
            }
        });
        pump.start();
        boolean done = p.waitFor(timeoutMinutes, TimeUnit.MINUTES);
        if (!done) {
            p.destroyForcibly();
            return new Result("maven", false, List.of("mvn test timed out after " + timeoutMinutes + " min"), "");
        }
        pump.join(5000);
        String out = buf.toString();
        String tail = out.length() > 4000 ? out.substring(out.length() - 4000) : out;
        List<String> errors = new ArrayList<>();
        if (p.exitValue() != 0) {
            for (String line : out.split("\n")) {
                if (line.startsWith("[ERROR]") && errors.size() < 25) errors.add(line);
            }
            if (errors.isEmpty()) errors.add("mvn test exited with " + p.exitValue());
        }
        return new Result("maven", p.exitValue() == 0, errors, tail);
    }

    private static String mvnCommand() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "mvn.cmd" : "mvn";
    }
}
