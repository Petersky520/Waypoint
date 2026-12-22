package dev.waypoint.box;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import top.niunaijun.blackbox.BlackBoxCore;

public final class PlaybackService extends Service {
    static volatile String active;
    static volatile Uri activeSource;
    private static final String CHANNEL = "test-playback";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Uri source;
    private int id;
    private boolean started;
    private int consecutiveFailures;
    private final Runnable tick = this::update;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        PendingIntent stop = PendingIntent.getService(this, 0,
            new Intent(this, PlaybackService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"沙盒模拟",NotificationManager.IMPORTANCE_LOW));
        startForeground(23,new Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.ic_box).setContentTitle("迹点沙盒 · 模拟中")
            .setContentText("正在同步定位和步频，断开将停止容器内副本")
            .setOngoing(true).addAction(new Notification.Action.Builder(null,"断开",stop).build()).build());
        Container.worker.post(() -> {
            id = startId;
            String pkg = intent == null ? null : intent.getStringExtra("pkg");
            Uri data = intent == null ? null : intent.getData();
            boolean shouldLaunch = intent == null || intent.getBooleanExtra("launch", true);
            if (!BoxApp.ready || !Container.allowed(pkg,0) || !Frame.valid(data)) {
                disconnect();
                stopSelf(startId);
                return;
            }
            if (shouldLaunch || !pkg.equals(active)) {
                disconnect();
            } else {
                Container.worker.removeCallbacks(tick);
            }
            source = data;
            activeSource = data;
            try {
                Container.requireInstalled(this,pkg);
                active = pkg;
                if (!shouldLaunch) started = true;
                update();
            } catch (RuntimeException | LinkageError error) { end("沙盒不可用，请检查测试包与手机是否兼容"); }
        });
        return START_NOT_STICKY;
    }

    private void update() {
        if (active == null) return;
        Frame frame;
        try {
            frame = Frame.read(this, source);
        } catch (SecurityException expired) {
            end("模拟已结束或授权失效，请从迹点重新打开沙盒");
            return;
        } catch (Exception transientError) {
            if (!started || ++consecutiveFailures >= 5) {
                end("模拟已结束或授权失效，请从迹点重新打开沙盒");
                return;
            }
            Container.worker.postDelayed(tick, 1000);
            return;
        }
        try {
            if (!started) Container.reset(active);
            Container.apply(active, frame);
            consecutiveFailures = 0;
            if (!started) {
                if (!BlackBoxCore.get().launchApk(active,0)) {
                    end("找不到可启动的测试应用入口"); return;
                }
                started = true;
            }
            Container.worker.postDelayed(tick,1000);
        } catch (RuntimeException | LinkageError error) {
            if (!started || ++consecutiveFailures >= 5) {
                end("沙盒同步失败，已断开");
                return;
            }
            Container.worker.postDelayed(tick, 1000);
        }
    }

    private void disconnect() {
        Container.worker.removeCallbacks(tick);
        source = null;
        activeSource = null;
        started = false;
        consecutiveFailures = 0;
        String old = active;
        active = null;
        if (old != null) Container.reset(old);
    }
    private void end(String message) {
        disconnect();
        ui.post(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
        stopSelf(id);
    }
    @Override public void onDestroy() {
        Container.worker.post(this::disconnect);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
}
