package dev.waypoint.probe;

import android.app.Activity;
import android.hardware.*;
import android.location.*;
import android.os.*;
import android.widget.*;
import java.util.Locale;

/** Standalone display for standard Android APIs. No Waypoint session access or privileged permissions. */
public final class ProbeActivity extends Activity implements SensorEventListener {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView gps, counter, cadence;
    private SensorManager sensors;
    private long first, last;
    private float initial;
    private final Runnable refresh = this::read;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll=new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        LinearLayout rows=new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        int p=(int)(24*getResources().getDisplayMetrics().density);
        rows.setPadding(p,p,p,p);
        scroll.addView(rows);
        setContentView(scroll);
        line(rows,"迹点测试表",29);
        line(rows,"Android 标准定位和计步接口 · 每秒检查",15);
        line(rows,"GPS 最近位置",15); gps=line(rows,"等待位置",21);
        line(rows,"计步器读数",15); counter=line(rows,"等待步伐",25);
        line(rows,"本次监听平均步频",15); cadence=line(rows,"—",23);
        line(rows,"请从迹点的沙盒模式启动该副本。此表不读取迹点会话，也不申请真实定位或运动权限。没有数据时请检查模拟状态和机型兼容性。",15);
    }
    private TextView line(LinearLayout parent,String text,int size) {
        TextView v=new TextView(this); v.setText(text);
        v.setTextSize(size); v.setTextColor(size>16?0xff006d60:0xff436865);
        v.setPadding(0,size>16?12:46,0,0); parent.addView(v); return v;
    }
    @Override public void onResume() {
        super.onResume();
        first=last=0;
        try {
            sensors=getApplication().getSystemService(SensorManager.class);
            Sensor sensor=sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            counter.setText(sensor!=null && sensors.registerListener(this,sensor,SensorManager.SENSOR_DELAY_NORMAL)
                ? "等待步伐" : "未找到可用计步器");
        } catch (RuntimeException | LinkageError e) { counter.setText("计步接口不可用"); }
        read();
    }
    @android.annotation.SuppressLint("MissingPermission") // No permission is requested. The expected external result is denial.
    private void read() {
        try {
            Location loc=getApplication().getSystemService(LocationManager.class).getLastKnownLocation(LocationManager.GPS_PROVIDER);
            gps.setText(loc==null?"未收到位置":String.format(Locale.ROOT,"%.6f, %.6f\n%.1f km/h",loc.getLatitude(),loc.getLongitude(),loc.getSpeed()*3.6));
        } catch (RuntimeException | LinkageError e) { gps.setText("定位接口不可用"); }
        if(last==0 || SystemClock.elapsedRealtime()-last>3500) cadence.setText(last==0?"等待计步事件":"暂无新步伐");
        ui.postDelayed(refresh,1000);
    }
    @Override public void onSensorChanged(SensorEvent e) {
        float value=e.values[0];
        ui.post(()->{
            if (isFinishing() || isDestroyed()) return;
            long now=SystemClock.elapsedRealtime();
            if(first==0) { first=now; initial=value; }
            last=now;
            counter.setText(getString(R.string.steps,Math.round(value)));
            if(now>first) cadence.setText(getString(R.string.cadence,Math.round((value-initial)*60000/(now-first))));
        });
    }
    @Override public void onAccuracyChanged(Sensor sensor,int accuracy) {}
    @Override public void onPause() {
        ui.removeCallbacks(refresh);
        try { if(sensors!=null) sensors.unregisterListener(this); }
        catch (RuntimeException | LinkageError ignored) {}
        super.onPause();
    }
}
