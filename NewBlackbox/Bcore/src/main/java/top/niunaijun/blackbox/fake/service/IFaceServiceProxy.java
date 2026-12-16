package top.niunaijun.blackbox.fake.service;

import android.os.IBinder;

public final class IFaceServiceProxy extends HardwareServiceProxy {
    private static final String SERVICE = "face";

    public IFaceServiceProxy() {
        this(findService(SERVICE));
    }

    IFaceServiceProxy(IBinder binder) {
        super(binder, SERVICE, "android.hardware.face.IFaceService$Stub");
    }

    @Override
    void updateManager(Object proxy) throws ReflectiveOperationException {
        updateManagerService(SERVICE, proxy);
    }
}
