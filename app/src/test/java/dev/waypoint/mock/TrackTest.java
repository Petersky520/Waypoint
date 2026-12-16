package dev.waypoint.mock;

import org.junit.Test;
import java.util.Random;
import static org.junit.Assert.*;

public class TrackTest {
    private Track.Point p(double lat, double lon) { return new Track.Point(lat, lon); }

    @Test public void fixedIsIndefinite() {
        Track t = new Track(new Track.Point[]{p(30,120)},5);
        assertEquals(p(30,120),t.at(1234567).point());
        assertFalse(t.at(1234567).arrived());
        assertEquals(0,t.at(100).speed(),0);
        assertEquals(120,t.steps(60000,120));
        assertEquals(0,t.steps(60000,0));
    }

    @Test public void crossesLegsAndStopsCountingAtDestination() {
        Track t = new Track(new Track.Point[]{p(0,0),p(0,.001),p(.001,.001)},36);
        assertEquals(222.39,t.length,.01);
        assertEquals(90,t.at(5000).bearing(),.01);
        assertEquals(0,t.at(15000).bearing(),.01);
        assertEquals(150,t.at(15000).meters(),.01);
        assertEquals(.001,t.at(15000).point().lon(),1e-8);
        assertTrue(t.at(30000).arrived());
        assertEquals(0,t.at(30000).speed(),0);
        assertEquals(p(.001,.001),t.at(30000).point());
        assertEquals(44,t.steps(30000,120));
        assertEquals(44,t.steps(3600000,120));
    }

    @Test public void crossesDateLineOnShortArc() {
        Track t = new Track(new Track.Point[]{p(0,179.99),p(0,-179.99)},36);
        assertEquals(2223.9,t.length,1);
        assertEquals(180,Math.abs(t.at(111195).point().lon()),1e-6);
    }

    @Test public void validatesInputs() {
        assertThrows(IllegalArgumentException.class,()->p(Double.NaN,1));
        assertThrows(IllegalArgumentException.class,()->p(91,1));
        assertThrows(IllegalArgumentException.class,()->p(0,181));
        assertThrows(IllegalArgumentException.class,()->new Track(new Track.Point[]{p(0,0),p(0,0)},4));
        assertThrows(IllegalArgumentException.class,()->new Track(new Track.Point[]{p(0,0)},0));
        Track t = new Track(new Track.Point[]{p(0,0)},5);
        assertThrows(IllegalArgumentException.class,()->t.steps(20,301));
    }

    @Test public void threeLapsIncludeReturnAndStopExactlyAtStart() {
        var a = p(0,0);
        var b = p(0,.001);
        var points = new Track.Point[]{a,b};
        assertThrows(IllegalArgumentException.class, () -> new Track(points,36,0,false));
        assertThrows(IllegalArgumentException.class, () -> new Track(points,36,1000,false));
        Track track = new Track(points,36,3,false);
        assertEquals(2*a.distance(b),track.lapLength,1e-8);
        assertEquals(3*track.lapLength,track.length,1e-8);
        var session = new RunningSession(track,120,false,new Random(1));
        var returning = session.sample(15000,false);
        assertEquals(1,returning.lap());
        assertEquals(270,returning.bearing(),.01);
        assertEquals(track.lapLength-150,a.distance(returning.point()),.001);
        for (int i=1; i<=3; i++) {
            long end = (long)Math.ceil(i*track.lapLength*100);
            var before = session.sample(end-1,false);
            var after = session.sample(end,false);
            assertEquals(i,before.lap());
            assertFalse(before.arrived());
            assertTrue(before.point().distance(after.point()) < .011);
            assertEquals(Math.min(i+1,3),after.lap());
            assertEquals(i==3,after.arrived());
            assertEquals(i==3?track.lapLength:0,after.lapDistance(),.011);
        }
        var done = session.sample(100000,false);
        assertEquals(a,done.point());
        assertEquals(track.length,done.meters(),0);
        assertEquals(0,done.speed(),0);
        assertEquals(0,done.cadence());
        assertEquals(done,session.sample(200000,false));
    }

    @Test public void nearClosedRouteDoesNotAddShortLeg() {
        var points = new Track.Point[]{p(0,0),p(0,.001),p(.000002,0)};
        var track = new Track(points,12,2,false);
        assertEquals(new Track(points,12).length,track.lapLength,0);
        assertEquals(points[2],track.at(200000).point());
    }

    @Test public void infiniteLapsKeepCumulativeDistance() {
        var track = new Track(new Track.Point[]{p(0,0),p(.001,0)},36,2,true);
        assertEquals(track.lapLength,track.length,0);
        var session = new RunningSession(track,120,false,new Random(2));
        for (int lap=1; lap<=1000; lap++) {
            long time = Math.round(((lap-1)*track.lapLength+5)*100);
            var s = session.sample(time,false);
            assertFalse(s.arrived());
            assertEquals(lap,s.lap());
            assertEquals(5,s.lapDistance(),.01);
            assertEquals(time/100.0,s.meters(),.001);
            assertEquals(5,p(0,0).distance(s.point()),.01);
        }
    }

    @Test public void seededRunIntegratesLiveRatesAndReportsSmoothFixes() {
        var track = new Track(new Track.Point[]{p(0,0),p(.03,0)},12);
        var session = new RunningSession(track,165,true,new Random(5));
        var previous = session.sample(0,false);
        boolean lateral=false, varyingSpeed=false, varyingCadence=false, varyingAccuracy=false;
        long sum=0;
        for (int i=1; i<=240; i++) {
            var s = session.sample(i*1000L,false);
            assertTrue(s.speed()>=track.speed*.72 && s.speed()<=track.speed*1.15);
            assertEquals(s.speed(),s.meters()-previous.meters(),1e-5);
            assertTrue(s.cadence()>=153 && s.cadence()<=177);
            sum+=s.cadence();
            assertEquals(sum/60,s.steps());
            assertTrue(s.accuracy()>=3.5 && s.accuracy()<=8.5);
            double offset=s.point().distance(p(s.point().lat(),0));
            assertTrue(offset<=4.01);
            assertTrue(s.point().lat()>previous.point().lat());
            assertTrue(previous.point().distance(s.point())<5);
            assertEquals(Track.bearing(previous.point().heading(s.point())),s.bearing(),1e-4);
            lateral |= offset>.2;
            varyingSpeed |= s.speed()!=previous.speed();
            varyingCadence |= s.cadence()!=previous.cadence();
            varyingAccuracy |= s.accuracy()!=previous.accuracy();
            previous=s;
        }
        assertTrue(lateral && varyingSpeed && varyingCadence && varyingAccuracy);
        var paused = session.sample(previous.elapsed(),true);
        assertEquals(0,paused.speed(),0);
        assertEquals(0,paused.cadence());
        assertEquals(previous.point(),paused.point());
        assertEquals(previous.steps(),paused.steps());
        assertEquals(paused,session.sample(previous.elapsed(),true));
        assertEquals(previous,session.sample(previous.elapsed(),false));
    }

    @Test public void fixedCadenceFluctuatesAndZeroDisablesSteps() {
        var fixed = new Track(new Track.Point[]{p(30,120)},5);
        var session = new RunningSession(fixed,120,true,new Random(7));
        var fast = new Track(new Track.Point[]{p(0,0),p(.01,0)},200,1,true);
        var noSteps = new RunningSession(fast,0,true,new Random(8));
        boolean varied=false;
        for (int i=1; i<=100; i++) {
            var s = session.sample(i*1000L,false);
            assertEquals(p(30,120),s.point());
            assertEquals(0,s.speed(),0);
            assertTrue(s.cadence()>=1 && s.cadence()<=300);
            varied |= s.cadence()!=120;
            var moving = noSteps.sample(i*1000L,false);
            assertFalse(moving.arrived());
            assertTrue(moving.speed()>=40 && moving.speed()<=55.55);
            assertEquals(0,moving.cadence());
            assertEquals(0,moving.steps());
        }
        assertTrue(varied);
    }

    @Test public void delayedTickStopsAtJitteredFinishWithoutExtraSteps() {
        var track = new Track(new Track.Point[]{p(0,0),p(.0001,0)},10,2,false);
        var session = new RunningSession(track,160,true,new Random(9));
        var end = session.sample(60000,false);
        assertTrue(end.arrived());
        assertEquals(p(0,0),end.point());
        assertEquals(2,end.lap());
        assertEquals(track.length,end.meters(),0);
        assertTrue(end.elapsed()<23000);
        assertTrue(end.steps()>0 && end.steps()<66);
        assertEquals(0,end.speed(),0);
        assertEquals(0,end.cadence());
        assertEquals(end,session.sample(120000,false));
    }

    @Test public void slowsForReversalsAndNeverBacktracksAtWalkingSpeed() {
        var a = p(0,0);
        var b = p(.001,0);
        var outAndBack = new Track(new Track.Point[]{a,b},12,3,false);
        assertEquals(.15,outAndBack.slowdown(a.distance(b)),1e-8);
        assertEquals(0,outAndBack.slowdown(20),0);
        var walk = new Track(new Track.Point[]{a,b,p(.002,0)},1);
        assertEquals(0,walk.slowdown(a.distance(b)),1e-8);
        var session = new RunningSession(walk,300,true,new Random(42));
        var previous = session.sample(0,false);
        for (int i=1; i<=450; i++) {
            var s = session.sample(i*1000L,false);
            assertTrue(s.speed()>=.25 && s.speed()<=walk.speed*1.15);
            assertTrue(s.cadence()>=288 && s.cadence()<=300);
            assertTrue(s.point().lat()>previous.point().lat());
            assertTrue(Math.abs(s.point().lat()-walk.position(s.meters(),0,0).point().lat())*111195<=.401);
            previous=s;
        }
    }
}
