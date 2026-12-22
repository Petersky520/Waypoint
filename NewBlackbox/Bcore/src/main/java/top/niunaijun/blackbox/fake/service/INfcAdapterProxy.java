package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.nfc.NfcAdapter;
import android.os.IBinder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import top.niunaijun.blackbox.utils.Slog;

/**
 * Proxies Android's INfcAdapter service so sandbox apps (e.g. Alipay NFC routing)
 * pass host-UID package checks instead of crashing with SecurityException.
 */
public final class INfcAdapterProxy extends HardwareServiceProxy {
    private static final String TAG = "INfcAdapterProxy";
    private static final String SERVICE = Context.NFC_SERVICE;

    public INfcAdapterProxy() {
        this(findService(SERVICE));
    }

    INfcAdapterProxy(IBinder binder) {
        super(binder, SERVICE, "android.nfc.INfcAdapter$Stub");
    }

    @Override
    void updateManager(Object proxy) throws Exception {
        try {
            Field service = NfcAdapter.class.getDeclaredField("sService");
            service.setAccessible(true);
            if (service.getType().isInstance(proxy)) {
                service.set(null, proxy);
            }
        } catch (ReflectiveOperationException ignored) {
            // Field layout varies across Android releases and ROMs.
        }
        try {
            updateManagerService(SERVICE, proxy);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        try {
            return super.invoke(proxy, method, args);
        } catch (SecurityException e) {
            Slog.w(TAG, "INfcAdapter." + method.getName() + " denied, returning safe default", e);
            return defaultReturnValue(method.getReturnType());
        }
    }

    static Object defaultReturnValue(Class<?> returnType) {
        if (returnType == null || returnType == void.class || returnType == Void.class) return null;
        if (returnType == boolean.class || returnType == Boolean.class) return false;
        if (returnType == int.class || returnType == Integer.class) return 0;
        if (returnType == long.class || returnType == Long.class) return 0L;
        if (returnType == short.class || returnType == Short.class) return (short) 0;
        if (returnType == byte.class || returnType == Byte.class) return (byte) 0;
        if (returnType == float.class || returnType == Float.class) return 0f;
        if (returnType == double.class || returnType == Double.class) return 0d;
        if (returnType == char.class || returnType == Character.class) return '\0';
        if (List.class.isAssignableFrom(returnType)) return Collections.emptyList();
        if (Map.class.isAssignableFrom(returnType)) return Collections.emptyMap();
        if (returnType == byte[].class) return new byte[0];
        if (returnType == int[].class) return new int[0];
        if (returnType == String[].class) return new String[0];
        return null;
    }
}
