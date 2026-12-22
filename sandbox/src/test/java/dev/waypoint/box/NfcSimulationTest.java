package dev.waypoint.box;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.os.Looper;
import android.os.Parcelable;
import android.view.View;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNfcAdapter;
import static dev.waypoint.box.NfcSimulation.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class NfcSimulationTest {
    private static final String PKG = "com.example.notes";
    private static final String OTHER = "org.example.maps";
    private static final String URL = "https://example.com/path";
    private static final String NDEF = NfcAdapter.ACTION_NDEF_DISCOVERED;
    private Context context;
    private FakeBridge bridge;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Container.imports(context).edit().clear().apply();
        clearHistory(context);
        bridge = new FakeBridge();
    }

    @Test public void tagIdAndContentAreNullSafe() {
        assertEquals("04:23:AB:00:FF", formatTagId(new byte[]{4, 35, (byte) 0xab, 0, -1}));
        assertEquals("", formatTagId(null));
        assertEquals("", formatTagId(new byte[0]));
        assertEquals("", cleanContent(null));
        assertEquals("a中b", cleanContent(" a \r\n中\t b "));
    }

    @Test public void textStatusControlsLanguageOffsetAndEncoding() {
        assertEquals("", parseTextPayload(null));
        assertEquals("", parseTextPayload(new byte[0]));
        assertEquals("", parseTextPayload(new byte[]{2, 'e', 'n'}));
        assertEquals("你好", parseTextPayload(NdefRecord.createTextRecord("zh", "你好").getPayload()));
        byte[] text = "München".getBytes(StandardCharsets.UTF_16);
        byte[] payload = Arrays.copyOf(new byte[]{(byte) 0x82, 'd', 'e'}, 3 + text.length);
        System.arraycopy(text, 0, payload, 3, text.length);
        assertEquals("München", parseTextPayload(payload));
        assertEquals("?bad", parseTextPayload(new byte[]{63, 'b', 'a', 'd'}));
        assertEquals("abc", parseTextPayload(new byte[]{(byte) 0x80, 'a', 'b', 'c'}));
    }

    @Test public void urlsPreserveSchemesAndOnlySplitValidTrailingPackages() {
        assertEquals("", normalizeUrl(null));
        assertEquals("https://example.com", normalizeUrl(" example.com "));
        for (String uri : List.of("weixin://dl/scan", "x+y.2-a://data", "tel:123", "mailto:a@b.cn",
                "geo:31,121", "intent:sample", "HTTPS://EXAMPLE.COM")) {
            assertEquals(uri, normalizeUrl(" " + uri + " "));
        }
        assertArrayEquals(new String[]{"", ""}, splitUrlAndPackage(" \t"));
        assertArrayEquals(new String[]{URL, "com.autonavi.minimap"},
            splitUrlAndPackage(URL + "\n com.autonavi.minimap"));
        assertArrayEquals(new String[]{"https://example.com", "org.example.app"},
            splitUrlAndPackage("example.comorg.example.app"));
        assertArrayEquals(new String[]{"https://example.com/a/", "com.pkg.app"},
            splitUrlAndPackage("https://example.com/a/com.pkg.app"));
        assertArrayEquals(new String[]{URL + "com.foo", OTHER}, splitUrlAndPackage(URL + "com.foo" + OTHER));
        for (String value : List.of("https://foo.com.cn/bar", "https://com.example.app/path",
                "https://com.example.app", "a.com.b", "com.example.app", "weixin://dl/scan",
                URL + "com.2bad", URL + "com.test?x", URL + "com.test#x", URL + "com.test:123")) {
            assertArrayEquals(value, new String[]{normalizeUrl(value), ""}, splitUrlAndPackage(value));
        }
    }

    @Test public void applicationRecordIsMetadataAndNotPartOfUriText() {
        NdefRecord aar = NdefRecord.createApplicationRecord(PKG);
        NdefMessage message = new NdefMessage(NdefRecord.createUri(URL), aar);
        assertEquals(new ParsedTag("A", "Ndef", URL, URL, PKG),
            parseMessages("A", "Ndef", new NdefMessage[]{message}));
        String path = URL + "/home.html";
        NdefMessage withPath = new NdefMessage(NdefRecord.createUri(path), aar);
        assertEquals(new ParsedTag("", "", path, path, PKG),
            parseMessages("", "", new NdefMessage[]{withPath}));
        assertEquals(new ParsedTag("", "", PKG, "", PKG),
            parseMessages("", "", new NdefMessage[]{new NdefMessage(aar)}));
        NdefMessage text = new NdefMessage(NdefRecord.createTextRecord("en", "example.com/ path"));
        NdefMessage suffix = new NdefMessage(NdefRecord.createMime("text/plain", PKG.getBytes(StandardCharsets.UTF_8)));
        assertEquals(new ParsedTag("", "Ndef", "example.com/path" + PKG, URL, PKG),
            parseMessages("", "Ndef", new NdefMessage[]{text, suffix}));
    }

    @Test public void discoveryIntentsPreserveMessageAndIgnoreNonNfcActions() {
        assertNull(parseIntent(null));
        assertNull(parseIntent(new Intent(Intent.ACTION_VIEW)));
        NdefMessage message = buildNdefMessage(Uri.parse(URL), PKG);
        for (String action : List.of(NDEF, NfcAdapter.ACTION_TAG_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED)) {
            Intent scan = new Intent(action).putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES,
                new Parcelable[]{Uri.EMPTY, message});
            assertEquals(new ParsedTag("", action, URL, URL, PKG), parseIntent(scan));
        }
        Intent empty = new Intent(NfcAdapter.ACTION_TAG_DISCOVERED);
        assertEquals(new ParsedTag("", empty.getAction(), "", "", ""), parseIntent(empty));
    }

    private static void assertPayload(Intent intent, String pkg, String url) {
        assertEquals(pkg, intent.getPackage());
        assertEquals(url == null ? null : Uri.parse(url), intent.getData());
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP, intent.getFlags());
        Parcelable[] messages = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, Parcelable.class);
        assertNotNull(messages);
        assertEquals(1, messages.length);
        assertTrue(messages[0] instanceof NdefMessage);
        byte[] id = intent.getByteArrayExtra(NfcAdapter.EXTRA_ID);
        assertNotNull(id);
        assertTrue(id.length > 0);
    }

    @Test public void buildersIncludeOptionalApplicationRecordAndConstrainBothIntents() {
        Uri uri = Uri.parse(URL);
        NdefMessage message = buildNdefMessage(uri, " " + PKG);
        assertArrayEquals(new NdefRecord[]{NdefRecord.createUri(uri), NdefRecord.createApplicationRecord(PKG)},
            message.getRecords());
        assertEquals(1, buildNdefMessage(uri, " ").getRecords().length);
        Intent ndef = buildNdefIntent(uri, " " + PKG, message);
        assertEquals(NDEF, ndef.getAction());
        assertPayload(ndef, PKG, URL);
        Intent view = buildViewIntent(uri, PKG + " ", message);
        assertEquals(Intent.ACTION_VIEW, view.getAction());
        assertTrue(view.hasCategory(Intent.CATEGORY_DEFAULT));
        assertPayload(view, PKG, URL);
        assertNull(buildNdefIntent(uri, null, message).getPackage());
        assertNull(buildViewIntent(uri, "", message).getPackage());
    }

    @Test public void importsUseCleanLabelsPackageTieBreaksAndContainerRules() {
        Container.imports(context).edit().putString(OTHER, "  Alpha\nNotes  ").putString(PKG, "Alpha Notes")
            .putString("dev.example.last", "Zulu").putString("invalid", "Invalid")
            .putString(Frame.HOST, "Host").putString("dev.waypoint.box", "Box").apply();
        assertEquals(List.of(new SandboxApp(PKG, "Alpha Notes"), new SandboxApp(OTHER, "Alpha Notes"),
            new SandboxApp("dev.example.last", "Zulu")), importedSandboxApps(context));
        assertEquals("Alpha Notes", sandboxLabel(context, OTHER));
        Container.imports(context).edit().putString(PKG, "  ").apply();
        assertEquals(PKG, sandboxLabel(context, PKG));
        assertEquals("dev.absent.app", sandboxLabel(context, "dev.absent.app"));
    }

    private static ResolveInfo receiver(String pkg, String name, boolean exported) {
        ResolveInfo result = new ResolveInfo();
        result.activityInfo = new ActivityInfo();
        result.activityInfo.packageName = pkg;
        result.activityInfo.name = pkg + "." + name;
        result.activityInfo.exported = exported;
        return result;
    }

    private static class FakeBridge implements SandboxBridge {
        boolean ready = true;
        boolean installed = true;
        boolean failStart;
        List<ResolveInfo> ndef = List.of();
        List<ResolveInfo> view = List.of();
        final List<String> queries = new ArrayList<>();
        Intent launch;
        Intent started;

        @Override public boolean isReady() { return ready; }
        @Override public boolean isInstalled(String pkg) { return installed; }
        @Override public List<ResolveInfo> queryIntentActivities(Intent intent, String resolvedType) {
            assertNull(resolvedType);
            queries.add(intent.getAction());
            return NDEF.equals(intent.getAction()) ? ndef : view;
        }
        @Override public Intent getLaunchIntentForPackage(String pkg) {
            assertFalse(pkg.isEmpty());
            return launch;
        }
        @Override public void startActivity(Intent intent) {
            if (failStart) throw new LinkageError("runtime unavailable");
            assertNull(started);
            started = intent;
        }
    }

    @Test public void explicitNdefPrefersExportedMatchingReceiver() {
        Container.imports(context).edit().putString(PKG, "笔记").apply();
        bridge.ndef = Arrays.asList(null, new ResolveInfo(), receiver(OTHER, "Wrong", true),
            receiver(PKG, "First", false), receiver(PKG, "Reader", true));
        DispatchOutcome outcome = dispatchToSandbox(context, " example.com/path ", " " + PKG, bridge);
        assertTrue(outcome.ok());
        assertEquals(DispatchMode.SANDBOX_NDEF, outcome.mode());
        assertTrue(outcome.message().endsWith("笔记"));
        assertEquals(List.of(NDEF), bridge.queries);
        assertEquals(NDEF, bridge.started.getAction());
        assertEquals(new ComponentName(PKG, PKG + ".Reader"), bridge.started.getComponent());
        assertPayload(bridge.started, PKG, URL);
        assertEquals(PKG, parseIntent(bridge.started).packageName());
    }

    @Test public void fallsBackToExplicitViewInsideSandbox() {
        bridge.view = List.of(receiver(PKG, "Link", false));
        assertEquals(DispatchMode.SANDBOX_VIEW, dispatchToSandbox(context, URL, PKG, bridge).mode());
        assertEquals(List.of(NDEF, Intent.ACTION_VIEW), bridge.queries);
        assertEquals(Intent.ACTION_VIEW, bridge.started.getAction());
        assertEquals(new ComponentName(PKG, PKG + ".Link"), bridge.started.getComponent());
        assertPayload(bridge.started, PKG, URL);
    }

    @Test public void launcherKeepsItsComponentAndOnlySetsDataForProvidedUrl() {
        for (String url : List.of(URL, "")) {
            FakeBridge fake = new FakeBridge();
            ComponentName main = new ComponentName(PKG, PKG + ".Main");
            fake.launch = new Intent(Intent.ACTION_MAIN).setComponent(main);
            assertEquals(DispatchMode.SANDBOX_LAUNCHER, dispatchToSandbox(context, url, PKG, fake).mode());
            assertEquals(List.of(NDEF, Intent.ACTION_VIEW), fake.queries);
            assertEquals(main, fake.started.getComponent());
            assertEquals(Intent.ACTION_MAIN, fake.started.getAction());
            assertPayload(fake.started, PKG, url.isEmpty() ? null : url);
        }
    }

    @Test public void automaticMatchingRequiresAnImportAndNeverLaunchesAnArbitraryApp() {
        bridge.ndef = List.of(receiver(OTHER, "Other", true));
        assertTrue(dispatchToSandbox(context, URL, "", bridge).message().contains("还没有已导入"));
        Container.imports(context).edit().putString(PKG, "Notes").apply();
        assertFalse(dispatchToSandbox(context, URL, "", bridge).ok());
        assertNull(bridge.started);
        bridge.view = List.of(receiver(OTHER, "Other", true), receiver(PKG, "Read", true));
        assertEquals(DispatchMode.SANDBOX_VIEW, dispatchToSandbox(context, URL, "", bridge).mode());
        assertEquals(new ComponentName(PKG, PKG + ".Read"), bridge.started.getComponent());
        assertPayload(bridge.started, PKG, URL);
    }

    @Test public void rejectsInvalidTargetsAndUnavailableContainerBeforeQuerying() {
        assertFalse(dispatchToSandbox(context, " ", null, bridge).ok());
        for (String pkg : List.of(Frame.HOST, "dev.waypoint.box", "android", "not/a/package")) {
            assertTrue(dispatchToSandbox(context, URL, pkg, bridge).message().contains("受限包名"));
        }
        bridge.installed = false;
        assertTrue(dispatchToSandbox(context, URL, PKG, bridge).message().contains("尚未导入"));
        bridge.ready = false;
        assertTrue(dispatchToSandbox(context, URL, PKG, bridge).message().contains("未就绪"));
        assertTrue(bridge.queries.isEmpty());
        assertNull(bridge.started);
    }

    @Test public void missingLauncherAndRuntimeFailureStayInsideSandbox() {
        DispatchOutcome missing = dispatchToSandbox(context, URL, PKG, bridge);
        assertEquals(DispatchMode.FAILED, missing.mode());
        assertTrue(missing.message().endsWith(PKG));
        bridge.failStart = true;
        bridge.ndef = List.of(receiver(PKG, "Reader", true));
        DispatchOutcome failed = dispatchToSandbox(context, URL, PKG, bridge);
        assertFalse(failed.ok());
        assertEquals("沙盒跳转失败：runtime unavailable", failed.message());
        assertNull(bridge.started);
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity());
    }

    @Test public void hostFallbackPreservesDataAndPackageAndReportsFailure() {
        class Host extends ContextWrapper {
            final List<Intent> attempts = new ArrayList<>();
            int failures;
            Host(Context base) { super(base); }
            @Override public void startActivity(Intent intent) {
                attempts.add(intent);
                if (failures-- > 0) throw new ActivityNotFoundException("no handler");
            }
        }
        Host host = new Host(context);
        assertFalse(dispatchToHost(host, "", "").ok());
        assertTrue(host.attempts.isEmpty());
        assertEquals(DispatchMode.HOST_NDEF, dispatchToHost(host, URL, PKG).mode());
        assertEquals(NDEF, host.attempts.get(0).getAction());
        assertPayload(host.attempts.get(0), PKG, URL);
        host.failures = 1;
        assertEquals(DispatchMode.HOST_VIEW, dispatchToHost(host, URL, PKG).mode());
        assertEquals(Intent.ACTION_VIEW, host.attempts.get(2).getAction());
        assertPayload(host.attempts.get(2), PKG, URL);
        host.failures = 2;
        assertEquals(DispatchMode.FAILED, dispatchToHost(host, URL, "").mode());
    }

    @Test public void historyKeepsNamesAndFavoritesAcrossDeduplication() {
        HistoryItem original = addHistory(context, URL, PKG, "Ndef").get(0);
        assertEquals(URL + PKG, original.content());
        long id = original.id();
        renameHistory(context, id, "  书签  ");
        toggleFavorite(context, id);
        assertEquals(id, addHistory(context, URL, OTHER, "Other").get(0).id());
        assertEquals(2, addHistory(context, URL, PKG, "沙盒应用").size());
        HistoryItem updated = loadHistory(context).get(0);
        assertEquals(id, updated.id());
        assertEquals("书签", updated.name());
        assertTrue(updated.favorite());
        assertEquals("沙盒应用", updated.type());
        assertFalse(toggleFavorite(context, id).get(0).favorite());
        assertEquals(OTHER, deleteHistory(context, id).get(0).packageName());
        assertEquals(1, loadHistory(context).size());
        clearHistory(context);
        assertTrue(loadHistory(context).isEmpty());
    }

    @Test public void historyCapsTotalAtFiftyAndEvictsOldestUnpinnedFirst() {
        long pinned = addHistory(context, URL, "", "Ndef").get(0).id();
        toggleFavorite(context, pinned);
        for (int i = 0; i < 55; i++) addHistory(context, URL + i, "", "Ndef");
        List<HistoryItem> items = loadHistory(context);
        assertEquals(50, items.size());
        assertEquals(pinned, items.get(0).id());
        assertEquals(URL + 54, items.get(1).url());
        assertEquals(URL + 6, items.get(49).url());
        assertEquals(50L, items.stream().map(HistoryItem::id).distinct().count());
    }

    private static TextView findText(Activity activity, String expected) {
        ArrayList<View> matches = new ArrayList<>();
        View root = activity.findViewById(android.R.id.content);
        root.findViewsWithText(matches, expected, View.FIND_VIEWS_WITH_TEXT);
        for (View view : matches) {
            if (view instanceof TextView text && expected.contentEquals(text.getText())) return text;
        }
        throw new AssertionError("Missing text: " + expected);
    }

    @Test public void withoutHardwareActiveAppIsNamedAndSendUsesSandboxWorker() throws Exception {
        ShadowNfcAdapter.setNfcHardwareExists(false);
        Container.imports(context).edit().putString(PKG, "  我的\n笔记 ").apply();
        PlaybackService.active = PKG;
        BoxApp.ready = false;
        try (var controller = Robolectric.buildActivity(NfcActivity.class)) {
            NfcActivity activity = controller.setup().get();
            findText(activity, "当前设备无 NFC 硬件 · 仍可手动模拟并跳转沙盒");
            findText(activity, "我的 笔记");
            assertTrue(findText(activity, "跳转到沙盒应用").isSelected());
            assertTrue(findText(activity, "模拟发送 NFC").performClick());
            CountDownLatch posted = new CountDownLatch(1);
            Container.worker.post(posted::countDown);
            assertTrue(posted.await(5, TimeUnit.SECONDS));
            shadowOf(Looper.getMainLooper()).idle();
            findText(activity, "沙盒容器未就绪，请先确认设备兼容性");
            assertNull(shadowOf(activity).getNextStartedActivity());
            assertTrue(loadHistory(context).isEmpty());
        } finally {
            PlaybackService.active = null;
            ShadowNfcAdapter.setNfcHardwareExists(true);
        }
    }

    @Test public void disabledAdapterOpensSettingsAndRegistersOnlyWhileResumed() {
        ShadowNfcAdapter.setNfcHardwareExists(true);
        shadowOf(context.getPackageManager()).setSystemFeature(android.content.pm.PackageManager.FEATURE_NFC, true);
        NfcAdapter adapter = NfcAdapter.getDefaultAdapter(context);
        assertNotNull(adapter);
        ShadowNfcAdapter shadow = shadowOf(adapter);
        shadow.setEnabled(false);
        try (var controller = Robolectric.buildActivity(NfcActivity.class)) {
            NfcActivity activity = controller.setup().get();
            findText(activity, "NFC 未开启 · 点击前往系统设置开启").performClick();
            assertEquals(android.provider.Settings.ACTION_NFC_SETTINGS,
                shadowOf(activity).getNextStartedActivity().getAction());
            controller.pause();
            shadow.setEnabled(true);
            controller.resume();
            findText(activity, "NFC 状态：正常 · 可贴近物理标签读取");
            assertSame(activity, shadow.getEnabledActivity());
            for (String action : List.of(NDEF, NfcAdapter.ACTION_TAG_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED)) {
                assertTrue(Arrays.stream(shadow.getFilters()).anyMatch(filter -> filter.hasAction(action)));
            }
            controller.pause();
            assertSame(activity, shadow.getDisabledActivity());
        }
    }

    @Test public void sandboxButtonForwardsSessionToNfcWithoutGrantFlags() {
        Uri session = Uri.parse("content://dev.waypoint.mock.session/12341234-0000-0000-0000-000012345678");
        BoxApp.ready = true;
        Intent intent = new Intent(context, BoxActivity.class).setData(session);
        try (var controller = Robolectric.buildActivity(BoxActivity.class, intent)) {
            BoxActivity activity = controller.setup().get();
            findText(activity, "NFC 模拟").performClick();
            Intent nfc = shadowOf(activity).getNextStartedActivity();
            assertEquals(new ComponentName(activity, NfcActivity.class), nfc.getComponent());
            assertEquals(session, nfc.getData());
            assertEquals(0, nfc.getFlags());
        } finally {
            BoxApp.ready = false;
        }
    }

    @Test public void dispatchToSandboxInvokesBeforeLaunchHookPriorToStartingActivity() {
        Container.imports(context).edit().putString(PKG, "笔记").commit();
        List<String> events = new ArrayList<>();
        FakeBridge recording = new FakeBridge() {
            @Override public void startActivity(Intent intent) {
                events.add("start:" + intent.getPackage());
                super.startActivity(intent);
            }
        };
        recording.ndef = List.of(receiver(PKG, "Reader", true));
        DispatchOutcome outcome = dispatchToSandbox(context, URL, "", recording,
            targetPkg -> events.add("attach:" + targetPkg));
        assertTrue(outcome.ok());
        assertEquals(List.of("attach:" + PKG, "start:" + PKG), events);

        events.clear();
        FakeBridge launcherBridge = new FakeBridge() {
            @Override public void startActivity(Intent intent) {
                events.add("start:" + intent.getPackage());
                super.startActivity(intent);
            }
        };
        launcherBridge.launch = new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(PKG, PKG + ".Main"));
        DispatchOutcome fallback = dispatchToSandbox(context, URL, PKG, launcherBridge,
            targetPkg -> events.add("attach:" + targetPkg));
        assertEquals(DispatchMode.SANDBOX_LAUNCHER, fallback.mode());
        assertEquals(List.of("attach:" + PKG, "start:" + PKG), events);
    }

    @Test public void nfcActivityShowsSyncStatusAndSwitchesButtonWhenSessionPresent() {
        Uri session = Uri.parse("content://dev.waypoint.mock.session/12341234-0000-0000-0000-000012345678");
        Intent intent = new Intent(context, NfcActivity.class).setData(session);
        try (var controller = Robolectric.buildActivity(NfcActivity.class, intent)) {
            NfcActivity activity = controller.setup().get();
            findText(activity, "已收到模拟会话 · 跳转沙盒应用将自动同步定位和步频");
            findText(activity, "同步模拟并发送 NFC");
            findText(activity, "发送到本机应用").performClick();
            findText(activity, "模拟发送 NFC");
            findText(activity, "跳转到沙盒应用").performClick();
            findText(activity, "同步模拟并发送 NFC");
        }

        PlaybackService.active = PKG;
        PlaybackService.activeSource = session;
        Container.imports(context).edit().putString(PKG, "支付宝").commit();
        try (var controller = Robolectric.buildActivity(NfcActivity.class)) {
            NfcActivity activity = controller.setup().get();
            findText(activity, "同步模拟已开启 · 正在同步 支付宝");
            findText(activity, "同步模拟并发送 NFC");
        } finally {
            PlaybackService.active = null;
            PlaybackService.activeSource = null;
        }
    }
}
