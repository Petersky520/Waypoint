package top.niunaijun.blackbox.fake.service;

import android.os.Build;
import android.os.IBinder;

public final class IBiometricServiceProxy extends HardwareServiceProxy {
    private static final String SERVICE = "biometric";

    public IBiometricServiceProxy() {
        this(findService(SERVICE));
    }

    IBiometricServiceProxy(IBinder binder) {
        super(binder, SERVICE, "android.hardware.biometrics.IBiometricService$Stub");
    }

    @Override
    void updateManager(Object proxy) throws ReflectiveOperationException {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) updateManagerService(SERVICE, proxy);
    }
}
