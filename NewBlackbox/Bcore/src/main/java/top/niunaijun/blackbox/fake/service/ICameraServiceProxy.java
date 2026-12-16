package top.niunaijun.blackbox.fake.service;

import android.os.IBinder;

import java.lang.reflect.Method;

import top.niunaijun.blackbox.utils.Reflector;

public final class ICameraServiceProxy extends HardwareServiceProxy {
    private static final String SERVICE = "media.camera";

    public ICameraServiceProxy() {
        this(findService(SERVICE));
    }

    ICameraServiceProxy(IBinder binder) {
        super(binder, SERVICE, "android.hardware.ICameraService$Stub");
    }

    @Override
    void updateManager(Object proxy) throws Exception {
        Class<?> type = Class.forName("android.hardware.camera2.CameraManager$CameraManagerGlobal");
        Method get = type.getDeclaredMethod("get");
        get.setAccessible(true);
        Object global = get.invoke(null);
        if (global == null) return;
        // Leave first connection, death notification and listener setup to CameraManager.
        synchronized (Reflector.with(global).field("mLock").get()) {
            replaceCachedService(global, "mCameraService", proxy, true);
        }
    }
}
