package com.genymobile.scrcpy;

import com.genymobile.scrcpy.util.Settings;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.Locale;

/**
 * 被控端精确定位工具，通过 app_process 在设备上运行。
 * 同时请求可用的定位来源，先发送近期缓存和首个结果，再返回精度最佳的定位。
 * 输出格式：EASYLOC\tFIX\t<provider>\t<lat>\t<lon>\t<accuracy>\t<time>\t<enabledBefore>\t<gpsEnabledBefore>
 *          EASYLOC\tERROR\t<message>
 */
public final class LocationTool {

    private static final String MARKER = "EASYLOC\t";
    private static final String LOCATION_MODE = "location_mode";
    private static final String LOCATION_MODE_HIGH_ACCURACY = "3";
    private static final long GPS_GRACE_MILLIS = 1800L;
    private static final long RECENT_MILLIS = 120000L;

    private LocationTool() {
    }

    public static void main(String... args) {
        PrintStream out = null;
        try {
            // 与 Server 保持一致：先准备主 Looper，否则部分机型 Workarounds.apply() 会卡住
            prepareMainLooper();
            Workarounds.apply();
            out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");

            int timeoutSeconds = 12;
            if (args.length > 0) {
                try {
                    timeoutSeconds = Math.max(5, Math.min(Integer.parseInt(args[0]), 60));
                } catch (NumberFormatException ignored) {
                    // 使用默认超时
                }
            }

            LocationManager locationManager = (LocationManager) FakeContext.get().getSystemService(Context.LOCATION_SERVICE);
            int locationMode = getLocationMode();
            boolean enabledBefore = locationMode != 0;
            boolean gpsEnabledBefore = locationMode == 1 || locationMode == 3 || locationMode == -1;
            final PrintStream output = out;
            Location cached = getBestLastKnown(locationManager);
            if (cached != null && isRecent(cached)) {
                printLocation(out, "PREVIEW", "last_known", cached, enabledBefore, gpsEnabledBefore);
            }
            if (locationMode != 1 && locationMode != 3 && locationMode != -1) {
                try {
                    Settings.putValue(Settings.TABLE_SECURE, LOCATION_MODE, LOCATION_MODE_HIGH_ACCURACY);
                } catch (Throwable ignored) {
                    // 某些 ROM 可能拒绝写入，后面仍会尝试请求定位
                }
            }

            final long requestedAt = SystemClock.elapsedRealtimeNanos();
            final Location[] best = new Location[1];
            final boolean[] done = new boolean[1];
            final boolean[] gpsRequested = new boolean[1];
            final boolean[] firstFix = new boolean[1];
            final Looper looper = Looper.myLooper();
            final Handler handler = new Handler(looper);
            final LocationListener[] listenerRef = new LocationListener[1];
            final Runnable stop = new Runnable() {
                @Override
                public void run() {
                    if (done[0]) {
                        return;
                    }
                    done[0] = true;
                    try {
                        locationManager.removeUpdates(listenerRef[0]);
                    } catch (Throwable ignored) {
                    }
                    Looper.myLooper().quit();
                }
            };
            LocationListener listener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    if (done[0] || location == null) {
                        return;
                    }
                    // A provider can immediately replay a cached fix. Never label it live.
                    if (location.getElapsedRealtimeNanos() < requestedAt) {
                        return;
                    }
                    if (best[0] == null || isBetter(location, best[0])) {
                        best[0] = location;
                    }
                    if (isGoodEnough(best[0]) || !gpsRequested[0]) {
                        stop.run();
                    } else if (!firstFix[0]) {
                        firstFix[0] = true;
                        printLocation(output, "PREVIEW", location.getProvider(), location, enabledBefore, gpsEnabledBefore);
                        handler.postDelayed(stop, GPS_GRACE_MILLIS);
                    }
                }

                @Override
                public void onStatusChanged(String provider, int status, Bundle extras) {
                }

                @Override
                public void onProviderEnabled(String provider) {
                }

                @Override
                public void onProviderDisabled(String provider) {
                }
            };
            listenerRef[0] = listener;

            boolean anyRequested = false;
            long deadline = SystemClock.elapsedRealtime() + 1500;
            do {
                for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused"}) {
                    try {
                        if (!locationManager.isProviderEnabled(provider)) continue;
                        locationManager.requestLocationUpdates(provider, 0L, 0f, listener, looper);
                        anyRequested = true;
                        if (LocationManager.GPS_PROVIDER.equals(provider)) gpsRequested[0] = true;
                    } catch (RuntimeException ignored) {
                        // Fused and network providers are not exposed on every ROM.
                    }
                }
                if (anyRequested || enabledBefore) {
                    break;
                }
                sleep(150);
            } while (SystemClock.elapsedRealtime() < deadline);

            if (!anyRequested) {
                Location last = getBestLastKnown(locationManager);
                if (last != null) {
                    printLocation(out, "FIX", "last_known", last, enabledBefore, gpsEnabledBefore);
                } else {
                    out.println(MARKER + "ERROR\tno_provider");
                }
                return;
            }

            handler.postDelayed(stop, timeoutSeconds * 1000L);

            Looper.loop();

            Location location = best[0] != null ? best[0] : getBestLastKnown(locationManager);
            if (location != null) {
                String provider = best[0] == null ? "last_known" : location.getProvider();
                printLocation(out, "FIX", provider, location, enabledBefore, gpsEnabledBefore);
            } else {
                out.println(MARKER + "ERROR\tno_fix");
            }
        } catch (Throwable throwable) {
            if (out != null) {
                out.println(MARKER + "ERROR\t" + sanitize(throwable.getClass().getSimpleName() + ": " + throwable.getMessage()));
            }
        } finally {
            if (out != null) {
                out.flush();
            }
            System.exit(0);
        }
    }

    private static int getLocationMode() {
        try {
            String value = Settings.getValue(Settings.TABLE_SECURE, LOCATION_MODE);
            if (value == null || value.trim().isEmpty()) {
                return -1;
            }
            return Integer.parseInt(value.trim());
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static Location getBestLastKnown(LocationManager locationManager) {
        Location best = null;
        String[] providers = new String[]{
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER, "fused"
        };
        for (String provider : providers) {
            try {
                Location location = locationManager.getLastKnownLocation(provider);
                if (location != null && (best == null || isBetter(location, best))) {
                    best = location;
                }
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    private static boolean isRecent(Location location) {
        long age = SystemClock.elapsedRealtime() - location.getElapsedRealtimeNanos() / 1000000L;
        return age >= 0 && age <= RECENT_MILLIS;
    }

    private static boolean isBetter(Location candidate, Location current) {
        long delta = candidate.getElapsedRealtimeNanos() - current.getElapsedRealtimeNanos();
        if (Math.abs(delta) > 30000000000L || isRecent(candidate) != isRecent(current)) return delta > 0;
        boolean candidateHasAccuracy = candidate.hasAccuracy();
        boolean currentHasAccuracy = current.hasAccuracy();
        if (!candidateHasAccuracy) {
            return false;
        }
        if (!currentHasAccuracy) {
            return true;
        }
        if (candidate.getAccuracy() != current.getAccuracy()) {
            return candidate.getAccuracy() < current.getAccuracy();
        }
        // 精度相同时优先 GPS
        return !LocationManager.GPS_PROVIDER.equals(current.getProvider())
            && LocationManager.GPS_PROVIDER.equals(candidate.getProvider());
    }

    // 已拿到可用的高精度结果时提前结束，避免每次都要等满超时时间
    private static boolean isGoodEnough(Location location) {
        return location.hasAccuracy() && location.getAccuracy() <= 30f;
    }

    private static void printLocation(PrintStream out, String kind, String provider, Location location, boolean enabledBefore, boolean gpsEnabledBefore) {
        out.println(MARKER + kind + "\t" + sanitize(provider) + "\t"
            + String.format(Locale.US, "%.7f", location.getLatitude()) + "\t"
            + String.format(Locale.US, "%.7f", location.getLongitude()) + "\t"
            + String.format(Locale.US, "%.1f", location.hasAccuracy() ? location.getAccuracy() : -1f) + "\t"
            + location.getTime() + "\t"
            + enabledBefore + "\t"
            + gpsEnabledBefore);
    }

    private static void prepareMainLooper() {
        // 与 Server.prepareMainLooper() 相同，但设置 quitAllowed=true
        Looper.prepare();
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

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }
}
