package com.genymobile.scrcpy;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageItemInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

/** Send installed application labels in batches without putting the package list in an ADB OPEN packet. */
public final class AppLabelTool {
    private AppLabelTool() {
    }

    public static void main(String... args) {
        try {
            prepareMainLooper();
            Workarounds.apply();
            PackageManager pm = FakeContext.get().getPackageManager();
            try (PrintStream out = new PrintStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out)), false, "UTF-8")) {
                collect(pm, out);
            }
        } catch (Exception | LinkageError | AssertionError ignored) {
            // The controller can still show its cached labels and package identifiers.
        } finally {
            System.exit(0);
        }
    }

    private static void collect(PackageManager pm, PrintStream out) {
        long deadline = SystemClock.elapsedRealtime() + 12000;
        Set<String> sent = new HashSet<>();
        try {
            for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.GET_DISABLED_COMPONENTS)) {
                if (SystemClock.elapsedRealtime() >= deadline) break;
                try {
                    emit(out, sent, app, app.loadLabel(pm));
                } catch (RuntimeException ignored) {
                    // A missing resource in one APK must not suppress the other labels.
                }
            }
        } catch (RuntimeException ignored) {
            // Some Android builds restrict package enumeration but permit launcher queries.
        }
        out.flush();
        if (SystemClock.elapsedRealtime() >= deadline) return;
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo activity : pm.queryIntentActivities(launcher, PackageManager.GET_DISABLED_COMPONENTS)) {
            if (SystemClock.elapsedRealtime() >= deadline) break;
            if (activity.activityInfo == null || sent.contains(activity.activityInfo.packageName)) continue;
            try {
                emit(out, sent, activity.activityInfo, activity.loadLabel(pm));
            } catch (RuntimeException ignored) {
                // Leave unavailable entries to the controller's fallback.
            }
        }
    }

    private static void emit(PrintStream out, Set<String> sent, PackageItemInfo item, CharSequence text) {
        if (text == null) return;
        String pkg = item.packageName;
        String label = text.toString().replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
        // Android may return the Java class name when a label resource is missing.
        // Keep this package eligible for the launcher lookup in that case.
        if (label.isEmpty() || label.equals(pkg) || label.equals(item.name) || !sent.add(pkg)) return;
        out.println("EASYLABEL\t" + pkg + "\t" + label);
        if (sent.size() % 32 == 0) out.flush();
    }

    private static void prepareMainLooper() {
        if (Looper.getMainLooper() != null) return;
        if (Looper.myLooper() == null) Looper.prepare();
        synchronized (Looper.class) {
            try {
                Field field = Looper.class.getDeclaredField("sMainLooper");
                field.setAccessible(true);
                field.set(null, Looper.myLooper());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }
}
