package dev.waypoint.box;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import java.io.File;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.location.*;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.fake.frameworks.BLocationManager;

/** All container operations are serialized on this process' worker. Only virtual user 0 is managed. */
final class Container {
    static final Handler worker;
    static {
        HandlerThread thread = new HandlerThread("WaypointBox");
        thread.start();
        worker = new Handler(thread.getLooper());
    }
    static SharedPreferences imports(Context c) { return c.getSharedPreferences("imports", 0); }
    static boolean allowed(String pkg, int flags) {
        return pkg != null && pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
            && !pkg.equals(Frame.HOST) && !pkg.equals("dev.waypoint.box")
            && (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
    }

    static boolean eligible(Context c, String pkg) {
        if (!allowed(pkg, 0)) return false;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg,0);
            return allowed(pkg, ai.flags);
        } catch (PackageManager.NameNotFoundException absent) { return true; }
    }

    static boolean install(Context c, String pkg, String name, File apk) {
        if (!eligible(c,pkg)) return false;
        BlackBoxCore core = BlackBoxCore.get();
        if (core.isInstalled(pkg,0)) return false;
        InstallResult result = apk == null ? core.installPackageAsUser(pkg,0) : core.installPackageAsUser(apk,0);
        if (result == null || !result.success || !core.isInstalled(pkg,0)) return false;
        imports(c).edit().putString(pkg,name).apply();
        return true;
    }

    static void requireInstalled(Context c, String pkg) {
        if (!eligible(c,pkg) || !imports(c).contains(pkg) || !BlackBoxCore.get().isInstalled(pkg,0))
            throw new IllegalStateException();
    }

    static void apply(String pkg, Frame f) {
        BLocationManager manager = BLocationManager.get();
        BLocation fix = new BLocation(f.lat(), f.lon());
        fix.setSpeed(f.speed());
        fix.setBearing(f.bearing());
        fix.setAccuracy(f.accuracy());
        manager.setSensorConfig(0, pkg, new BSensorConfig(true, f.cadence(), false, 0));
        manager.setLocation(0, pkg, fix);
        manager.setPattern(0, pkg, BLocationManager.OWN_MODE);
        BLocation check = manager.getLocation(0, pkg);
        BSensorConfig sensor = manager.getSensorConfig(0, pkg);
        if (check == null || check.getLatitude() != f.lat() || check.getLongitude() != f.lon()
            || sensor == null || !sensor.stepEnabled || sensor.stepCadenceSpm != f.cadence())
            throw new IllegalStateException();
    }

    static void reset(String pkg) {
        if (!allowed(pkg,0)) return;
        try { BlackBoxCore.get().stopPackage(pkg,0); } catch (RuntimeException ignored) {}
        BLocationManager manager = BLocationManager.get();
        try { manager.setPattern(0,pkg,BLocationManager.CLOSE_MODE); } catch (RuntimeException ignored) {}
        try { manager.setSensorConfig(0,pkg,new BSensorConfig()); } catch (RuntimeException ignored) {}
        try { manager.setLocation(0,pkg,null); } catch (RuntimeException ignored) {}
    }
}
