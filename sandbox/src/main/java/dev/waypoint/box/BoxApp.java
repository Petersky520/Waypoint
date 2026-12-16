package dev.waypoint.box;

import android.app.Application;
import android.content.Context;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;

public final class BoxApp extends Application {
    static boolean ready;
    static boolean isBoxProcess(String pkg, String process) {
        return process != null && (process.equals(pkg + ":sandbox") || process.equals(pkg + ":black")
                || (process.startsWith(pkg + ":p") && process.substring(pkg.length()+2).matches("[0-9]+")));
    }

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        final String id = base.getPackageName();
        // Keep the map, WebView, and GPS service out of the virtual runtime.
        if (!isBoxProcess(id, Application.getProcessName())) return;
        try {
            BlackBoxCore.get().doAttachBaseContext(base, new ClientConfiguration() {
                @Override public String getHostPackageName() { return id; }
                @Override public boolean isEnableDaemonService() { return false; }
            });
            ready = true;
        } catch (RuntimeException | LinkageError e) { ready = false; }
    }

    @Override public void onCreate() {
        super.onCreate();
        if (ready) {
            try { BlackBoxCore.get().doCreate(); }
            catch (RuntimeException | LinkageError e) { ready = false; }
        }
    }
}
