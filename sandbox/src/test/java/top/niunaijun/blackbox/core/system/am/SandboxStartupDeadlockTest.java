package top.niunaijun.blackbox.core.system.am;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.utils.MethodParameterUtils;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class SandboxStartupDeadlockTest {
    private static final String HOST_PKG = "dev.waypoint.mock";
    private static final String GUEST_PKG = "com.eg.android.AlipayGphone";

    private ExecutorService executor;

    @Before
    public void setUp() {
        executor = Executors.newFixedThreadPool(4);
    }

    @After
    public void tearDown() {
        executor.shutdownNow();
    }

    @Test
    public void methodHooksStayDisabledUntilGuestAppConfigIsBound() {
        assertFalse(MethodHook.isGuestHookEnabled(true, false));
        assertFalse(MethodHook.isGuestHookEnabled(false, true));
        assertFalse(MethodHook.isGuestHookEnabled(false, false));
        assertTrue(MethodHook.isGuestHookEnabled(true, true));
    }

    @Test
    public void packageParamReplacementSkipsIpcBeforeGuestBindAndOnFastPaths() {
        AtomicInteger ipcLookups = new AtomicInteger();

        // Pre-bind in :pN: must never query :black during ActivityThread.handleBindApplication.
        assertFalse(MethodParameterUtils.shouldReplaceAppPkg(
                HOST_PKG, null, HOST_PKG, true, false,
                pkg -> {
                    ipcLookups.incrementAndGet();
                    return true;
                }));
        assertFalse(MethodParameterUtils.shouldReplaceAppPkg(
                GUEST_PKG, null, HOST_PKG, true, false,
                pkg -> {
                    ipcLookups.incrementAndGet();
                    return true;
                }));
        assertEquals(0, ipcLookups.get());

        // Bound guest process: hostPkg and "android" return false without IPC; guestPkg returns true without IPC.
        assertFalse(MethodParameterUtils.shouldReplaceAppPkg(
                HOST_PKG, GUEST_PKG, HOST_PKG, true, true,
                pkg -> {
                    ipcLookups.incrementAndGet();
                    return true;
                }));
        assertFalse(MethodParameterUtils.shouldReplaceAppPkg(
                "android", GUEST_PKG, HOST_PKG, true, true,
                pkg -> {
                    ipcLookups.incrementAndGet();
                    return true;
                }));
        assertTrue(MethodParameterUtils.shouldReplaceAppPkg(
                GUEST_PKG, GUEST_PKG, HOST_PKG, true, true,
                pkg -> {
                    ipcLookups.incrementAndGet();
                    return false;
                }));
        assertEquals(0, ipcLookups.get());

        // Other package names consult installedLookup only once guest is bound.
        assertTrue(MethodParameterUtils.shouldReplaceAppPkg(
                "com.other.installed", GUEST_PKG, HOST_PKG, true, true,
                pkg -> {
                    ipcLookups.incrementAndGet();
                    return "com.other.installed".equals(pkg);
                }));
        assertEquals(1, ipcLookups.get());
    }

    @Test
    public void startServiceReturnsImmediatelyWithoutBlockingOnSlowChildProcessBoot() throws Exception {
        CountDownLatch pushBootEntered = new CountDownLatch(1);
        CountDownLatch releasePushBoot = new CountDownLatch(1);
        CountDownLatch liteDispatched = new CountDownLatch(1);
        CountDownLatch allDispatched = new CountDownLatch(4);
        List<String> dispatchedActions = Collections.synchronizedList(new ArrayList<>());

        ActiveServices activeServices = new ActiveServices(executor) {
            @Override
            ResolveInfo resolveService(Intent intent, String resolvedType, int userId) {
                ServiceInfo info = new ServiceInfo();
                info.packageName = GUEST_PKG;
                info.name = intent.getComponent().getClassName();
                info.processName = intent.getStringExtra("target_process");
                info.applicationInfo = new ApplicationInfo();
                info.applicationInfo.packageName = GUEST_PKG;
                ResolveInfo resolveInfo = new ResolveInfo();
                resolveInfo.serviceInfo = info;
                return resolveInfo;
            }

            @Override
            ProcessRecord findProcessRecord(String packageName, String processName, int userId) {
                return null;
            }

            @Override
            ProcessRecord startProcess(String packageName, String processName, int userId, int callingPid) {
                if ((GUEST_PKG + ":push").equals(processName)) {
                    pushBootEntered.countDown();
                    try {
                        releasePushBoot.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                ApplicationInfo appInfo = new ApplicationInfo();
                appInfo.packageName = packageName;
                ProcessRecord record = new ProcessRecord(appInfo, processName);
                record.bpid = (GUEST_PKG + ":push").equals(processName) ? 3 : 4;
                return record;
            }

            @Override
            Intent createStubServiceIntent(Intent targetIntent, ServiceInfo serviceInfo,
                                           ProcessRecord processRecord, RunningServiceRecord runningServiceRecord) {
                return targetIntent;
            }

            @Override
            void dispatchStubService(Intent stubServiceIntent) {
                dispatchedActions.add(stubServiceIntent.getAction());
                if ("lite-1".equals(stubServiceIntent.getAction())) {
                    liteDispatched.countDown();
                }
                allDispatched.countDown();
            }
        };

        Intent push1 = serviceIntent("com.alipay.PushService", GUEST_PKG + ":push", "push-1");
        Intent push2 = serviceIntent("com.alipay.PushService", GUEST_PKG + ":push", "push-2");
        Intent push3 = serviceIntent("com.alipay.PushService", GUEST_PKG + ":push", "push-3");
        Intent lite1 = serviceIntent("com.alipay.LiteService", GUEST_PKG + ":lite1", "lite-1");

        // All four calls must return immediately even while :push boot is blocked.
        ComponentName c1 = activeServices.startService(push1, null, false, 0);
        ComponentName c2 = activeServices.startService(push2, null, false, 0);
        ComponentName c3 = activeServices.startService(push3, null, false, 0);
        ComponentName c4 = activeServices.startService(lite1, null, false, 0);

        assertEquals(new ComponentName(GUEST_PKG, "com.alipay.PushService"), c1);
        assertEquals(new ComponentName(GUEST_PKG, "com.alipay.PushService"), c2);
        assertEquals(new ComponentName(GUEST_PKG, "com.alipay.PushService"), c3);
        assertEquals(new ComponentName(GUEST_PKG, "com.alipay.LiteService"), c4);

        // :lite1 mini-program service must proceed in parallel without waiting for :push to finish booting.
        assertTrue(pushBootEntered.await(2, TimeUnit.SECONDS));
        assertTrue(liteDispatched.await(2, TimeUnit.SECONDS));

        // Once :push boots, all queued :push starts drain in strict FIFO order.
        releasePushBoot.countDown();
        assertTrue(allDispatched.await(5, TimeUnit.SECONDS));
        List<String> pushOrder = new ArrayList<>();
        for (String action : dispatchedActions) {
            if (action.startsWith("push-")) {
                pushOrder.add(action);
            }
        }
        assertEquals(List.of("push-1", "push-2", "push-3"), pushOrder);
    }

    private static Intent serviceIntent(String serviceClass, String processName, String action) {
        Intent intent = new Intent(action);
        intent.setComponent(new ComponentName(GUEST_PKG, serviceClass));
        intent.putExtra("target_process", processName);
        return intent;
    }
}
