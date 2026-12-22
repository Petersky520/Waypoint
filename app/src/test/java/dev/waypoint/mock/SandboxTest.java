package dev.waypoint.mock;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.time.Duration;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class SandboxTest {
    @Test public void infiniteRunningSnapshotsVaryAndFreezeOnPause() throws Exception {
        String json = "{\"points\":[[31,121],[31.0001,121]],\"sandbox\":true,\"speed\":18," +
            "\"cadence\":160,\"loops\":2,\"infinite\":true,\"jitter\":true}";
        var sc = Robolectric.buildService(MockService.class,
            new Intent().putExtra("plan",json)).create().startCommand(0,1);
        try {
            JSONObject initial = new JSONObject(MockService.state());
            assertTrue(initial.getBoolean("infinite"));
            assertEquals(2,initial.getInt("loops"));
            assertEquals(22.24,initial.getDouble("lapLength"),.01);
            boolean speed=false, cadence=false, accuracy=false;
            for (int i=1; i<=30; i++) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
                JSONObject s = new JSONObject(MockService.state());
                assertFalse(s.getBoolean("arrived"));
                assertEquals(s.getDouble("distance"),
                    (s.getInt("lap")-1)*s.getDouble("lapLength")+s.getDouble("lapDistance"),1e-5);
                speed |= initial.getDouble("speedMps")!=s.getDouble("speedMps");
                cadence |= initial.getInt("cadence")!=s.getInt("cadence");
                accuracy |= initial.getDouble("accuracy")!=s.getDouble("accuracy");
            }
            assertTrue(speed && cadence && accuracy);
            MockService.control(sc.get(),"pause","");
            JSONObject paused = new JSONObject(MockService.state());
            assertTrue(paused.getBoolean("paused"));
            assertTrue(paused.getInt("lap")>2);
            assertEquals(0,paused.getDouble("speedMps"),0);
            assertEquals(0,paused.getInt("cadence"));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
            JSONObject later = new JSONObject(MockService.state());
            assertTrue(later.getLong("sampleTime")>paused.getLong("sampleTime"));
            paused.remove("sampleTime");
            later.remove("sampleTime");
            assertEquals(paused.toString(),later.toString());
        } finally {
            sc.destroy();
        }
    }

    @Test public void oneLauncherAndPrivateContainer() throws Exception {
        var ctx = org.robolectric.RuntimeEnvironment.getApplication();
        var pm = ctx.getPackageManager();
        Intent desktops = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.getPackageName());
        var activities = pm.queryIntentActivities(desktops, 0);
        assertEquals(1,activities.size());
        assertEquals(MainActivity.class.getName(),activities.get(0).activityInfo.name);
        var box = pm.getActivityInfo(new android.content.ComponentName(ctx,dev.waypoint.box.BoxActivity.class),0);
        assertFalse(box.exported);
        assertEquals(ctx.getPackageName()+":sandbox",box.processName);
        var nfc = pm.getActivityInfo(new android.content.ComponentName(ctx,dev.waypoint.box.NfcActivity.class),0);
        assertFalse(nfc.exported);
        assertEquals(ctx.getPackageName()+":sandbox",nfc.processName);
        var sync = pm.getServiceInfo(new android.content.ComponentName(ctx,dev.waypoint.box.PlaybackService.class),0);
        assertFalse(sync.exported);
        assertEquals(box.processName,sync.processName);
        assertNotEquals(box.processName,activities.get(0).activityInfo.processName);
        try (var stream=ctx.getAssets().open("test-meter.apk")) {
            assertEquals('P',stream.read());
            assertEquals('K',stream.read());
        }
    }

    @Test public void launchOffersOnlyReadAccessToCurrentSession() throws Exception {
        String json = "{\"points\":[[31,121]],\"sandbox\":true,\"speed\":5,\"cadence\":0}";
        var sc = Robolectric.buildService(MockService.class,
            new Intent().putExtra("plan", json)).create().startCommand(0,1);
        var ac = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = ac.get();
            android.view.ViewGroup content = activity.findViewById(android.R.id.content);
            android.view.ViewGroup root = (android.view.ViewGroup)content.getChildAt(0);
            android.webkit.WebView web = (android.webkit.WebView)root.getChildAt(0);
            assertEquals("https://appassets.androidplatform.net/index.html",shadowOf(web).getLastLoadedUrl());
            Object bridge = shadowOf(web).getJavascriptInterface("Waypoint");
            var command = bridge.getClass().getMethod("command",String.class,String.class);
            command.setAccessible(true);
            command.invoke(bridge, "box", "");
            Intent internal = shadowOf(activity).getNextStartedActivity();
            assertEquals(activity.getPackageName(),internal.getComponent().getPackageName());
            assertEquals("dev.waypoint.box.BoxActivity",internal.getComponent().getClassName());
            assertEquals(MockService.session(),internal.getData());
            assertEquals(0,internal.getFlags());
            command.invoke(bridge, "nfc", "");
            Intent nfc = shadowOf(activity).getNextStartedActivity();
            assertEquals(activity.getPackageName(),nfc.getComponent().getPackageName());
            assertEquals("dev.waypoint.box.NfcActivity",nfc.getComponent().getClassName());
            assertEquals(MockService.session(),nfc.getData());
            assertEquals(0,nfc.getFlags());
            command.invoke(bridge, "launch", "");
            Intent chooser = shadowOf(activity).getNextStartedActivity();
            assertEquals(Intent.ACTION_CHOOSER,chooser.getAction());
            Intent grant = chooser.getParcelableExtra(Intent.EXTRA_INTENT,Intent.class);
            assertNotNull(grant);
            assertEquals("dev.waypoint.mock.SANDBOX",grant.getAction());
            assertEquals(MockService.session(),grant.getData());
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,grant.getFlags());

            activity.getSharedPreferences("imports", 0).edit()
                .clear()
                .putString("com.example.runner", "跑步测试")
                .commit();
            var sandboxApps = bridge.getClass().getMethod("sandboxApps");
            sandboxApps.setAccessible(true);
            org.json.JSONArray apps = new org.json.JSONArray((String) sandboxApps.invoke(bridge));
            assertEquals(1, apps.length());
            assertEquals("com.example.runner", apps.getJSONObject(0).getString("pkg"));
            assertEquals("跑步测试", apps.getJSONObject(0).getString("label"));

            command.invoke(bridge, "launchSandbox", "com.example.runner");
            Intent playback = shadowOf(activity).getNextStartedService();
            assertNotNull(playback);
            assertEquals(dev.waypoint.box.PlaybackService.class.getName(), playback.getComponent().getClassName());
            assertEquals(MockService.session(), playback.getData());
            assertEquals("com.example.runner", playback.getStringExtra("pkg"));
            assertTrue(playback.getBooleanExtra("launch", true));
        } finally {
            ac.pause().stop().destroy();
            sc.destroy();
        }
    }

    @Test public void unauthorizedSystemModeDoesNotExposeASession() throws Exception {
        String json = "{\"points\":[[31,121]],\"sandbox\":false,\"speed\":5,\"cadence\":0}";
        var sc = Robolectric.buildService(MockService.class,new Intent().putExtra("plan", json)).create();
        var ops = sc.get().getSystemService(android.app.AppOpsManager.class);
        shadowOf(ops).setMode(android.app.AppOpsManager.OPSTR_MOCK_LOCATION,
            android.os.Process.myUid(), sc.get().getPackageName(), android.app.AppOpsManager.MODE_IGNORED);
        sc.startCommand(0,1);
        assertNull(MockService.session());
        assertTrue(new JSONObject(MockService.state()).has("error"));
        sc.destroy();
    }

    @Test public void sessionSharesOnlyDuringPlaybackAndFreezesOnPause() throws Exception {
        String json = "{\"points\":[[31,121],[31.01,121]],\"sandbox\":true,\"speed\":36,\"cadence\":120}";
        Intent intent = new Intent().putExtra("plan", json);
        var controller = Robolectric.buildService(MockService.class,intent).create().startCommand(0,1);
        MockService service = controller.get();
        Uri uri = MockService.session();
        assertNotNull(MockService.state(),uri);
        JSONObject initial=new JSONObject(MockService.state());
        assertEquals(10,initial.getDouble("speedMps"),.0001);
        assertEquals(0,initial.getDouble("bearing"),.0001);
        assertTrue(initial.has("sampleTime"));
        SessionProvider provider = new SessionProvider();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
        MockService.control(service,"pause","");
        String paused = MockService.state();
        try (Cursor data = provider.query(uri,null,null,null,null)) {
            assertTrue(data.moveToFirst());
            assertEquals(paused,data.getString(0));
        }
        assertEquals(6,new JSONObject(paused).getInt("steps"));
        assertEquals(30,new JSONObject(paused).getDouble("distance"),.01);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        JSONObject first = new JSONObject(paused);
        JSONObject later = new JSONObject(MockService.state());
        assertEquals(5000, later.getLong("sampleTime") - first.getLong("sampleTime"));
        first.remove("sampleTime");
        later.remove("sampleTime");
        assertEquals(first.toString(),later.toString());
        MockService.control(service,"pause","");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(8,new JSONObject(MockService.state()).getInt("steps"));
        MockService.control(service,"stop","");
        assertNull(MockService.session());
        assertThrows(SecurityException.class,()->provider.query(uri,null,null,null,null));
        controller.destroy();
    }

    @Test public void sessionProviderAdvancesRouteEvenWhenMainHandlerStalls() throws Exception {
        String json = "{\"points\":[[31.24,121.48],[31.25,121.48]],\"sandbox\":true,\"mode\":\"sandbox\",\"speed\":18,\"cadence\":160,\"loops\":2,\"infinite\":false,\"jitter\":true}";
        var controller = Robolectric.buildService(MockService.class, new Intent().putExtra("plan", json))
            .create().startCommand(0, 1);
        try {
            Uri uri = MockService.session();
            assertNotNull(uri);
            JSONObject initial = new JSONObject(MockService.state());
            long t0 = initial.getLong("sampleTime");
            double d0 = initial.getDouble("distance");

            // Simulate background OS throttling: clock jumps 15s without running MockService's Handler ticks.
            org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofSeconds(15));
            SessionProvider provider = new SessionProvider();
            try (Cursor data = provider.query(uri, null, null, null, null)) {
                assertTrue(data.moveToFirst());
                JSONObject refreshed = new JSONObject(data.getString(0));
                assertEquals(t0 + 15_000L, refreshed.getLong("sampleTime"));
                assertTrue("Route must advance on SessionProvider query", refreshed.getDouble("distance") > d0 + 40);
                assertTrue("Live coordinates must move along route", refreshed.getDouble("lat") > initial.getDouble("lat"));
                assertTrue(refreshed.getInt("steps") > 0);
            }

            // Immediate stop followed by start must not deadlock waiting for onDestroy.
            MockService.control(controller.get(), "stop", "");
            assertNull(MockService.session());
            MockService.control(controller.get(), "start", json);
            assertTrue(new JSONObject(MockService.state()).optBoolean("pending"));
        } finally {
            controller.destroy();
        }
    }
}
