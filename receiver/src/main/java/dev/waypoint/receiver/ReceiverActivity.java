package dev.waypoint.receiver;

import android.app.Activity;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.Gravity;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.*;
import org.json.*;

/** A second APK with its own UID, no location, sensor, storage or network permissions. */
public final class ReceiverActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = () -> worker.submit(this::read);
    private Uri session;
    private TextView state, position, steps, details;
    private LinearLayout column;
    private volatile int generation;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView root = new ScrollView(this);
        root.setBackgroundColor(Color.rgb(242,246,253));
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = (int)(getResources().getDisplayMetrics().density*24);
        column.setPadding(pad,3*pad,pad,3*pad);
        root.addView(column);
        setContentView(root);
        line(24,"#182c37").setText("迹点接收器");
        state = line(16,"#375DB1");
        steps = line(42,"#182c37");
        details = line(17,"#40535e");
        position = line(16,"#40535e");
        line(13,"#697984").setText("本应用仅读取迹点分享的模拟数据");
        session = getIntent().getData();
        if (session == null || !"content".equals(session.getScheme())
            || !"dev.waypoint.mock.session".equals(session.getAuthority())) {
            session = null;
            state.setText("请从迹点的沙盒模式启动模拟\n再点击「启动沙盒测试应用」");
        }
    }

    private TextView line(int sp,String color) {
        TextView v = new TextView(this);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(Color.parseColor(color));
        v.setTextSize(sp);
        v.setPadding(0,32,0,32);
        column.addView(v);
        return v;
    }

    @Override protected void onResume() {
        super.onResume();
        generation++;
        if (session != null) main.post(poll);
    }
    @Override protected void onPause() {
        generation++;
        main.removeCallbacks(poll);
        super.onPause();
    }
    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void read() {
        int id = generation;
        try (Cursor cursor = getContentResolver().query(session, null, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IllegalStateException();
            JSONObject data = new JSONObject(cursor.getString(cursor.getColumnIndexOrThrow("snapshot")));
            JSONObject plan = data.getJSONObject("plan");
            if (!plan.getBoolean("sandbox")) throw new IllegalStateException();
            boolean done = data.getBoolean("arrived"), paused = data.getBoolean("paused");
            String label = done ? "已到达终点" : paused ? "已暂停" :
                plan.getJSONArray("points").length()>1 ? "正在接收路线" : "正在接收定点位置";
            String count = data.getLong("steps")+" 步";
            String metrics = String.format(Locale.ROOT,"%d 步/分   ·   %d 秒\n已移动 %.1f 米",
                done || paused ? 0 : plan.getInt("cadence"),data.getLong("elapsed")/1000,data.getDouble("distance"));
            String coordinates = String.format(Locale.ROOT,"WGS-84\n%.6f, %.6f",data.getDouble("lat"),data.getDouble("lon"));
            main.post(() -> {
                if (id != generation) return;
                state.setText(label); steps.setText(count); details.setText(metrics); position.setText(coordinates);
                main.postDelayed(poll, 750);
            });
        } catch (JSONException | RuntimeException ex) {
            main.post(() -> {
                if (id == generation) state.setText("分享已结束或授权已失效");
            });
        }
    }
}
