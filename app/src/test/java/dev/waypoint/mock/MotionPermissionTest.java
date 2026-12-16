package dev.waypoint.mock;

import android.Manifest;
import android.content.pm.PackageManager;
import android.webkit.WebView;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MotionPermissionTest {
    private static final String MOTION = Manifest.permission.ACTIVITY_RECOGNITION;
    private static final String NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS;

    @Test public void hostDeclaresMotionPermission() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        var info = app.getPackageManager().getPackageInfo("dev.waypoint.mock", PackageManager.GET_PERMISSIONS);
        assertTrue(Arrays.asList(info.requestedPermissions).contains(MOTION));
    }

    @Test public void hostDeclaresCameraAndBiometricPermissionsAlongsideMotion() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        var info = app.getPackageManager().getPackageInfo("dev.waypoint.mock", PackageManager.GET_PERMISSIONS);
        var permissions = Arrays.asList(info.requestedPermissions);
        for (String permission : new String[]{MOTION, Manifest.permission.CAMERA,
                Manifest.permission.USE_BIOMETRIC, Manifest.permission.USE_FINGERPRINT}) {
            assertTrue(permission, permissions.contains(permission));
        }
    }

    @Test public void startRequestsBothPermissionsAndStartsServiceBeforeResult() throws Exception {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(MOTION, NOTIFICATIONS);
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();
            WebView web = ReflectionHelpers.getField(activity, "web");
            Object bridge = shadowOf(web).getJavascriptInterface("Waypoint");
            var command = bridge.getClass().getMethod("command", String.class, String.class);
            command.setAccessible(true);
            command.invoke(bridge, "start", "{}");
            var request = shadowOf(activity).getLastRequestedPermission();
            assertNotNull(request);
            assertEquals(1, request.requestCode);
            assertArrayEquals(new String[]{NOTIFICATIONS, MOTION}, request.requestedPermissions);
            var service = shadowOf(activity).getNextStartedService();
            assertEquals(MockService.class.getName(), service.getComponent().getClassName());
            assertEquals("{}", service.getStringExtra("plan"));
        }
    }

    @Test public void startRequestsOnlyMissingPermissionsSupportedByTheSdk() {
        var app = RuntimeEnvironment.getApplication();
        shadowOf(app).denyPermissions(MOTION, NOTIFICATIONS);
        assertArrayEquals(new String[0], MainActivity.missingStartPermissions(app, 28));
        assertArrayEquals(new String[]{MOTION}, MainActivity.missingStartPermissions(app, 29));
        assertArrayEquals(new String[]{MOTION}, MainActivity.missingStartPermissions(app, 32));
        assertArrayEquals(new String[]{NOTIFICATIONS, MOTION}, MainActivity.missingStartPermissions(app, 33));

        shadowOf(app).grantPermissions(MOTION);
        assertArrayEquals(new String[0], MainActivity.missingStartPermissions(app, 29));
        assertArrayEquals(new String[]{NOTIFICATIONS}, MainActivity.missingStartPermissions(app, 33));
        shadowOf(app).grantPermissions(NOTIFICATIONS);
        assertArrayEquals(new String[0], MainActivity.missingStartPermissions(app, 35));
        shadowOf(app).denyPermissions(MOTION);
        assertArrayEquals(new String[]{MOTION}, MainActivity.missingStartPermissions(app, 35));
    }
}
