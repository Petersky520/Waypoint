package dev.waypoint.mock;

import android.app.AlertDialog;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Looper;
import android.widget.EditText;
import android.widget.ListView;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class AppCatalogTest {
    private final Context context = RuntimeEnvironment.getApplication();

    private ResolveInfo app(String pkg,String label,int flags) {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = pkg;
        info.nonLocalizedLabel = label;
        info.flags = flags;
        info.uid = android.os.Process.myUid();
        ResolveInfo entry = new ResolveInfo();
        entry.activityInfo = new ActivityInfo();
        entry.activityInfo.applicationInfo = info;
        entry.activityInfo.packageName = pkg;
        entry.activityInfo.exported = true;
        entry.activityInfo.name = pkg + ".Home";
        return entry;
    }

    @Test public void excludesOtherUserDisabledHiddenAndSelf() {
        var other = app("other.profile","其他用户",0);
        other.activityInfo.applicationInfo.uid = 1010021;
        var hidden = app("hidden.app","隐藏",0);
        hidden.activityInfo.exported = false;
        var disabled = app("disabled.app","已停用",0);
        disabled.activityInfo.enabled = false;
        var self = app(context.getPackageName(),"迹点",0);
        var inactive = app("suspended.app","已暂停",ApplicationInfo.FLAG_SUSPENDED);
        assertTrue(AppCatalog.combine(context,Arrays.asList(other,hidden,disabled,self,inactive),
            Collections.emptyList()).isEmpty());
    }

    @Test public void recognizesUpdatedSystemPackagesAndAllowsSearch() {
        var record = app("test.camera","相机",ApplicationInfo.FLAG_UPDATED_SYSTEM_APP);
        var results = AppCatalog.combine(context,Arrays.asList(record,record),Collections.emptyList());
        assertEquals(1,results.size());
        var camera = results.get(0);
        assertTrue(camera.matches(R.id.apps_system,"相机"));
        assertTrue(camera.matches(R.id.apps_all," CAMera "));
        assertFalse(camera.matches(R.id.apps_user,""));
        assertFalse(camera.matches(R.id.apps_compatible,""));
        assertNull(camera.share(Uri.parse("content://dev.waypoint.mock.session/123")));
        assertEquals(Intent.ACTION_MAIN,camera.open().getAction());
        assertNull(camera.open().getData());
        assertEquals(0,camera.open().getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    @Test public void mergesEntrypointsAndSharesOnlyWithExplicitReceiver() {
        var main = app("test.runner","路线接收",0);
        var target = app("test.runner","路线接收",0);
        target.activityInfo.name = "test.runner.Receive";
        var results = AppCatalog.combine(context,Collections.singletonList(main),Arrays.asList(target,target));
        assertEquals(1,results.size());
        var runner = results.get(0);
        assertTrue(runner.matches(R.id.apps_user,""));
        assertTrue(runner.matches(R.id.apps_compatible,"接收"));
        assertEquals("test.runner.Home",runner.open().getComponent().getClassName());
        assertNull(runner.share(null));
        Uri uri = Uri.parse("content://dev.waypoint.mock.session/test");
        Intent share = runner.share(uri);
        assertEquals("test.runner.Receive",share.getComponent().getClassName());
        assertEquals(ImportActivity.ACTION,share.getAction());
        assertEquals(uri,share.getData());
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,share.getFlags());
        var only = AppCatalog.combine(context,Collections.emptyList(),Collections.singletonList(target)).get(0);
        assertNull(only.open());
        assertNotNull(only.share(uri));
    }

    private void seed() {
        var pm = shadowOf(context.getPackageManager());
        pm.addResolveInfoForIntent(AppCatalog.launcherQuery(),app("test.camera","相机",ApplicationInfo.FLAG_SYSTEM));
        pm.addResolveInfoForIntent(AppCatalog.launcherQuery(),app("test.walk","步行",0));
        pm.addResolveInfoForIntent(AppCatalog.receiverQuery(),app("test.walk","步行",0));
    }

    private ListView waitForApps(AppsActivity activity) throws InterruptedException {
        ListView list = activity.findViewById(R.id.apps_list);
        for (int i=0;list.getCount()<2 && i<250;i++) {
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertEquals(2,list.getCount());
        return list;
    }

    @Test public void nativeListFiltersAndOpensWithoutSharing() throws Exception {
        seed();
        var screen = Robolectric.buildActivity(AppsActivity.class).setup();
        try {
            AppsActivity activity = screen.get();
            ListView list = waitForApps(activity);
            activity.findViewById(R.id.apps_compatible).performClick();
            assertEquals(1,list.getCount());
            EditText search = activity.findViewById(R.id.apps_search);
            search.setText("camera");
            assertEquals(0,list.getCount());
            activity.findViewById(R.id.apps_system).performClick();
            assertEquals(1,list.getCount());
            list.performItemClick(list.getAdapter().getView(0,null,list),0,0);
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            assertFalse(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isShown());
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            Intent launch = shadowOf(activity).getNextStartedActivity();
            assertEquals("test.camera",launch.getComponent().getPackageName());
            assertNull(launch.getData());
        } finally {
            screen.pause().stop().destroy();
        }
    }

    @Test public void positiveConfirmationGrantsReadOnlyCurrentSession() throws Exception {
        seed();
        Intent input = new Intent().putExtra("plan",
            "{\"points\":[[31,121]],\"sandbox\":true,\"speed\":5,\"cadence\":120}");
        var service = Robolectric.buildService(MockService.class,input).create().startCommand(0,1);
        try (var screen = Robolectric.buildActivity(AppsActivity.class).setup()) {
            AppsActivity activity = screen.get();
            ListView list = waitForApps(activity);
            activity.findViewById(R.id.apps_compatible).performClick();
            list.performItemClick(list.getAdapter().getView(0,null,list),0,0);
            assertNull(shadowOf(activity).getNextStartedActivity());
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            Intent shared = shadowOf(activity).getNextStartedActivity();
            assertNotNull(shared);
            assertEquals("test.walk",shared.getComponent().getPackageName());
            assertEquals(MockService.session(),shared.getData());
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,shared.getFlags());
        } finally {
            service.destroy();
        }
    }

    @Test public void expiredSharePromptCannotShareData() throws Exception {
        seed();
        Intent input = new Intent().putExtra("plan",
            "{\"points\":[[31,121]],\"sandbox\":true,\"speed\":5,\"cadence\":0}");
        var service = Robolectric.buildService(MockService.class,input).create().startCommand(0,1);
        var screen = Robolectric.buildActivity(AppsActivity.class).setup();
        try {
            AppsActivity activity = screen.get();
            ListView list = waitForApps(activity);
            activity.findViewById(R.id.apps_compatible).performClick();
            list.performItemClick(list.getAdapter().getView(0,null,list),0,0);
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            assertNull(shadowOf(activity).getNextStartedActivity());
            MockService.control(service.get(),"stop","");
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertNull(shadowOf(activity).getNextStartedActivity());
        } finally {
            screen.pause().stop().destroy();
            service.destroy();
        }
    }
}
