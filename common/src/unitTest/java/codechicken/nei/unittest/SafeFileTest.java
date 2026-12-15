package codechicken.nei.unittest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import codechicken.nei.SafeFile;

/** Saves of NEI's own files: replaced in one step, the last good file kept as .bak, queued saves merged. */
final class SafeFileTest {

    private SafeFileTest() {}

    static void run(Check c) {
        try {
            runIn(c);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void runIn(Check c) throws IOException {
        final Path dir = Files.createTempDirectory("nei-safefile");
        try {
            writesAndReads(c, dir);
            keepsLastGoodFile(c, dir);
            emptyFileReadsBackup(c, dir);
            missingFile(c, dir);
            queuedSaves(c, dir);
            backupOfUnreadable(c, dir);
        } finally {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path p : files.toList()) Files.deleteIfExists(p);
            }
            Files.deleteIfExists(dir);
        }
    }

    private static void writesAndReads(Check c, Path dir) throws IOException {
        final Path f = dir.resolve("a.txt");
        SafeFile.write(f, List.of("one", "two"));
        c.eq("write: lines read back", List.of("one", "two"), SafeFile.readLines(f));
        c.isFalse("write: no .tmp left", Files.exists(dir.resolve("a.txt.tmp")));
        c.isFalse("write: no .bak after the first save", Files.exists(dir.resolve("a.txt.bak")));
    }

    private static void keepsLastGoodFile(Check c, Path dir) throws IOException {
        final Path f = dir.resolve("b.txt");
        SafeFile.write(f, List.of("old"));
        SafeFile.write(f, List.of("new"));
        c.eq("bak: file has the new lines", List.of("new"), Files.readAllLines(f, StandardCharsets.UTF_8));
        c.eq("bak: .bak has the old lines", List.of("old"), SafeFile.readBackup(f));
    }

    /** What a save cut off by a crash used to leave: an empty file. The .bak is read instead and survives the next save. */
    private static void emptyFileReadsBackup(Check c, Path dir) throws IOException {
        final Path f = dir.resolve("c.txt");
        SafeFile.write(f, List.of("good"));
        SafeFile.write(f, List.of("good", "more"));
        Files.write(f, new byte[0]);
        c.eq("empty: read from .bak", List.of("good"), SafeFile.readLines(f));
        SafeFile.write(f, List.of("next"));
        c.eq("empty: an empty file doesn't replace .bak", List.of("good"), SafeFile.readBackup(f));
    }

    private static void missingFile(Check c, Path dir) throws IOException {
        final Path f = dir.resolve("missing.txt");
        c.isFalse("missing: not there", SafeFile.exists(f));
        c.eq("missing: no lines", List.of(), SafeFile.readLines(f));
    }

    private static void queuedSaves(Check c, Path dir) throws IOException {
        final Path f = dir.resolve("d.txt");
        SafeFile.writeLater(f, List.of("first"));
        SafeFile.writeLater(f, List.of("second"));
        c.isTrue("queued: counts as there", SafeFile.exists(f));
        c.eq("queued: read sees the newest save", List.of("second"), SafeFile.readLines(f));
        SafeFile.flush();
        c.eq("queued: flush writes the newest save", List.of("second"), Files.readAllLines(f, StandardCharsets.UTF_8));
        c.eq("queued: merged saves write once (no .bak)", null, SafeFile.readBackup(f));
    }

    private static void backupOfUnreadable(Check c, Path dir) throws IOException {
        final Path f = dir.resolve("e.txt");
        SafeFile.write(f, List.of("keep me"));
        final Path first = SafeFile.backupUnreadable(f);
        final Path second = SafeFile.backupUnreadable(f);
        c.isTrue("unreadable: copy made", first != null && Files.exists(first));
        c.isTrue("unreadable: name as in GTNH", first != null && first.getFileName().toString().startsWith("e.txt.backup-"));
        c.isTrue("unreadable: a second copy doesn't overwrite the first", second != null && !second.equals(first));
        c.eq("unreadable: same lines", List.of("keep me"), Files.readAllLines(first, StandardCharsets.UTF_8));
        c.eq("unreadable: nothing to copy", null, SafeFile.backupUnreadable(dir.resolve("none.txt")));
    }
}
