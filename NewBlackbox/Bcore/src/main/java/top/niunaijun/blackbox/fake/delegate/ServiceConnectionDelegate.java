// Modified by Waypoint on 2026-12-14. See THIRD_PARTY.md. GPL-3.0.
package top.niunaijun.blackbox.fake.delegate;

import android.app.IBinderSession;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

import top.niunaijun.blackbox.utils.compat.BuildCompat;


public class ServiceConnectionDelegate extends IServiceConnection.Stub {
    private static final String DESCRIPTOR = "android.app.IServiceConnection";
    private static final Map<IBinder, ServiceConnectionDelegate> sServiceConnectDelegate = new HashMap<>();
    private final IServiceConnection mConn;
    private final ComponentName mComponentName;

    private ServiceConnectionDelegate(IServiceConnection mConn, ComponentName targetComponent) {
        this.mConn = mConn;
        this.mComponentName = targetComponent;
    }

    public static ServiceConnectionDelegate getDelegate(IBinder iBinder) {
        return sServiceConnectDelegate.get(iBinder);
    }

    public static IServiceConnection createProxy(IServiceConnection base, Intent intent) {
        final IBinder iBinder = base.asBinder();
        ServiceConnectionDelegate delegate = sServiceConnectDelegate.get(iBinder);
        if (delegate == null) {
            try {
                iBinder.linkToDeath(new IBinder.DeathRecipient() {
                    @Override
                    public void binderDied() {
                        sServiceConnectDelegate.remove(iBinder);
                        iBinder.unlinkToDeath(this, 0);
                    }
                }, 0);
            } catch (RemoteException e) {
                e.printStackTrace();
            }
            delegate = new ServiceConnectionDelegate(base, intent.getComponent());
            sServiceConnectDelegate.put(iBinder, delegate);
        }
        return delegate;
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == IBinder.FIRST_CALL_TRANSACTION && mConn != null) {
            Parcel forwarded = Parcel.obtain();
            try {
                data.enforceInterface(DESCRIPTOR);
                ComponentName incoming = data.readInt() != 0 ? ComponentName.CREATOR.createFromParcel(data) : null;
                int afterName = data.dataPosition();
                int remaining = data.dataAvail();
                ComponentName target = mComponentName != null ? mComponentName : incoming;
                forwarded.writeInterfaceToken(DESCRIPTOR);
                if (target != null) {
                    forwarded.writeInt(1);
                    target.writeToParcel(forwarded, 0);
                } else {
                    forwarded.writeInt(0);
                }
                // Preserve the service binder and any version-specific fields verbatim.
                if (remaining > 0) {
                    forwarded.appendFrom(data, afterName, remaining);
                }
                forwarded.setDataPosition(0);
                return mConn.asBinder().transact(code, forwarded, reply, flags);
            } finally {
                forwarded.recycle();
            }
        }
        return super.onTransact(code, data, reply, flags);
    }

    @Override
    public void connected(ComponentName name, IBinder service) throws RemoteException {
        connected(name, service, false);
    }

    public void connected(ComponentName name, IBinder service, boolean dead) throws RemoteException {
        if (mConn == null) {
            return;
        }
        ComponentName target = mComponentName != null ? mComponentName : name;
        if (BuildCompat.isOreo() && invokeConnected3(target, service, dead)) {
            return;
        }
        if (!invokeConnected4(target, service, null, dead)) {
            connectedLegacy(target, service);
        }
    }

    // Android 17's framework Stub dispatches directly to this signature.
    public void connected(ComponentName name, IBinder service, IBinderSession session, boolean dead)
            throws RemoteException {
        if (mConn == null) {
            return;
        }
        ComponentName target = mComponentName != null ? mComponentName : name;
        if (!invokeConnected4(target, service, session, dead)
                && !invokeConnected3(target, service, dead)) {
            connectedLegacy(target, service);
        }
    }

    private boolean invokeConnected4(ComponentName target, IBinder service, IBinderSession session,
                                     boolean dead) throws RemoteException {
        return invokeConnected(new Class<?>[]{
                ComponentName.class, IBinder.class, IBinderSession.class, boolean.class
        }, target, service, session, dead);
    }

    private boolean invokeConnected3(ComponentName target, IBinder service, boolean dead)
            throws RemoteException {
        return invokeConnected(new Class<?>[]{ComponentName.class, IBinder.class, boolean.class},
                target, service, dead);
    }

    private void connectedLegacy(ComponentName target, IBinder service) throws RemoteException {
        // On newer frameworks the two-argument method may exist only on the receiver.
        if (BuildCompat.isOreo()) {
            invokeConnected(new Class<?>[]{ComponentName.class, IBinder.class}, target, service);
        } else {
            mConn.connected(target, service);
        }
    }

    private boolean invokeConnected(Class<?>[] signature, Object... args) throws RemoteException {
        try {
            Method method = mConn.getClass().getMethod("connected", signature);
            // getMethod can return an abstract framework method inherited by an older stub.
            if (Modifier.isAbstract(method.getModifiers())) {
                return false;
            }
            method.setAccessible(true);
            method.invoke(mConn, args);
            return true;
        } catch (InvocationTargetException e) {
            // The callback ran. Never retry it with another signature.
            Throwable cause = e.getCause();
            if (cause instanceof RemoteException) {
                throw (RemoteException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new RuntimeException(cause);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }
}
