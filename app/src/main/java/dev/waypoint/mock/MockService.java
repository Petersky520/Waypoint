package dev.waypoint.mock;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.*;
import android.net.Uri;
import java.util.Random;
import java.util.UUID;
import org.json.*;

public final class MockService extends Service {
    private static final String GPS = LocationManager.GPS_PROVIDER;
    private static final String CHANNEL = "playback";
    private static final int ID = 7;
    private static volatile String status = "{}";
    private static volatile Uri session;
    static Uri session() { return session; }

    private static MockService instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager manager;
    private Track track;
    private JSONObject plan;
    private boolean installed, paused, sandbox;
    private RunningSession running;
    private long origin, pausedAt;
    private final Runnable tick = this::update;

    static String state() { return status; }

    // Called on the UI thread, which also serializes service lifecycle callbacks.
    static void control(Context context, String command, String json) {
        try {
            if ("start".equals(command) && instance == null) {
                status = "{\"pending\":true}";
                context.startForegroundService(new Intent(context, MockService.class).putExtra("plan", json));
            } else if (instance != null && instance.track != null) {
                if ("stop".equals(command)) instance.finish("");
                else if ("pause".equals(command)) instance.toggle();
            }
        } catch (RuntimeException ex) {
            status = "{\"error\":\"系统未允许启动，请回到前台再试\"}";
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        manager = getSystemService(LocationManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "模拟定位", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            finish("");
            return START_NOT_STICKY;
        }
        if (track != null) return START_NOT_STICKY;
        try {
            startForeground(ID, notification("正在准备模拟定位"));
            plan = new JSONObject(intent.getStringExtra("plan"));
            JSONArray data = plan.getJSONArray("points");
            if (data.length() > 500) throw new IllegalArgumentException("最多支持 500 个路线点");
            Track.Point[] points = new Track.Point[data.length()];
            for (int i=0; i<points.length; i++) {
                JSONArray p = data.getJSONArray(i);
                points[i] = new Track.Point(p.getDouble(0), p.getDouble(1));
            }
            int loops = plan.optInt("loops", 1);
            boolean infinite = plan.optBoolean("infinite", false);
            boolean jitter = plan.optBoolean("jitter", false);
            if (!infinite && plan.has("loops") && plan.optDouble("loops") != loops)
                throw new IllegalArgumentException("循环次数应为整数");
            track = new Track(points, plan.getDouble("speed"), loops, infinite);
            sandbox = plan.getBoolean("sandbox");
            running = new RunningSession(track, plan.getInt("cadence"), jitter, new Random());
            if (sandbox) session = Uri.parse("content://dev.waypoint.mock.session/" + UUID.randomUUID());
            else installProvider();
            origin = SystemClock.elapsedRealtime();
            update();
            if (track != null) refreshNotification(arrived);
        } catch (SecurityException e) {
            finish("请在开发者选项中选择「迹点」作为模拟位置信息应用");
        } catch (IllegalArgumentException e) {
            finish(e.getMessage() == null ? "请检查坐标和速度" : e.getMessage());
        } catch (JSONException | RuntimeException e) {
            finish("无法启动模拟，请检查定位设置与系统授权");
        }
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("WrongConstant") // Legacy Android uses Criteria's two matching int constants.
    private void installProvider() {
        if (!MainActivity.authorized(this)) throw new SecurityException();
        if (Build.VERSION.SDK_INT >= 31) {
            manager.addTestProvider(GPS, new ProviderProperties.Builder()
                .setHasSatelliteRequirement(true).setHasSpeedSupport(true).setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_HIGH)
                .setAccuracy(ProviderProperties.ACCURACY_FINE).build());
        } else {
            manager.addTestProvider(GPS, false, true, false, false, false, true, true,
                android.location.Criteria.POWER_HIGH, android.location.Criteria.ACCURACY_FINE);
        }
        installed = true;
        manager.setTestProviderEnabled(GPS, true);
    }

    private void toggle() {
        long now = SystemClock.elapsedRealtime();
        if (paused) origin += now - pausedAt;
        else pausedAt = now;
        paused = !paused;
        handler.removeCallbacks(tick);
        update();
        if (track != null) refreshNotification(arrived);
    }

    private boolean arrived;
    private void update() {
        long elapsed = (paused ? pausedAt : SystemClock.elapsedRealtime()) - origin;
        RunningSession.Sample fix = running.sample(elapsed, paused);
        Location loc = new Location(GPS);
        loc.setLatitude(fix.point().lat());
        loc.setLongitude(fix.point().lon());
        loc.setAccuracy(fix.accuracy());
        loc.setSpeed(fix.speed());
        if (loc.getSpeed() > 0) loc.setBearing(fix.bearing());
        loc.setTime(System.currentTimeMillis());
        loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        try {
            if (!sandbox) {
                if (!MainActivity.authorized(this)) throw new SecurityException();
                manager.setTestProviderLocation(GPS, loc);
            }
            status = new JSONObject().put("plan", plan).put("paused", paused)
                .put("arrived", fix.arrived()).put("elapsed", fix.elapsed())
                .put("steps", fix.steps()).put("cadence", fix.cadence()).put("accuracy", loc.getAccuracy())
                .put("lap", fix.lap()).put("loops", track.loops).put("infinite", track.infinite)
                .put("lapDistance", fix.lapDistance()).put("lapLength", track.lapLength)
                .put("sampleTime", SystemClock.elapsedRealtime())
                .put("speedMps", loc.getSpeed()).put("bearing", loc.getBearing())
                .put("lat", loc.getLatitude()).put("lon", loc.getLongitude())
                .put("distance", fix.meters()).put("length", track.length).toString();
            if (fix.arrived() && !arrived) {
                arrived = true;
                refreshNotification(true);
            }
            handler.postDelayed(tick, 1000);
        } catch (JSONException | RuntimeException ex) {
            finish("模拟已中断，请检查开发者选项中的模拟位置授权");
        }
    }

    private Notification notification(String text) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, MockService.class).setAction("stop"), flags);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_pin)
            .setContentTitle(sandbox ? "迹点 · 沙盒模式" : "迹点 · 系统定位").setContentText(text).setOngoing(true)
            .setContentIntent(open).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null, "停止模拟", stop).build()).build();
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void refreshNotification(boolean done) {
        String text = done ? "已到达终点，保持模拟位置" : paused ? "已暂停，保持当前位置" :
            track.length == 0 ? "正在模拟固定位置" : track.infinite ? "正在无限循环回放路线" :
            track.loops > 1 ? "正在循环回放路线" : "正在回放路线";
        getSystemService(NotificationManager.class).notify(ID, notification(text));
    }

    private void finish(String error) {
        cleanup();
        track = null;
        status = error.isEmpty() ? "{}" : "{\"error\":" + JSONObject.quote(error) + "}";
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void cleanup() {
        handler.removeCallbacks(tick);
        Uri previous = session;
        session = null;
        if (previous != null) revokeUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (installed) {
            try { manager.removeTestProvider(GPS); }
            catch (RuntimeException ignored) { /* Authorization may have been revoked. */ }
            installed = false;
        }
    }

    @Override public void onDestroy() {
        if (track != null) status = "{}";
        cleanup();
        instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
