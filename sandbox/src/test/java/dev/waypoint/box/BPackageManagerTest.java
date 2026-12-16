package dev.waypoint.box;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;

import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.pm.IBPackageManagerService;
import top.niunaijun.blackbox.fake.frameworks.BPackageManager;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class BPackageManagerTest {
    private static final String PKG = "com.example.app";
    private static final String LAUNCHER = PKG + ".MainActivity";

    private final FakeService service = new FakeService();
    private final TestManager manager = new TestManager(service);
    private Context previousContext;

    @Before public void setUp() {
        previousContext = BlackBoxCore.getContext();
        ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", RuntimeEnvironment.getApplication());
    }

    @After public void tearDown() {
        ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", previousContext);
    }

    @Test public void coldInstallCheckFetchesService() {
        assertFalse(manager.isServiceHealthy());
        assertTrue(manager.isInstalled(PKG, 0));
        assertEquals(1, service.installChecks);
    }

    @Test public void coldLaunchResolvesLauncherActivity() {
        assertFalse(manager.isServiceHealthy());
        Intent launch = manager.getLaunchIntentForPackage(PKG, 0);

        assertNotNull(launch);
        assertEquals(Intent.ACTION_MAIN, launch.getAction());
        assertTrue(launch.hasCategory(Intent.CATEGORY_LAUNCHER));
        assertEquals(new ComponentName(PKG, LAUNCHER), launch.getComponent());
    }

    @Test public void unavailableServiceRefusesBothRequests() {
        TestManager unavailable = new TestManager(null);
        assertFalse(unavailable.isInstalled(PKG, 0));
        assertEquals(1, unavailable.lookups);
        assertNull(unavailable.getLaunchIntentForPackage(PKG, 0));
        assertEquals(2, unavailable.lookups);
    }

    @Test public void twoRemoteFailuresBlockServiceLookupUntilReset() {
        service.failInstallChecks = true;
        assertFalse(manager.isInstalled(PKG, 0));
        assertFalse(manager.isInstalled(PKG, 0));
        assertEquals(2, service.installChecks);

        service.failInstallChecks = false;
        manager.clearServiceCache();
        int lookups = manager.lookups;
        assertFalse(manager.isInstalled(PKG, 0));
        assertNull(manager.getLaunchIntentForPackage(PKG, 0));
        assertEquals(lookups, manager.lookups);

        manager.resetTransactionThrottler();
        assertTrue(manager.isInstalled(PKG, 0));
        assertNotNull(manager.getLaunchIntentForPackage(PKG, 0));
    }

    private static class TestManager extends BPackageManager {
        final IBPackageManagerService service;
        int lookups;

        TestManager(IBPackageManagerService service) {
            this.service = service;
        }

        @Override public IBPackageManagerService getService() {
            lookups++;
            // Populate the real cache only on lookup so the inherited health check sees a cold start.
            ReflectionHelpers.setField(this, "mService", service);
            return service;
        }
    }

    private static class FakeService extends IBPackageManagerService.Default {
        final IBinder binder = new Binder();
        int installChecks;
        boolean failInstallChecks;

        @Override public IBinder asBinder() {
            return binder;
        }

        @Override public boolean isInstalled(String packageName, int userId) throws RemoteException {
            installChecks++;
            if (failInstallChecks) throw new RemoteException("Package service unavailable");
            return PKG.equals(packageName) && userId == 0;
        }

        @Override public List<ResolveInfo> queryIntentActivities(Intent intent, int flags,
                                                                 String resolvedType, int userId) {
            if (userId != 0 || !PKG.equals(intent.getPackage())
                    || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
                return Collections.emptyList();
            }
            ResolveInfo result = new ResolveInfo();
            result.activityInfo = new ActivityInfo();
            result.activityInfo.packageName = PKG;
            result.activityInfo.name = LAUNCHER;
            return Collections.singletonList(result);
        }
    }
}
