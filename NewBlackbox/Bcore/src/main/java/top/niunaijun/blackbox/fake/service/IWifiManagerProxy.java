package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.net.wifi.WifiInfo;

import java.lang.reflect.Method;

import black.android.net.wifi.BRIWifiManagerStub;
import black.android.net.wifi.BRWifiInfo;
import black.android.net.wifi.BRWifiSsid;
import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Slog;


public class IWifiManagerProxy extends BinderInvocationStub {
    public static final String TAG = "IWifiManagerProxy";

    public IWifiManagerProxy() {
        super(BRServiceManager.get().getService(Context.WIFI_SERVICE));
    }

    @Override
    protected Object getWho() {
        return BRIWifiManagerStub.get().asInterface(BRServiceManager.get().getService(Context.WIFI_SERVICE));
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.WIFI_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    static void sanitizePackageArgs(Object[] args, String guestPkg, String hostPkg) {
        if (args == null || guestPkg == null || guestPkg.isEmpty()
                || hostPkg == null || hostPkg.isEmpty()) {
            return;
        }
        for (int i = 0; i < args.length; i++) {
            if (guestPkg.equals(args[i])) {
                args[i] = hostPkg;
            }
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (args != null && BlackBoxCore.getContext() != null) {
            String guestPkg = BlackBoxCore.getAppPackageName();
            String hostPkg = BlackBoxCore.getHostPkg();
            if (guestPkg != null && !guestPkg.isEmpty()) {
                sanitizePackageArgs(args, guestPkg, hostPkg);
            } else if (hostPkg != null && !hostPkg.isEmpty()) {
                MethodParameterUtils.replaceAllAppPkg(args);
            }
        }
        return super.invoke(proxy, method, args);
    }

    @ProxyMethod("getConnectionInfo")
    public static class GetConnectionInfo extends MethodHook {
        
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            WifiInfo wifiInfo = (WifiInfo) method.invoke(who, args);
            if (wifiInfo != null) {
                try {
                    BRWifiInfo.get(wifiInfo)._set_mBSSID("ac:62:5a:82:65:c4");
                    BRWifiInfo.get(wifiInfo)._set_mMacAddress("ac:62:5a:82:65:c4");
                    BRWifiInfo.get(wifiInfo)._set_mWifiSsid(BRWifiSsid.get().createFromAsciiEncoded("BlackBox_Wifi"));
                } catch (Throwable t) {
                    Slog.w(TAG, "Could not update WifiInfo: " + t);
                }
            }
            return wifiInfo;
        }

        public static String intIP2StringIP(int ip) {
            return (ip & 0xFF) + "." +
                    ((ip >> 8) & 0xFF) + "." +
                    ((ip >> 16) & 0xFF) + "." +
                    (ip >> 24 & 0xFF);
        }

        public static int ip2Int(String ipString) {
            
            String[] ipSlices = ipString.split("\\.");
            int rs = 0;
            for (int i = 0; i < ipSlices.length; i++) {
                
                int intSlice = Integer.parseInt(ipSlices[i]) << 8 * i;
                
                rs = rs | intSlice;
            }
            return rs;
        }
    }
}
