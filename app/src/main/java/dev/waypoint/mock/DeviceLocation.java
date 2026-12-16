package dev.waypoint.mock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/** One foreground request, with a bounded wait for a more accurate fix. Main thread only. */
final class DeviceLocation implements LocationListener {
    interface Callback { void result(Location fix, String error); }

    private final LocationManager manager;
    private final Context context;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean active, fine, mockSeen;
    private Location best;
    private final Runnable deadline = () -> finish(best, best != null ? "" : mockSeen ? "mock" : "timeout");

    DeviceLocation(Context context, Callback callback) {
        this.context = context;
        this.manager = context.getSystemService(LocationManager.class);
        this.callback = callback;
    }

    static boolean permitted(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    void start() {
        active = true;
        if (!permitted(context)) { finish(null,"denied"); return; }
        if (manager == null) { finish(null,"unavailable"); return; }
        fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        List<String> sources = new ArrayList<>();
        if (fine) sources.add(LocationManager.GPS_PROVIDER);
        sources.add(LocationManager.NETWORK_PROVIDER);
        if (Build.VERSION.SDK_INT >= 31) sources.add(LocationManager.FUSED_PROVIDER);
        boolean registered = false;
        try {
            if (!manager.isLocationEnabled()) {
                finish(null,"disabled");
                return;
            }
            for (String source : sources) {
                try {
                    if (!manager.isProviderEnabled(source)) continue;
                    manager.requestLocationUpdates(source, 1000, 0, this, Looper.getMainLooper());
                    registered = true;
                } catch (SecurityException denied) {
                    if (!permitted(context)) throw denied;
                } catch (IllegalArgumentException ignored) { /* Optional provider unavailable. */ }
            }
        } catch (SecurityException e) { finish(null,"denied"); return; }
        if (!registered) {
            finish(null, "unavailable");
            return;
        }
        handler.postDelayed(deadline, 20_000);
    }

    @SuppressWarnings("deprecation")
    @Override public void onLocationChanged(Location fix) {
        if (!active) return;
        if (Build.VERSION.SDK_INT >= 31 ? fix.isMock() : fix.isFromMockProvider()) {
            mockSeen = true;
            return;
        }
        long age = SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos();
        if (age < 0 || age > 30_000_000_000L || !fix.hasAccuracy() ||
            !Float.isFinite(fix.getAccuracy()) || fix.getAccuracy() < 0 ||
            !(Math.abs(fix.getLatitude()) <= 90 && Math.abs(fix.getLongitude()) <= 180)) return;
        if (best == null) handler.postDelayed(deadline, 4000);
        if (best == null || fix.getAccuracy() < best.getAccuracy()) best = new Location(fix);
        if (!fine || best.getAccuracy() <= 30) finish(best,"");
    }

    private void finish(Location fix, String error) {
        if (!active) return;
        cancel();
        callback.result(fix,error);
    }

    void cancel() {
        if (!active) return;
        active = false;
        handler.removeCallbacksAndMessages(null);
        if (manager != null) {
            try { manager.removeUpdates(this); } catch (SecurityException ignored) {}
        }
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
}
