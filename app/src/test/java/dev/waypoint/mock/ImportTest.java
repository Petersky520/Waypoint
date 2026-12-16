package dev.waypoint.mock;

import android.content.*;
import android.net.Uri;
import java.io.File;
import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import android.view.ViewGroup;
import android.provider.Settings;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class ImportTest {
    @org.junit.Before public void attachProviderToFreshCache() {
        // Robolectric changes the cache directory between tests in the same process.
        Context app = RuntimeEnvironment.getApplication();
        var provider = app.getPackageManager().resolveContentProvider("dev.waypoint.mock.imports",
            android.content.pm.PackageManager.GET_META_DATA);
        new androidx.core.content.FileProvider().attachInfo(app,provider);
    }

    @Test public void pickerIsExplicitlyLimitedToApks() {
        var screen = Robolectric.buildActivity(ImportActivity.class).setup();
        Intent picker = shadowOf(screen.get()).getNextStartedActivity();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,picker.getAction());
        assertEquals(ImportActivity.APK,picker.getType());
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE));
        screen.pause().stop().destroy();
    }

    @Test public void installationIsReadOnlyAndScopedToImportCache() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File dir = new File(app.getCacheDir(),"imports");
        dir.mkdirs();
        File apk = File.createTempFile("package", ".apk",dir);
        Intent install = ImportActivity.installIntent(app, apk);
        assertEquals(Intent.ACTION_INSTALL_PACKAGE,install.getAction());
        assertEquals("content",install.getData().getScheme());
        assertEquals("dev.waypoint.mock.imports",install.getData().getAuthority());
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,install.getFlags());
        assertTrue(install.getBooleanExtra(Intent.EXTRA_RETURN_RESULT,false));
        assertThrows(IllegalArgumentException.class,()->ImportActivity.installIntent(app,
            new File(app.getCacheDir(),"other.apk")));
    }

    private LinearLayout content(ImportActivity activity) {
        ViewGroup root = activity.findViewById(android.R.id.content);
        return (LinearLayout)((ScrollView)root.getChildAt(0)).getChildAt(0);
    }

    private Bundle reviewState() throws Exception {
        File dir = new File(RuntimeEnvironment.getApplication().getCacheDir(),"imports");
        dir.mkdirs();
        Bundle state = new Bundle();
        state.putString("file",File.createTempFile("review-", ".apk",dir).getName());
        state.putString("pkg","dev.waypoint.receiver");
        state.putString("summary","dev.waypoint.receiver");
        return state;
    }

    @Test public void deniedInstallationRequiresAnotherClickAfterSettings() throws Exception {
        var screen = Robolectric.buildActivity(ImportActivity.class).setup(reviewState());
        var activity = screen.get();
        var os = shadowOf(activity);
        var button = (Button)content(activity).getChildAt(3);
        shadowOf(activity.getPackageManager()).setCanRequestPackageInstalls(false);
        button.performClick();
        Intent grant = os.getNextStartedActivity();
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,grant.getAction());
        shadowOf(activity.getPackageManager()).setCanRequestPackageInstalls(true);
        os.receiveResult(grant,Activity.RESULT_OK,null);
        assertNull(os.getNextStartedActivity());
        button.performClick();
        Intent install = os.getNextStartedActivity();
        assertEquals(Intent.ACTION_INSTALL_PACKAGE, install.getAction());
        os.receiveResult(install,Activity.RESULT_OK,null);
        assertEquals(activity.getString(R.string.incompatible),((TextView)content(activity).getChildAt(2)).getText());
        assertNull(os.getNextStartedActivity());
        screen.pause().stop().destroy();
    }

    @Test public void compatibleApkRequiresExplicitSharing() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        Intent probe = ImportActivity.receiverIntent("dev.waypoint.receiver",
            Uri.parse("content://dev.waypoint.mock.session/check"));
        android.content.pm.ResolveInfo match = new android.content.pm.ResolveInfo();
        match.activityInfo = new android.content.pm.ActivityInfo();
        match.activityInfo.packageName = "dev.waypoint.receiver";
        match.activityInfo.name = "dev.waypoint.receiver.ReceiverActivity";
        match.activityInfo.exported = true;
        match.activityInfo.applicationInfo = new android.content.pm.ApplicationInfo();
        match.activityInfo.applicationInfo.packageName = match.activityInfo.packageName;
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(probe,match);
        Bundle state = reviewState();
        state.putBoolean("installed",true);
        var screen = Robolectric.buildActivity(ImportActivity.class).setup(state);
        var activity = screen.get();
        assertEquals(activity.getString(R.string.compatible),((TextView)content(activity).getChildAt(2)).getText());
        assertNull(shadowOf(activity).getNextStartedActivity());
        screen.pause().stop().destroy();
    }

    @Test public void missingCacheDoesNotOpenInstaller() throws Exception {
        Bundle state = reviewState();
        state.putString("file","already-deleted.apk");
        var screen = Robolectric.buildActivity(ImportActivity.class).setup(state);
        var activity = screen.get();
        ((Button)content(activity).getChildAt(3)).performClick();
        assertEquals(activity.getString(R.string.cleared),((TextView)content(activity).getChildAt(2)).getText());
        assertNull(shadowOf(activity).getNextStartedActivity());
        screen.pause().stop().destroy();
    }

    @Test public void sandboxIntentIsRestrictedToSelectedPackage() {
        Uri session=Uri.parse("content://dev.waypoint.mock.session/sample");
        Intent launch = ImportActivity.receiverIntent("dev.waypoint.receiver",session);
        assertEquals("dev.waypoint.receiver",launch.getPackage());
        assertEquals("dev.waypoint.mock.SANDBOX",launch.getAction());
        assertEquals(session,launch.getData());
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,launch.getFlags());
    }
}
