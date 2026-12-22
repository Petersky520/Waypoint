package dev.waypoint.box;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;
import top.niunaijun.blackbox.BlackBoxCore;

public final class BoxActivity extends Activity {
    private static final int GREEN=0xff008477, INK=0xff132a35, MUTED=0xff5f7380;
    private static final int HERO=0xff10333c, MINT=0xffe5f6f2, MINT_BORDER=0xffbce5dd;
    private static final int CARD_BORDER=0xffe2ecea, AMBER_BG=0xfffff3e3, AMBER_FG=0xff9e5614, AMBER_BORDER=0xfff5d4ac;
    private static final int BLUE_BG=0xffe8f3ff, BLUE_FG=0xff1766b5, BLUE_BORDER=0xffc4dfff;
    private static final int DANGER_BG=0xfffff1ef, DANGER_FG=0xffc93b32, DANGER_BORDER=0xfff7cfca;
    private static final String METER = "dev.waypoint.probe";
    private static final int REQ_ACTIVITY_RECOGNITION = 12;
    private static final int REQ_CAMERA = 13;
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private TextView status;
    private Button disconnect;
    private Button motionPermission;
    private Button cameraPermission;
    private Uri source;
    private File pending;
    private String lastActive;
    private Uri lastActiveSource;
    private final Runnable refresh = new Runnable() {
        public void run() {
            String active = PlaybackService.active;
            Uri activeSource = PlaybackService.activeSource;
            boolean sessionChanged = active != null && source != null && !source.equals(activeSource);
            if (!Objects.equals(lastActive, active) || !Objects.equals(lastActiveSource, activeSource)) render();
            status.setText(sessionChanged ? "已收到新模拟会话，请点「同步模拟并启动」切换" :
                active != null ? "正在同步  ·  " + displayName(active) :
                source != null ? "已收到模拟会话，选择副本启动" : "管理模式\n请从迹点开始模拟，再打开沙盒同步定位与步频。");
            disconnect.setVisibility(active == null ? View.GONE : View.VISIBLE);
            ui.postDelayed(this,1000);
        }
    };
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private <T extends View> T add(LinearLayout parent,T view,int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(top);
        parent.addView(view,lp);
        return view;
    }
    private void color(View view,int bg) {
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
        LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private LinearLayout row() {
        LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    private LinearLayout card(LinearLayout parent, int top) {
        LinearLayout c = add(parent, column(), top);
        surface(c, 0xffffffff, CARD_BORDER, 20);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setElevation(dp(2));
        return c;
    }
    private TextView label(LinearLayout parent,String title,float size,int fg,int top) {
        TextView t=add(parent,new TextView(this),top);
        t.setText(title); t.setTextColor(fg); t.setTextSize(size);
        t.setLineSpacing(dp(3),1);
        if(size>=16) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private Button action(LinearLayout parent,String title,boolean primary,Runnable fn) {
        Button b=new Button(this,null,android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false); b.setText(title); b.setTextSize(14.5f); b.setMinHeight(dp(46));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? 0xffffffff : GREEN);
        surface(b, primary ? GREEN : MINT, primary ? 0 : MINT_BORDER, 14);
        b.setOnClickListener(v->fn.run());
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (parent.getChildCount() > 0) lp.setMarginStart(dp(8));
            parent.addView(b, lp);
        } else {
            add(parent, b, 10);
        }
        return b;
    }
    private void message(String text) {
        runOnUiThread(()-> { if (!isDestroyed()) Toast.makeText(this,text,Toast.LENGTH_LONG).show(); });
    }
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        LinearLayout root=column();
        root.setPadding(dp(18),dp(14),dp(18),dp(32)); scroll.addView(root);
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
        heading.setText("迹点沙盒");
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

        if (!BoxApp.ready) {
            LinearLayout err = card(root, 16);
            label(err,"容器初始化失败。请使用兼容的 Android 9 及以上 ARM 手机。仍可在迹点内预演路线。",15,INK,0);
            return;
        }
        LinearLayout hero = add(root, column(), 14);
        surface(hero, HERO, 0, 20);
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.setElevation(dp(3));
        status=label(hero,"",14.5f,0xffffffff,0);
        disconnect=action(hero,"断开并停止副本",false,()->stopService(new Intent(this,PlaybackService.class)));
        disconnect.setTextColor(DANGER_FG);
        surface(disconnect, DANGER_BG, DANGER_BORDER, 13);

        LinearLayout quickCard = card(root, 14);
        label(quickCard,"应用导入与工具",16,INK,0);
        label(quickCard,"只导入可信且获授权的测试应用。副本可能联网或使用已授予的定位和相机权限。",12.5f,MUTED,4);
        action(quickCard,"从本机应用导入",true,this::installed);
        LinearLayout quickRow = add(quickCard, row(), 10);
        action(quickRow,"选择单个 APK 文件",false,()->{
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/vnd.android.package-archive")
                .addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(picker,42); }
            catch (ActivityNotFoundException e) { message("未找到可用的系统文件选择器"); }
        });
        action(quickRow,"使用内置测试表",false,()->{
            if (Container.imports(this).contains(METER)) launch(METER);
            else files.execute(()->readApk(null));
        });
        Button nfcBtn = action(quickCard,"NFC 模拟",false,()->{
            Intent nfc=new Intent(this,NfcActivity.class);
            if (source!=null) nfc.setData(source);
            startActivity(nfc);
        });
        nfcBtn.setTextColor(BLUE_FG);
        surface(nfcBtn, BLUE_BG, BLUE_BORDER, 14);

        LinearLayout permCard = card(root, 12);
        label(permCard,"沙盒权限",16,INK,0);
        label(permCard,"授权后沙盒内应用可读取拟真计步、使用相机拍照及人脸识别。",12.5f,MUTED,4);
        LinearLayout permRow = add(permCard, row(), 10);
        motionPermission = action(permRow, "", false, this::requestMotionPermission);
        cameraPermission = action(permRow, "", false, this::requestCameraPermission);
        motionPermission.setTextSize(13f);
        cameraPermission.setTextSize(13f);
        updateMotionButton();
        updateCameraButton();

        label(root,"沙盒内的应用",18,INK,20);
        list=add(root,column(),0);
        label(root,"仅支持部分单包应用。部分系统接口或第三方服务可能不可用。移除副本仅清理沙盒内的数据。",12.5f,MUTED,16);
        label(root,"NewBlackbox · Kail Location  /  GPL-3.0\n迹点修改版 1.4 · 不提供担保",11.5f,MUTED,12);
        Button licenseBtn = action(root,"开源许可与来源",false,()->{
            StringBuilder text=new StringBuilder();
            for (String asset:new String[]{"THIRD_PARTY.md","LICENSE.txt"}) {
                try (BufferedReader in=new BufferedReader(new InputStreamReader(getAssets().open(asset), java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while((line=in.readLine())!=null) text.append(line).append('\n');
                } catch (IOException e) { message("请查看源码包内的许可文件"); return; }
            }
            new AlertDialog.Builder(this).setTitle("开源许可").setMessage(text).setPositiveButton("关闭",null).show();
        });
        licenseBtn.setTextColor(MUTED);
        surface(licenseBtn, 0xffffffff, CARD_BORDER, 14);
        receive(getIntent());
    }
    private void receive(Intent intent) {
        source=Frame.valid(intent.getData())?intent.getData():null;
        render();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent);
        if(list!=null) receive(intent);
    }
    @Override protected void onResume() {
        super.onResume();
        updateMotionButton();
        updateCameraButton();
        if (list!=null) { render(); refresh.run(); }
    }
    @Override protected void onPause() {
        ui.removeCallbacks(refresh); super.onPause();
    }
    @Override protected void onDestroy() {
        files.shutdownNow(); discard(); super.onDestroy();
    }
    private void discard() {
        if (pending!=null) { pending.delete(); pending=null; }
    }
    private String displayName(String pkg) {
        String name = clean(Container.imports(this).getString(pkg, null));
        return name.isEmpty() ? pkg : name;
    }
    private String appIdentity(String pkg) {
        String name = displayName(pkg);
        return name.equals(pkg) ? pkg : name + "\n" + pkg;
    }
    private void render() {
        lastActive=PlaybackService.active;
        lastActiveSource=PlaybackService.activeSource;
        list.removeAllViews();
        Map<String,?> items=new TreeMap<>(Container.imports(this).getAll());
        if (items.isEmpty()) {
            LinearLayout empty = card(list, 10);
            label(empty,"暂时没有副本。先从上方导入应用或使用内置测试表。",14,MUTED,0);
        }
        for (String pkg:items.keySet()) {
            if (!Container.allowed(pkg,0)) continue;
            LinearLayout card=card(list, 10);
            label(card, displayName(pkg),17,INK,0);
            label(card,pkg,12.5f,MUTED,2);
            boolean syncingCurrent = pkg.equals(lastActive) &&
                (source == null || source.equals(PlaybackService.activeSource));
            if (!syncingCurrent) {
                action(card,source==null?"启动副本":"同步模拟并启动",true,()->launch(pkg));
            } else {
                action(card,"切回正在同步的副本",false,()->operate(()->{
                    Container.requireInstalled(this,pkg);
                    if (!BlackBoxCore.get().launchApk(pkg,0)) message("未找到可用的启动入口");
                }));
            }
            LinearLayout row=add(card,row(),8);
            for (String title:new String[]{"停止","移除"}) {
                boolean isRemove = title.equals("移除");
                Button btn=new Button(this,null,android.R.attr.borderlessButtonStyle);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,dp(40),1);
                if (row.getChildCount() > 0) lp.setMarginStart(dp(8));
                row.addView(btn,lp);
                btn.setAllCaps(false);
                btn.setText(title);
                btn.setTextSize(13.5f);
                btn.setTypeface(Typeface.DEFAULT_BOLD);
                btn.setTextColor(isRemove ? DANGER_FG : MUTED);
                surface(btn, isRemove ? DANGER_BG : 0xfff3f7f6, isRemove ? DANGER_BORDER : CARD_BORDER, 11);
                btn.setOnClickListener(v->{
                    if(title.equals("停止")) operate(()->{
                        if (pkg.equals(PlaybackService.active)) stopService(new Intent(this,PlaybackService.class));
                        else Container.reset(pkg);
                    });
                    else confirm("移除副本",appIdentity(pkg)+"\n沙盒内的应用数据将被删除。手机原应用不受影响。","移除",()->remove(pkg));
                });
            }
        }
    }
    private void confirm(String title,String body,String button,Runnable ok) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setNegativeButton("取消",null)
            .setPositiveButton(button,(d,w)->ok.run()).show();
    }
    private void operate(Runnable command) {
        Container.worker.post(()->{
            try { command.run(); }
            catch (RuntimeException | LinkageError e) { message("容器操作失败，请检查系统版本和应用兼容性"); }
            runOnUiThread(()->{ if (!isDestroyed()) render(); });
        });
    }
    private void remove(String pkg) {
        operate(()->{
            if (pkg.equals(PlaybackService.active)) { message("请先断开模拟，再移除副本"); return; }
            Container.reset(pkg);
            BlackBoxCore core=BlackBoxCore.get();
            core.uninstallPackageAsUser(pkg,0);
            if (core.isInstalled(pkg,0)) { message("移除未完成，请重试"); return; }
            Container.imports(this).edit().remove(pkg).commit();
        });
    }
    @SuppressLint("InlinedApi") // sdkInt is the runtime SDK supplied by the caller.
    static boolean hasMotionPermission(Context context, int sdkInt) {
        return sdkInt < Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("InlinedApi") // Both permissions are gated by the supplied SDK level.
    static String[] missingLaunchPermissions(Context context, int sdkInt) {
        List<String> missing = new ArrayList<>(2);
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!hasMotionPermission(context, sdkInt)) missing.add(Manifest.permission.ACTIVITY_RECOGNITION);
        return missing.toArray(new String[0]);
    }

    private void updateMotionButton() {
        if (motionPermission != null) {
            boolean granted = hasMotionPermission(this, Build.VERSION.SDK_INT);
            motionPermission.setText(granted ? "运动权限：已授权" : "申请运动权限（未授权）");
            motionPermission.setTextColor(granted ? GREEN : AMBER_FG);
            surface(motionPermission, granted ? MINT : AMBER_BG, granted ? MINT_BORDER : AMBER_BORDER, 13);
        }
    }

    private void requestMotionPermission() {
        if (hasMotionPermission(this, Build.VERSION.SDK_INT)) {
            message("已获得运动权限");
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, REQ_ACTIVITY_RECOGNITION);
        }
    }

    static boolean hasCameraPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void updateCameraButton() {
        if (cameraPermission != null) {
            boolean granted = hasCameraPermission(this);
            cameraPermission.setText(granted ? "相机权限：已授权" : "申请相机权限（未授权）");
            cameraPermission.setTextColor(granted ? GREEN : AMBER_FG);
            surface(cameraPermission, granted ? MINT : AMBER_BG, granted ? MINT_BORDER : AMBER_BORDER, 13);
        }
    }

    private void requestCameraPermission() {
        if (hasCameraPermission(this)) {
            message("已获得相机权限");
        } else {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        updateMotionButton();
        updateCameraButton();
        if (requestCode == REQ_CAMERA) {
            if (hasCameraPermission(this)) {
                message("已获得相机权限");
            } else if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                offerPermissionSettings("未授予相机权限，请前往系统应用权限设置手动开启「相机」权限。");
            } else {
                message("未授予相机权限");
            }
            return;
        }
        if (requestCode != REQ_ACTIVITY_RECOGNITION) return;
        if (hasMotionPermission(this, Build.VERSION.SDK_INT)) {
            message("已获得运动权限");
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                !shouldShowRequestPermissionRationale(Manifest.permission.ACTIVITY_RECOGNITION)) {
            offerPermissionSettings("未授予健身运动权限，请前往系统应用权限设置手动开启「健身运动」权限。");
        } else {
            message("未授予运动权限");
        }
    }

    private void offerPermissionSettings(String explanation) {
        new AlertDialog.Builder(this)
            .setMessage(explanation)
            .setPositiveButton("前往设置", (dialog, which) -> {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
                } catch (ActivityNotFoundException e) {
                    message("未找到应用权限设置");
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void launch(String pkg) {
        Uri selected=source;
        if (selected==null) {
            operate(()->{
                Container.requireInstalled(this,pkg);
                if (!BlackBoxCore.get().launchApk(pkg,0)) message("未找到可用的启动入口");
            });
            return;
        }
        confirm("启动测试副本",appIdentity(pkg)+"\n将重启该副本，向其提供本次模拟定位和步频。切换应用或断开模拟会停止正在同步的副本。","同步并启动",()->{
            String[] missing = missingLaunchPermissions(this, Build.VERSION.SDK_INT);
            if (missing.length > 0) requestPermissions(missing, 11);
            try {
                startForegroundService(new Intent(this,PlaybackService.class).setData(selected)
                    .putExtra("pkg",pkg));
            } catch (RuntimeException e) { message("授权过期或系统限制了后台运行，请从迹点重新进入"); }
        });
    }
    record Candidate(String pkg, String label) {}

    static String clean(CharSequence input) {
        if (input == null) return "";
        String s = input.toString().replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
        return s.substring(0, Math.min(64, s.length()));
    }

    private static boolean usableLabel(String label, String pkg, ApplicationInfo ai) {
        return !label.isEmpty() && !label.equals(pkg) && !label.equals(ai.name);
    }

    static String resolveLabel(PackageManager pm, ResolveInfo info) {
        if (info == null || info.activityInfo == null || info.activityInfo.applicationInfo == null) return "";
        ActivityInfo act = info.activityInfo;
        ApplicationInfo ai = act.applicationInfo;
        String pkg = ai.packageName != null ? ai.packageName : "";
        if (pm == null) return pkg;

        // A missing resource in one source should not prevent trying the others.
        try {
            String label = clean(ai.loadLabel(pm));
            if (usableLabel(label, pkg, ai)) return label;
        } catch (RuntimeException ignored) {}
        try {
            String label = clean(info.loadLabel(pm));
            if (usableLabel(label, pkg, ai) && !label.equals(act.name)) return label;
        } catch (RuntimeException ignored) {}
        try {
            String label = clean(pm.getApplicationInfo(pkg, 0).loadLabel(pm));
            if (usableLabel(label, pkg, ai)) return label;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {}
        if (ai.sourceDir != null) {
            try {
                PackageInfo archive = pm.getPackageArchiveInfo(ai.sourceDir, 0);
                if (archive != null && archive.applicationInfo != null) {
                    archive.applicationInfo.sourceDir = ai.sourceDir;
                    archive.applicationInfo.publicSourceDir = ai.sourceDir;
                    String label = clean(archive.applicationInfo.loadLabel(pm));
                    if (usableLabel(label, pkg, ai)) return label;
                }
            } catch (RuntimeException ignored) {}
        }
        return pkg;
    }

    static List<Candidate> installedCandidates(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        SharedPreferences imports = Container.imports(context);
        Map<String, Candidate> byPackage = new HashMap<>();
        for (ResolveInfo info : pm.queryIntentActivities(main, 0)) {
            if (info == null || info.activityInfo == null || info.activityInfo.applicationInfo == null) continue;
            ApplicationInfo ai = info.activityInfo.applicationInfo;
            String pkg = ai.packageName;
            if (METER.equals(pkg) || !Container.allowed(pkg, ai.flags) || imports.contains(pkg)) continue;
            if (ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0) continue;
            Candidate previous = byPackage.get(pkg);
            if (previous == null || previous.label().equals(pkg)) {
                byPackage.put(pkg, new Candidate(pkg, resolveLabel(pm, info)));
            }
        }
        List<Candidate> apps = new ArrayList<>(byPackage.values());
        apps.sort(Comparator.comparing(Candidate::label, Collator.getInstance(Locale.getDefault()))
            .thenComparing(Candidate::pkg));
        return apps;
    }

    static String[] candidateLabels(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::label).toArray(String[]::new);
    }

    private void installed() {
        files.execute(()->{
            List<Candidate> apps = installedCandidates(this);
            runOnUiThread(()->{
                if (isDestroyed() || isFinishing()) return;
                if (apps.isEmpty()) { message("没有可导入的单包应用，系统应用和拆分包已过滤"); return; }
                new AlertDialog.Builder(this).setTitle("选择已安装的单包应用")
                    .setItems(candidateLabels(apps), (d,i)->approve(apps.get(i).pkg(), apps.get(i).label(), null))
                    .setNegativeButton("取消",null).show();
            });
        });
    }
    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if (code!=42 || result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri file=data.getData();
        if (!"content".equals(file.getScheme())) { message("请选择系统文件中的 APK"); return; }
        message("正在检查 APK…");
        files.execute(()->readApk(file));
    }
    private void readApk(Uri file) {
        File tmp=null;
        try {
            tmp=File.createTempFile("import-",".apk",getCacheDir());
            try (InputStream in=file==null ? getAssets().open("test-meter.apk") : getContentResolver().openInputStream(file);
                 OutputStream out=new FileOutputStream(tmp)) {
                byte[] buf=new byte[65536]; long size=0;
                for (int n; (n=in.read(buf))!=-1;) {
                    if ((size+=n)>512L*1024*1024 || Thread.interrupted()) throw new IOException();
                    out.write(buf,0,n);
                }
            }
            String path=tmp.getAbsolutePath();
            PackageInfo info=getPackageManager().getPackageArchiveInfo(path,PackageManager.GET_SIGNING_CERTIFICATES);
            if (info==null || info.applicationInfo==null || info.signingInfo==null ||
                info.splitNames!=null && info.splitNames.length>0 || !Container.eligible(this,info.packageName)) throw new IOException();
            // Reserve this identity for the exact guest bundled inside the signed app.
            if ((file==null) != METER.equals(info.packageName)) throw new IOException();
            info.applicationInfo.sourceDir=path;
            info.applicationInfo.publicSourceDir=path;
            String label=clean(info.applicationInfo.loadLabel(getPackageManager()));
            String title=label.isEmpty() ? info.packageName : label;
            File checked=tmp;
            runOnUiThread(()->{
                if(isDestroyed() || isFinishing()) { checked.delete(); return; }
                if (file==null) {
                    operate(()->{
                        try {
                            if (!Container.install(this,METER,"迹点测试表",checked)) {
                                message("无法添加测试表，请检查本机兼容性");
                                return;
                            }
                            runOnUiThread(()->{
                                if (isDestroyed() || isFinishing()) return;
                                if (source!=null && hasWindowFocus()) launch(METER);
                                else message("测试表已加入沙盒。开始模拟后选择它即可验证。");
                            });
                        } finally { checked.delete(); }
                    });
                } else approve(info.packageName,title,checked);
            });
        } catch (IOException | RuntimeException e) {
            if(tmp!=null) tmp.delete();
            message("不支持此文件。请选择已签名的单个测试 APK，最大 512 MB。");
        }
    }
    private void approve(String pkg,String label,File apk) {
        discard(); pending=apk;
        new AlertDialog.Builder(this).setTitle("导入到迹点沙盒")
            .setMessage(label+"\n"+pkg+"\n\n副本与迹点共享权限和存储，可能联网或使用已授权的定位和相机。请确认来源可信且获得测试授权。")
            .setPositiveButton("导入",(d,w)->{
                pending=null;
                operate(()->{
                    try {
                        message(Container.install(this,pkg,label,apk)?"已导入沙盒":"导入失败。请检查是否已导入、包格式及 CPU 架构。");
                    } finally { if(apk!=null) apk.delete(); }
                });
            }).setNegativeButton("取消",null).setOnDismissListener(d->discard()).show();
    }
}
