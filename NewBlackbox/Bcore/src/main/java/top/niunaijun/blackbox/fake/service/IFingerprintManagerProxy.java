package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;

public final class IFingerprintManagerProxy extends HardwareServiceProxy {
    private static final String SERVICE = Context.FINGERPRINT_SERVICE;

    public IFingerprintManagerProxy() {
        this(findService(SERVICE));
    }

    IFingerprintManagerProxy(IBinder binder) {
        super(binder, SERVICE, "android.hardware.fingerprint.IFingerprintService$Stub");
    }

    @Override
    void updateManager(Object proxy) throws ReflectiveOperationException {
        updateManagerService(SERVICE, proxy);
    }
}
