package dev.waypoint.mock;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.concurrent.*;

/** Review a single APK from the system picker. Only the system installer installs it. */
@SuppressWarnings("deprecation")
public final class ImportActivity extends Activity {
    static final String APK = "application/vnd.android.package-archive";
    static final String ACTION = "dev.waypoint.mock.SANDBOX";
    private static final int PICK = 10, AUTHORIZE = 11, INSTALL = 12;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView title, info, status;
    private Button next;
    private File archive;
    private String pkg;
    private boolean installed;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(getResources().getDisplayMetrics().density*20);
        group.setPadding(pad,pad,pad,pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(group);
        setContentView(scroll);
        title = label(group,20,"#182c37");
        info = label(group,15,"#40535e");
        status = label(group,14,"#526572");
        next = new Button(this);
        next.setTextColor(Color.WHITE);
        next.setBackgroundColor(Color.rgb(0,132,119));
        group.addView(next);
        Button close = new Button(this);
        close.setText(R.string.close);
        close.setOnClickListener(v -> finish());
        group.addView(close);
        if (saved != null && saved.getString("file") != null) {
            archive = new File(directory(),saved.getString("file"));
            pkg = saved.getString("pkg");
            installed = saved.getBoolean("installed");
            info.setText(saved.getCharSequence("summary"));
            if (installed) {
                title.setText(R.string.installed);
                showCompatibility();
            } else review();
        } else if (saved != null && saved.getBoolean("picking")) {
            waiting();
        } else {
            choose();
        }
    }

    private File directory() { return new File(getCacheDir(),"imports"); }

    private TextView label(LinearLayout parent,int size,String color) {
        TextView text = new TextView(this);
        text.setTextSize(size);
        text.setTextColor(Color.parseColor(color));
        text.setPadding(0,0,0,30);
        parent.addView(text);
        return text;
    }

    private void action(int name, View.OnClickListener listener) {
        next.setText(name);
        next.setOnClickListener(listener);
        next.setVisibility(View.VISIBLE);
    }

    private boolean picking;
    private void waiting() {
        picking = true;
        title.setText(R.string.pick);
        next.setVisibility(View.GONE);
    }

    private void choose() {
        waiting();
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(APK), PICK);
        } catch (ActivityNotFoundException e) {
            picking = false;
            status.setText(R.string.picker_missing);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("picking",picking);
        if (archive != null) {
            state.putString("file",archive.getName());
            state.putString("pkg",pkg);
            state.putBoolean("installed",installed);
            state.putCharSequence("summary",info.getText());
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == PICK) {
            picking = false;
            if (result != RESULT_OK || data == null || data.getData() == null) { finish(); return; }
            inspect(data.getData());
        } else if (request == AUTHORIZE) {
            if (getPackageManager().canRequestPackageInstalls()) review();
            else status.setText(R.string.no_grant);
        } else if (request == INSTALL) {
            if (result == RESULT_OK) {
                installed = true;
                title.setText(R.string.installed);
                showCompatibility();
            } else status.setText(R.string.install_incomplete);
        }
    }

    private File copy(Uri source) throws IOException {
        if (!"content".equals(source.getScheme())) throw new IOException();
        File dir = directory();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        File[] oldFiles = dir.listFiles();
        if (oldFiles != null) for (File file : oldFiles) {
            if (file.lastModified() < System.currentTimeMillis()-86_400_000L) file.delete();
        }
        File target = File.createTempFile("review-", ".apk", dir);
        try (InputStream in = getContentResolver().openInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            if (in == null) throw new IOException();
            byte[] buf = new byte[65536];
            long copied = 0;
            android.os.storage.StorageManager storage = getSystemService(android.os.storage.StorageManager.class);
            long room = Math.min(dir.getUsableSpace(), storage.getAllocatableBytes(storage.getUuidForPath(dir)));
            for (int count; (count=in.read(buf))!=-1;) {
                copied += count;
                if (Thread.currentThread().isInterrupted() || copied > room) throw new IOException();
                out.write(buf,0,count);
            }
        } catch (IOException | RuntimeException e) {
            target.delete();
            throw e;
        }
        return target;
    }

    private void inspect(Uri source) {
        title.setText(R.string.reading);
        next.setVisibility(View.GONE);
        worker.execute(() -> {
            File file = null;
            try {
                file = copy(source);
                PackageInfo meta = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(),0);
                if (meta == null || meta.applicationInfo == null || meta.packageName == null)
                    throw new IOException();
                File verified = file;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        verified.delete();
                        return;
                    }
                    archive = verified;
                    pkg = meta.packageName;
                    String version = meta.versionName == null ? getString(R.string.unknown_version)
                        : meta.versionName.replaceAll("[\\p{Cntrl}\\p{Cf}]"," ");
                    info.setText(getString(R.string.package_summary,pkg,version,meta.applicationInfo.minSdkVersion));
                    review();
                });
            } catch (IOException | RuntimeException e) {
                if (file != null) file.delete();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    archive = null;
                    title.setText(R.string.unreadable);
                    status.setText(R.string.invalid_apk);
                    action(R.string.choose_again,v -> choose());
                });
            }
        });
    }

    private void review() {
        if (pkg == null) return;
        title.setText(R.string.review);
        status.setText(R.string.notice);
        action(R.string.install,v -> install());
    }

    static Intent installIntent(Context context, File file) {
        Uri uri = FileProvider.getUriForFile(context,"dev.waypoint.mock.imports",file);
        return new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri,APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_RETURN_RESULT,true);
    }

    private void install() {
        if (archive == null || !archive.isFile()) {
            status.setText(R.string.cleared);
            archive = null;
            action(R.string.choose_again,v -> choose());
            return;
        }
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                status.setText(R.string.authorize);
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())), AUTHORIZE);
                return;
            }
            startActivityForResult(installIntent(this,archive), INSTALL);
        } catch (ActivityNotFoundException | SecurityException e) {
            status.setText(R.string.installer_missing);
        }
    }

    static Intent receiverIntent(String pkg, Uri uri) {
        return new Intent(ACTION).setData(uri).setPackage(pkg)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private void showCompatibility() {
        Uri probe = Uri.parse("content://dev.waypoint.mock.session/check");
        boolean supported = !getPackageManager().queryIntentActivities(receiverIntent(pkg,probe),
            PackageManager.MATCH_DEFAULT_ONLY).isEmpty();
        if (!supported) {
            status.setText(R.string.incompatible);
            next.setVisibility(View.GONE);
        } else if (MockService.session() == null) {
            status.setText(R.string.compatible);
            action(R.string.back,v -> finish());
        } else {
            status.setText(R.string.share_notice);
            action(R.string.share,v -> {
                Uri session = MockService.session();
                if (session == null) { showCompatibility(); return; }
                try {
                    startActivity(receiverIntent(pkg,session));
                    finish();
                } catch (ActivityNotFoundException | SecurityException e) {
                    status.setText(R.string.open_failed);
                }
            });
        }
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        if (archive != null && isFinishing()) archive.delete();
        super.onDestroy();
    }
}
