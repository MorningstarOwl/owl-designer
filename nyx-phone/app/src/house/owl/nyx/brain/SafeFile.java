package house.owl.nyx.brain;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * A small text file that a crash or a flat battery can't tear: the new one is written beside it and swapped in, and the
 * one before it stays as `.bak`. No Android in here, so it's tested on the desk (tests/bell.sh).
 */
final class SafeFile {
    private SafeFile() {}

    /** Says whether a text is whole (JSON that parses, say). */
    interface Check {
        void whole(String text) throws Exception;
    }

    static void write(File f, String text) throws IOException {
        File next = new File(f.getPath() + ".new");
        try (FileOutputStream o = new FileOutputStream(next)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (f.isFile()) Files.move(f.toPath(), bak(f).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        Files.move(next.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        // the new names too: without this, a phone that loses power a few seconds later has the old file back
        try (java.nio.channels.FileChannel d = java.nio.channels.FileChannel.open(f.getAbsoluteFile().getParentFile().toPath(), java.nio.file.StandardOpenOption.READ)) {
            d.force(true);
        } catch (IOException e) {
            // it is written all the same, only not as soon
        }
    }

    /** The file, or the one before it if that's gone or torn; null when there's neither. */
    static String read(File f, Check check) {
        for (File x : new File[]{f, bak(f)}) {
            if (!x.isFile()) continue;
            try {
                String t = new String(Files.readAllBytes(x.toPath()), StandardCharsets.UTF_8);
                check.whole(t);
                return t;
            } catch (Exception torn) {
                // try the one before
            }
        }
        return null;
    }

    static File bak(File f) {
        return new File(f.getPath() + ".bak");
    }
}
