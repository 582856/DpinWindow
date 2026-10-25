package com.maple.dpinviewer;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class DiagnosticProvider extends ContentProvider {
    @Override public boolean onCreate() { return BuildConfig.DEBUG; }

    @Override public synchronized Bundle call(String method, String arg, Bundle extras) {
        if (!BuildConfig.DEBUG) throw new SecurityException("Debug build only");
        int caller = Binder.getCallingUid();
        boolean owner = caller == android.os.Process.myUid();
        if (!owner && !DiagnosticEvents.allowed(getContext().getPackageManager().getPackagesForUid(caller)))
            throw new SecurityException("Diagnostic caller rejected");
        try {
            File file = new File(getContext().getFilesDir(), "hook-diagnostics.txt");
            String previous = file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
            Bundle result = new Bundle();
            if ("append".equals(method) && extras != null) {
                String event = extras.getString("event", "");
                if (event.length() > 16000) event = event.substring(0, 16000);
                Files.write(file.toPath(), DiagnosticEvents.append(previous,
                        java.time.Instant.now() + " uid=" + caller + " " + event).getBytes(StandardCharsets.UTF_8));
            } else if ("read".equals(method) && owner) result.putString("events", previous);
            else throw new SecurityException("Diagnostic operation rejected");
            return result;
        } catch (java.io.IOException error) { throw new IllegalStateException("Diagnostic storage failed", error); }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
