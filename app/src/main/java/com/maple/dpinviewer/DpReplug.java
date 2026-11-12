package com.maple.dpinviewer;

/**
 * Tear the DP link down once, the same way unplugging the cable does. Only
 * port_type is touched.
 *
 * Writing source removes the sink capability so DP alt-mode terminates; writing
 * dual back rebuilds the link and the source renegotiates the video mode.
 *
 * power_role is left alone on purpose: forcing it to source turns the tablet into
 * a power source and takes the USB data link down until the cable is unplugged by
 * hand, and writing sink back often does not stick.
 */
final class DpReplug {
    static final String LOG = "/data/local/tmp/replug.log";
    enum Result { SUCCESS, FAILED, BUSY, TIMED_OUT }
    private static final java.util.concurrent.atomic.AtomicBoolean running =
            new java.util.concurrent.atomic.AtomicBoolean();

    private static final String SCRIPT =
            "exec >> " + LOG + " 2>&1 || exit 1; "
            + "echo \"--- $(date) replug (uid=$(id -u)) ---\"; "
            + "PT=/sys/class/typec/port0/port_type; "
            + "role() { value=$(cat \"$PT\") || return 1; "
            + "case \"$value\" in \"$1\"|*\"[$1]\"*) return 0;; *) return 1;; esac; }; "
            + "role dual || exit 1; "
            + "LOCK=/data/local/tmp/dpin-replug.lock; mkdir \"$LOCK\" || exit 2; "
            + "pause() { sleep \"$1\" & sleeper=$!; wait \"$sleeper\"; status=$?; sleeper=; return $status; }; "
            + "cleanup() { result=$?; trap - EXIT HUP INT TERM; kill \"$guard\" \"$sleeper\" 2>/dev/null; "
            + "i=0; while ! role dual && [ $i -lt 5 ]; do "
            + "if printf 'dual\\n' > \"$PT\" && role dual; then break; fi; "
            + "i=$((i+1)); sleep 1; done; "
            + "if ! role dual; then result=1; fi; rmdir \"$LOCK\"; exit $result; }; "
            + "trap cleanup EXIT; trap 'exit 1' HUP INT TERM; "
            // The root shell must restore dual even if the su client or Activity disappears.
            + "parent=$$; (sleep 12; kill -TERM \"$parent\") & guard=$!; "
            + "printf 'source\\n' > \"$PT\" && role source || exit 1; pause 2; "
            + "printf 'dual\\n' > \"$PT\" || exit 1; pause 2; role dual || exit 1";

    private DpReplug() { }

    /** Blocking. Returns false when root is unavailable or the guest times out. */
    static Result run() {
        return run(new String[]{"su", "-c", SCRIPT}, 20000);
    }

    static boolean isRunning() { return running.get(); }

    static Result run(String[] command, long timeoutMillis) {
        if (!running.compareAndSet(false, true)) return Result.BUSY;
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            // Waiting before reading output keeps silent or blocked su requests bounded.
            if (!process.waitFor(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)) return Result.TIMED_OUT;
            return process.exitValue() == 0 ? Result.SUCCESS
                    : process.exitValue() == 2 ? Result.BUSY : Result.FAILED;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Result.FAILED;
        } catch (Exception error) {
            return Result.FAILED;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            running.set(false);
        }
    }
}
