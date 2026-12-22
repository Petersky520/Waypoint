package top.niunaijun.blackbox.fake.hook;

import java.lang.reflect.Method;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;


public abstract class MethodHook {
    protected String getMethodName() {
        return null;
    }

    protected Object afterHook(Object result) throws Throwable {
        return result;
    }

    protected Object beforeHook(Object who, Method method, Object[] args) throws Throwable {
        return null;
    }

    protected abstract Object hook(Object who, Method method, Object[] args) throws Throwable;

    protected boolean isEnable() {
        return isGuestHookEnabled();
    }

    /**
     * Child sandbox processes (:pN) execute Android's own host handleBindApplication before
     * :black calls ProxyContentProvider ("_Black_|_init_process_") to bind a guest AppConfig.
     * Keep MethodHooks disabled until a guest AppConfig is bound so framework startup calls
     * (such as IPackageManager.getApplicationInfo on Android 17 / HyperOS) pass straight
     * through to system_server instead of triggering a circular IPC back to :black.
     */
    public static boolean isGuestHookEnabled() {
        return isGuestHookEnabled(BlackBoxCore.get().isBlackProcess(), BActivityThread.getAppConfig() != null);
    }

    public static boolean isGuestHookEnabled(boolean blackProcess, boolean guestBound) {
        return blackProcess && guestBound;
    }
}
