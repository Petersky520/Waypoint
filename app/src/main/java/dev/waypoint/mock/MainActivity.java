package dev.waypoint.mock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private final ExecutorService searches = Executors.newSingleThreadExecutor();
    private WebView web;

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        web = new WebView(this);
        root.addView(web);
        getWindow().setNavigationBarColor(android.graphics.Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        settings.setUserAgentString(settings.getUserAgentString() + " WaypointMock/1.2 (dev.waypoint.mock)");
        web.setWebViewClient(new LocalClient());
        web.addJavascriptInterface(new Bridge(), "Waypoint");
        setContentView(root);
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private final class LocalClient extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            Uri uri = req.getUrl();
            if (req.hasGesture() && req.isForMainFrame() && "https".equals(uri.getScheme())) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                catch (ActivityNotFoundException ignored) {}
            }
            return true;
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri uri = req.getUrl();
            String host = uri.getHost(), path = uri.getPath();
            if ("https".equals(uri.getScheme())) {
                if (HOST.equals(host) && path != null && path.matches("/(vendor/)?[a-zA-Z0-9_-]+\\.(js|css|html|LICENSE)")) {
                    String type = path.endsWith(".js") ? "application/javascript" :
                        path.endsWith(".css") ? "text/css" : path.endsWith(".html") ? "text/html" : "text/plain";
                    try { return new WebResourceResponse(type, "utf-8", getAssets().open(path.substring(1))); }
                    catch (IOException ignored) {}
                }
                if (!req.isForMainFrame() && ("tiles.openfreemap.org".equals(host)
                    || "tile.openstreetmap.org".equals(host)
                    || ("server.arcgisonline.com".equals(host) && path != null
                        && path.matches("/ArcGIS/rest/services/World_Imagery/MapServer/tile/[0-9]+/[0-9]+/[0-9]+"))
                    || ("static.arcgis.com".equals(host) && "/attribution/World_Imagery".equals(path)))) return null;
            }
            return new WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", null, null);
        }
    }

    static boolean authorized(Context context) {
        return context.getSystemService(AppOpsManager.class).checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION,
            android.os.Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private static final int LOCATION = 2;
    private int locationTicket;
    private DeviceLocation reading;

    private void cancelLocation() {
        if (reading != null) reading.cancel();
        reading = null;
        locationTicket = 0;
    }

    private void locationResult(int id, Location fix, String error) {
        if (id != locationTicket || isDestroyed()) return;
        cancelLocation();
        String point = fix == null ? "null" : "[" + fix.getLatitude() + "," + fix.getLongitude()
            + "," + Math.ceil(fix.getAccuracy()) + "]";
        web.evaluateJavascript("window.onDeviceLocation(" + id + "," + point + ","
            + JSONObject.quote(error) + ")", null);
    }

    private void readLocation(int id) {
        reading = new DeviceLocation(this, (fix, error) -> locationResult(id, fix, error));
        reading.start();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LOCATION && locationTicket != 0) readLocation(locationTicket);
    }

    @Override protected void onStop() {
        if (reading != null) locationResult(locationTicket, null, "cancelled");
        super.onStop();
    }

    @SuppressLint("InlinedApi") // The caller supplies SDK_INT so tests can exercise each API boundary.
    static String[] missingStartPermissions(Context context, int sdkInt) {
        List<String> missing = new ArrayList<>(2);
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (sdkInt >= Build.VERSION_CODES.Q &&
                context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACTIVITY_RECOGNITION);
        }
        return missing.toArray(new String[0]);
    }

    private final class Bridge {
        @JavascriptInterface public void locate(int id) {
            runOnUiThread(() -> {
                cancelLocation();
                if (id <= 0 || isFinishing() || isDestroyed()) return;
                locationTicket = id;
                if (DeviceLocation.permitted(MainActivity.this)) readLocation(id);
                else requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION);
            });
        }

        @JavascriptInterface public boolean inProfile() {
            UserManager users = getSystemService(UserManager.class);
            if (Build.VERSION.SDK_INT >= 33 && users.isProfile()) return true;
            if (Build.VERSION.SDK_INT >= 30 && users.isManagedProfile()) return true;
            if (Build.VERSION.SDK_INT >= 31 && UserManager.isHeadlessSystemUserMode()) return false;
            return !users.isSystemUser();
        }

        @JavascriptInterface public boolean allowed() { return authorized(MainActivity.this); }
        @JavascriptInterface public void checkRoot(int id) {
            searches.submit(() -> {
                RootController.Probe probe = new RootController().probe();
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        web.evaluateJavascript("window.onRootStatus && window.onRootStatus(" + id + ","
                            + probe.granted() + "," + JSONObject.quote(probe.message()) + ")", null);
                    }
                });
            });
        }
        @JavascriptInterface public String state() { return MockService.state(); }
        @JavascriptInterface public String sandboxApps() {
            JSONArray items = new JSONArray();
            try {
                for (String[] app : dev.waypoint.box.Container.readImportedApps(MainActivity.this)) {
                    items.put(new JSONObject().put("pkg", app[0]).put("label", app[1]));
                }
            } catch (JSONException | RuntimeException ignored) {}
            return items.toString();
        }
        @JavascriptInterface public void command(String action, String data) {
            if (data.length() > 65536) return;
            runOnUiThread(() -> {
                if ("box".equals(action) || "nfc".equals(action)) {
                    Intent target = new Intent(MainActivity.this, "nfc".equals(action)
                        ? dev.waypoint.box.NfcActivity.class : dev.waypoint.box.BoxActivity.class);
                    Uri session = MockService.session();
                    if (session != null) target.setData(session);
                    startActivity(target);
                    return;
                }
                if ("apps".equals(action)) {
                    startActivity(new Intent(MainActivity.this, AppsActivity.class));
                    return;
                }
                if ("import".equals(action)) {
                    startActivity(new Intent(MainActivity.this, ImportActivity.class));
                    return;
                }
                if ("locationSettings".equals(action) || "appSettings".equals(action)) {
                    Intent target = "locationSettings".equals(action)
                        ? new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                        : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
                    try { startActivity(target); }
                    catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                    return;
                }
                if ("launchSandbox".equals(action)) {
                    Uri session = MockService.session();
                    String pkg = data == null ? "" : data.trim();
                    if (session == null || pkg.isEmpty()) return;
                    String[] missing = missingStartPermissions(MainActivity.this, Build.VERSION.SDK_INT);
                    if (missing.length > 0) requestPermissions(missing, 1);
                    try {
                        startForegroundService(new Intent(MainActivity.this, dev.waypoint.box.PlaybackService.class)
                            .setData(session).putExtra("pkg", pkg));
                    } catch (RuntimeException ignored) {
                        Intent fallback = new Intent(MainActivity.this, dev.waypoint.box.BoxActivity.class).setData(session);
                        startActivity(fallback);
                    }
                    return;
                }
                if ("launch".equals(action)) {
                    Uri session = MockService.session();
                    if (session == null) return;
                    Intent test = new Intent(ImportActivity.ACTION).setData(session)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(test, "选择当前空间的测试应用"));
                    return;
                }
                if ("security".equals(action)) {
                    try { startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)); }
                    catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                    return;
                }
                if ("settings".equals(action)) {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
                    catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                    return;
                }
                if ("start".equals(action)) {
                    cancelLocation();
                    String[] missing = missingStartPermissions(MainActivity.this, Build.VERSION.SDK_INT);
                    if (missing.length > 0) requestPermissions(missing, 1);
                }
                MockService.control(MainActivity.this, action, data);
            });
        }

        @JavascriptInterface public void copy(String coordinates) {
            runOnUiThread(() -> getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("WGS-84", coordinates)));
        }

        @JavascriptInterface public void search(String query, int id) {
            if (query.length() > 100) return;
            searches.submit(() -> {
                JSONArray items = new JSONArray();
                try {
                    Geocoder coder = new Geocoder(MainActivity.this, Locale.getDefault());
                    List<Address> results = coder.getFromLocationName(query, 6);
                    if (results != null) for (Address addr : results) {
                        if (!addr.hasLatitude() || !addr.hasLongitude()) continue;
                        String name = addr.getFeatureName();
                        if (name == null) name = addr.getAddressLine(0);
                        items.put(new JSONArray().put(name == null ? query : name)
                            .put(addr.getLatitude()).put(addr.getLongitude()));
                    }
                } catch (IOException | JSONException | RuntimeException ignored) {}
                runOnUiThread(() -> {
                    if (!isDestroyed()) web.evaluateJavascript("window.onPlaces(" + id + "," + items + ")", null);
                });
            });
        }
    }

    @Override protected void onDestroy() {
        cancelLocation();
        searches.shutdownNow();
        web.destroy();
        super.onDestroy();
    }
}
