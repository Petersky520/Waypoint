package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;

/** Optional hardware services share one lookup, one Binder and the same caller identity. */
abstract class HardwareServiceProxy extends BinderInvocationStub {
    private final IBinder binder;
    private final String serviceName;
    private final String stubName;

    HardwareServiceProxy(IBinder binder, String serviceName, String stubName) {
        super(binder);
        this.binder = binder;
        this.serviceName = serviceName;
        this.stubName = stubName;
    }

    static IBinder findService(String name) {
        try {
            IBinder binder = BRServiceManager.get().getService(name);
            return binder instanceof HardwareServiceProxy ? null : binder;
        } catch (Throwable unavailable) {
            return null;
        }
    }

    @Override
    protected final Object getWho() {
        if (binder == null) return null;
        try {
            return Class.forName(stubName).getMethod("asInterface", IBinder.class).invoke(null, binder);
        } catch (Throwable unavailable) {
            return null;
        }
    }

    @Override
    protected final void inject(Object baseInvocation, Object proxyInvocation) {
        if (binder == null || baseInvocation == null || proxyInvocation == null) return;
        try {
            replaceSystemService(serviceName);
        } catch (Throwable ignored) {
            // Some ROMs restrict access to ServiceManager.sCache.
        }
        try {
            updateManager(proxyInvocation);
        } catch (Throwable ignored) {
            // Cached managers and their field layouts vary by release and device.
        }
    }

    abstract void updateManager(Object proxy) throws Exception;

    static void updateManagerService(String name, Object proxy) throws ReflectiveOperationException {
        Context context = BlackBoxCore.getContext();
        if (context != null) replaceCachedService(context.getSystemService(name), "mService", proxy, false);
    }

    static void replaceCachedService(Object manager, String name, Object proxy, boolean initializedOnly)
            throws ReflectiveOperationException {
        if (manager == null) return;
        Field field = manager.getClass().getDeclaredField(name);
        if (!field.getType().isInstance(proxy)) return;
        field.setAccessible(true);
        if (!initializedOnly || field.get(manager) != null) field.set(manager, proxy);
    }

    @Override
    public final Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        HardwareBinderSanitizer.sanitize(args);
        return super.invoke(proxy, method, args);
    }

    @Override
    public final boolean isBadEnv() {
        return false;
    }
}
