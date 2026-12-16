package top.niunaijun.blackbox.fake.service;

import android.content.Context;

import java.lang.reflect.Method;

import black.android.app.BRActivityThread;
import black.android.os.BRServiceManager;
import black.android.permission.BRIPermissionManagerStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class IPermissionManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IPermissionManagerProxy";

    private static final String P = "permissionmgr";

    public IPermissionManagerProxy() {
        super(BRServiceManager.get().getService(P));
    }

    @Override
    protected Object getWho() {
        return BRIPermissionManagerStub.get().asInterface(BRServiceManager.get().getService(P));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("permissionmgr");
        try {
            BRActivityThread.getWithException()._set_sPermissionManager(proxyInvocation);
        } catch (Throwable t) {
            Slog.w(TAG, "Could not update ActivityThread.sPermissionManager", t);
        }
        try {
            Context context = BlackBoxCore.getContext();
            Object manager = context != null ? context.getSystemService("permission") : null;
            if (manager != null) {
                Reflector.on(manager.getClass()).field("mPermissionManager").set(manager, proxyInvocation);
            }
        } catch (Throwable ignored) {
        }
    }

    static void sanitizeArgs(Method method, Object[] args, String guestPkg, String hostPkg,
                             int guestUid, int guestAppId, int hostUid) {
        IWifiManagerProxy.sanitizePackageArgs(args, guestPkg, hostPkg);
        if (method != null) {
            String name = method.getName();
            if (name.contains("Uid") || name.contains("Permission")) {
                IPackageManagerProxy.sanitizeUidArgs(args, guestUid, guestAppId, hostUid);
            }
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

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addPermissionAsync", true));
        addMethodHook(new ValueMethodProxy("addPermission", true));
        addMethodHook(new ValueMethodProxy("performDexOpt", true));
        addMethodHook(new ValueMethodProxy("performDexOptIfNeeded", false));
        addMethodHook(new ValueMethodProxy("performDexOptSecondary", true));
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("checkDeviceIdentifierAccess", false));
        addMethodHook(new PkgMethodProxy("shouldShowRequestPermissionRationale"));
        if (BuildCompat.isOreo()) {
            addMethodHook(new ValueMethodProxy("notifyDexLoad", 0));
            addMethodHook(new ValueMethodProxy("notifyPackageUse", 0));
            addMethodHook(new ValueMethodProxy("setInstantAppCookie", false));
            addMethodHook(new ValueMethodProxy("isInstantApp", false));
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

}
