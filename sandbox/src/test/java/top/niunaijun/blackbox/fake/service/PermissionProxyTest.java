package top.niunaijun.blackbox.fake.service;

import android.Manifest;
import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Method;
import java.security.Provider;
import java.security.Security;
import java.util.Arrays;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.fake.hook.ProxyMethods;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = {28, 35})
public class PermissionProxyTest {
    private static final String GUEST = "org.example.guest";
    private static final String HOST = "dev.waypoint.mock";
    private static final String PERM = "android.permission.INTERNET";
    private static final String MOTION = Manifest.permission.ACTIVITY_RECOGNITION;
    private static final int GUEST_UID = 110123;
    private static final int GUEST_APP_ID = 10123;
    private static final int HOST_UID = 10456;

    @Test public void activityManagerOnlyRewritesTheThirdArgument() {
        IBinder token = new Binder();
        for (int uid : new int[] {GUEST_UID, GUEST_APP_ID}) {
            Object[] plain = {PERM, GUEST_UID, uid};
            Object[] device = {PERM, GUEST_UID, uid, GUEST_APP_ID};
            Object[] withToken = {PERM, GUEST_UID, uid, token};
            for (Object[] args : new Object[][] {plain, device, withToken}) {
                IActivityManagerProxy.sanitizePermissionUidArgs(args, GUEST_UID, GUEST_APP_ID, HOST_UID);
            }
            assertArrayEquals(new Object[] {PERM, GUEST_UID, HOST_UID}, plain);
            assertArrayEquals(new Object[] {PERM, GUEST_UID, HOST_UID, GUEST_APP_ID}, device);
            assertArrayEquals(new Object[] {PERM, GUEST_UID, HOST_UID, token}, withToken);
        }
    }

    @Test public void activityManagerPreservesUnrelatedOrMissingUids() {
        IActivityManagerProxy.sanitizePermissionUidArgs(null, GUEST_UID, GUEST_APP_ID, HOST_UID);
        for (Object[] args : new Object[][] {{PERM}, {PERM, 0, null}, {PERM, GUEST_UID, 10124, GUEST_UID}}) {
            Object[] before = args.clone();
            IActivityManagerProxy.sanitizePermissionUidArgs(args, GUEST_UID, GUEST_APP_ID, HOST_UID);
            assertArrayEquals(before, args);
        }
    }

    @Test public void deviceHookForwardsHostUidAndOriginalDeviceId() throws Throwable {
        assertArrayEquals(new String[] {"checkPermission", "checkPermissionForDevice", "checkPermissionWithToken"},
                IActivityManagerProxy.checkPermission.class.getAnnotation(ProxyMethods.class).value());
        Method method = Service.class.getMethod("checkPermissionForDevice",
                String.class, int.class, int.class, int.class);
        int uid = BActivityThread.getBUid();
        Object result = new IActivityManagerProxy.checkPermission().hook(new Service(), method,
                new Object[] {PERM, uid, uid, uid});
        assertArrayEquals(new Object[] {PERM, uid, BlackBoxCore.getHostUid(), uid}, (Object[]) result);
    }

    @Test public void permissionManagerPreservesDeviceAndUserIds() throws Exception {
        for (Object device : new Object[] {0, "virtual:1"}) {
            Method method = Service.class.getMethod("checkPermission", String.class, String.class,
                    device instanceof String ? String.class : int.class, int.class);
            Object[] args = {GUEST, PERM, device, 0};
            IPermissionManagerProxy.sanitizeArgs(method, args, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
            assertArrayEquals(new Object[] {HOST, PERM, device, 0}, args);
            Object[] other = {"other.pkg", PERM, device, 0};
            IPermissionManagerProxy.sanitizeArgs(method, other, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
            assertArrayEquals(new Object[] {"other.pkg", PERM, device, 0}, other);
        }
    }

    @Test public void permissionManagerOnlyRewritesMatchingApplicationIds() throws Exception {
        Method method = Service.class.getMethod("checkUidPermission", String.class, int.class, int.class);
        for (int uid : new int[] {GUEST_UID, GUEST_APP_ID, 0, 10124, HOST_UID}) {
            Object[] args = {PERM, uid, 0};
            IPermissionManagerProxy.sanitizeArgs(method, args, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
            int expected = uid == GUEST_UID || uid == GUEST_APP_ID ? HOST_UID : uid;
            assertArrayEquals(new Object[] {PERM, expected, 0}, args);
        }
        Object[] args = {"other.pkg", 1000, 0};
        IPermissionManagerProxy.sanitizeArgs(method, args, GUEST, HOST, 1000, 0, HOST_UID);
        assertArrayEquals(new Object[] {"other.pkg", 1000, 0}, args);
    }

    @Test public void unrelatedMethodsOnlyRewritePackageStrings() throws Exception {
        Method method = Service.class.getMethod("query", String.class, int.class);
        Object[] args = {GUEST, GUEST_UID};
        IPermissionManagerProxy.sanitizeArgs(method, args, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        assertArrayEquals(new Object[] {HOST, GUEST_UID}, args);
    }

    @Test public void packageManagerHooksForwardHostIdentity() throws Throwable {
        AppConfig guest = new AppConfig();
        guest.packageName = GUEST;
        guest.buid = GUEST_UID;
        BActivityThread thread = BActivityThread.currentActivityThread();
        AppConfig previous = BActivityThread.getAppConfig();
        ClientConfiguration config = ReflectionHelpers.getField(BlackBoxCore.get(), "mClientConfiguration");
        Context context = BlackBoxCore.getContext();
        try {
            ReflectionHelpers.setField(thread, "mAppConfig", guest);
            ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", RuntimeEnvironment.getApplication());
            ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", new ClientConfiguration() {
                @Override public String getHostPackageName() { return HOST; }
            });
            Service service = new Service();
            Method check = Service.class.getMethod("checkPermission", String.class, String.class, int.class);
            Method self = Service.class.getMethod("checkSelfPermission", String.class, String.class, int.class);
            Method byUid = Service.class.getMethod("checkUidPermission", String.class, int.class);
            Method rationale = Service.class.getMethod("shouldShowRequestPermissionRationale",
                    String.class, String.class, int.class);
            Method request = Service.class.getMethod("requestPermissions", String[].class, String.class, int.class);
            int hostUid = BlackBoxCore.getHostUid();
            assertArrayEquals(new Object[] {PERM, HOST, 0}, (Object[])
                    new IPackageManagerProxy.SimpleAudioPermissionHook().hook(service, check,
                            new Object[] {PERM, GUEST, 0}));
            assertArrayEquals(new Object[] {PERM, HOST, hostUid}, (Object[])
                    new IPackageManagerProxy.CheckSelfPermission().hook(service, self,
                            new Object[] {PERM, GUEST, GUEST_APP_ID}));
            for (int uid : new int[] {GUEST_UID, GUEST_APP_ID}) {
                assertEquals(hostUid, new IPackageManagerProxy.CheckUidPermission().hook(service, byUid,
                        new Object[] {PERM, uid}));
                assertArrayEquals(new Object[] {MOTION, HOST, hostUid}, (Object[])
                        new IPackageManagerProxy.ShouldShowRequestPermissionRationale().hook(service, rationale,
                                new Object[] {MOTION, GUEST, uid}));
                assertArrayEquals(new Object[] {new String[] {MOTION}, HOST, hostUid}, (Object[])
                        new IPackageManagerProxy.RequestPermissions().hook(service, request,
                                new Object[] {new String[] {MOTION}, GUEST, uid}));
            }
        } finally {
            ReflectionHelpers.setField(thread, "mAppConfig", previous);
            ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", config);
            ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", context);
        }
    }

    @Test public void motionGrantFlagTracksHostAndPreservesOtherFlags() {
        Application host = RuntimeEnvironment.getApplication();
        PackageInfo info = new PackageInfo();
        info.requestedPermissions = new String[] {PERM, MOTION, Manifest.permission.RECORD_AUDIO};
        int implicit = PackageInfo.REQUESTED_PERMISSION_IMPLICIT;
        int granted = PackageInfo.REQUESTED_PERMISSION_GRANTED;
        info.requestedPermissionsFlags = new int[] {implicit, implicit, 0};
        shadowOf(host).denyPermissions(MOTION);
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
        int denied = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ? implicit | granted : implicit;
        assertArrayEquals(new int[] {implicit, denied, granted}, info.requestedPermissionsFlags);
        shadowOf(host).grantPermissions(MOTION);
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
        assertArrayEquals(new int[] {implicit, implicit | granted, granted}, info.requestedPermissionsFlags);
        shadowOf(host).denyPermissions(MOTION);
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
        assertArrayEquals(new int[] {implicit, denied, granted}, info.requestedPermissionsFlags);
    }

    @Test public void hardwareGrantFlagsFollowIndividualHostGrantsAndRevocations() {
        Application host = RuntimeEnvironment.getApplication();
        PackageInfo info = new PackageInfo();
        info.requestedPermissions = new String[] {Manifest.permission.CAMERA,
                Manifest.permission.USE_BIOMETRIC, Manifest.permission.USE_FINGERPRINT};
        int implicit = PackageInfo.REQUESTED_PERMISSION_IMPLICIT;
        int granted = implicit | PackageInfo.REQUESTED_PERMISSION_GRANTED;
        info.requestedPermissionsFlags = new int[] {granted, granted, granted};
        shadowOf(host).denyPermissions(info.requestedPermissions);
        for (int i = 0; i < info.requestedPermissions.length; i++) {
            shadowOf(host).grantPermissions(info.requestedPermissions[i]);
            IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
            int[] expected = {implicit, implicit, implicit};
            expected[i] = granted;
            assertArrayEquals(expected, info.requestedPermissionsFlags);
            shadowOf(host).denyPermissions(info.requestedPermissions[i]);
            IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
            assertArrayEquals(new int[] {implicit, implicit, implicit}, info.requestedPermissionsFlags);
        }
        Arrays.fill(info.requestedPermissionsFlags, granted);
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, null);
        assertArrayEquals(new int[] {implicit, implicit, implicit}, info.requestedPermissionsFlags);
    }

    @Test public void missingOrShortPermissionFlagsAreSafe() {
        PackageInfo info = new PackageInfo();
        Application host = RuntimeEnvironment.getApplication();
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
        info.requestedPermissions = new String[] {null, MOTION};
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
        info.requestedPermissionsFlags = new int[] {0};
        IPackageManagerProxy.GetPackageInfo.syncPermissionFlags(info, host);
        assertArrayEquals(new int[] {0}, info.requestedPermissionsFlags);
    }

    @Test public void failedInstallRestoresPreviousNetworkSecurityProviderFirst() {
        Provider original = Security.getProvider("AndroidNSSP");
        int position = Arrays.asList(Security.getProviders()).indexOf(original) + 1;
        Provider previous = new Provider("AndroidNSSP", 1.0, "Test provider") {};
        try {
            Security.removeProvider("AndroidNSSP");
            Security.addProvider(previous);
            boolean[] removed = {false};
            Runnable installer = () -> {
                removed[0] = Security.getProvider("AndroidNSSP") == null;
                Security.removeProvider("AndroidNSSP");
                throw new LinkageError("Installer unavailable");
            };
            ReflectionHelpers.callStaticMethod(BActivityThread.class,
                    "installNetworkSecurityConfigProviderSafely", from(Runnable.class, installer));
            assertTrue(removed[0]);
            assertSame(previous, Security.getProviders()[0]);
        } finally {
            Security.removeProvider("AndroidNSSP");
            if (original != null) Security.insertProviderAt(original, position);
        }
    }

    public static class Service {
        public Object[] checkPermissionForDevice(String perm, int pid, int uid, int deviceId) {
            return new Object[] {perm, pid, uid, deviceId};
        }

        public void query(String pkg, int flags) {}
        public void checkPermission(String pkg, String perm, int deviceId, int userId) {}
        public void checkPermission(String pkg, String perm, String persistentDeviceId, int userId) {}
        public void checkUidPermission(String perm, int uid, int deviceId) {}

        public Object[] checkPermission(String perm, String pkg, int userId) {
            return new Object[] {perm, pkg, userId};
        }

        public Object[] checkSelfPermission(String perm, String pkg, int uid) {
            return new Object[] {perm, pkg, uid};
        }

        public int checkUidPermission(String perm, int uid) { return uid; }

        public Object[] shouldShowRequestPermissionRationale(String perm, String pkg, int uid) {
            return new Object[] {perm, pkg, uid};
        }

        public Object[] requestPermissions(String[] perms, String pkg, int uid) {
            return new Object[] {perms, pkg, uid};
        }
    }
}
