package dev.waypoint.box;

import android.app.Application;
import android.app.IBinderSession;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import top.niunaijun.blackbox.fake.delegate.ServiceConnectionDelegate;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 35)
public class ServiceConnectionDelegateTest {
    private static final String DESCRIPTOR = "android.app.IServiceConnection";
    private final ComponentName target = new ComponentName("example.app", "TargetService");
    private final ComponentName incoming = new ComponentName("example.host", "ProxyService");
    private final IBinder binder = new Binder();
    private final IBinderSession session = new IBinderSession.Stub() {};

    // The compile-time AIDL requires this method even on the newer test doubles.
    private static class LegacyConnection extends IServiceConnection.Stub {
        int calls;
        ComponentName name;
        IBinder service;

        @Override
        public void connected(ComponentName name, IBinder service) {
            calls++;
            this.name = name;
            this.service = service;
        }

        void assertReceived(ComponentName expectedName, IBinder expectedService) {
            assertEquals(1, calls);
            assertEquals(expectedName, name);
            assertSame(expectedService, service);
        }
    }

    private static class ThreeArgConnection extends LegacyConnection {
        boolean dead;

        public void connected(ComponentName name, IBinder service, boolean dead) {
            super.connected(name, service);
            this.dead = dead;
        }
    }

    private static class FourArgConnection extends LegacyConnection {
        IBinderSession session;
        boolean dead;

        public void connected(ComponentName name, IBinder service, IBinderSession session,
                              boolean dead) throws RemoteException {
            super.connected(name, service);
            this.session = session;
            this.dead = dead;
        }
    }

    private ServiceConnectionDelegate delegate(IServiceConnection receiver) {
        return (ServiceConnectionDelegate) ServiceConnectionDelegate.createProxy(
                receiver, new Intent().setComponent(target));
    }

    private static class ParcelConnection extends LegacyConnection {
        IBinder session;
        int dead;

        @Override
        public boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            assertEquals(IBinder.FIRST_CALL_TRANSACTION, code);
            data.enforceInterface(DESCRIPTOR);
            calls++;
            name = data.readTypedObject(ComponentName.CREATOR);
            service = data.readStrongBinder();
            session = data.readStrongBinder();
            dead = data.readInt();
            assertEquals(0, data.dataAvail());
            return true;
        }
    }

    private void assertForwarded(Intent intent, ComponentName name, ComponentName expected)
            throws RemoteException {
        ParcelConnection receiver = new ParcelConnection();
        IServiceConnection proxy = ServiceConnectionDelegate.createProxy(receiver, intent);
        IBinder sessionBinder = session.asBinder();
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeTypedObject(name, 0);
            data.writeStrongBinder(binder);
            data.writeStrongBinder(sessionBinder);
            data.writeInt(1);
            assertTrue(proxy.asBinder().transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0));

            receiver.assertReceived(expected, binder);
            assertSame(sessionBinder, receiver.session);
            assertEquals(1, receiver.dead);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    @Test public void android17TransactionRewritesOnlyComponent() throws RemoteException {
        assertForwarded(new Intent().setComponent(target), incoming, target);
    }

    @Test public void transactionReplacesNullIncomingComponent() throws RemoteException {
        assertForwarded(new Intent().setComponent(target), null, target);
    }

    @Test public void implicitTransactionPreservesIncomingComponent() throws RemoteException {
        assertForwarded(new Intent(), incoming, incoming);
    }

    @Test public void implicitTransactionPreservesNullComponent() throws RemoteException {
        assertForwarded(new Intent(), null, null);
    }

    @Test public void interfaceTransactionReturnsStubDescriptor() throws RemoteException {
        ParcelConnection receiver = new ParcelConnection();
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            assertTrue(delegate(receiver).transact(IBinder.INTERFACE_TRANSACTION, data, reply, 0));
            assertEquals(DESCRIPTOR, reply.readString());
            assertEquals(0, receiver.calls);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    @Test public void exposesPublicAndroid17Callback() throws Exception {
        Method callback = ServiceConnectionDelegate.class.getMethod("connected",
                ComponentName.class, IBinder.class, IBinderSession.class, boolean.class);
        assertTrue(Modifier.isPublic(callback.getModifiers()));
        assertFalse(Modifier.isAbstract(callback.getModifiers()));
        assertEquals(void.class, callback.getReturnType());
    }

    @Test public void forwardsSessionAndDeathFlag() throws RemoteException {
        FourArgConnection receiver = new FourArgConnection();
        delegate(receiver).connected(incoming, binder, session, true);

        receiver.assertReceived(target, binder);
        assertSame(session, receiver.session);
        assertTrue(receiver.dead);
    }

    @Test public void fourArgumentsFallBackToThree() throws RemoteException {
        ThreeArgConnection receiver = new ThreeArgConnection();
        delegate(receiver).connected(incoming, binder, session, true);

        receiver.assertReceived(target, binder);
        assertTrue(receiver.dead);
    }

    @Test public void threeArgumentsSupplyNullSessionToFour() throws RemoteException {
        FourArgConnection receiver = new FourArgConnection();
        delegate(receiver).connected(incoming, binder, true);

        receiver.assertReceived(target, binder);
        assertNull(receiver.session);
        assertTrue(receiver.dead);
    }

    @Test public void twoArgumentsReachLegacyReceiver() throws RemoteException {
        LegacyConnection receiver = new LegacyConnection();
        delegate(receiver).connected(incoming, binder);

        receiver.assertReceived(target, binder);
    }

    @Test public void implicitIntentPreservesIncomingName() throws RemoteException {
        ThreeArgConnection receiver = new ThreeArgConnection();
        ServiceConnectionDelegate proxy = (ServiceConnectionDelegate)
                ServiceConnectionDelegate.createProxy(receiver, new Intent());
        proxy.connected(incoming, binder, true);

        receiver.assertReceived(incoming, binder);
        assertTrue(receiver.dead);
    }

    @Test public void receiverExceptionDoesNotTriggerAnotherCallback() {
        RemoteException failure = new RemoteException("receiver failed");
        FourArgConnection receiver = new FourArgConnection() {
            @Override
            public void connected(ComponentName name, IBinder service, IBinderSession session,
                                  boolean dead) throws RemoteException {
                super.connected(name, service, session, dead);
                throw failure;
            }
        };

        assertSame(failure, assertThrows(RemoteException.class,
                () -> delegate(receiver).connected(incoming, binder, session, true)));
        receiver.assertReceived(target, binder);
    }
}
