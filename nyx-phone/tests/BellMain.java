package house.owl.nyx.brain;

import java.io.File;
import java.nio.file.Files;

/** Desk test for SafeFile: whatever a crash leaves behind, a whole list comes back. Run by tests/bell-desk.sh. */
public class BellMain {
    static int bad;

    static void check(String what, Object got, Object want) {
        boolean ok = String.valueOf(got).equals(String.valueOf(want));
        if (!ok) bad++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got " + got + ", wanted " + want));
    }

    public static void main(String[] a) throws Exception {
        File d = Files.createTempDirectory("nyx").toFile(), f = new File(d, "timers.json");
        SafeFile.Check whole = t -> {
            if (!t.startsWith("{") || !t.endsWith("}")) throw new Exception("torn");
        };
        check("nothing there", SafeFile.read(f, whole), null);
        SafeFile.write(f, "{1}");
        check("first save", SafeFile.read(f, whole), "{1}");
        SafeFile.write(f, "{2}");
        check("second save", SafeFile.read(f, whole), "{2}");
        Files.write(f.toPath(), "{3".getBytes());
        check("torn file: the one before", SafeFile.read(f, whole), "{1}");
        Files.write(f.toPath(), new byte[0]);
        check("empty file: the one before", SafeFile.read(f, whole), "{1}");
        Files.delete(f.toPath());
        check("gone between the two moves", SafeFile.read(f, whole), "{1}");
        SafeFile.write(f, "{4}");
        check("saves again after that", SafeFile.read(f, whole), "{4}");
        Files.write(new File(d, "timers.json.new").toPath(), "{5".getBytes());
        check("half-written new one is ignored", SafeFile.read(f, whole), "{4}");
        System.out.println(bad == 0 ? "all good" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
