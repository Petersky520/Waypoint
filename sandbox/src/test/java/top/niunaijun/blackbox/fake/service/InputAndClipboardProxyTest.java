package top.niunaijun.blackbox.fake.service;

import android.app.Application;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Method;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.entity.AppConfig;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = {28, 35})
public class InputAndClipboardProxyTest {
    private static final String GUEST = "org.example.guest";
    private static final String HOST = "dev.waypoint.mock";
    private static final int GUEST_UID = 110123;
    private static final int GUEST_APP_ID = 10123;
    private static final int HOST_UID = 10456;

    @Test public void inputRewritesEveryEditorPackageAndPreservesEditorSettings() {
        EditorInfo editor = new EditorInfo();
        editor.packageName = GUEST;
        editor.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        editor.imeOptions = EditorInfo.IME_ACTION_DONE;
        editor.fieldId = 42;
        EditorInfo other = new EditorInfo();
        other.packageName = "other.pkg";
        Object[] args = {GUEST, editor, "other.pkg", null, other, GUEST_UID};
        IInputMethodManagerProxy.sanitizeArgs(null, args, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        assertArrayEquals(new Object[] {HOST, editor, "other.pkg", null, other, GUEST_UID}, args);
        assertEquals(HOST, editor.packageName);
        assertEquals(HOST, other.packageName);
        assertEquals(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, editor.inputType);
        assertEquals(EditorInfo.IME_ACTION_DONE, editor.imeOptions);
        assertEquals(42, editor.fieldId);
    }

    @Test public void missingArgumentsAndHostPackageAreSafe() {
        IInputMethodManagerProxy.sanitizeArgs(null, null, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        IClipboardProxy.sanitizeArgs(null, null, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        EditorInfo editor = new EditorInfo();
        editor.packageName = GUEST;
        Object[] args = {null, GUEST, editor};
        for (String host : new String[] {null, ""}) {
            IInputMethodManagerProxy.sanitizeArgs(null, args, GUEST, host, GUEST_UID, GUEST_APP_ID, HOST_UID);
            assertArrayEquals(new Object[] {null, GUEST, editor}, args);
            assertEquals(GUEST, editor.packageName);
        }
    }

    @Test public void uidMethodsReplaceGuestIdsAndPreserveFlags() throws Exception {
        Method method = Service.class.getMethod("checkUid", int.class);
        Object[] input = {GUEST_UID, GUEST_APP_ID, 0, 1, 0x10000, 10124};
        Object[] clipboard = input.clone();
        IInputMethodManagerProxy.sanitizeArgs(method, input, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        IClipboardProxy.sanitizeArgs(method, clipboard, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        Object[] expected = {HOST_UID, HOST_UID, 0, 1, 0x10000, 10124};
        assertArrayEquals(expected, input);
        assertArrayEquals(expected, clipboard);
    }

    @Test public void clipboardPreservesAttributionUserDeviceAndClip() throws Exception {
        for (String name : new String[] {"getPrimaryClipDescription", "getPrimaryClip", "hasPrimaryClip"}) {
            Object[] args = {GUEST, "editor", GUEST_APP_ID, GUEST_UID};
            IClipboardProxy.sanitizeArgs(clipboardRead(name), args, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
            assertArrayEquals(new Object[] {HOST, "editor", GUEST_APP_ID, GUEST_UID}, args);
        }
        ClipData clip = ClipData.newPlainText("label", "text");
        Object[] args = {clip, GUEST, "editor", 0, 1};
        IClipboardProxy.sanitizeArgs(clipboardWrite(), args, GUEST, HOST, GUEST_UID, GUEST_APP_ID, HOST_UID);
        assertArrayEquals(new Object[] {clip, HOST, "editor", 0, 1}, args);
    }

    @Test public void deniedClipboardCallsReturnDefaultsForDeclaredTypes() throws Throwable {
        IClipboardProxy proxy = new IClipboardProxy();
        Object[] args = {GUEST, "editor", 0, 1};
        assertNull(proxy.invoke(null, clipboardRead("getPrimaryClipDescription"), args));
        assertNull(proxy.invoke(null, clipboardRead("getPrimaryClip"), args));
        assertNull(proxy.invoke(null, clipboardWrite(), new Object[] {null, GUEST, "editor", 0, 1}));
        assertEquals(false, proxy.invoke(null, clipboardRead("hasPrimaryClip"), args));
        assertEquals(0, proxy.invoke(null, Service.class.getMethod("checkUid", int.class), new Object[] {GUEST_UID}));
    }

    @Test public void uninitializedCoreLeavesArgumentsIntactAndDelegates() throws Throwable {
        Method echo = Service.class.getMethod("echo", String.class);
        assertEquals(GUEST, new IInputMethodManagerProxy().invoke(null, echo, new Object[] {GUEST}));
        assertEquals(GUEST, new IClipboardProxy().invoke(null, echo, new Object[] {GUEST}));
    }

    @Test public void initializedProxiesForwardHostPackageToService() throws Throwable {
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
            EditorInfo editor = new EditorInfo();
            editor.packageName = GUEST;
            Method start = Service.class.getMethod("startInputOrWindowGainedFocus", EditorInfo.class);
            assertEquals(HOST, new IInputMethodManagerProxy().invoke(null, start, new Object[] {editor}));
            Method echo = Service.class.getMethod("echo", String.class);
            assertEquals(HOST, new IClipboardProxy().invoke(null, echo, new Object[] {GUEST}));
        } finally {
            ReflectionHelpers.setField(thread, "mAppConfig", previous);
            ReflectionHelpers.setField(BlackBoxCore.get(), "mClientConfiguration", config);
            ReflectionHelpers.setStaticField(BlackBoxCore.class, "sContext", context);
        }
    }

    private static Method clipboardRead(String name) throws Exception {
        return Service.class.getMethod(name, String.class, String.class, int.class, int.class);
    }

    private static Method clipboardWrite() throws Exception {
        return Service.class.getMethod("setPrimaryClip", ClipData.class, String.class, String.class,
                int.class, int.class);
    }

    public static class Service {
        public static String echo(String pkg) { return pkg; }
        public static String startInputOrWindowGainedFocus(EditorInfo editor) { return editor.packageName; }
        public static int checkUid(int uid) { throw new SecurityException(); }

        public static ClipDescription getPrimaryClipDescription(String pkg, String tag, int userId, int deviceId) {
            throw new SecurityException();
        }

        public static ClipData getPrimaryClip(String pkg, String tag, int userId, int deviceId) {
            throw new SecurityException();
        }

        public static boolean hasPrimaryClip(String pkg, String tag, int userId, int deviceId) {
            throw new SecurityException();
        }

        public static void setPrimaryClip(ClipData clip, String pkg, String tag, int userId, int deviceId) {
            throw new SecurityException();
        }
    }
}
