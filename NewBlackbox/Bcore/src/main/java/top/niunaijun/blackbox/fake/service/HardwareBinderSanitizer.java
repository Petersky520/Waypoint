package top.niunaijun.blackbox.fake.service;

import android.os.Build;
import android.os.Process;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.compat.ContextCompat;

final class HardwareBinderSanitizer {
    private HardwareBinderSanitizer() {}

    static void sanitize(Object[] args) {
        if (args == null || BlackBoxCore.getContext() == null) return;
        String host = BlackBoxCore.getHostPkg();
        String guest = BlackBoxCore.getAppPackageName();
        int hostUid = BlackBoxCore.getHostUid();
        int guestUid = BlackBoxCore.getBUid();
        int appId = BActivityThread.getBAppId();
        if (host == null || host.isEmpty()) return;

        IPackageManagerProxy.sanitizePermissionArgs(args, guest, host, guestUid, appId, hostUid);
        if (guest == null || guest.isEmpty()) {
            // Only packages installed in this virtual user qualify, never arbitrary strings.
            MethodParameterUtils.replaceAllAppPkg(args);
        }

        for (Object arg : args) {
            if (arg == null || arg instanceof String || arg instanceof Number) continue;
            String name = arg.getClass().getSimpleName();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && name.equals("AttributionSource")) {
                try {
                    ContextCompat.fixAttributionSourceState(arg, hostUid);
                } catch (Throwable ignored) {
                    // The generated reflection bridge may be unavailable.
                }
                try {
                    Object state = Reflector.with(arg).field("mAttributionSourceState").get();
                    fixState(state, guest, host, guestUid, appId, hostUid);
                } catch (Exception ignored) {}
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && name.equals("AttributionSourceState")) {
                // Newer CameraManager versions pass the parcelable state directly.
                fixState(arg, guest, host, guestUid, appId, hostUid);
            } else if (name.contains("AuthenticateOptions") || name.contains("PromptInfo")
                    || name.contains("Camera") && name.contains("Options")) {
                fixPackage(arg, "mOpPackageName", guest, host);
                fixPackage(arg, "mPackageName", guest, host);
            }
        }
    }

    private static void fixPackage(Object target, String name, String guest, String host) {
        try {
            Reflector field = Reflector.with(target).field(name);
            if (field.get() instanceof String pkg && !pkg.isEmpty() && !host.equals(pkg)
                    && (pkg.equals(guest) || BlackBoxCore.get().isInstalled(pkg, BlackBoxCore.getUserId()))) {
                field.set(host);
            }
        } catch (Exception ignored) {
            // Option fields vary by API level and vendor.
        }
    }

    private static void fixState(Object state, String guest, String host, int guestUid, int appId, int hostUid) {
        if (state == null) return;
        fixPackage(state, "packageName", guest, host);
        try {
            Reflector uid = Reflector.with(state).field("uid");
            if (uid.get() instanceof Integer value && value >= Process.FIRST_APPLICATION_UID
                    && value != hostUid && (value == guestUid || value == appId)) {
                uid.set(hostUid);
            }
        } catch (Exception ignored) {}
    }
}
