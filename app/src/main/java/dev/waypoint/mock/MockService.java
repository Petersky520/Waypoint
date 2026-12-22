package dev.waypoint.mock;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.*;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.*;

public final class MockService extends Service {
    private static final String GPS = LocationManager.GPS_PROVIDER;
    private static final String NETWORK = LocationManager.NETWORK_PROVIDER;
    private static final String CHANNEL = "playback";
    private static final int ID = 7;
    private static volatile String status = "{}";
    private static volatile Uri session;
    private static volatile RootController rootControllerOverride;
    private static volatile Executor rootExecutorOverride;
    static Uri session() { return session; }

    static void setRootHooksForTest(RootController controller, Executor executor) {
        rootControllerOverride = controller;
        rootExecutorOverride = executor;
    }

    private static MockService instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService rootPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "WaypointRoot");
        t.setDaemon(true);
        return t;
    });
    private LocationManager manager;
    private Track track;
    private JSONObject plan;
    private boolean paused, sandbox, rootMode, rootGrantedMockOp, stopped;
    private final List<String> installedProviders = new ArrayList<>(3);
    List<String> activeProviders() { return List.copyOf(installedProviders); }
    private final Object sampleLock = new Object();
    private RunningSession running;
    private long origin, pausedAt, lastSampleTime;
    private final Runnable tick = this::update;

    private RootController rootController() {
        RootController override = rootControllerOverride;
        return override != null ? override : new RootController();
    }

    private Executor rootExecutor() {
        Executor override = rootExecutorOverride;
        return override != null ? override : rootPool;
    }

    static String resolveMode(JSONObject plan) {
        String explicit = plan.optString("mode", "");
        if ("root".equals(explicit) || plan.optBoolean("root", false)) return "root";
        if ("sandbox".equals(explicit)) return "sandbox";
        if ("system".equals(explicit)) return "system";
        return plan.optBoolean("sandbox", false) ? "sandbox" : "system";
    }

    static String state() { return status; }

    /** Advances the active route snapshot on demand so background Handler throttling cannot stale sandbox frames. */
    static String snapshot() {
        MockService current = instance;
        if (current != null && current.sandbox && current.track != null) {
            current.refreshSandboxSnapshotIfStale();
        }
        return status;
    }

    // Called on the UI thread, which also serializes service lifecycle callbacks.
    static void control(Context context, String command, String json) {
        try {
            if ("start".equals(command) && instance == null) {
                status = "{\"pending\":true}";
                context.startForegroundService(new Intent(context, MockService.class).putExtra("plan", json));
            } else if (instance != null) {
                if ("stop".equals(command)) instance.finish("");
                else if ("pause".equals(command) && instance.track != null) instance.toggle();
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
        if (track != null || rootMode) return START_NOT_STICKY;
        instance = this;
        stopped = false;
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
            String mode = resolveMode(plan);
            Track parsedTrack = new Track(points, plan.getDouble("speed"), loops, infinite);
            RunningSession parsedRunning = new RunningSession(parsedTrack, plan.getInt("cadence"), jitter, new Random());
            sandbox = "sandbox".equals(mode);
            rootMode = "root".equals(mode);
            if (rootMode) {
                startRootSession(parsedTrack, parsedRunning);
                return START_NOT_STICKY;
            }
            track = parsedTrack;
            running = parsedRunning;
            if (sandbox) session = Uri.parse("content://dev.waypoint.mock.session/" + UUID.randomUUID());
            else installProviders(false);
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

    private void startRootSession(Track parsedTrack, RunningSession parsedRunning) {
        status = "{\"pending\":true}";
        updateNotification("正在请求 Root 授权…");
        RootController controller = rootController();
        String pkg = getPackageName();
        rootExecutor().execute(() -> {
            RootController.Probe probe = controller.probe();
            boolean grantedOp = probe.granted() && controller.grantMockLocation(pkg);
            Runnable complete = () -> {
                if (stopped || instance != this) {
                    if (grantedOp) {
                        rootExecutor().execute(() -> controller.revokeMockLocation(pkg));
                    }
                    return;
                }
                if (!probe.granted()) {
                    finish(probe.message());
                    return;
                }
                if (!grantedOp && !MainActivity.authorized(this)) {
                    finish("Root 授权模拟位置失败，请检查 Root 管理器权限设置");
                    return;
                }
                rootGrantedMockOp = grantedOp;
                try {
                    track = parsedTrack;
                    running = parsedRunning;
                    installProviders(true);
                    origin = SystemClock.elapsedRealtime();
                    update();
                    if (track != null) refreshNotification(arrived);
                } catch (SecurityException e) {
                    finish("Root 模式下模拟位置授权未生效，请检查 Root 管理器设置");
                } catch (RuntimeException e) {
                    finish("无法启动 Root 模拟，请检查定位设置与系统环境");
                }
            };
            if (Looper.myLooper() == Looper.getMainLooper()) complete.run();
            else handler.post(complete);
        });
    }

    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("WrongConstant") // Legacy Android uses Criteria's two matching int constants.
    private void installProvider(String provider, boolean clearExisting) {
        if (clearExisting) {
            try { manager.removeTestProvider(provider); }
            catch (RuntimeException ignored) {}
        }
        if (Build.VERSION.SDK_INT >= 31) {
            ProviderProperties.Builder props = new ProviderProperties.Builder()
                .setHasSpeedSupport(true).setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_HIGH)
                .setAccuracy(ProviderProperties.ACCURACY_FINE);
            if (GPS.equals(provider)) props.setHasSatelliteRequirement(true);
            else if (NETWORK.equals(provider)) props.setHasNetworkRequirement(true);
            manager.addTestProvider(provider, props.build());
        } else {
            boolean network = NETWORK.equals(provider);
            boolean satellite = GPS.equals(provider);
            manager.addTestProvider(provider, network, satellite, false, false, false, true, true,
                android.location.Criteria.POWER_HIGH, android.location.Criteria.ACCURACY_FINE);
        }
        manager.setTestProviderEnabled(provider, true);
        installedProviders.add(provider);
    }

    private void installProviders(boolean multiProvider) {
        if (!rootGrantedMockOp && !MainActivity.authorized(this)) throw new SecurityException();
        installProvider(GPS, multiProvider);
        if (!multiProvider) return;
        try { installProvider(NETWORK, true); }
        catch (RuntimeException ignored) { /* Secondary provider is best-effort on OEM ROMs. */ }
        if (Build.VERSION.SDK_INT >= 31) {
            try { installProvider(LocationManager.FUSED_PROVIDER, true); }
            catch (RuntimeException ignored) { /* Fused test provider is optional across ROMs. */ }
        }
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

    private void refreshSandboxSnapshotIfStale() {
        long now = SystemClock.elapsedRealtime();
        synchronized (sampleLock) {
            if (stopped || !sandbox || track == null || running == null) return;
            if (now - lastSampleTime < 250) return;
            buildAndPublishSnapshot(now, false);
        }
    }

    private void update() {
        try {
            long now = SystemClock.elapsedRealtime();
            Location loc;
            boolean newlyArrived;
            synchronized (sampleLock) {
                if (stopped || track == null || running == null) return;
                boolean wasArrived = arrived;
                loc = buildAndPublishSnapshot(now, true);
                newlyArrived = !wasArrived && arrived;
            }
            if (!sandbox) {
                if (!rootGrantedMockOp && !MainActivity.authorized(this)) throw new SecurityException();
                for (String provider : installedProviders) {
                    Location target = GPS.equals(provider) ? loc : new Location(loc);
                    if (!GPS.equals(provider)) target.setProvider(provider);
                    manager.setTestProviderLocation(provider, target);
                }
            }
            if (newlyArrived) {
                refreshNotification(true);
            }
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, 1000);
        } catch (RuntimeException ex) {
            finish(rootMode ? "Root 模拟已中断，请检查 Root 授权与定位服务" : "模拟已中断，请检查开发者选项中的模拟位置授权");
        }
    }

    private Location buildAndPublishSnapshot(long now, boolean notifyArrival) {
        long elapsed = (paused ? pausedAt : now) - origin;
        RunningSession.Sample fix = running.sample(elapsed, paused);
        Location loc = new Location(GPS);
        loc.setLatitude(fix.point().lat());
        loc.setLongitude(fix.point().lon());
        loc.setAccuracy(fix.accuracy());
        loc.setSpeed(fix.speed());
        if (loc.getSpeed() > 0) loc.setBearing(fix.bearing());
        loc.setTime(System.currentTimeMillis());
        loc.setElapsedRealtimeNanos(Math.max(1L, SystemClock.elapsedRealtimeNanos()));
        try {
            status = new JSONObject().put("plan", plan).put("mode", sandbox ? "sandbox" : rootMode ? "root" : "system")
                .put("paused", paused)
                .put("arrived", fix.arrived()).put("elapsed", fix.elapsed())
                .put("steps", fix.steps()).put("cadence", fix.cadence()).put("accuracy", loc.getAccuracy())
                .put("lap", fix.lap()).put("loops", track.loops).put("infinite", track.infinite)
                .put("lapDistance", fix.lapDistance()).put("lapLength", track.lapLength)
                .put("sampleTime", now)
                .put("speedMps", loc.getSpeed()).put("bearing", loc.getBearing())
                .put("lat", loc.getLatitude()).put("lon", loc.getLongitude())
                .put("distance", fix.meters()).put("length", track.length).toString();
            lastSampleTime = now;
        } catch (JSONException ex) {
            throw new IllegalStateException(ex);
        }
        if (fix.arrived() && !arrived) {
            arrived = true;
            if (!notifyArrival) {
                handler.post(() -> { if (!stopped && track != null) refreshNotification(true); });
            }
        }
        return loc;
    }

    private Notification notification(String text) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, MockService.class).setAction("stop"), flags);
        String title = sandbox ? "迹点 · 沙盒模式" : rootMode ? "迹点 · Root 模式" : "迹点 · 系统定位";
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_pin)
            .setContentTitle(title).setContentText(text).setOngoing(true)
            .setContentIntent(open).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null, "停止模拟", stop).build()).build();
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void updateNotification(String text) {
        getSystemService(NotificationManager.class).notify(ID, notification(text));
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void refreshNotification(boolean done) {
        String text = done ? "已到达终点，保持模拟位置" : paused ? "已暂停，保持当前位置" :
            track.length == 0 ? "正在模拟固定位置" : track.infinite ? "正在无限循环回放路线" :
            track.loops > 1 ? "正在循环回放路线" : "正在回放路线";
        updateNotification(text);
    }

    private void finish(String error) {
        synchronized (sampleLock) {
            stopped = true;
            track = null;
            running = null;
            rootMode = false;
        }
        cleanup();
        if (instance == this) instance = null;
        status = error.isEmpty() ? "{}" : "{\"error\":" + JSONObject.quote(error) + "}";
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void cleanup() {
        handler.removeCallbacks(tick);
        Uri previous = session;
        session = null;
        if (previous != null) revokeUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        for (String provider : installedProviders) {
            try { manager.removeTestProvider(provider); }
            catch (RuntimeException ignored) { /* Authorization may have been revoked. */ }
        }
        installedProviders.clear();
        if (rootGrantedMockOp) {
            rootGrantedMockOp = false;
            RootController controller = rootController();
            String pkg = getPackageName();
            rootExecutor().execute(() -> controller.revokeMockLocation(pkg));
        }
    }

    @Override public void onDestroy() {
        stopped = true;
        if (track != null || rootMode) status = "{}";
        cleanup();
        rootPool.shutdown();
        instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
