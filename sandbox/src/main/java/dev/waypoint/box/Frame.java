package dev.waypoint.box;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.SystemClock;
import org.json.JSONObject;
import org.json.JSONException;

record Frame(double lat, double lon, float speed, float bearing, int cadence, float accuracy) {
    Frame(double lat, double lon, float speed, float bearing, int cadence) {
        this(lat, lon, speed, bearing, cadence, 5f);
    }

    static final String HOST = "dev.waypoint.mock";
    static boolean valid(Uri uri) {
        return uri != null && uri.toString().matches("content://dev\\.waypoint\\.mock\\.session/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    static Frame read(Context ctx, Uri uri) throws JSONException {
        if (!valid(uri) || !HOST.equals(ctx.getPackageName()))
            throw new SecurityException();
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new SecurityException();
            return parse(new JSONObject(c.getString(c.getColumnIndexOrThrow("snapshot"))), SystemClock.elapsedRealtime());
        }
    }

    static Frame parse(JSONObject o, long now) throws JSONException {
        JSONObject plan = o.getJSONObject("plan");
        long time = o.getLong("sampleTime");
        double lat = o.getDouble("lat"), lon = o.getDouble("lon");
        double speed = o.getDouble("speedMps"), bearing = o.getDouble("bearing");
        int cadence = o.has("cadence") ? o.getInt("cadence") : plan.getInt("cadence");
        float accuracy = o.has("accuracy") ? (float)o.getDouble("accuracy") : 5f;
        if (!plan.getBoolean("sandbox") || time < 0 || time > now || now - time > 10000 ||
            !(Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && speed >= 0 && speed <= 56 &&
              bearing >= 0 && bearing <= 360 && cadence >= 0 && cadence <= 300 &&
              accuracy > 0 && accuracy <= 100))
            throw new IllegalArgumentException();
        boolean still = o.getBoolean("paused") || o.getBoolean("arrived");
        return new Frame(lat, lon, still ? 0 : (float)speed, (float)bearing, still ? 0 : cadence, accuracy);
    }
}
