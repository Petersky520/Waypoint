package dev.waypoint.mock;

import android.Manifest;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;
import android.os.Looper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class RootModeTest {

    @After public void tearDown() {
        MockService.setRootHooksForTest(null, null);
    }

    @Test public void probeDetectsUidZeroAndRejectsNonRoot() {
        RootController granted = new RootController((cmd, timeout) ->
            new RootController.Result(0, "uid=0(root) gid=0(root)", ""));
        assertTrue(granted.hasRoot());
        assertTrue(granted.probe().granted());

        RootController denied = new RootController((cmd, timeout) ->
            new RootController.Result(1, "", "Permission denied"));
        assertFalse(denied.hasRoot());
        assertFalse(denied.probe().granted());

        RootController nonRoot = new RootController((cmd, timeout) ->
            new RootController.Result(0, "uid=2000(shell)", ""));
        assertFalse(nonRoot.hasRoot());
    }

    @Test public void grantAndRevokeMockLocationValidatePackageAndRunAppOps() {
        List<String> commands = new ArrayList<>();
        RootController controller = new RootController((cmd, timeout) -> {
            commands.add(cmd);
            return new RootController.Result(0, "", "");
        });

        assertTrue(controller.grantMockLocation("dev.waypoint.mock"));
        assertTrue(controller.revokeMockLocation("dev.waypoint.mock"));
        assertEquals(2, commands.size());
        assertTrue(commands.get(0).contains("cmd appops set dev.waypoint.mock android:mock_location allow"));
        assertTrue(commands.get(1).contains("cmd appops set dev.waypoint.mock android:mock_location default"));

        assertThrows(IllegalArgumentException.class, () -> controller.grantMockLocation("dev.waypoint;rm -rf /"));
        assertThrows(IllegalArgumentException.class, () -> controller.revokeMockLocation(""));
    }

    @Test public void resolveModeHandlesRootSandboxAndLegacyPlans() throws Exception {
        assertEquals("root", MockService.resolveMode(new JSONObject().put("mode", "root").put("sandbox", false)));
        assertEquals("root", MockService.resolveMode(new JSONObject().put("root", true).put("sandbox", false)));
        assertEquals("sandbox", MockService.resolveMode(new JSONObject().put("sandbox", true)));
        assertEquals("system", MockService.resolveMode(new JSONObject().put("sandbox", false)));
    }

    @Test public void rootModeGrantsAppOpsInjectsProvidersAndRevokesOnStop() throws Exception {
        List<String> commands = new ArrayList<>();
        RootController fakeRoot = new RootController((cmd, timeout) -> {
            commands.add(cmd);
            if ("id".equals(cmd)) return new RootController.Result(0, "uid=0(root)", "");
            return new RootController.Result(0, "", "");
        });
        MockService.setRootHooksForTest(fakeRoot, Runnable::run);
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);

        String json = "{\"points\":[[31.24,121.48],[31.25,121.48]],\"sandbox\":false,\"root\":true,\"mode\":\"root\",\"speed\":18,\"cadence\":160,\"loops\":1,\"infinite\":false,\"jitter\":true}";
        var controller = Robolectric.buildService(MockService.class, new Intent().putExtra("plan", json))
            .create().startCommand(0, 1);
        try {
            MockService service = controller.get();
            assertNull(MockService.session());
            JSONObject state = new JSONObject(MockService.state());
            assertFalse(state.has("error"));
            assertEquals("root", state.getString("mode"));
            assertTrue(state.getDouble("speedMps") > 0);
            assertTrue(state.getInt("cadence") > 0);
            assertTrue(commands.stream().anyMatch(c -> c.equals("id")));
            assertTrue(commands.stream().anyMatch(c -> c.contains("android:mock_location allow")));
            assertTrue(service.activeProviders().contains(LocationManager.GPS_PROVIDER));
            assertTrue(service.activeProviders().contains(LocationManager.NETWORK_PROVIDER));
            assertTrue(service.activeProviders().contains(LocationManager.FUSED_PROVIDER));

            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            JSONObject later = new JSONObject(MockService.state());
            assertTrue(later.getDouble("distance") > 0);
            assertEquals("root", later.getString("mode"));

            MockService.control(service, "stop", "");
            assertEquals("{}", MockService.state());
            assertTrue(service.activeProviders().isEmpty());
            assertTrue(commands.stream().anyMatch(c -> c.contains("android:mock_location default")));
        } finally {
            controller.destroy();
        }
    }

    @Test public void rootModeReportsClearErrorWhenRootIsDenied() throws Exception {
        RootController denied = new RootController((cmd, timeout) ->
            new RootController.Result(1, "", "su denied"));
        MockService.setRootHooksForTest(denied, Runnable::run);

        String json = "{\"points\":[[31.24,121.48]],\"sandbox\":false,\"root\":true,\"mode\":\"root\",\"speed\":5,\"cadence\":0}";
        var controller = Robolectric.buildService(MockService.class, new Intent().putExtra("plan", json))
            .create().startCommand(0, 1);
        try {
            assertNull(MockService.session());
            JSONObject state = new JSONObject(MockService.state());
            assertTrue(state.has("error"));
            assertTrue(state.getString("error").contains("Root"));
        } finally {
            controller.destroy();
        }
    }
}
