package dev.waypoint.mock;

import java.util.Random;

/** Integrates active time only. Pauses and repeated reads consume no random samples. */
final class RunningSession {
    record Sample(Track.Point point, double meters, int lap, double lapDistance, boolean arrived,
                  long elapsed, long steps, float speed, float bearing, int cadence, float accuracy) {}

    private final Track track;
    private final int baseCadence;
    private final boolean jitter;
    private final Random random;
    private long elapsed;
    private double meters, stepMillis;
    private double paceNoise, strideNoise, lateral, along, accuracyNoise;
    private double speed;
    private int cadence;
    private float bearing;
    private Track.Point point;

    RunningSession(Track track, int cadence, boolean jitter, Random random) {
        track.steps(0, cadence); // Use the same validation as constant playback.
        this.track = track;
        this.baseCadence = cadence;
        this.jitter = jitter;
        this.random = random;
        Track.Fix initial = track.at(0);
        point = initial.point();
        bearing = initial.bearing();
        speed = initial.speed();
        this.cadence = cadence;
        if (jitter) updateRates(0);
    }

    Sample sample(long activeMillis, boolean paused) {
        if (!jitter) {
            elapsed = track.activeTime(activeMillis);
            Track.Fix fix = track.at(elapsed);
            meters = fix.meters();
            point = fix.point();
            bearing = fix.bearing();
            speed = fix.speed();
        } else {
            Track.Point previous = point;
            // Split delayed callbacks so a sleeping device cannot skip entire turns.
            while (elapsed < activeMillis && !track.finished(meters)) {
                advance(Math.min(1000, activeMillis - elapsed));
            }
            if (previous.distance(point) >= 0.2) bearing = Track.bearing(previous.heading(point));
        }
        boolean arrived = track.finished(meters);
        boolean still = paused || arrived;
        long steps = jitter ? (long)(stepMillis / 60_000) : track.steps(elapsed, baseCadence);
        return new Sample(point, meters, track.lap(meters), track.lapDistance(meters), arrived,
            elapsed, steps, still ? 0 : (float)speed, bearing, still ? 0 : cadence,
            jitter ? (float)(6 + accuracyNoise) : 5f);
    }

    private void advance(long millis) {
        double dt = millis / 1000.0;
        updateRates(dt);
        double movingMillis = millis;
        if (speed > 0) {
            double delta = speed * dt;
            if (track.finished(meters + delta)) {
                movingMillis = (track.length - meters) * 1000 / speed;
                meters = track.length;
            } else {
                meters += delta;
            }
            lateral = drift(lateral, dt, 8, 1.7, 4, 0.85 * dt);
            along = drift(along, dt, 4, 0.22, 0.4, delta * 0.35);
            Track.Fix fix = track.position(meters, lateral, along);
            point = fix.point();
            bearing = fix.bearing();
        }
        accuracyNoise = drift(accuracyNoise, dt, 7, 1.1, 2.5, dt * 0.6);
        elapsed += Math.min(millis, (long)Math.ceil(movingMillis));
        stepMillis += cadence * movingMillis;
    }

    private void updateRates(double dt) {
        double seconds = elapsed / 1000.0 + dt;
        double ratio = 1;
        if (track.length > 0) {
            paceNoise = drift(paceNoise, dt, 9, 0.045, 0.095, 0.035 * dt);
            double rhythm = 0.023 * Math.sin(seconds * Math.PI / 6);
            double warmup = 0.84 + 0.16 * Math.min(1, seconds / 3);
            speed = clamp(track.speed * (1 + paceNoise + rhythm) * warmup * (1 - track.slowdown(meters)),
                Math.max(0.25, track.speed * 0.72), Math.min(55.55, track.speed * 1.15));
            ratio = speed / track.speed;
        }
        if (baseCadence > 0) {
            strideNoise = drift(strideNoise, dt, 6, 5, 10, 3 * dt);
            double bound = Math.min(12, baseCadence * 0.1);
            double change = clamp((ratio - 1) * 0.45 * baseCadence + strideNoise, -bound, bound);
            cadence = (int)Math.round(clamp(baseCadence + change, 1, 300));
        }
    }

    // Exact OU transition for a variable tick duration, with a limit on sudden changes.
    private double drift(double value, double dt, double tau, double sigma, double limit, double maxChange) {
        if (dt == 0) return value;
        double decay = Math.exp(-dt / tau);
        double next = value * decay + sigma * Math.sqrt(1 - decay * decay) * random.nextGaussian();
        return clamp(value + clamp(next - value, -maxChange, maxChange), -limit, limit);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
