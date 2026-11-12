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

    private static final String SCRIPT =
            "echo \"--- $(date) replug (uid=$(id -u)) ---\" >> " + LOG + " 2>&1; "
            + "PT=/sys/class/typec/port0/port_type; "
            + "if [ ! -e $PT ]; then echo \"no $PT\" >> " + LOG + "; exit 1; fi; "
            + "echo \"before: $(cat $PT)\" >> " + LOG + "; "
            + "echo source > $PT 2>>" + LOG + "; sleep 2; "
            + "echo dual > $PT 2>>" + LOG + "; sleep 2; "
            + "i=0; while [ $i -lt 5 ]; do case \"$(cat $PT)\" in *\"[dual]\"*) break;; esac; "
            + "echo dual > $PT 2>>" + LOG + "; i=$((i+1)); sleep 1; done; "
            + "echo \"after: $(cat $PT)\" >> " + LOG + "; echo ok";

    private DpReplug() { }

    /** Blocking. Returns false when root is unavailable or the guest times out. */
    static boolean run() {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"su", "-c", SCRIPT});
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(process.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) out.append(line);
            if (!process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) return false;
            return process.exitValue() == 0 && out.toString().trim().equals("ok");
        } catch (Exception error) {
            return false;
        } finally {
            if (process != null) process.destroy();
        }
    }
}
