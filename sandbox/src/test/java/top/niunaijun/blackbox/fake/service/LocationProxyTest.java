package top.niunaijun.blackbox.fake.service;

import android.app.Application;
import android.location.Location;
import android.location.LocationManager;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import top.niunaijun.blackbox.core.system.location.BLocationManagerService;
import top.niunaijun.blackbox.entity.location.BLocation;
import top.niunaijun.blackbox.entity.location.BSensorConfig;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class LocationProxyTest {

    public interface ModernLocationListener {
        void onLocationChanged(List<Location> locations, Object callback);
    }

    public interface LegacyLocationListener {
        void onLocationChanged(Location location);
    }

    public interface FakeLocationCallback {
        void onLocation(Location location);
    }

    @SuppressWarnings("unused")
    public interface FakeCurrentLocationApi {
        Object getCurrentLocationAsync(String provider, Object req, FakeLocationCallback cb);
        Location getCurrentLocationLegacy(String provider);
    }

    @Test public void sensorConfigLeaseSurvivesBriefBackgroundPauses() {
        BSensorConfig cfg = new BSensorConfig(true, 165f, false, 0f);
        assertTrue(BSensorConfig.LEASE_DURATION_MS >= 30_000L);
        assertTrue(cfg.validUntilMs >= android.os.SystemClock.elapsedRealtime() + 25_000L);
    }

    @Test public void dispatchLocationSupportsModernAndLegacyListeners() {
        BLocation loc = new BLocation(31.241, 121.487);
        loc.setSpeed(3.2f);
        loc.setBearing(45f);
        loc.setAccuracy(4.5f);
        Location sysLoc = loc.convert2SystemLocation();

        AtomicReference<List<Location>> modernReceived = new AtomicReference<>();
        ModernLocationListener modern = (locations, cb) -> modernReceived.set(locations);
        assertTrue(BLocationManagerService.dispatchLocation(modern, sysLoc));
        assertNotNull(modernReceived.get());
        assertEquals(1, modernReceived.get().size());
        assertEquals(31.241, modernReceived.get().get(0).getLatitude(), 1e-6);

        AtomicReference<Location> legacyReceived = new AtomicReference<>();
        LegacyLocationListener legacy = legacyReceived::set;
        assertTrue(BLocationManagerService.dispatchLocation(legacy, sysLoc));
        assertNotNull(legacyReceived.get());
        assertEquals(121.487, legacyReceived.get().getLongitude(), 1e-6);
    }

    @Test public void sameCoordinatesDetectsMovingRouteUpdates() {
        BLocation a = new BLocation(31.240, 121.486);
        a.setSpeed(3.0f);
        a.setBearing(90f);
        BLocation same = new BLocation(31.240, 121.486);
        same.setSpeed(3.0f);
        same.setBearing(90f);
        BLocation moved = new BLocation(31.2401, 121.486);
        moved.setSpeed(3.0f);
        moved.setBearing(90f);

        assertTrue(BLocationManagerService.sameCoordinates(a, same));
        assertFalse(BLocationManagerService.sameCoordinates(a, moved));
    }

    @Test public void deliverCurrentLocationHandlesAsyncCallbackAndLegacyReturnType() throws Exception {
        BLocation fake = new BLocation(31.245, 121.490);
        Location sysLoc = ILocationManagerProxy.toLocationForProvider(fake, new Object[]{LocationManager.NETWORK_PROVIDER});
        assertEquals(LocationManager.NETWORK_PROVIDER, sysLoc.getProvider());

        AtomicReference<Location> delivered = new AtomicReference<>();
        FakeLocationCallback cb = delivered::set;
        Method asyncMethod = FakeCurrentLocationApi.class.getMethod("getCurrentLocationAsync", String.class, Object.class, FakeLocationCallback.class);
        Object signal = ILocationManagerProxy.deliverCurrentLocation(asyncMethod, new Object[]{LocationManager.NETWORK_PROVIDER, null, cb}, sysLoc);
        assertNull(signal);
        assertNotNull(delivered.get());
        assertEquals(31.245, delivered.get().getLatitude(), 1e-6);

        Method legacyMethod = FakeCurrentLocationApi.class.getMethod("getCurrentLocationLegacy", String.class);
        Object returned = ILocationManagerProxy.deliverCurrentLocation(legacyMethod, new Object[]{LocationManager.GPS_PROVIDER}, sysLoc);
        assertSame(sysLoc, returned);
    }

    @Test public void fakeProvidersSupportGpsNetworkAndFused() {
        assertTrue(ILocationManagerProxy.isSupportedFakeProvider(LocationManager.GPS_PROVIDER));
        assertTrue(ILocationManagerProxy.isSupportedFakeProvider(LocationManager.NETWORK_PROVIDER));
        assertTrue(ILocationManagerProxy.isSupportedFakeProvider(LocationManager.FUSED_PROVIDER));
        assertFalse(ILocationManagerProxy.isSupportedFakeProvider("passive"));
    }
}
