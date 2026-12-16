package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.Build;
import android.os.IBinder;

public final class IAuthServiceProxy extends HardwareServiceProxy {
    private static final String SERVICE = "auth";

    public IAuthServiceProxy() {
        this(findService(SERVICE));
    }

    IAuthServiceProxy(IBinder binder) {
        super(binder, SERVICE, "android.hardware.biometrics.IAuthService$Stub");
    }

    @Override
    void updateManager(Object proxy) throws ReflectiveOperationException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) updateManagerService(Context.BIOMETRIC_SERVICE, proxy);
    }
}
