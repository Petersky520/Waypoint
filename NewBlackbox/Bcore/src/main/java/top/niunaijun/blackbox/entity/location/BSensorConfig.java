// Modified by Waypoint on 2026-12-14. See THIRD_PARTY.md. GPL-3.0.
package top.niunaijun.blackbox.entity.location;

import android.os.Parcel;
import android.os.Parcelable;

public class BSensorConfig implements Parcelable {

    public long validUntilMs;
    public boolean stepEnabled;
    public float stepCadenceSpm;  // steps per minute
    public boolean accelEnabled;
    public float accelAmplitude;  // acceleration amplitude m/s²

    public BSensorConfig() {
        this.stepEnabled = false;
        this.stepCadenceSpm = 120f;
        this.accelEnabled = false;
        this.accelAmplitude = 3.0f;
    }

    public static final long LEASE_DURATION_MS = 30_000L;

    public BSensorConfig(boolean stepEnabled, float stepCadenceSpm,
                         boolean accelEnabled, float accelAmplitude) {
        this.validUntilMs = android.os.SystemClock.elapsedRealtime() + LEASE_DURATION_MS;
        this.stepEnabled = stepEnabled;
        this.stepCadenceSpm = stepCadenceSpm;
        this.accelEnabled = accelEnabled;
        this.accelAmplitude = accelAmplitude;
    }

    public BSensorConfig(Parcel in) {
        validUntilMs = in.readLong();
        this.stepEnabled = in.readInt() != 0;
        this.stepCadenceSpm = in.readFloat();
        this.accelEnabled = in.readInt() != 0;
        this.accelAmplitude = in.readFloat();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeLong(validUntilMs);
        dest.writeInt(this.stepEnabled ? 1 : 0);
        dest.writeFloat(this.stepCadenceSpm);
        dest.writeInt(this.accelEnabled ? 1 : 0);
        dest.writeFloat(this.accelAmplitude);
    }

    public static final Creator<BSensorConfig> CREATOR = new Creator<BSensorConfig>() {
        @Override
        public BSensorConfig createFromParcel(Parcel source) {
            return new BSensorConfig(source);
        }

        @Override
        public BSensorConfig[] newArray(int size) {
            return new BSensorConfig[size];
        }
    };

    @Override
    public String toString() {
        return "BSensorConfig{step=" + stepEnabled + "(" + stepCadenceSpm + "spm)"
                + ", accel=" + accelEnabled + "(" + accelAmplitude + "m/s²)}";
    }
}
