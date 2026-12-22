package top.niunaijun.blackbox.fake.service;

import android.app.AppOpsManager;
import android.app.Application;
import android.content.AttributionSource;
import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.core.system.pm.IBPackageManagerService;
import top.niunaijun.blackbox.entity.AppConfig;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = {28, 29, 35})
public class CameraAndBiometricProxyTest {
    private static final String GUEST = "org.example.guest";
    private static final String HOST = "dev.waypoint.mock";
    private static final int UID = 110123;
    private static final int APP_ID = 10123;
    private Context previousContext;
    private AppConfig previousGuest;
    private ClientConfiguration previousClient;
    private int hostUid;

    @Before public void bindGuest() {
        previousContext = BlackBoxCore.getContext();
        previousGuest = BActivityThread.getAppConfig();
        previousClient = ReflectionHelpers.getField(BlackBoxCore.get(), "mClientConfiguration");
        AppConfig guest = new AppConfig();
        guest.packageName = GUEST;
        guest.buid = UID;
        ReflectionHelpers.setField(BActivityThread.currentActivityThread(), "mAppConfig", guest);
        ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", RuntimeEnvironment.getApplication());
        ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", new ClientConfiguration() {
            @Override public String getHostPackageName() { return HOST; }
        });
        hostUid = BlackBoxCore.getHostUid();
        assertNotEquals(UID, hostUid);
        assertNotEquals(APP_ID, hostUid);
    }

    @After public void restoreGuest() {
        ReflectionHelpers.setField(BActivityThread.currentActivityThread(), "mAppConfig", previousGuest);
        ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", previousClient);
        ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", previousContext);
    }

    private HardwareServiceProxy[] services(IBinder binder) {
        return new HardwareServiceProxy[] {new ICameraServiceProxy(binder),
                new IFingerprintManagerProxy(binder), new IBiometricServiceProxy(binder),
                new IAuthServiceProxy(binder), new IFaceServiceProxy(binder)};
    }

    @Test public void missingServicesSkipInjectionAndCacheReplacement() {
        for (HardwareServiceProxy service : services(null)) {
            assertNull(service.getWho());
            service.injectHook();
            service.inject(null, null);
            assertNull(service.queryLocalInterface("missing"));
        }
    }

    @Test @Config(sdk = 29)
    public void androidTenUsesBiometricAndFaceWithoutAuthService() throws Exception {
        Binder binder = new Binder();
        assertTrue(Class.forName("android.hardware.biometrics.IBiometricService")
                .isInstance(new IBiometricServiceProxy(binder).getWho()));
        assertTrue(Class.forName("android.hardware.face.IFaceService")
                .isInstance(new IFaceServiceProxy(binder).getWho()));
        IAuthServiceProxy auth = new IAuthServiceProxy(binder);
        assertNull(auth.getWho());
        auth.injectHook();
        assertNull(auth.queryLocalInterface("auth"));
    }

    @Test public void fingerprintResolvesFingerprintServiceOnOlderAndNewerAndroid() throws Exception {
        Binder binder = new Binder();
        Object service = new IFingerprintManagerProxy(binder).getWho();
        assertTrue(Class.forName("android.hardware.fingerprint.IFingerprintService").isInstance(service));
        assertSame(binder, ((IInterface) service).asBinder());
    }

    @Test @Config(sdk = 35)
    public void resolvesAllFivePlatformInterfaces() throws Exception {
        String[] names = {"ICameraService", "fingerprint.IFingerprintService", "biometrics.IBiometricService",
                "biometrics.IAuthService", "face.IFaceService"};
        HardwareServiceProxy[] services = services(new Binder());
        for (int i = 0; i < names.length; i++) {
            Class<?> type = Class.forName("android.hardware." + names[i]);
            assertTrue(names[i], type.isInstance(services[i].getWho()));
        }
        assertTrue(Class.forName("android.nfc.INfcAdapter").isInstance(new INfcAdapterProxy(new Binder()).getWho()));
    }

    public interface FakeNfcService {
        String getAdapterInfo(String pkg, int uid);
        boolean isEnabled();
        int getState();
        void setReaderMode(String pkg);
    }

    @Test public void nfcProxySanitizesPackageAndReturnsSafeDefaultsOnSecurityException() throws Throwable {
        INfcAdapterProxy nfc = new INfcAdapterProxy(new Binder());
        String[] received = new String[1];
        int[] receivedUid = new int[1];
        FakeNfcService base = new FakeNfcService() {
            @Override public String getAdapterInfo(String pkg, int uid) {
                received[0] = pkg;
                receivedUid[0] = uid;
                return "ok";
            }
            @Override public boolean isEnabled() { throw new SecurityException("nfc denied"); }
            @Override public int getState() { throw new SecurityException("nfc denied"); }
            @Override public void setReaderMode(String pkg) { throw new SecurityException("nfc denied"); }
        };
        ReflectionHelpers.setField(nfc, "mBase", base);
        assertEquals("ok", nfc.invoke(null, FakeNfcService.class.getMethod("getAdapterInfo", String.class, int.class),
                new Object[]{GUEST, UID}));
        assertEquals(HOST, received[0]);
        assertEquals(hostUid, receivedUid[0]);
        assertEquals(Boolean.FALSE, nfc.invoke(null, FakeNfcService.class.getMethod("isEnabled"), null));
        assertEquals(0, nfc.invoke(null, FakeNfcService.class.getMethod("getState"), null));
        assertNull(nfc.invoke(null, FakeNfcService.class.getMethod("setReaderMode", String.class), new Object[]{GUEST}));
    }

    @Test public void cameraForwardsOnlyGuestIdentityAndPreservesIdsAndSentinels() throws Throwable {
        ICameraServiceProxy camera = new ICameraServiceProxy(new Binder());
        ReflectionHelpers.setField(camera, "mBase", new Service());
        Method connect = Service.class.getMethod("connectDevice", String.class, String.class,
                int.class, int.class, int.class, String.class, Object.class);
        for (String id : new String[]{"0", "1", "2", "external:0"}) {
            CameraOptions options = new CameraOptions();
            Object[] args = {id, GUEST, UID, -1, 0, "tag", options};
            Object[] forwarded = (Object[]) camera.invoke(null, connect, args);
            assertArrayEquals(new Object[]{id, HOST, hostUid, -1, 0, "tag", options}, forwarded);
            assertEquals(HOST, options.mPackageName);
        }
    }

    @Test public void authenticationAndCancellationForwardHostIdentityAndKeepTokens() throws Throwable {
        Method authenticate = Service.class.getMethod("authenticate", String.class, int.class,
                IBinder.class, Object.class, long.class);
        Method cancel = Service.class.getMethod("cancelAuthentication", IBinder.class, String.class);
        Binder token = new Binder();
        for (HardwareServiceProxy service : services(new Binder())) {
            if (service instanceof ICameraServiceProxy) continue;
            ReflectionHelpers.setField(service, "mBase", new Service());
            for (int uid : new int[]{UID, APP_ID}) {
                PromptInfo options = new PromptInfo();
                Object[] args = {GUEST, uid, token, options, (long) UID};
                Object[] result = (Object[]) service.invoke(null, authenticate, args);
                assertArrayEquals(new Object[]{HOST, hostUid, token, options, (long) UID}, result);
                assertEquals(HOST, options.mOpPackageName);
                assertEquals(GUEST, options.title);
            }
            assertEquals(HOST, service.invoke(null, cancel, new Object[]{token, GUEST}));
        }
    }

    @Test @Config(sdk = 35)
    public void platformFingerprintAndFaceOptionsCarryHostPackage() throws Exception {
        for (String name : new String[]{"fingerprint.FingerprintAuthenticateOptions", "face.FaceAuthenticateOptions"}) {
            Class<?> builder = Class.forName("android.hardware." + name + "$Builder");
            Object instance = builder.getConstructor().newInstance();
            builder.getMethod("setOpPackageName", String.class).invoke(instance, GUEST);
            Object options = builder.getMethod("build").invoke(instance);
            HardwareBinderSanitizer.sanitize(new Object[]{options});
            assertEquals(HOST, options.getClass().getMethod("getOpPackageName").invoke(options));
        }
    }

    @Test @Config(sdk = 35)
    public void attributionAndCameraStateKeepTagAndCallingUidSentinel() {
        AttributionSource source = new AttributionSource.Builder(UID)
                .setPackageName(GUEST).setAttributionTag("front").build();
        AttributionSource other = new AttributionSource.Builder(UID).setPackageName(GUEST).build();
        Object state = ReflectionHelpers.getField(other, "mAttributionSourceState");
        ReflectionHelpers.setField(state, "uid", -1);
        HardwareBinderSanitizer.sanitize(new Object[]{source, state});
        assertEquals(HOST, source.getPackageName());
        assertEquals(hostUid, source.getUid());
        assertEquals("front", source.getAttributionTag());
        assertEquals(HOST, other.getPackageName());
        assertEquals(-1, other.getUid());
    }

    @Test public void missingGuestPackageOnlyReplacesInstalledPackages() {
        var manager = BlackBoxCore.getBPackageManager();
        Object previousService = ReflectionHelpers.getField(manager, "mService");
        Binder binder = new Binder();
        Object packages = Proxy.newProxyInstance(IBPackageManagerService.class.getClassLoader(),
                new Class<?>[]{IBPackageManagerService.class}, (proxy, method, args) -> {
                    if ("asBinder".equals(method.getName())) return binder;
                    if ("isInstalled".equals(method.getName())) return GUEST.equals(args[0]);
                    throw new AssertionError(method);
                });
        try {
            ReflectionHelpers.setField(manager, "mService", packages);
            BActivityThread.getAppConfig().packageName = "";
            PromptInfo options = new PromptInfo();
            CameraOptions unrelated = new CameraOptions();
            unrelated.mPackageName = "other.pkg";
            Object[] args = {"0", "1", "2", GUEST, "other.pkg", "tag", -1, 0, options, unrelated};
            HardwareBinderSanitizer.sanitize(args);
            assertArrayEquals(new Object[]{"0", "1", "2", HOST, "other.pkg", "tag", -1, 0, options, unrelated}, args);
            assertEquals(HOST, options.mOpPackageName);
            assertEquals("other.pkg", unrelated.mPackageName);
        } finally {
            ReflectionHelpers.setField(manager, "mService", previousService);
        }
    }

    @Test public void cameraAppOpsPreservePlatformDenialAndAccountForToken() throws Throwable {
        IAppOpsManagerProxy appOps = new IAppOpsManagerProxy();
        ReflectionHelpers.setField(appOps, "mBase", new Service());
        int camera = ReflectionHelpers.getStaticField(AppOpsManager.class, "OP_CAMERA");
        Method check = Service.class.getMethod("checkOperation", int.class, int.class, String.class);
        Object[] args = {camera, UID, GUEST};
        assertEquals(AppOpsManager.MODE_IGNORED, appOps.invoke(null, check, args));
        assertArrayEquals(new Object[]{camera, hostUid, HOST}, args);
        Method start = Service.class.getMethod("startOperation", IBinder.class, int.class, int.class, String.class);
        IBinder token = new Binder();
        Object[] startArgs = {token, camera, APP_ID, GUEST};
        assertThrows(SecurityException.class, () -> appOps.invoke(null, start, startArgs));
        assertArrayEquals(new Object[]{token, camera, hostUid, HOST}, startArgs);
    }

    @Test public void unrelatedArgsAndNonOptionFieldsAreUnchanged() {
        HardwareBinderSanitizer.sanitize(null);
        Object[] args = {null, -1, 0, 1000, 10124, hostUid, "other.pkg", "1", "", GUEST + ".suffix", this};
        Object[] before = args.clone();
        HardwareBinderSanitizer.sanitize(args);
        assertArrayEquals(before, args);
        assertEquals(GUEST, mPackageName);
    }

    @Test public void cacheReplacementRequiresCompatibleTypeAndPreservesLazyCameraSetup() throws Exception {
        Manager manager = new Manager();
        Binder proxy = new Binder();
        HardwareServiceProxy.replaceCachedService(manager, "mService", proxy, true);
        assertNull(manager.mService);
        HardwareServiceProxy.replaceCachedService(manager, "mService", proxy, false);
        assertSame(proxy, manager.mService);
        HardwareServiceProxy.replaceCachedService(manager, "mService", new Object(), false);
        assertSame(proxy, manager.mService);
        Binder next = new Binder();
        HardwareServiceProxy.replaceCachedService(manager, "mService", next, true);
        assertSame(next, manager.mService);
    }

    private String mPackageName = GUEST;
    private static class Manager { private IBinder mService; }
    private static class CameraOptions { private String mPackageName = GUEST; }
    private static class PromptInfo {
        private String mOpPackageName = GUEST;
        private String title = GUEST;
    }

    public static class Service {
        public int checkOperation(int op, int uid, String pkg) { return AppOpsManager.MODE_IGNORED; }

        public int startOperation(IBinder token, int op, int uid, String pkg) {
            throw new SecurityException("Camera denied");
        }

        public Object[] connectDevice(String id, String pkg, int uid, int callingUid, int user, String tag, Object options) {
            return new Object[]{id, pkg, uid, callingUid, user, tag, options};
        }

        public Object[] authenticate(String pkg, int uid, IBinder token, Object options, long operationId) {
            return new Object[]{pkg, uid, token, options, operationId};
        }

        public String cancelAuthentication(IBinder token, String pkg) { return pkg; }
    }
}
