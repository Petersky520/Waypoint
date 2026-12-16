package dev.waypoint.mock;

import android.Manifest;
import android.app.Application;
import android.location.Location;
import android.location.LocationManager;
import android.os.Looper;
import android.os.SystemClock;
import java.time.Duration;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class DeviceLocationTest {
    private Application app;
    private LocationManager manager;
    private DeviceLocation reading;
    private Location result;
    private String error;
    private int calls;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        manager = app.getSystemService(LocationManager.class);
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION);
        shadowOf(manager).setLocationEnabled(true);
        shadowOf(manager).setProviderEnabled("gps",true);
        shadowOf(manager).setProviderEnabled("network",true);
        reading = new DeviceLocation(app, (fix,reason) -> { calls++; result=fix; error=reason; });
    }

    private Location fix(float accuracy) {
        Location l = new Location("gps");
        l.setLatitude(31.2389);
        l.setLongitude(121.4854);
        l.setAccuracy(accuracy);
        l.setTime(System.currentTimeMillis());
        l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        return l;
    }

    private void idle(long seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds));
    }

    @Test public void ignoresStaleAndMockThenReturnsOneAccurateFix() {
        reading.start();
        Location old = fix(5);
        old.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos()-31_000_000_000L);
        reading.onLocationChanged(old);
        Location mock = fix(1);
        mock.setMock(true);
        reading.onLocationChanged(mock);
        assertEquals(0,calls);
        shadowOf(manager).simulateLocation(fix(8));
        idle(1);
        assertEquals("",error);
        assertEquals(31.2389,result.getLatitude(),1e-7);
        assertEquals(8,result.getAccuracy(),0);
        assertTrue(shadowOf(manager).getLocationUpdateListeners().isEmpty());
        idle(25);
        assertEquals(1,calls);
    }

    @Test public void approximatePermissionUsesNetwork() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        reading.start();
        assertTrue(shadowOf(manager).getLocationUpdateListeners("gps").isEmpty());
        Location l = fix(1500);
        l.setProvider("network");
        shadowOf(manager).simulateLocation(l);
        idle(1);
        assertNotNull(result);
        assertEquals(1500,result.getAccuracy(),0);
    }

    @Test public void takesBestAvailableAccuracyAfterBriefWait() {
        reading.start();
        reading.onLocationChanged(fix(800));
        reading.onLocationChanged(fix(100));
        reading.onLocationChanged(fix(200));
        assertNull(result);
        idle(5);
        assertEquals(100,result.getAccuracy(),0);
    }

    @Test public void permissionDenied() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION);
        reading.start();
        assertEquals("denied",error);
        assertTrue(shadowOf(manager).getLocationUpdateListeners().isEmpty());
    }

    @Test public void disabled() {
        shadowOf(manager).setLocationEnabled(false);
        reading.start();
        assertEquals("disabled",error);
    }

    @Test public void timeoutRemovesListeners() {
        reading.start();
        idle(21);
        assertEquals("timeout",error);
        assertTrue(shadowOf(manager).getLocationUpdateListeners().isEmpty());
    }

    @Test public void cancelDiscardsDelayedResult() {
        reading.start();
        reading.onLocationChanged(fix(800));
        reading.cancel();
        reading.onLocationChanged(fix(5));
        idle(21);
        assertEquals(0,calls);
        assertTrue(shadowOf(manager).getLocationUpdateListeners().isEmpty());
    }
}
