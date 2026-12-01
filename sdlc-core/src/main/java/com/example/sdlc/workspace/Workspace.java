package com.example.sdlc.workspace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Isolated working copy of the target repository. Agents never touch the original: every write goes
 * into the sandbox and is journaled per stage so it can be undone (stage-level compensation) or
 * rolled back entirely. The original is only changed by a human applying the release patch.
 */
public final class Workspace {

    private static final Set<String> SKIP_DIRS = Set.of("target", ".git", ".idea", "node_modules", ".sdlc");

    private final Path original;
    private final Path root;
    /** stage id -> stack of (path, previous content or null when the file did not exist). */
    private final Map<String, Deque<String[]>> journal = new LinkedHashMap<>();

    private Workspace(Path original, Path root) {
        this.original = original;
        this.root = root;
    }

    public static Workspace createFrom(Path original, Path sandbox) throws IOException {
        if (!Files.isDirectory(original)) {
            throw new IOException("Target repository not found: " + original);
        }
        if (Files.exists(sandbox)) deleteRecursively(sandbox);
        copyTree(original, sandbox);
        return new Workspace(original.toAbsolutePath().normalize(), sandbox.toAbsolutePath().normalize());
    }

    /** Re-attach to an existing sandbox (resume). */
    public static Workspace attach(Path original, Path sandbox) {
        return new Workspace(original.toAbsolutePath().normalize(), sandbox.toAbsolutePath().normalize());
    }

    public Path root() {
        return root;
    }

    public Path original() {
        return original;
    }

    public synchronized boolean exists(String rel) {
        return Files.exists(resolve(rel));
    }

    public synchronized String read(String rel) {
        try {
            return Files.readString(resolve(rel), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized List<String> listFiles(String suffix) {
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(Files::isRegularFile)
                    .map(p -> root.relativize(p).toString().replace('\\', '/'))
                    .filter(p -> SKIP_DIRS.stream().noneMatch(d -> p.startsWith(d + "/")))
                    .filter(p -> suffix == null || p.endsWith(suffix))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Applies a change and journals the previous state under {@code stage}. */
    public synchronized void apply(String stage, FileChange c) {
        Path p = resolve(c.path());
        String before = Files.exists(p) ? read(c.path()) : null;
        String after = switch (c.op()) {
            case CREATE -> {
                if (before != null) throw new ChangeConflictException("File already exists: " + c.path());
                yield c.text();
            }
            case APPEND -> {
                if (before == null) throw new ChangeConflictException("Cannot append, file missing: " + c.path());
                yield before.endsWith("\n") ? before + c.text() : before + "\n" + c.text();
            }
            case REPLACE, INSERT_AFTER, INSERT_BEFORE -> {
                if (before == null) throw new ChangeConflictException("File missing: " + c.path());
                int count = occurrences(before, c.anchor());
                if (count != 1) {
                    throw new ChangeConflictException("Anchor must occur exactly once in " + c.path()
                            + " but occurred " + count + " time(s): \"" + abbreviate(c.anchor()) + "\"");
                }
                int i = before.indexOf(c.anchor());
                int end = i + c.anchor().length();
                yield switch (c.op()) {
                    case REPLACE -> before.substring(0, i) + c.text() + before.substring(end);
                    case INSERT_AFTER -> before.substring(0, end) + c.text() + before.substring(end);
                    default -> before.substring(0, i) + c.text() + before.substring(i);
                };
            }
            case DELETE -> {
                if (before == null) throw new ChangeConflictException("Cannot delete, file missing: " + c.path());
                yield null;
            }
        };
        try {
            if (after == null) {
                Files.delete(p);
            } else {
                Files.createDirectories(p.getParent());
                Files.writeString(p, after, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        journal.computeIfAbsent(stage, k -> new ArrayDeque<>()).push(new String[]{c.path(), before});
    }

    /** Checks a change against the current workspace without writing (dry run). */
    public synchronized String dryRun(FileChange c) {
        boolean exists = exists(c.path());
        return switch (c.op()) {
            case CREATE -> exists ? "File already exists: " + c.path() : null;
            case APPEND, DELETE -> exists ? null : "File missing: " + c.path();
            default -> {
                if (!exists) yield "File missing: " + c.path();
                int n = occurrences(read(c.path()), c.anchor());
                yield n == 1 ? null : "Anchor occurs " + n + " time(s) in " + c.path();
            }
        };
    }

    /** Undo every write made by one stage, newest first. Returns the number of files restored. */
    public synchronized int undoStage(String stage) {
        Deque<String[]> stack = journal.remove(stage);
        if (stack == null) return 0;
        int n = 0;
        while (!stack.isEmpty()) {
            String[] entry = stack.pop();
            restore(entry[0], entry[1]);
            n++;
        }
        return n;
    }

    /** Undo all journaled writes of all stages (full rollback to the baseline). */
    public synchronized int rollbackAll() {
        List<String> stages = new ArrayList<>(journal.keySet());
        java.util.Collections.reverse(stages);
        int n = 0;
        for (String s : stages) n += undoStage(s);
        // Safety net (e.g. after a resume the in-memory journal is gone): restore anything still
        // differing from the original repository.
        for (String rel : changedFiles()) {
            restore(rel, readOrNull(original.resolve(rel)));
            n++;
        }
        return n;
    }

    /** Files written by a stage (from the undo journal). */
    public synchronized Set<String> filesWrittenBy(String stage) {
        Set<String> out = new TreeSet<>();
        Deque<String[]> stack = journal.get(stage);
        if (stack != null) stack.forEach(e -> out.add(e[0]));
        return out;
    }

    public synchronized Set<String> stagesWithWrites() {
        return new TreeSet<>(journal.keySet());
    }

    /** Files that differ from the original repository. */
    public synchronized List<String> changedFiles() {
        Set<String> all = new TreeSet<>();
        all.addAll(listFiles(null));
        try (Stream<Path> s = Files.walk(original)) {
            s.filter(Files::isRegularFile)
                    .map(p -> original.relativize(p).toString().replace('\\', '/'))
                    .filter(p -> SKIP_DIRS.stream().noneMatch(d -> p.startsWith(d + "/")))
                    .forEach(all::add);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<String> changed = new ArrayList<>();
        for (String rel : all) {
            String a = readOrNull(original.resolve(rel));
            String b = readOrNull(root.resolve(rel));
            if (a == null ? b != null : !a.equals(b)) changed.add(rel);
        }
        return changed;
    }

    public synchronized String diffAgainstOriginal() {
        StringBuilder sb = new StringBuilder();
        for (String rel : changedFiles()) {
            sb.append(UnifiedDiff.diff(rel, readOrNull(original.resolve(rel)), readOrNull(root.resolve(rel))));
        }
        return sb.toString();
    }

    /** Simulates another developer editing the code after analysis (chaos: anchor drift). */
    public synchronized void externalEdit(String rel, String from, String to) {
        String content = read(rel);
        try {
            Files.writeString(resolve(rel), content.replace(from, to), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private void restore(String rel, String content) {
        Path p = resolve(rel);
        try {
            if (content == null) Files.deleteIfExists(p);
            else Files.writeString(p, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path resolve(String rel) {
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root)) {
            throw new SecurityException("Path escapes workspace: " + rel);
        }
        return p;
    }

    private static String readOrNull(Path p) {
        try {
            return Files.exists(p) ? Files.readString(p, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null; // binary or unreadable: ignored for diffing
        }
    }

    static int occurrences(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) return 0;
        int count = 0;
        int i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            count++;
            i += needle.length();
        }
        return count;
    }

    private static String abbreviate(String s) {
        String one = s.replace("\n", "\\n");
        return one.length() > 80 ? one.substring(0, 77) + "..." : one;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(from) && SKIP_DIRS.contains(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, to.resolve(from.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static void deleteRecursively(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            for (Path x : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(x);
        }
    }

    public static final class ChangeConflictException extends RuntimeException {
        public ChangeConflictException(String m) {
            super(m);
        }
    }
}
