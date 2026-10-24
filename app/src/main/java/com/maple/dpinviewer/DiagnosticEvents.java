package com.maple.dpinviewer;

final class DiagnosticEvents {
    static final int LIMIT = 64 * 1024;

    static boolean allowed(String[] packages) {
        if (packages == null) return false;
        for (String name : packages)
            if ("com.maple.dpinviewer".equals(name) || "com.milink.service".equals(name)
                    || "com.miui.screenrecorder".equals(name)) return true;
        return false;
    }

    static String append(String previous, String event) {
        String combined = previous + event + "\n";
        if (combined.length() <= LIMIT) return combined;
        int start = combined.length() - LIMIT;
        int newline = combined.indexOf('\n', start);
        return combined.substring(newline >= 0 && newline < combined.length() - 1 ? newline + 1 : start);
    }
}
