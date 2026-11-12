package com.maple.dpinviewer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

public final class DpReplugTest {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("silent-child")) {
            Thread.sleep(30000);
            return;
        }
        if (args.length != 2) throw new IllegalArgumentException("Pass bash executable and a test directory");
        String bash = args[0];
        Path directory = Path.of(args[1]).toAbsolutePath();
        Files.createDirectories(directory);
        Path port = directory.resolve("port"), lock = directory.resolve("lock");
        var field = DpReplug.class.getDeclaredField("SCRIPT");
        field.setAccessible(true);
        String script = ((String) field.get(null))
                .replace(DpReplug.LOG, posix(directory.resolve("replug.log")))
                .replace("/sys/class/typec/port0/port_type", posix(port))
                .replace("/data/local/tmp/dpin-replug.lock", posix(lock));
        String fast = script.replace("pause 2", "pause 0.01").replace("sleep 1;", "sleep 0.01;");

        Files.writeString(port, "[dual] source sink\n");
        expect(DpReplug.Result.SUCCESS, execute(bash, directory, fast), "normal replug");
        restored(port, lock);

        Files.writeString(port, "dual\n");
        String denySource = "cat() { value=$(command cat \"$@\") || return 1; "
                + "if [ \"$value\" = source ]; then echo invalid; else echo \"$value\"; fi; }; ";
        expect(DpReplug.Result.FAILED, execute(bash, directory, denySource + fast), "source read-back failure");
        restored(port, lock);

        Files.writeString(port, "dual\n");
        String denyDual = "printf() { if [ \"$1\" = 'dual\\n' ]; then return 1; fi; command printf \"$@\"; }; ";
        expect(DpReplug.Result.FAILED, execute(bash, directory, denyDual + fast), "dual restoration failure");
        if (Files.exists(lock)) throw new AssertionError("Failed restore left the lock behind");

        Files.writeString(port, "dual\n");
        Files.createDirectory(lock);
        expect(DpReplug.Result.BUSY, execute(bash, directory, fast), "root shell lock");
        if (!Files.readString(port).trim().equals("dual")) throw new AssertionError("Busy operation changed role");
        Files.delete(lock);

        Files.writeString(port, "dual\n");
        long start = System.nanoTime();
        expect(DpReplug.Result.FAILED, execute(bash, directory,
                script.replace("sleep 12", "sleep 1").replace("pause 2", "pause 30")), "watchdog");
        if (elapsed(start) > 5000) throw new AssertionError("Watchdog did not interrupt the shell wait");
        restored(port, lock);

        Files.delete(port);
        expect(DpReplug.Result.FAILED, execute(bash, directory, fast), "missing sysfs node");

        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String[] silent = {java, "-cp", System.getProperty("java.class.path"),
                DpReplugTest.class.getName(), "silent-child"};
        AtomicReference<DpReplug.Result> result = new AtomicReference<>();
        Thread first = new Thread(() -> result.set(DpReplug.run(silent, 500)));
        first.start();
        start = System.nanoTime();
        while (!DpReplug.isRunning() && first.isAlive() && elapsed(start) < 1000) Thread.sleep(1);
        expect(DpReplug.Result.BUSY, DpReplug.run(new String[]{"must-not-start"}, 50), "concurrent caller");
        first.join(2000);
        if (first.isAlive()) throw new AssertionError("Silent process bypassed timeout");
        expect(DpReplug.Result.TIMED_OUT, result.get(), "silent process deadline");
        if (DpReplug.isRunning()) throw new AssertionError("Timeout left the shared guard busy");
        expect(DpReplug.Result.FAILED, DpReplug.run(new String[]{"must-not-start"}, 50), "failed process start");
        if (DpReplug.isRunning()) throw new AssertionError("Spawn failure left the shared guard busy");
        System.out.println("RESULT=success");
    }

    private static DpReplug.Result execute(String bash, Path directory, String script) throws Exception {
        Path file = directory.resolve("test-replug.sh");
        Files.writeString(file, script + "\n");
        return DpReplug.run(new String[]{bash, "--noprofile", "--norc", posix(file)}, 6000);
    }

    private static void restored(Path port, Path lock) throws Exception {
        if (!Files.readString(port).trim().equals("dual") || Files.exists(lock))
            throw new AssertionError("Port or lock was not restored");
    }

    private static String posix(Path path) {
        String value = path.toString().replace('\\', '/');
        if (value.length() > 2 && value.charAt(1) == ':')
            value = "/" + Character.toLowerCase(value.charAt(0)) + value.substring(2);
        return value;
    }

    private static long elapsed(long start) { return (System.nanoTime() - start) / 1000000; }

    private static void expect(DpReplug.Result expected, DpReplug.Result actual, String scenario) {
        if (expected != actual) throw new AssertionError(scenario + ": expected=" + expected + " actual=" + actual);
    }
}
