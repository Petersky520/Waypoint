package dev.waypoint.mock;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.UserHandle;
import java.text.Collator;
import java.util.*;

/** Only the current user's launchable apps and explicit Waypoint receivers. */
final class AppCatalog {
    private AppCatalog() {}

    record App(String pkg, String label, boolean system, ComponentName launcher, ComponentName receiver) {
        boolean matches(int filter, String query) {
            if (filter == R.id.apps_system && !system) return false;
            if (filter == R.id.apps_user && system) return false;
            if (filter == R.id.apps_compatible && receiver == null) return false;
            String key = query.trim().toLowerCase(Locale.ROOT);
            return label.toLowerCase(Locale.ROOT).contains(key) || pkg.toLowerCase(Locale.ROOT).contains(key);
        }

        Intent open() { return launcher == null ? null : Intent.makeMainActivity(launcher); }
        Intent share(Uri session) {
            if (session == null || receiver == null) return null;
            return ImportActivity.receiverIntent(pkg,session).setComponent(receiver);
        }
    }

    static Intent launcherQuery() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    }

    static Intent receiverQuery() {
        // Never use a live session URI to enumerate apps.
        return new Intent(ImportActivity.ACTION).setData(Uri.parse("content://dev.waypoint.mock.session/check"));
    }

    static List<App> list(Context context) {
        PackageManager pm = context.getPackageManager();
        return combine(context, pm.queryIntentActivities(launcherQuery(), 0),
            pm.queryIntentActivities(receiverQuery(), PackageManager.MATCH_DEFAULT_ONLY));
    }

    static List<App> combine(Context context, List<ResolveInfo> launchers, List<ResolveInfo> receivers) {
        Map<String, App> records = new HashMap<>();
        collect(context,records,launchers,false);
        collect(context,records,receivers,true);
        List<App> result = new ArrayList<>(records.values());
        Collator order = Collator.getInstance(Locale.getDefault());
        result.sort(Comparator.comparing(App::label,order).thenComparing(App::pkg));
        return result;
    }

    private static void collect(Context context, Map<String, App> records, List<ResolveInfo> entries, boolean sandbox) {
        for (ResolveInfo info : entries) {
            if (Thread.currentThread().isInterrupted()) return;
            ActivityInfo activity = info.activityInfo;
            if (activity == null || activity.applicationInfo == null || !activity.exported || !activity.enabled) continue;
            ApplicationInfo application = activity.applicationInfo;
            if (!application.enabled || (application.flags & ApplicationInfo.FLAG_SUSPENDED) != 0) continue;
            if (!UserHandle.getUserHandleForUid(application.uid).equals(android.os.Process.myUserHandle())) continue;
            if (Build.VERSION.SDK_INT >= 30 && info.isCrossProfileIntentForwarderActivity()) continue;
            if (activity.permission != null &&
                context.checkSelfPermission(activity.permission) != PackageManager.PERMISSION_GRANTED) continue;
            String pkg = activity.packageName;
            if (pkg == null || activity.name == null || pkg.equals(context.getPackageName())) continue;
            ComponentName component = new ComponentName(pkg,activity.name);
            App existing = records.get(pkg);
            if (existing != null) {
                if (sandbox && existing.receiver == null)
                    records.put(pkg,new App(pkg,existing.label,existing.system,existing.launcher,component));
                continue;
            }
            boolean system = (application.flags & (ApplicationInfo.FLAG_SYSTEM
                | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            String label = pkg;
            try {
                CharSequence name = application.loadLabel(context.getPackageManager());
                if (name != null) label = name.toString().replaceAll("[\\p{Cntrl}\\p{Cf}]"," ").trim();
            } catch (RuntimeException ignored) { /* Package changed during the scan. */ }
            records.put(pkg,new App(pkg,label.isEmpty()?pkg:label,system,
                sandbox?null:component,sandbox?component:null));
        }
    }
}
