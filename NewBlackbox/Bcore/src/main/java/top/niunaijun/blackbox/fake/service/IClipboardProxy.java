package top.niunaijun.blackbox.fake.service;

import android.content.Context;

import java.lang.reflect.Array;
import java.lang.reflect.Method;

import black.android.content.BRClipboardManagerOreo;
import black.android.content.BRIClipboardStub;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;

public class IClipboardProxy extends BinderInvocationStub {
    public static final String TAG = "IClipboardProxy";

    public IClipboardProxy() {
        super(BRServiceManager.get().getService(Context.CLIPBOARD_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIClipboardStub.get().asInterface(BRServiceManager.get().getService(Context.CLIPBOARD_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.CLIPBOARD_SERVICE);
        try {
            BRClipboardManagerOreo.get()._set_sService(proxyInvocation);
        } catch (Throwable ignored) {
        }
        try {
            Context context = BlackBoxCore.getContext();
            if (context != null) {
                Object manager = context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (manager != null) {
                    BRClipboardManagerOreo.get(manager)._set_mService(proxyInvocation);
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
        if (method != null && method.getName().contains("Uid")) {
            IPackageManagerProxy.sanitizeUidArgs(args, guestUid, guestAppId, hostUid);
        }
    }

    static Object defaultFallbackValue(Class<?> returnType) {
        if (!returnType.isPrimitive() || returnType == void.class) {
            return null;
        }
        return Array.get(Array.newInstance(returnType, 1), 0);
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
        try {
            return super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            Slog.w(TAG, "Clipboard access denied for " + method.getName());
            return defaultFallbackValue(method.getReturnType());
        }
    }
}
