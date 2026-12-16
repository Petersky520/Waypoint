package top.niunaijun.blackbox.fake.service;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowNetwork;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.shadows.ShadowWifiInfo;

import java.lang.reflect.Method;
import java.net.InetAddress;
import java.util.Collections;
import java.util.List;

import black.android.net.wifi.BRWifiInfo;
import black.android.net.wifi.WifiInfoContext;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = {28, 35})
public class NetworkProxyTest {
    private static final String GUEST = "org.example.guest";
    private static final String HOST = "dev.waypoint.mock";
    private static final int GUEST_UID = 10123;
    private static final int HOST_UID = 10456;

    private final Service service = new Service();

    @Test public void uninitializedCoreLeavesArgumentsIntactAndDelegates() throws Throwable {
        // A static method can be delegated to before a Binder service is attached.
        Method echo = Service.class.getMethod("echo", String.class);
        assertEquals(GUEST, new IConnectivityManagerProxy().invoke(null, echo, new Object[] {GUEST}));
        assertEquals(GUEST, new IWifiManagerProxy().invoke(null, echo, new Object[] {GUEST}));
    }

    @Test public void uidMethodsReplaceOnlyMatchingPackagesAndUids() throws Exception {
        Method method = Service.class.getMethod("getActiveNetworkForUid", int.class);
        Object[] args = {GUEST, GUEST_UID, "other", 10124, GUEST, GUEST_UID, null, (long) GUEST_UID};
        IConnectivityManagerProxy.sanitizeArgs(method, args, GUEST, HOST, GUEST_UID, HOST_UID);
        assertArrayEquals(new Object[] {HOST, HOST_UID, "other", 10124, HOST, HOST_UID, null,
                (long) GUEST_UID}, args);
    }

    @Test public void uidMethodsAlsoReplaceGuestAppIdButPreserveSystemIds() throws Exception {
        Method method = Service.class.getMethod("getActiveNetworkForUid", int.class);
        Object[] args = {GUEST, 110123, GUEST_UID, 1000, 0};
        IConnectivityManagerProxy.sanitizeArgs(method, args, GUEST, HOST, 110123, GUEST_UID, HOST_UID);
        IConnectivityManagerProxy.sanitizeArgs(method, args, GUEST, HOST, 110123, 1000, HOST_UID);
        assertArrayEquals(new Object[] {HOST, HOST_UID, HOST_UID, 1000, 0}, args);
    }

    @Test public void networkTypeIsPreservedEvenWhenItEqualsGuestUid() throws Exception {
        Method method = Service.class.getMethod("getNetworkInfo", int.class);
        Object[] args = {ConnectivityManager.TYPE_WIFI, GUEST};
        IConnectivityManagerProxy.sanitizeArgs(method, args, GUEST, HOST,
                ConnectivityManager.TYPE_WIFI, HOST_UID);
        assertArrayEquals(new Object[] {ConnectivityManager.TYPE_WIFI, HOST}, args);
    }

    @Test public void missingMethodAndInvalidUidsDoNotRewriteIntegers() throws Exception {
        Method method = Service.class.getMethod("getActiveNetworkForUid", int.class);
        Object[] args = {GUEST_UID, 0, -1, ""};
        IConnectivityManagerProxy.sanitizeArgs(null, args, null, HOST, GUEST_UID, HOST_UID);
        IConnectivityManagerProxy.sanitizeArgs(method, args, "", HOST, 0, HOST_UID);
        IConnectivityManagerProxy.sanitizeArgs(method, args, "", HOST, -1, HOST_UID);
        IConnectivityManagerProxy.sanitizeArgs(method, args, "", HOST, GUEST_UID, 0);
        IConnectivityManagerProxy.sanitizeArgs(method, null, GUEST, HOST, GUEST_UID, HOST_UID);
        assertArrayEquals(new Object[] {GUEST_UID, 0, -1, ""}, args);
    }

    @Test public void wifiReplacesOnlyExactGuestPackageStrings() {
        Object[] args = {GUEST, null, GUEST + ".other", GUEST_UID, new String(GUEST)};
        IWifiManagerProxy.sanitizePackageArgs(args, GUEST, HOST);
        assertArrayEquals(new Object[] {HOST, null, GUEST + ".other", GUEST_UID, HOST}, args);
        IWifiManagerProxy.sanitizePackageArgs(null, GUEST, HOST);
    }

    @Test public void realNetworksAndCapabilitiesPassThroughUnchanged() throws Throwable {
        service.active = ShadowNetwork.newInstance(42);
        service.networks = new Network[] {service.active};
        service.capabilities = ShadowNetworkCapabilities.newInstance();
        assertSame(service.active, activeNetwork());
        assertSame(service.networks, allNetworks());
        assertSame(service.capabilities, capabilities());
        assertFalse(service.capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        assertFalse(service.capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
        assertEquals(1, service.activeCalls);
    }

    @Test public void dnsAndLinkPropertiesPassThroughUnchanged() throws Throwable {
        service.dns = Collections.singletonList(InetAddress.getByName("192.0.2.53"));
        service.linkProperties = new LinkProperties();
        assertSame(service.dns, new IConnectivityManagerProxy.GetDnsServers()
                .hook(service, Service.class.getMethod("getDnsServers"), null));
        assertEquals("dns.example", new IConnectivityManagerProxy.GetPrivateDnsServerName()
                .hook(service, Service.class.getMethod("getPrivateDnsServerName"), null));
        assertEquals(true, new IConnectivityManagerProxy.IsPrivateDnsActive()
                .hook(service, Service.class.getMethod("isPrivateDnsActive"), null));
        assertSame(service.linkProperties, new IConnectivityManagerProxy.GetLinkProperties()
                .hook(service, Service.class.getMethod("getLinkProperties"), null));
    }

    @Test public void missingOrDeniedDnsResultsAreNotFabricated() throws Throwable {
        for (boolean denied : new boolean[] {false, true}) {
            service.denied = denied;
            assertNull(new IConnectivityManagerProxy.GetDnsServers()
                    .hook(service, Service.class.getMethod("getDnsServers"), null));
            assertNull(new IConnectivityManagerProxy.GetLinkProperties()
                    .hook(service, Service.class.getMethod("getLinkProperties"), null));
        }
        assertNull(new IConnectivityManagerProxy.GetPrivateDnsServerName()
                .hook(service, Service.class.getMethod("getPrivateDnsServerName"), null));
        assertEquals(false, new IConnectivityManagerProxy.IsPrivateDnsActive()
                .hook(service, Service.class.getMethod("isPrivateDnsActive"), null));
    }

    @Test public void failedCallbacksUseDeclaredReturnTypes() throws Throwable {
        assertNull(new IConnectivityManagerProxy.RegisterNetworkCallback()
                .hook(service, Service.class.getMethod("registerNetworkCallback"), null));
        assertNull(new IConnectivityManagerProxy.RegisterDefaultNetworkCallback()
                .hook(service, Service.class.getMethod("registerDefaultNetworkCallback"), null));
        assertEquals(false, new IConnectivityManagerProxy.UnregisterNetworkCallback()
                .hook(service, Service.class.getMethod("unregisterNetworkCallback"), null));
        assertEquals(0L, new IConnectivityManagerProxy.UnregisterNetworkCallback()
                .hook(service, Service.class.getMethod("unregisterNetworkCallback", int.class), new Object[] {1}));
    }

    @Test public void emptyArrayFallsBackToActiveNetwork() throws Throwable {
        service.networks = new Network[0];
        service.active = ShadowNetwork.newInstance(42);
        assertArrayEquals(new Network[] {service.active}, allNetworks());
        assertEquals(1, service.allCalls);
        assertEquals(1, service.activeCalls);
    }

    @Test public void nullServiceResultsUseAvailableFallbacks() throws Throwable {
        assertNotNull(activeNetwork());
        Network[] networks = allNetworks();
        assertEquals(1, networks.length);
        assertNotNull(networks[0]);
        assertNotNull(capabilities());
        assertEquals(2, service.activeCalls);
        assertEquals(1, service.allCalls);
        assertEquals(1, service.capabilityCalls);
    }

    @Test public void deniedQueriesUseFallbacksWithoutRetrying() throws Throwable {
        service.denied = true;
        assertNotNull(activeNetwork());
        assertEquals(1, service.activeCalls);
        assertEquals(1, allNetworks().length);
        assertEquals(2, service.activeCalls);
        assertEquals(1, service.allCalls);
        assertNotNull(capabilities());
        assertEquals(1, service.capabilityCalls);
    }

    @Test
    @Config(shadows = BlockedNetwork.class)
    public void deniedQueriesAndBlockedConstructorReturnSafeDefaults() throws Throwable {
        service.denied = true;
        BlockedNetwork.blocked = true;
        try {
            assertNull(activeNetwork());
            assertEquals(1, service.activeCalls);
            assertArrayEquals(new Network[0], allNetworks());
            assertEquals(1, service.allCalls);
            assertEquals(2, service.activeCalls);
        } finally {
            // Robolectric constructs its default networks during teardown.
            BlockedNetwork.blocked = false;
        }
    }

    @Test public void nullWifiInfoPassesThrough() throws Throwable {
        assertNull(connectionInfo());
    }

    @Test
    @Config(shadows = BlockedWifiInfo.class, instrumentedPackages = "black.android.net.wifi")
    public void blockedWifiReflectionPreservesServiceResult() throws Throwable {
        service.wifi = ShadowWifiInfo.newInstance();
        assertSame(service.wifi, connectionInfo());
        assertTrue(BlockedWifiInfo.attempted);
    }

    private Network activeNetwork() throws Throwable {
        return (Network) new IConnectivityManagerProxy.GetActiveNetwork()
                .hook(service, Service.class.getMethod("getActiveNetwork"), null);
    }

    private Network[] allNetworks() throws Throwable {
        return (Network[]) new IConnectivityManagerProxy.GetAllNetworks()
                .hook(service, Service.class.getMethod("getAllNetworks"), null);
    }

    private NetworkCapabilities capabilities() throws Throwable {
        return (NetworkCapabilities) new IConnectivityManagerProxy.GetNetworkCapabilities()
                .hook(service, Service.class.getMethod("getNetworkCapabilities"), null);
    }

    private WifiInfo connectionInfo() throws Throwable {
        return (WifiInfo) new IWifiManagerProxy.GetConnectionInfo()
                .hook(service, Service.class.getMethod("getConnectionInfo"), null);
    }

    @Implements(Network.class)
    public static class BlockedNetwork {
        static boolean blocked;
        @RealObject Network network;

        @Implementation protected void __constructor__(int netId) {
            if (blocked) throw new SecurityException("Network constructor unavailable");
            Shadow.invokeConstructor(Network.class, network, from(int.class, netId));
        }
    }

    @Implements(value = BRWifiInfo.class, isInAndroidSdk = false)
    public static class BlockedWifiInfo {
        static boolean attempted;

        @Implementation protected static WifiInfoContext get(Object caller) {
            attempted = true;
            throw new IllegalAccessError("WifiInfo fields unavailable");
        }
    }

    public static class Service {
        Network active;
        Network[] networks;
        NetworkCapabilities capabilities;
        List<InetAddress> dns;
        LinkProperties linkProperties;
        WifiInfo wifi;
        boolean denied;
        int activeCalls;
        int allCalls;
        int capabilityCalls;

        public static String echo(String pkg) { return pkg; }
        public void getActiveNetworkForUid(int uid) {}
        public void getNetworkInfo(int type) {}

        public Network getActiveNetwork() {
            activeCalls++;
            if (denied) throw new SecurityException();
            return active;
        }

        public Network[] getAllNetworks() {
            allCalls++;
            if (denied) throw new SecurityException();
            return networks;
        }

        public NetworkCapabilities getNetworkCapabilities() {
            capabilityCalls++;
            if (denied) throw new SecurityException();
            return capabilities;
        }

        public List<InetAddress> getDnsServers() {
            if (denied) throw new SecurityException();
            return dns;
        }

        public String getPrivateDnsServerName() {
            if (denied) throw new SecurityException();
            return "dns.example";
        }

        public boolean isPrivateDnsActive() {
            if (denied) throw new SecurityException();
            return true;
        }

        public LinkProperties getLinkProperties() {
            if (denied) throw new SecurityException();
            return linkProperties;
        }

        public NetworkRequest registerNetworkCallback() { throw new SecurityException(); }
        public void registerDefaultNetworkCallback() { throw new SecurityException(); }
        public boolean unregisterNetworkCallback() { throw new SecurityException(); }
        public long unregisterNetworkCallback(int id) { throw new SecurityException(); }

        public WifiInfo getConnectionInfo() {
            return wifi;
        }
    }
}
