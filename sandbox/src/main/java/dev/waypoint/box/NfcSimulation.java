package dev.waypoint.box;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.os.Build;
import android.os.Parcelable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import top.niunaijun.blackbox.BlackBoxCore;

final class NfcSimulation {
    private NfcSimulation() {}

    record ParsedTag(String tagId, String tagType, String content, String url, String packageName) {}
    record HistoryItem(long id, String content, String url, String packageName, String type,
                       long timestamp, String name, boolean favorite) {}
    record SandboxApp(String pkg, String label) {}
    enum DispatchMode { SANDBOX_NDEF, SANDBOX_VIEW, SANDBOX_LAUNCHER, HOST_NDEF, HOST_VIEW, FAILED }
    record DispatchOutcome(boolean ok, String message, DispatchMode mode) {}

    interface SandboxBridge {
        boolean isReady();
        boolean isInstalled(String pkg);
        List<ResolveInfo> queryIntentActivities(Intent intent, String resolvedType);
        Intent getLaunchIntentForPackage(String pkg);
        void startActivity(Intent intent);
    }

    static SandboxBridge blackBoxBridge() {
        return new SandboxBridge() {
            @Override public boolean isReady() { return BoxApp.ready; }
            @Override public boolean isInstalled(String pkg) {
                return BlackBoxCore.get().isInstalled(pkg, 0);
            }
            @Override public List<ResolveInfo> queryIntentActivities(Intent intent, String resolvedType) {
                return BlackBoxCore.getBPackageManager().queryIntentActivities(intent, 0, resolvedType, 0);
            }
            @Override public Intent getLaunchIntentForPackage(String pkg) {
                return BlackBoxCore.getBPackageManager().getLaunchIntentForPackage(pkg, 0);
            }
            @Override public void startActivity(Intent intent) {
                String pkg = intent.getPackage();
                if (pkg == null && intent.getComponent() != null) pkg = intent.getComponent().getPackageName();
                if (pkg != null && !pkg.isEmpty()) BlackBoxCore.get().onBeforeMainLaunchApk(pkg, 0);
                BlackBoxCore.getBActivityManager().startActivity(intent, 0);
            }
        };
    }

    private static final String HEX = "0123456789ABCDEF";
    private static final Pattern SCHEME = Pattern.compile(
        "^(?:[A-Za-z][A-Za-z0-9+.-]*://|(?:tel|mailto|geo|intent):)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)++");
    private static final Pattern PREFIX = Pattern.compile("(?:com|org|net|android|dev|cn|io|me|tv)\\.");

    static String formatTagId(byte[] id) {
        if (id == null || id.length == 0) return "";
        StringBuilder text = new StringBuilder(id.length * 3 - 1);
        for (byte b : id) {
            if (text.length() > 0) text.append(':');
            text.append(HEX.charAt((b & 0xff) >>> 4)).append(HEX.charAt(b & 15));
        }
        return text.toString();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    static String cleanContent(String content) {
        return trim(content).replace(" ", "").replace("\n", "").replace("\r", "").replace("\t", "").trim();
    }

    static String parseTextPayload(byte[] payload) {
        if (payload == null || payload.length == 0) return "";
        int start = 1 + (payload[0] & 0x3f);
        if (start > payload.length) return new String(payload, StandardCharsets.UTF_8);
        int length = payload.length - start;
        if ((payload[0] & 0x80) != 0) {
            try {
                return StandardCharsets.UTF_16.newDecoder().decode(ByteBuffer.wrap(payload, start, length)).toString();
            } catch (CharacterCodingException ignored) {
                // Some writers mark a UTF-8 text field as UTF-16.
            }
        }
        return new String(payload, start, length, StandardCharsets.UTF_8);
    }

    static String normalizeUrl(String raw) {
        String value = trim(raw);
        return value.isEmpty() || SCHEME.matcher(value).find() ? value : "https://" + value;
    }

    static String[] splitUrlAndPackage(String raw) {
        String value = cleanContent(raw);
        int split = value.length();
        var prefixes = PREFIX.matcher(value);
        while (prefixes.find()) {
            int i = prefixes.start();
            if (i == 0 || value.charAt(i - 1) == '.' || value.startsWith("://", i - 3)) continue;
            if (PACKAGE.matcher(value).region(i, value.length()).matches()) split = i;
        }
        return new String[]{normalizeUrl(value.substring(0, split)), value.substring(split)};
    }

    static ParsedTag parseMessages(String tagId, String tagType, NdefMessage[] messages) {
        StringBuilder text = new StringBuilder();
        String explicitPkg = "";
        if (messages != null) {
            for (NdefMessage message : messages) {
                if (message == null) continue;
                for (NdefRecord record : message.getRecords()) {
                    short tnf = record.getTnf();
                    byte[] type = record.getType();
                    if (tnf == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_URI)) {
                        Uri uri = record.toUri();
                        if (uri != null) text.append(uri);
                    } else if (tnf == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_TEXT)) {
                        text.append(parseTextPayload(record.getPayload()));
                    } else {
                        String payload = new String(record.getPayload(), StandardCharsets.UTF_8);
                        if (tnf == NdefRecord.TNF_EXTERNAL_TYPE &&
                                "android.com:pkg".equals(new String(type, StandardCharsets.US_ASCII))) {
                            if (PACKAGE.matcher(payload.trim()).matches()) explicitPkg = payload.trim();
                        } else {
                            text.append(payload);
                        }
                    }
                }
            }
        }
        String content = cleanContent(text.toString());
        // An AAR is authoritative. A path such as /home.html also ends in a package-like suffix.
        if (!explicitPkg.isEmpty()) {
            return new ParsedTag(tagId, tagType, content.isEmpty() ? explicitPkg : content,
                normalizeUrl(content), explicitPkg);
        }
        String[] parts = splitUrlAndPackage(content);
        return new ParsedTag(tagId, tagType, content, parts[0], parts[1]);
    }

    static boolean isTagIntent(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        return NfcAdapter.ACTION_NDEF_DISCOVERED.equals(action) ||
            NfcAdapter.ACTION_TAG_DISCOVERED.equals(action) || NfcAdapter.ACTION_TECH_DISCOVERED.equals(action);
    }

    @SuppressWarnings("deprecation")
    static ParsedTag parseIntent(Intent intent) {
        if (!isTagIntent(intent)) return null;
        Tag tag;
        Parcelable[] extras;
        if (Build.VERSION.SDK_INT >= 33) {
            tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag.class);
            extras = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, Parcelable.class);
        } else {
            tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
            extras = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
        }
        List<NdefMessage> messages = new ArrayList<>();
        if (extras != null) {
            for (Parcelable extra : extras) {
                if (extra instanceof NdefMessage message) messages.add(message);
            }
        }
        if (messages.isEmpty() && tag != null) {
            NdefMessage message = readTag(tag);
            if (message != null) messages.add(message);
        }
        return parseMessages(formatTagId(tag != null ? tag.getId() : null),
            tag != null ? String.join(", ", tag.getTechList()) : intent.getAction(),
            messages.toArray(new NdefMessage[0]));
    }

    private static NdefMessage readTag(Tag tag) {
        // The tag can leave the field before either the read or close completes.
        Ndef ndef = null;
        try {
            ndef = Ndef.get(tag);
            if (ndef == null) return null;
            NdefMessage cached = ndef.getCachedNdefMessage();
            if (cached != null) return cached;
            ndef.connect();
            return ndef.getNdefMessage();
        } catch (IOException | android.nfc.FormatException | RuntimeException ignored) {
            return null;
        } finally {
            if (ndef != null) {
                try { ndef.close(); }
                catch (IOException | RuntimeException ignored) { /* Keep any message already read. */ }
            }
        }
    }

    static NdefMessage buildNdefMessage(Uri uri, String packageName) {
        NdefRecord link = NdefRecord.createUri(uri);
        String pkg = trim(packageName);
        return pkg.isEmpty() ? new NdefMessage(link)
            : new NdefMessage(link, NdefRecord.createApplicationRecord(pkg));
    }

    private static final byte[] SYNTHETIC_TAG_ID = new byte[]{0x04, 0x1A, 0x2B, 0x3C};

    private static Intent attachMessage(Intent intent, String packageName, NdefMessage message) {
        String pkg = trim(packageName);
        if (!pkg.isEmpty()) intent.setPackage(pkg);
        return intent.putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, new Parcelable[]{message})
            .putExtra(NfcAdapter.EXTRA_ID, SYNTHETIC_TAG_ID.clone())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    static Intent buildNdefIntent(Uri uri, String packageName, NdefMessage message) {
        return attachMessage(new Intent(NfcAdapter.ACTION_NDEF_DISCOVERED, uri), packageName, message);
    }

    static Intent buildViewIntent(Uri uri, String packageName, NdefMessage message) {
        return attachMessage(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_DEFAULT),
            packageName, message);
    }

    private static String label(String pkg, String saved) {
        String label = BoxActivity.clean(saved);
        return label.isEmpty() ? pkg : label;
    }

    static List<SandboxApp> importedSandboxApps(Context context) {
        List<SandboxApp> apps = new ArrayList<>();
        for (Map.Entry<String, ?> entry : Container.imports(context).getAll().entrySet()) {
            String pkg = entry.getKey();
            if (Container.allowed(pkg, 0)) {
                apps.add(new SandboxApp(pkg, label(pkg, entry.getValue() instanceof String s ? s : null)));
            }
        }
        apps.sort(Comparator.comparing(SandboxApp::label, Collator.getInstance(Locale.getDefault()))
            .thenComparing(SandboxApp::pkg));
        return apps;
    }

    static String sandboxLabel(Context context, String pkg) {
        return label(pkg, Container.imports(context).getString(pkg, null));
    }

    private static ActivityInfo pickActivity(List<ResolveInfo> list, String requiredPkg, Set<String> allowedImports) {
        ActivityInfo fallback = null;
        if (list == null) return null;
        for (ResolveInfo info : list) {
            ActivityInfo ai = info == null ? null : info.activityInfo;
            if (ai == null || ai.packageName == null || ai.name == null) continue;
            if (requiredPkg.isEmpty() ? !allowedImports.contains(ai.packageName) : !requiredPkg.equals(ai.packageName)) {
                continue;
            }
            if (ai.exported) return ai;
            if (fallback == null) fallback = ai;
        }
        return fallback;
    }

    private static DispatchOutcome failed(String message) {
        return new DispatchOutcome(false, message, DispatchMode.FAILED);
    }

    private static Uri dispatchUri(String url) {
        return Uri.parse(url.isEmpty() ? "https://example.com" : normalizeUrl(url));
    }

    static DispatchOutcome dispatchToSandbox(Context context, String rawUrl, String rawPkg, SandboxBridge bridge) {
        return dispatchToSandbox(context, rawUrl, rawPkg, bridge, null);
    }

    static DispatchOutcome dispatchToSandbox(Context context, String rawUrl, String rawPkg, SandboxBridge bridge,
                                             Consumer<String> beforeLaunch) {
        String url = trim(rawUrl);
        String pkg = trim(rawPkg);
        if (url.isEmpty() && pkg.isEmpty()) return failed("请输入 URL 地址或选择目标应用");
        try {
            if (!bridge.isReady()) return failed("沙盒容器未就绪，请先确认设备兼容性");
            Set<String> imports = new HashSet<>();
            if (pkg.isEmpty()) {
                for (SandboxApp app : importedSandboxApps(context)) imports.add(app.pkg());
            } else {
                if (!Container.eligible(context, pkg)) return failed("不支持跳转该系统或受限包名：" + pkg);
                if (!bridge.isInstalled(pkg)) return failed("该应用尚未导入沙盒，请先在迹点沙盒中导入");
            }

            Uri uri = dispatchUri(url);
            NdefMessage message = buildNdefMessage(uri, pkg);
            Intent intent = buildNdefIntent(uri, pkg, message);
            ActivityInfo match = pickActivity(bridge.queryIntentActivities(intent, null), pkg, imports);
            if (pkg.isEmpty() && imports.isEmpty()) return failed("沙盒内还没有已导入的应用，请先导入测试应用");
            DispatchMode mode = DispatchMode.SANDBOX_NDEF;
            if (match == null) {
                intent = buildViewIntent(uri, pkg, message);
                String type = intent.resolveTypeIfNeeded(context.getContentResolver());
                match = pickActivity(bridge.queryIntentActivities(intent, type), pkg, imports);
                mode = DispatchMode.SANDBOX_VIEW;
            }
            if (match != null) {
                if (beforeLaunch != null) beforeLaunch.accept(match.packageName);
                intent.setPackage(match.packageName).setComponent(new ComponentName(match.packageName, match.name));
                bridge.startActivity(intent);
                String prefix = mode == DispatchMode.SANDBOX_NDEF ? "已向沙盒应用发送 NFC 标签：" : "已通过链接跳转到沙盒应用：";
                return new DispatchOutcome(true, prefix + sandboxLabel(context, match.packageName), mode);
            }
            if (pkg.isEmpty()) return failed("未找到可接收该 NFC 链接的沙盒应用，请手动选择目标沙盒应用");

            Intent launch = bridge.getLaunchIntentForPackage(pkg);
            if (launch == null) return failed("未找到可启动的沙盒入口：" + sandboxLabel(context, pkg));
            if (!url.isEmpty()) launch.setData(uri);
            if (beforeLaunch != null) beforeLaunch.accept(pkg);
            bridge.startActivity(attachMessage(launch, pkg, message));
            return new DispatchOutcome(true, "目标沙盒应用未声明该链接协议，已启动并附带 NFC 数据：" +
                sandboxLabel(context, pkg), DispatchMode.SANDBOX_LAUNCHER);
        } catch (RuntimeException | LinkageError e) {
            return failed("沙盒跳转失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    static DispatchOutcome dispatchToHost(Context context, String rawUrl, String rawPkg) {
        String url = trim(rawUrl);
        String pkg = trim(rawPkg);
        if (url.isEmpty() && pkg.isEmpty()) return failed("请输入 URL 地址或选择目标应用");
        try {
            Uri uri = dispatchUri(url);
            NdefMessage message = buildNdefMessage(uri, pkg);
            try {
                context.startActivity(buildNdefIntent(uri, pkg, message));
                return new DispatchOutcome(true, "已向本机应用发送 NFC 标签：" + (url.isEmpty() ? pkg : url),
                    DispatchMode.HOST_NDEF);
            } catch (RuntimeException unavailable) {
                context.startActivity(buildViewIntent(uri, pkg, message));
                return new DispatchOutcome(true, "已通过链接打开：" + uri, DispatchMode.HOST_VIEW);
            }
        } catch (RuntimeException e) {
            return failed("发送失败：" + e.getMessage());
        }
    }

    private static final int HISTORY_LIMIT = 50;
    private static final Comparator<HistoryItem> ORDER = Comparator.comparing(HistoryItem::favorite).reversed()
        .thenComparing(Comparator.comparingLong(HistoryItem::timestamp).reversed());

    private static SharedPreferences history(Context context) {
        return context.getSharedPreferences("nfc_history", Context.MODE_PRIVATE);
    }

    static List<HistoryItem> loadHistory(Context context) {
        List<HistoryItem> items = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(history(context).getString("history", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null || !o.has("id")) continue;
                String url = o.optString("url");
                String pkg = o.optString("packageName");
                items.add(new HistoryItem(o.optLong("id"), url + pkg, url, pkg, o.optString("type"),
                    o.optLong("timestamp"), o.optString("name"), o.optBoolean("favorite")));
            }
        } catch (JSONException ignored) {
            // An unreadable history should not prevent scanning another tag.
        }
        items.sort(ORDER);
        return items;
    }

    private static List<HistoryItem> saveHistory(Context context, List<HistoryItem> items) {
        items.sort(ORDER);
        if (items.size() > HISTORY_LIMIT) items.subList(HISTORY_LIMIT, items.size()).clear();
        JSONArray array = new JSONArray();
        for (HistoryItem item : items) {
            try {
                array.put(new JSONObject().put("id", item.id()).put("url", item.url())
                    .put("packageName", item.packageName()).put("type", item.type())
                    .put("timestamp", item.timestamp()).put("name", item.name()).put("favorite", item.favorite()));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
        history(context).edit().putString("history", array.toString()).apply();
        return items;
    }

    static List<HistoryItem> addHistory(Context context, String url, String packageName, String type) {
        String link = trim(url);
        String pkg = trim(packageName);
        List<HistoryItem> items = loadHistory(context);
        if (link.isEmpty() && pkg.isEmpty()) return items;
        long now = System.currentTimeMillis();
        HistoryItem previous = null;
        for (HistoryItem item : items) {
            // Keep IDs and recency distinct even for two reads in the same millisecond.
            now = Math.max(now, item.timestamp() + 1);
            if (link.equals(item.url()) && pkg.equals(item.packageName())) previous = item;
        }
        if (previous != null) items.remove(previous);
        items.add(new HistoryItem(previous == null ? now : previous.id(), link + pkg, link, pkg,
            trim(type), now, previous == null ? "" : previous.name(), previous != null && previous.favorite()));
        return saveHistory(context, items);
    }

    static List<HistoryItem> toggleFavorite(Context context, long id) {
        List<HistoryItem> items = loadHistory(context);
        items.replaceAll(item -> item.id() != id ? item : new HistoryItem(id, item.content(), item.url(),
            item.packageName(), item.type(), item.timestamp(), item.name(), !item.favorite()));
        return saveHistory(context, items);
    }

    static List<HistoryItem> renameHistory(Context context, long id, String newName) {
        List<HistoryItem> items = loadHistory(context);
        items.replaceAll(item -> item.id() != id ? item : new HistoryItem(id, item.content(), item.url(),
            item.packageName(), item.type(), item.timestamp(), trim(newName), item.favorite()));
        return saveHistory(context, items);
    }

    static List<HistoryItem> deleteHistory(Context context, long id) {
        List<HistoryItem> items = loadHistory(context);
        items.removeIf(item -> item.id() == id);
        return saveHistory(context, items);
    }

    static List<HistoryItem> clearHistory(Context context) {
        return saveHistory(context, new ArrayList<>());
    }
}
