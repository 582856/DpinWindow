package com.maple.dpinviewer;

public final class DiagnosticEventsTest {
    public static void main(String[] args) {
        if (DiagnosticEvents.allowed(null) || DiagnosticEvents.allowed(new String[]{"com.milink.service.fake"})
                || DiagnosticEvents.allowed(new String[]{"com.example.unrelated"}))
            throw new AssertionError("Unrelated callers accepted");
        for (String name : new String[]{"com.maple.dpinviewer", "com.milink.service", "com.miui.screenrecorder"})
            if (!DiagnosticEvents.allowed(new String[]{"unrelated", name})) throw new AssertionError("Target rejected");
        String events = "";
        for (int i = 0; i < 2000; i++) events = DiagnosticEvents.append(events,
                "event=" + i + " stage=米联版本与基础类 " + "x".repeat(80));
        if (events.length() > DiagnosticEvents.LIMIT || !events.endsWith("x".repeat(80) + "\n")
                || !events.startsWith("event=") || !events.contains("event=1999 ") || events.contains("event=0 "))
            throw new AssertionError("Rotation lost newest events or split a line");
        String huge = DiagnosticEvents.append("old\n", "x".repeat(DiagnosticEvents.LIMIT * 2));
        if (huge.length() > DiagnosticEvents.LIMIT) throw new AssertionError("Oversized single event not bounded");
        if (!DiagnosticEvents.append("old\n", "new\nstack").equals("old\nnew\nstack\n"))
            throw new AssertionError("Exception lines lost");
        System.out.println("RESULT=success");
    }
}
