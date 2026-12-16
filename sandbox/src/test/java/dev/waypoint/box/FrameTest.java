package dev.waypoint.box;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Parcel;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import top.niunaijun.blackbox.entity.location.BLocation;
import top.niunaijun.blackbox.entity.location.BSensorConfig;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application=Application.class, sdk=35)
public class FrameTest {
    private JSONObject frame() throws Exception {
        return new JSONObject().put("lat",31.1).put("lon",121.2).put("paused",false)
            .put("arrived",false).put("sampleTime",200).put("speedMps",2.5).put("bearing",133)
            .put("plan",new JSONObject().put("cadence",120).put("sandbox",true));
    }
    @Test public void onlyPrivateSandboxProcessesUseTheVirtualRuntime() {
        String pkg=Frame.HOST;
        assertFalse(BoxApp.isBoxProcess(pkg,pkg));
        assertFalse(BoxApp.isBoxProcess(pkg,null));
        assertFalse(BoxApp.isBoxProcess(pkg,pkg+":playback"));
        assertFalse(BoxApp.isBoxProcess(pkg,"other.app:p1"));
        for(String suffix:new String[]{":sandbox",":black",":p0",":p49"})
            assertTrue(BoxApp.isBoxProcess(pkg,pkg+suffix));
    }
    @Test public void moving() throws Exception {
        assertEquals(new Frame(31.1,121.2,2.5f,133f,120), Frame.parse(frame(),324));
    }
    @Test public void liveCadenceAndAccuracyOverrideDefaultsAndRespectStops() throws Exception {
        JSONObject data=frame().put("cadence",164).put("accuracy",6.25);
        assertEquals(new Frame(31.1,121.2,2.5f,133f,164,6.25f),Frame.parse(data,324));
        for (String flag:new String[]{"paused","arrived"}) {
            assertEquals(new Frame(31.1,121.2,0,133f,0,6.25f),Frame.parse(data.put(flag,true),324));
            data.put(flag,false);
        }
        for (double invalid:new double[]{-1,0,100.1,Double.MAX_VALUE})
            assertThrows(IllegalArgumentException.class,()->Frame.parse(frame().put("accuracy",invalid),324));
        assertThrows(IllegalArgumentException.class,()->Frame.parse(frame().put("cadence",301),324));
    }
    @Test public void pauseAndArrivalKeepCoordinates() throws Exception {
        for (String flag:new String[]{"paused","arrived"})
            assertEquals(new Frame(31.1,121.2,0,133f,0), Frame.parse(frame().put(flag,true),325));
    }
    @Test public void noStaleOrInvalidFrames() throws Exception {
        assertThrows(IllegalArgumentException.class,()->Frame.parse(frame(),10201));
        assertThrows(IllegalArgumentException.class,()->Frame.parse(frame(),199));
        assertThrows(IllegalArgumentException.class,()->Frame.parse(frame().put("lon",181),200));
        JSONObject data=frame();
        data.getJSONObject("plan").put("cadence",301);
        assertThrows(IllegalArgumentException.class,()->Frame.parse(data,200));
        data.getJSONObject("plan").put("cadence",50).put("sandbox",false);
        assertThrows(IllegalArgumentException.class,()->Frame.parse(data,200));
    }
    @Test public void onlyExpectedControllerUris() {
        String uri="content://dev.waypoint.mock.session/12341234-0000-0000-0000-000012345678";
        assertTrue(Frame.valid(Uri.parse(uri)));
        assertFalse(Frame.valid(null));
        assertFalse(Frame.valid(Uri.parse(uri+"/extra")));
        assertFalse(Frame.valid(Uri.parse(uri.replace("mock","other"))));
        assertFalse(Frame.valid(Uri.parse(uri.replace("content","file"))));
    }
    @Test public void excludesHostAndSystemApps() {
        assertTrue(Container.allowed("com.example.test",0));
        assertFalse(Container.allowed("com.example.test",ApplicationInfo.FLAG_SYSTEM));
        assertFalse(Container.allowed("com.example.test",ApplicationInfo.FLAG_UPDATED_SYSTEM_APP));
        assertFalse(Container.allowed("dev.waypoint.mock",0));
        assertFalse(Container.allowed("dev.waypoint.box",0));
        assertFalse(Container.allowed("../../x",0));
    }
    @Test public void coreParcelsPreserveMotionAndExpiration() {
        Parcel p=Parcel.obtain();
        try {
            BLocation fix=new BLocation(11.2,22.3);
            fix.setSpeed(1.4f); fix.setBearing(122f); fix.setAccuracy(5f);
            BSensorConfig cfg=new BSensorConfig(true,145f,false,0);
            fix.writeToParcel(p,0); cfg.writeToParcel(p,0);
            p.setDataPosition(0);
            var loc=BLocation.CREATOR.createFromParcel(p).convert2SystemLocation();
            var sensor=BSensorConfig.CREATOR.createFromParcel(p);
            assertEquals(11.2,loc.getLatitude(),1e-7);
            assertEquals(22.3,loc.getLongitude(),1e-7);
            assertEquals(1.4f,loc.getSpeed(),.001f);
            assertEquals(122f,loc.getBearing(),.001f);
            assertEquals(5f,loc.getAccuracy(),.001f);
            assertTrue(loc.isMock());
            assertTrue(sensor.stepEnabled);
            assertEquals(145f,sensor.stepCadenceSpm,0);
            assertEquals(cfg.validUntilMs,sensor.validUntilMs);
            assertTrue(cfg.validUntilMs>0);
            assertEquals(0,p.dataAvail());
        } finally { p.recycle(); }
    }
}
