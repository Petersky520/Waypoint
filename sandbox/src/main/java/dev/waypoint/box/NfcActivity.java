package dev.waypoint.box;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.waypoint.box.NfcSimulation.DispatchOutcome;
import dev.waypoint.box.NfcSimulation.HistoryItem;
import dev.waypoint.box.NfcSimulation.ParsedTag;
import dev.waypoint.box.NfcSimulation.SandboxApp;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class NfcActivity extends Activity {
    private static final int GREEN = 0xff008477, INK = 0xff132a35, MUTED = 0xff5f7380;
    private static final int HERO = 0xff10333c, MINT = 0xffe5f6f2, MINT_BORDER = 0xffbce5dd;
    private static final int CARD_BORDER = 0xffe2ecea, INPUT_BG = 0xfff4f8f7, INPUT_BORDER = 0xffd7e4e2;
    private static final int RED = 0xffc93b32, RED_BG = 0xfffff1ef, RED_BORDER = 0xfff7cfca;
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private NfcAdapter nfcAdapter;
    private boolean foregroundEnabled;
    private Uri source;
    private boolean sandboxMode = true;
    private boolean manualTarget;
    private boolean updatingTarget;
    private TextView statusView, syncView, tagDetails, appName, appPackage, resultView;
    private LinearLayout tagCard, historyList;
    private Button sandboxButton, hostButton, picker, sendButton;
    private EditText urlInput, pkgInput;
    private final Runnable refreshSync = new Runnable() {
        @Override public void run() {
            updateSyncState();
            ui.postDelayed(this, 1000);
        }
    };

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void color(View view, int bg) {
        surface(view, bg, 0, 16);
    }

    private void surface(View view, int bg, int stroke, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        shape.setCornerRadius(dp(radiusDp));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        view.setBackground(shape);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private <T extends View> T add(LinearLayout parent, T view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(view, params);
        return view;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout layout = add(parent, column(), 12);
        surface(layout, 0xffffffff, CARD_BORDER, 20);
        layout.setPadding(dp(16), dp(14), dp(16), dp(14));
        layout.setElevation(dp(2));
        return layout;
    }

    private TextView label(LinearLayout parent, String title, float size, int fg, int top) {
        TextView text = add(parent, new TextView(this), top);
        text.setText(title);
        text.setTextSize(size);
        text.setTextColor(fg);
        text.setLineSpacing(dp(3), 1);
        if (size >= 16) text.setTypeface(Typeface.DEFAULT_BOLD);
        return text;
    }

    private TextView banner(LinearLayout parent) {
        TextView text = label(parent, "", 13.5f, GREEN, 10);
        text.setPadding(dp(14), dp(12), dp(14), dp(12));
        return text;
    }

    private void style(Button button, boolean primary) {
        button.setTextColor(primary ? 0xffffffff : GREEN);
        surface(button, primary ? GREEN : MINT, primary ? 0 : MINT_BORDER, 13);
    }

    private Button action(LinearLayout parent, String title, Runnable click) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setText(title);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setMinHeight(dp(44));
        button.setPadding(dp(10), dp(6), dp(10), dp(6));
        button.setOnClickListener(v -> click.run());
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            if (parent.getChildCount() > 0) params.setMarginStart(dp(8));
            parent.addView(button, params);
        } else {
            add(parent, button, 10);
        }
        style(button, false);
        return button;
    }

    private void heading(LinearLayout parent, String title, String clear, Runnable click) {
        LinearLayout row = add(parent, new LinearLayout(this), 0);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView text = label(row, title, 17, INK, 0);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 2));
        Button clearBtn = action(row, clear, click);
        clearBtn.setMinHeight(dp(36));
        clearBtn.setTextSize(13);
    }

    private EditText input(LinearLayout parent, String hint) {
        EditText field = add(parent, new EditText(this), 10);
        field.setHint(hint);
        field.setHintTextColor(0xff7d909c);
        field.setTextSize(14.5f);
        field.setTextColor(INK);
        field.setMinHeight(dp(48));
        field.setPadding(dp(14), dp(10), dp(14), dp(10));
        surface(field, INPUT_BG, INPUT_BORDER, 13);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        return field;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Uri data = getIntent().getData();
        source = Frame.valid(data) ? data : null;
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        LinearLayout root = column();
        root.setPadding(dp(18), dp(14), dp(18), dp(32));
        scroll.addView(root);
        setContentView(scroll);

        LinearLayout topBar = add(root, row(), 0);
        Button back = new Button(this, null, android.R.attr.borderlessButtonStyle);
        back.setText("←");
        back.setTextSize(20);
        back.setTextColor(INK);
        back.setPadding(0, 0, 0, 0);
        back.setContentDescription("返回");
        surface(back, 0xffffffff, CARD_BORDER, 12);
        back.setOnClickListener(v -> finish());
        topBar.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView heading = new TextView(this);
        heading.setText("NFC 模拟");
        heading.setTextSize(22);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextColor(INK);
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(0, -2, 1);
        headLp.setMarginStart(dp(12));
        topBar.addView(heading, headLp);
        TextView badge = new TextView(this);
        badge.setText("NewBlackbox");
        badge.setTextSize(11.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(GREEN);
        badge.setPadding(dp(10), dp(5), dp(10), dp(5));
        surface(badge, MINT, MINT_BORDER, 99);
        topBar.addView(badge, new LinearLayout.LayoutParams(-2, -2));

        statusView = banner(root);
        surface(statusView, HERO, 0, 16);
        statusView.setTextColor(0xffffffff);
        statusView.setElevation(dp(2));
        syncView = banner(root);

        tagCard = card(root);
        heading(tagCard, "最近读取的标签", "清除", () -> {
            tagDetails.setText("");
            tagCard.setVisibility(View.GONE);
        });
        tagDetails = label(tagCard, "", 13.5f, MUTED, 6);
        tagCard.setVisibility(View.GONE);

        LinearLayout target = card(root);
        label(target, "发送目标", 16, INK, 0);
        LinearLayout modes = add(target, row(), 10);
        modes.setPadding(dp(4), dp(4), dp(4), dp(4));
        surface(modes, 0xffebf2f1, 0, 14);
        sandboxButton = action(modes, "跳转到沙盒应用", () -> setMode(true));
        hostButton = action(modes, "发送到本机应用", () -> setMode(false));

        LinearLayout form = card(root);
        appName = label(form, "", 17, INK, 0);
        appPackage = label(form, "", 13, MUTED, 3);
        picker = action(form, "", () -> {
            if (sandboxMode) pickSandbox();
            else pickHost();
        });
        urlInput = input(form, "https://... 或自定义 Scheme URI");
        pkgInput = input(form, "应用包名（选填，例如 com.example.app）");
        pkgInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (!updatingTarget) manualTarget = true;
                renderTarget();
            }
        });
        sendButton = action(form, "模拟发送 NFC", this::send);
        style(sendButton, true);
        resultView = banner(root);
        resultView.setVisibility(View.GONE);

        LinearLayout history = add(root, column(), 20);
        heading(history, "历史记录", "清空", this::confirmClear);
        historyList = add(history, column(), 0);
        label(root, "NFC 模拟仅向沙盒或本机应用发送软件 Intent，不会发射射频信号。请先核对标签内容，再发送给可信应用。",
            13, MUTED, 18);

        if (saved != null) {
            sandboxMode = saved.getBoolean("sandbox", true);
            urlInput.setText(saved.getString("url", ""));
            setPackageText(saved.getString("pkg", ""), saved.getBoolean("manual"));
            String details = saved.getString("tag", "");
            if (!details.isEmpty()) {
                tagDetails.setText(details);
                tagCard.setVisibility(View.VISIBLE);
            }
        }
        setMode(sandboxMode);
        renderHistory(NfcSimulation.loadHistory(this));
        if (saved == null && NfcSimulation.isTagIntent(getIntent())) readIntent(getIntent());
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("sandbox", sandboxMode);
        out.putBoolean("manual", manualTarget);
        out.putString("pkg", selectedPackage());
        out.putString("url", urlInput.getText().toString());
        out.putString("tag", tagDetails.getText().toString());
    }

    private String selectedPackage() {
        return pkgInput.getText().toString().trim();
    }

    private void setPackageText(String pkg, boolean manual) {
        manualTarget = manual;
        updatingTarget = true;
        pkgInput.setText(pkg);
        updatingTarget = false;
    }

    private void setMode(boolean sandbox) {
        sandboxMode = sandbox;
        sandboxButton.setTextColor(sandbox ? GREEN : MUTED);
        hostButton.setTextColor(!sandbox ? GREEN : MUTED);
        surface(sandboxButton, sandbox ? 0xffffffff : 0x00000000, sandbox ? MINT_BORDER : 0, 11);
        surface(hostButton, !sandbox ? 0xffffffff : 0x00000000, !sandbox ? MINT_BORDER : 0, 11);
        sandboxButton.setSelected(sandbox);
        hostButton.setSelected(!sandbox);
        picker.setText(sandbox ? "选择沙盒应用" : "从本机应用选择（可选）");
        refreshTarget();
        updateSyncState();
    }

    private Uri currentSession() {
        if (Frame.valid(source)) return source;
        Uri activeSource = PlaybackService.activeSource;
        return Frame.valid(activeSource) ? activeSource : null;
    }

    private void updateSyncState() {
        if (syncView == null || sendButton == null) return;
        Uri session = currentSession();
        String active = PlaybackService.active;
        if (session != null) {
            if (active != null && session.equals(PlaybackService.activeSource)) {
                syncView.setText("同步模拟已开启 · 正在同步 " + NfcSimulation.sandboxLabel(this, active));
            } else {
                syncView.setText("已收到模拟会话 · 跳转沙盒应用将自动同步定位和步频");
            }
            syncView.setTextColor(GREEN);
            surface(syncView, MINT, MINT_BORDER, 15);
        } else if (active != null) {
            syncView.setText("正在同步模拟 · " + NfcSimulation.sandboxLabel(this, active));
            syncView.setTextColor(GREEN);
            surface(syncView, MINT, MINT_BORDER, 15);
        } else {
            syncView.setText("未开启模拟会话 · 如需同步定位和步频，请先在迹点开始模拟");
            syncView.setTextColor(MUTED);
            surface(syncView, 0xffffffff, CARD_BORDER, 15);
        }
        sendButton.setText(sandboxMode && session != null ? "同步模拟并发送 NFC" : "模拟发送 NFC");
    }

    private boolean imported(String pkg) {
        return Container.allowed(pkg, 0) && Container.imports(this).contains(pkg);
    }

    private void refreshTarget() {
        String active = PlaybackService.active;
        if (!manualTarget) setPackageText(sandboxMode && imported(active) ? active : "", false);
        renderTarget();
    }

    private void renderTarget() {
        String pkg = selectedPackage();
        appName.setVisibility(sandboxMode ? View.VISIBLE : View.GONE);
        appPackage.setVisibility(sandboxMode && !pkg.isEmpty() ? View.VISIBLE : View.GONE);
        if (!sandboxMode) return;
        appName.setText(pkg.isEmpty() ? "自动匹配已导入的沙盒应用" :
            imported(pkg) ? NfcSimulation.sandboxLabel(this, pkg) : "该应用尚未导入沙盒");
        appPackage.setText(pkg);
    }

    private void pickSandbox() {
        List<SandboxApp> apps = NfcSimulation.importedSandboxApps(this);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("选择沙盒应用")
            .setNegativeButton("取消", null);
        if (apps.isEmpty()) {
            dialog.setMessage("沙盒内还没有已导入的应用，请先导入测试应用")
                .setPositiveButton("前往迹点沙盒导入", (d, i) -> {
                    Intent intent = new Intent(this, BoxActivity.class);
                    Uri session = currentSession();
                    if (session != null) intent.setData(session);
                    startActivity(intent);
                }).show();
            return;
        }
        String[] labels = new String[apps.size() + 1];
        labels[0] = "自动匹配沙盒应用";
        for (int i = 0; i < apps.size(); i++) labels[i + 1] = apps.get(i).label();
        dialog.setItems(labels, (d, i) -> setPackageText(i == 0 ? "" : apps.get(i - 1).pkg(), true)).show();
    }

    private void pickHost() {
        picker.setEnabled(false);
        reader.execute(() -> {
            try {
                List<BoxActivity.Candidate> apps = BoxActivity.installedCandidates(this);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    picker.setEnabled(true);
                    if (sandboxMode) return;
                    if (apps.isEmpty()) {
                        showResult(false, "没有可选的本机应用，可手动填写包名");
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle("从本机应用选择")
                        .setItems(BoxActivity.candidateLabels(apps), (d, i) -> setPackageText(apps.get(i).pkg(), true))
                        .setNegativeButton("取消", null).show();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    picker.setEnabled(true);
                    showResult(false, "无法读取本机应用，可手动填写包名");
                });
            }
        });
    }

    private void send() {
        String url = urlInput.getText().toString().trim();
        String pkg = selectedPackage();
        if (!sandboxMode) {
            finishSend(NfcSimulation.dispatchToHost(this, url, pkg), url, pkg, "本机应用", false, false);
            return;
        }
        Uri session = currentSession();
        if (session != null) {
            String[] missing = BoxActivity.missingLaunchPermissions(this, Build.VERSION.SDK_INT);
            if (missing.length > 0) requestPermissions(missing, 11);
        }
        sendButton.setEnabled(false);
        boolean[] synced = new boolean[1];
        Container.worker.post(() -> {
            DispatchOutcome outcome = NfcSimulation.dispatchToSandbox(getApplicationContext(), url, pkg,
                NfcSimulation.blackBoxBridge(), session == null ? null : targetPkg -> {
                    synced[0] = attachSimulation(session, targetPkg);
                });
            runOnUiThread(() -> finishSend(outcome, url, pkg, "沙盒应用", session != null, synced[0]));
        });
    }

    private boolean attachSimulation(Uri session, String targetPkg) {
        try {
            Frame frame = Frame.read(getApplicationContext(), session);
            Container.apply(targetPkg, frame);
            startForegroundService(new Intent(this, PlaybackService.class)
                .setData(session).putExtra("pkg", targetPkg).putExtra("launch", false));
            return true;
        } catch (Exception ignored) {
            // Best-effort sync; NFC dispatch should still proceed if session just ended.
            return false;
        }
    }

    private void finishSend(DispatchOutcome outcome, String url, String pkg, String type,
                            boolean hadSession, boolean synced) {
        if (isFinishing() || isDestroyed()) return;
        sendButton.setEnabled(true);
        String msg = outcome.message();
        if (outcome.ok() && synced) {
            msg = "已同步模拟 · " + msg;
        } else if (outcome.ok() && hadSession) {
            msg = msg + "（模拟会话已失效，请从迹点重新开始模拟）";
        }
        showResult(outcome.ok(), msg);
        if (outcome.ok()) renderHistory(NfcSimulation.addHistory(this, url, pkg, type));
        updateSyncState();
    }

    private void showResult(boolean ok, String text) {
        resultView.setText(text);
        resultView.setTextColor(ok ? GREEN : RED);
        surface(resultView, ok ? MINT : RED_BG, ok ? MINT_BORDER : RED_BORDER, 15);
        resultView.setVisibility(View.VISIBLE);
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setTitle("清空历史记录")
            .setMessage("将删除所有 NFC 历史记录，包括收藏。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清空", (d, i) -> renderHistory(NfcSimulation.clearHistory(this))).show();
    }

    private void rename(HistoryItem item) {
        EditText name = new EditText(this);
        name.setHint("记录名称");
        name.setSingleLine(true);
        name.setText(item.name());
        name.selectAll();
        new AlertDialog.Builder(this).setTitle("重命名").setView(name)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", (d, i) -> renderHistory(
                NfcSimulation.renameHistory(this, item.id(), name.getText().toString()))).show();
    }

    private void fill(String url, String pkg) {
        urlInput.setText(url);
        setPackageText(pkg, true);
        resultView.setVisibility(View.GONE);
    }

    private void renderHistory(List<HistoryItem> items) {
        historyList.removeAllViews();
        if (items.isEmpty()) label(historyList, "暂无历史记录", 14, MUTED, 8);
        SimpleDateFormat date = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        for (HistoryItem item : items) {
            LinearLayout entry = card(historyList);
            if (!item.name().isEmpty()) label(entry, item.name(), 17, INK, 0);
            label(entry, item.content(), 15, INK, 3);
            String detail = item.type() + " • " + date.format(new Date(item.timestamp()));
            label(entry, detail, 13, MUTED, 5);
            entry.setOnClickListener(v -> {
                fill(item.url(), item.packageName());
                urlInput.requestFocus();
                urlInput.requestRectangleOnScreen(new android.graphics.Rect(0, 0,
                    urlInput.getWidth(), urlInput.getHeight()));
            });
            LinearLayout actions = add(entry, row(), 10);
            action(actions, item.favorite() ? "★ 取消收藏" : "☆ 收藏",
                () -> renderHistory(NfcSimulation.toggleFavorite(this, item.id())));
            action(actions, "重命名", () -> rename(item));
            Button del = action(actions, "删除", () -> renderHistory(NfcSimulation.deleteHistory(this, item.id())));
            del.setTextColor(RED);
            surface(del, RED_BG, RED_BORDER, 12);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refreshTarget();
        refreshSync.run();
        statusView.setOnClickListener(null);
        try {
            nfcAdapter = NfcAdapter.getDefaultAdapter(this);
            if (nfcAdapter == null) {
                statusView.setText("当前设备无 NFC 硬件 · 仍可手动模拟并跳转沙盒");
            } else if (!nfcAdapter.isEnabled()) {
                statusView.setText("NFC 未开启 · 点击前往系统设置开启");
                statusView.setOnClickListener(v -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_NFC_SETTINGS));
                    } catch (RuntimeException e) {
                        showResult(false, "请在系统设置中开启 NFC");
                    }
                });
            } else {
                enableDispatch();
                statusView.setText("NFC 状态：正常 · 可贴近物理标签读取");
            }
        } catch (RuntimeException e) {
            statusView.setText("NFC 读取暂不可用 · 仍可手动模拟并跳转沙盒");
        }
    }

    private void enableDispatch() {
        Intent self = new Intent(this, getClass()).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        // The NFC service fills in tag extras. Before Android 12 mutability is the default.
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent pending = PendingIntent.getActivity(this, 0, self, flags);
        IntentFilter link = new IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED);
        for (String scheme : new String[]{"https", "http", "tel", "mailto", "geo", "intent"}) {
            link.addDataScheme(scheme);
        }
        IntentFilter mime = new IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED);
        try {
            mime.addDataType("*/*");
        } catch (IntentFilter.MalformedMimeTypeException e) {
            throw new IllegalStateException(e);
        }
        // TAG_DISCOVERED also catches tags whose URI scheme has no specific NDEF filter.
        IntentFilter[] filters = {link, mime, new IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED),
            new IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED), new IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED)};
        nfcAdapter.enableForegroundDispatch(this, pending, filters, null);
        foregroundEnabled = true;
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refreshSync);
        if (foregroundEnabled) {
            try {
                nfcAdapter.disableForegroundDispatch(this);
            } catch (RuntimeException ignored) {
                // The adapter may have been switched off while this screen was open.
            }
            foregroundEnabled = false;
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        reader.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (NfcSimulation.isTagIntent(intent)) {
            readIntent(intent);
        } else {
            setIntent(intent);
            source = Frame.valid(intent.getData()) ? intent.getData() : null;
            updateSyncState();
        }
    }

    private void readIntent(Intent intent) {
        reader.execute(() -> {
            try {
                ParsedTag tag = NfcSimulation.parseIntent(intent);
                if (tag != null) runOnUiThread(() -> displayTag(tag));
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) showResult(false, "标签读取失败，请重新贴近标签");
                });
            }
        });
    }

    private void displayTag(ParsedTag tag) {
        if (isDestroyed() || isFinishing()) return;
        String summary = "标签 ID：" + tag.tagId() + "\n标签类型：" + tag.tagType() +
            "\n内容：" + (tag.content().isEmpty() ? "无可读取的 NDEF 内容" : tag.content());
        tagDetails.setText(summary);
        tagCard.setVisibility(View.VISIBLE);
        fill(tag.url(), tag.packageName());
        renderHistory(NfcSimulation.addHistory(this, tag.url(), tag.packageName(), tag.tagType()));
    }
}
