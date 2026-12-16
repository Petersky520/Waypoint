package dev.waypoint.mock;

import java.util.Arrays;

/** WGS-84 coordinates. Distances and interpolation use a spherical Earth model. */
final class Track {
    record Point(double lat, double lon) {
        Point {
            if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180))
                throw new IllegalArgumentException("坐标超出范围");
        }
        double distance(Point other) {
            double a = Math.sin(Math.toRadians(other.lat - lat) / 2);
            double b = Math.sin(Math.toRadians(other.lon - lon) / 2);
            double h = a*a + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(other.lat)) * b*b;
            return 12_742_000 * Math.asin(Math.sqrt(Math.min(1, h)));
        }
        double heading(Point other) {
            double x = Math.toRadians(lat), y = Math.toRadians(other.lat);
            double d = Math.toRadians(other.lon - lon);
            return Math.atan2(Math.sin(d) * Math.cos(y),
                Math.cos(x) * Math.sin(y) - Math.sin(x) * Math.cos(y) * Math.cos(d));
        }
        Point travel(double meters, double angle) {
            double a = meters / 6_371_000, b = Math.toRadians(lat);
            double s = Math.sin(b)*Math.cos(a) + Math.cos(b)*Math.sin(a)*Math.cos(angle);
            double dest = Math.asin(Math.max(-1, Math.min(1, s)));
            double delta = Math.atan2(Math.sin(angle)*Math.sin(a)*Math.cos(b),
                Math.cos(a) - Math.sin(b)*Math.sin(dest));
            return new Point(Math.toDegrees(dest), (lon + Math.toDegrees(delta) + 540) % 360 - 180);
        }
    }

    record Fix(Point point, double meters, float bearing, float speed, boolean arrived) {}
    private final Point[] points;
    private final double[] cumulative;
    final double speed, lapLength, length;
    final int loops;
    final boolean infinite;

    Track(Point[] input, double kmh) {
        this(input, kmh, 1, false);
    }

    Track(Point[] input, double kmh, int loops, boolean infinite) {
        if (input.length < 1 || input.length > 500) throw new IllegalArgumentException("请使用 1 到 500 个坐标");
        if (!(kmh >= 1 && kmh <= 200)) throw new IllegalArgumentException("速度应在 1 到 200 km/h 之间");
        if (!infinite && (loops < 1 || loops > 999)) throw new IllegalArgumentException("循环次数应在 1 到 999 圈之间");
        this.loops = loops;
        this.infinite = infinite;
        speed = kmh / 3.6;
        boolean close = (infinite || loops > 1) && input.length > 1 &&
            input[input.length-1].distance(input[0]) >= 0.5;
        points = Arrays.copyOf(input, input.length + (close ? 1 : 0));
        if (close) points[input.length] = input[0];
        cumulative = new double[points.length];
        for (int i=1; i<points.length; i++) {
            double meters = points[i-1].distance(points[i]);
            if (meters < 0.5) throw new IllegalArgumentException("相邻路线点至少相距 0.5 米");
            cumulative[i] = cumulative[i-1] + meters;
        }
        lapLength = cumulative[cumulative.length-1];
        length = infinite ? lapLength : lapLength * loops;
    }

    long activeTime(long elapsedMillis) {
        long elapsed = Math.max(0, elapsedMillis);
        return infinite || length == 0 ? elapsed : Math.min(elapsed, (long) Math.ceil(length * 1000 / speed));
    }

    long steps(long elapsedMillis, int cadence) {
        if (cadence < 0 || cadence > 300) throw new IllegalArgumentException("步频应在 0 到 300 步/分之间");
        return activeTime(elapsedMillis) * cadence / 60_000;
    }

    Fix at(long elapsedMillis) {
        return position(Math.max(0, elapsedMillis) * speed / 1000, 0, 0);
    }

    boolean finished(double meters) {
        return !infinite && length > 0 && meters >= length;
    }

    int lap(double meters) {
        if (lapLength == 0) return 1;
        int current = (int)(1 + Math.floor(meters / lapLength));
        return infinite ? current : Math.min(loops, current);
    }

    double lapDistance(double meters) {
        if (lapLength == 0) return 0;
        if (finished(meters)) return lapLength;
        // Use the same quotient as lap() even at floating-point boundaries.
        double within = meters - Math.floor(meters / lapLength) * lapLength;
        return Math.max(0, Math.min(Math.nextDown(lapLength), within));
    }

    private int leg(double distance) {
        int i = Arrays.binarySearch(cumulative, distance);
        return i < 0 ? -i - 2 : i;
    }

    // Weight the turn by its angle and proximity, including the seam between laps.
    double slowdown(double meters) {
        double d = lapDistance(meters);
        int i = leg(d);
        return 0.15 * Math.max(turn(i, d - cumulative[i]), turn(i+1, cumulative[i+1] - d));
    }

    private double turn(int vertex, double gap) {
        double radius = Math.min(12, speed * 2);
        if (gap >= radius) return 0;
        int last = points.length - 1;
        if ((vertex == 0 || vertex == last) && !infinite && loops == 1) return 0;
        Point corner = points[vertex];
        double incoming = corner.heading(points[vertex == 0 ? last-1 : vertex-1]) + Math.PI;
        double outgoing = corner.heading(points[vertex == last ? 1 : vertex+1]);
        return (1 - Math.cos(outgoing - incoming)) * 0.5 * (1 - gap / radius);
    }

    Fix position(double meters, double lateral, double along) {
        if (points.length == 1) return new Fix(points[0], 0, 0, 0, false);
        if (finished(meters)) return new Fix(points[points.length-1], length, 0, 0, true);
        double d = lapDistance(meters);
        int i = leg(d);
        Point from = points[i], to = points[i+1];
        // Fade offsets at vertices so a reversal cannot flip the runner across the path.
        double taper = Math.min(1, Math.min(d - cumulative[i], cumulative[i+1] - d) / 6);
        Point pos = from.travel(d - cumulative[i] + along * taper, from.heading(to));
        double heading = pos.heading(to);
        if (lateral != 0) pos = pos.travel(lateral * taper, heading + Math.PI / 2);
        return new Fix(pos, meters, bearing(heading), (float)speed, false);
    }

    static float bearing(double radians) {
        return (float)((Math.toDegrees(radians) + 360) % 360);
    }
}
