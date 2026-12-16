package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;
import android.view.inputmethod.EditorInfo;

import java.lang.reflect.Method;

import black.android.os.BRServiceManager;
import black.com.android.internal.view.BRIInputMethodManagerStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;

public class IInputMethodManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IInputMethodManagerProxy";

    public IInputMethodManagerProxy() {
        super(BRServiceManager.get().getService(Context.INPUT_METHOD_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder binder = BRServiceManager.get().getService(Context.INPUT_METHOD_SERVICE);
        return binder == null ? null : BRIInputMethodManagerStub.get().asInterface(binder);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.INPUT_METHOD_SERVICE);
        try {
            Reflector.on("android.view.inputmethod.IInputMethodManagerGlobalInvoker")
                    .field("sServiceCache").set(proxyInvocation);
        } catch (Throwable ignored) {
        }
        try {
            Context context = BlackBoxCore.getContext();
            if (context != null) {
                Object manager = context.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (manager != null) {
                    Reflector.with(manager).field("mService").set(proxyInvocation);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    static void sanitizeArgs(Method method, Object[] args, String guestPkg, String hostPkg,
                             int guestUid, int guestAppId, int hostUid) {
        if (args == null) {
            return;
        }
        IWifiManagerProxy.sanitizePackageArgs(args, guestPkg, hostPkg);
        if (hostPkg != null && !hostPkg.isEmpty()) {
            // The IME validates the editor package against the host's Binder UID.
            for (Object arg : args) {
                if (arg instanceof EditorInfo) {
                    ((EditorInfo) arg).packageName = hostPkg;
                }
            }
        }
        if (method != null && method.getName().contains("Uid")) {
            IPackageManagerProxy.sanitizeUidArgs(args, guestUid, guestAppId, hostUid);
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (args != null && BlackBoxCore.getContext() != null) {
            String guestPkg = BlackBoxCore.getAppPackageName();
            String hostPkg = BlackBoxCore.getHostPkg();
            sanitizeArgs(method, args, guestPkg, hostPkg, BlackBoxCore.getBUid(),
                    BActivityThread.getBAppId(), BlackBoxCore.getHostUid());
            if ((guestPkg == null || guestPkg.isEmpty()) && hostPkg != null && !hostPkg.isEmpty()) {
                MethodParameterUtils.replaceAllAppPkg(args);
            }
        }
        return super.invoke(proxy, method, args);
    }
}
