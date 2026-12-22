package top.niunaijun.blackbox.core.system.am;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.IInterface;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowActivityManager;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.utils.compat.ActivityManagerCompat;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35, shadows = ActivityStackTest.TaskManagerShadow.class)
public class ActivityStackTest {
    private static final String HOST = "example.host";
    private final Intent intent = new Intent("example.LAUNCH").setClassName(HOST, "ProxyActivity")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("token", 42);
    private final Binder resultTo = new Binder();
    private final Bundle options = new Bundle();
    private final List<String> attempts = new ArrayList<>();
    private Application application;
    private Context previousContext;
    private ClientConfiguration previousConfig;
    private TaskManagerShadow manager;
    private TestStack stack;

    @Before public void setUp() {
        application = RuntimeEnvironment.getApplication();
        previousContext = BlackBoxCore.getContext();
        previousConfig = ReflectionHelpers.getField(BlackBoxCore.get(), "mClientConfiguration");
        ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", application);
        ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", new ClientConfiguration() {
            @Override public String getHostPackageName() {
                return HOST;
            }
        });
        ActivityManager ams = application.getSystemService(ActivityManager.class);
        manager = Shadow.extract(ams);
        stack = new TestStack(ams);
    }

    @After public void tearDown() {
        ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", previousConfig);
        ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", previousContext);
    }

    @Test public void movesRequestedTaskWithoutFlags() {
        stack.moveTaskToFrontSafely(51);
        assertEquals(51, manager.movedTask);
        assertEquals(0, manager.moveFlags);
    }

    @Test public void deniedReorderDoesNotAbortLaunch() {
        manager.failure = new SecurityException("REORDER_TASKS");
        stack.moveTaskToFrontSafely(73);
        assertEquals(73, manager.movedTask);
    }

    @Test public void missingActivityManagerSkipsTaskOperations() {
        ActivityStack unavailable = new ActivityStack(null);
        unavailable.moveTaskToFrontSafely(73);
        unavailable.synchronizeTasks();
    }

    @Test public void deniedRecentTasksPreservesKnownActivities() {
        manager.failure = new SecurityException("getRecentTasks");
        assertActivityStillTracked();
    }

    @Test public void nullRecentTasksPreservesKnownActivities() {
        assertActivityStillTracked();
    }

    @Test public void runtimeFailureDoesNotAbortTaskOperations() {
        manager.failure = new IllegalStateException("service unavailable");
        stack.moveTaskToFrontSafely(51);
        assertEquals(51, manager.movedTask);
        assertActivityStillTracked();
    }

    private void assertActivityStillTracked() {
        ActivityInfo info = new ActivityInfo();
        info.packageName = info.taskAffinity = HOST;
        info.name = "ProxyActivity";
        ActivityRecord record = ActivityRecord.create(intent, info, null, 0);
        stack.onActivityCreated(null, 51, resultTo, record);
        stack.synchronizeTasks();
        stack.onFinishActivity(0, resultTo);
        assertTrue(manager.queried);
        assertTrue(record.finished);
    }

    @Test @Config(sdk = {28, 29, 35})
    public void returnsPrimaryResultAndStripsOnlyDebugFlags() throws Exception {
        int sdk = RuntimeEnvironment.getApiLevel();
        String type = sdk >= 29 ? "IActivityTaskManager" : "IActivityManager";
        IInterface primary = starter(type, -7);
        if (sdk >= 29) {
            stack.taskService = primary;
        } else {
            stack.activityService = primary;
        }

        assertEquals(-7, launch(options));
        assertEquals(sdk >= 29 ? 1 : 0, stack.taskLookups);
        assertEquals(sdk >= 29 ? 0 : 1, stack.activityLookups);
        assertNull(shadowOf(application).getNextStartedActivity());
    }

    @Test public void unavailableTaskManagerTriesActivityManager() throws Exception {
        stack.activityService = starter("IActivityManager", 3);
        assertEquals(3, launch(options));
        assertEquals(1, stack.taskLookups);
        assertEquals(1, stack.activityLookups);
        assertNull(shadowOf(application).getNextStartedActivity());
    }

    @Test public void deniedStartersLaunchCopyWithOptions() throws Exception {
        stack.taskService = starter("IActivityTaskManager", null);
        stack.activityService = starter("IActivityManager", null);
        options.putString("animation", "fade");
        assertFallback(options);
        assertEquals(Arrays.asList("IActivityTaskManager", "IActivityManager"), attempts);
    }

    @Test public void unavailableServicesLaunchCopyWithoutOptions() {
        assertFallback(null);
    }

    @Test public void negativeFlagsAreClampedAndFallBackWhenExternalStartFails() throws Exception {
        Class<?> service = Class.forName("android.app.IActivityTaskManager");
        List<Integer> seenFlags = new ArrayList<>();
        stack.taskService = (IInterface) Proxy.newProxyInstance(service.getClassLoader(), new Class<?>[]{service},
                (proxy, method, args) -> {
                    seenFlags.add((Integer) args[args.length - 3]);
                    return -97;
                });
        assertEquals(0, stack.realStartActivityLocked(null, intent, null, null, null, -1, -1, null));
        assertEquals(List.of(0), seenFlags);
        assertNotNull(shadowOf(application).getNextStartedActivityForResult());
    }

    @Test public void translucentOrientationExceptionWithNullParentDoesNotCrash() {
        android.app.Activity activity = new android.app.Activity() {
            @Override public void setRequestedOrientation(int requestedOrientation) {
                throw new IllegalStateException("Only fullscreen opaque activities can request orientation");
            }
        };
        ActivityManagerCompat.setActivityOrientation(activity, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    @Test public void blackManagerGetServiceDoesNotPingAliveBinder() {
        int[] pings = new int[1];
        android.os.IBinder fakeBinder = new Binder() {
            @Override public boolean pingBinder() {
                pings[0]++;
                return true;
            }
            @Override public boolean isBinderAlive() {
                return true;
            }
        };
        IInterface fakeService = () -> fakeBinder;
        top.niunaijun.blackbox.fake.frameworks.BlackManager<IInterface> manager =
                new top.niunaijun.blackbox.fake.frameworks.BlackManager<>() {
                    @Override protected String getServiceName() { return "test"; }
                };
        ReflectionHelpers.setField(manager, "mService", fakeService);
        assertSame(fakeService, manager.getService());
        assertEquals("getService should not execute a synchronous pingBinder IPC", 0, pings[0]);
    }

    private int launch(Bundle bundle) {
        int flags = 0x40 | ActivityManagerCompat.START_FLAG_DEBUG
                | ActivityManagerCompat.START_FLAG_NATIVE_DEBUGGING
                | ActivityManagerCompat.START_FLAG_TRACK_ALLOCATION;
        return stack.realStartActivityLocked(null, intent, "text/plain", resultTo, "caller", 12,
                flags, bundle);
    }

    private void assertFallback(Bundle bundle) {
        assertEquals(0, launch(bundle));
        assertEquals(1, stack.taskLookups);
        assertEquals(1, stack.activityLookups);
        ShadowActivity.IntentForResult launch = shadowOf(application).getNextStartedActivityForResult();
        assertNotNull(launch);
        assertNotSame(intent, launch.intent);
        assertTrue(intent.filterEquals(launch.intent));
        assertEquals(42, launch.intent.getIntExtra("token", -1));
        assertEquals(Intent.FLAG_ACTIVITY_CLEAR_TOP, intent.getFlags());
        assertEquals(intent.getFlags() | Intent.FLAG_ACTIVITY_NEW_TASK, launch.intent.getFlags());
        assertSame(bundle, launch.options);
        assertNull(shadowOf(application).getNextStartedActivityForResult());
    }

    // Use Robolectric's framework interfaces so the production reflection must match each SDK.
    private IInterface starter(String type, Integer result) throws ClassNotFoundException {
        Class<?> service = Class.forName("android.app." + type);
        return (IInterface) Proxy.newProxyInstance(service.getClassLoader(), new Class<?>[]{service},
                (proxy, method, args) -> {
                    assertEquals("startActivity", method.getName());
                    attempts.add(type);
                    if (result == null) throw new SecurityException("startActivity denied");
                    boolean featureId = type.equals("IActivityTaskManager")
                            && RuntimeEnvironment.getApiLevel() >= 30;
                    assertArrayEquals(featureId
                            ? new Object[]{null, HOST, null, intent, "text/plain", resultTo,
                                    "caller", 12, 0x40, null, options}
                            : new Object[]{null, HOST, intent, "text/plain", resultTo,
                                    "caller", 12, 0x40, null, options}, args);
                    return result;
                });
    }

    private static class TestStack extends ActivityStack {
        IInterface taskService;
        IInterface activityService;
        int taskLookups;
        int activityLookups;

        TestStack(ActivityManager ams) {
            super(ams);
        }

        @Override Object getTaskManagerService() {
            taskLookups++;
            return taskService;
        }

        @Override IInterface getActivityManagerService() {
            activityLookups++;
            return activityService;
        }
    }

    @Implements(ActivityManager.class)
    public static class TaskManagerShadow extends ShadowActivityManager {
        RuntimeException failure;
        int movedTask = -1;
        int moveFlags = -1;
        boolean queried;

        @Implementation protected void moveTaskToFront(int taskId, int flags) {
            movedTask = taskId;
            moveFlags = flags;
            if (failure != null) throw failure;
        }

        @Override @Implementation
        protected List<ActivityManager.RecentTaskInfo> getRecentTasks(int maxNum, int flags) {
            queried = true;
            assertEquals(100, maxNum);
            assertEquals(0, flags);
            if (failure != null) throw failure;
            return null;
        }
    }
}
