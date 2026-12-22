package top.niunaijun.blackbox.core.system.am;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.IEmpty;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.entity.UnbindRecord;
import top.niunaijun.blackbox.entity.am.RunningServiceInfo;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.proxy.record.ProxyServiceRecord;


@SuppressLint("NewApi")
public class ActiveServices {
    public static final String TAG = "ActiveServices";

    private static final Executor DEFAULT_START_EXECUTOR = createDefaultStartExecutor();

    private final Map<Intent.FilterComparison, RunningServiceRecord> mRunningServiceRecords = new HashMap<>();
    private final Map<IBinder, RunningServiceRecord> mRunningTokens = new HashMap<>();
    private final Map<IBinder, ConnectedServiceRecord> mConnectedServices = new HashMap<>();
    private final Map<String, SerialQueue> mProcessQueues = new HashMap<>();
    private final Executor mStartExecutor;

    public ActiveServices() {
        this(DEFAULT_START_EXECUTOR);
    }

    ActiveServices(Executor startExecutor) {
        mStartExecutor = startExecutor != null ? startExecutor : DEFAULT_START_EXECUTOR;
    }

    private static Executor createDefaultStartExecutor() {
        AtomicInteger threadId = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "BlackServiceStart-" + threadId.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                4,
                8,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                factory
        );
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public ComponentName startService(Intent intent, String resolvedType, boolean requireForeground, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null || resolveInfo.serviceInfo == null)
            return null;

        final ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        final int callingPid = Binder.getCallingPid();
        final RunningServiceRecord runningServiceRecord;
        synchronized (mRunningServiceRecords) {
            runningServiceRecord = getOrCreateRunningServiceRecord(intent);
            runningServiceRecord.mServiceInfo = serviceInfo;
            runningServiceRecord.getAndIncrementStartId();
        }
        // Never block :black Binder threads waiting on child-process boot (startProcessLocked).
        // Serialize starts per target process so bursts to one unbooted process (e.g. :push)
        // occupy at most one worker thread while other processes (e.g. mini-program :lite) boot in parallel.
        String queueKey = userId + ":" + serviceInfo.packageName + ":" + serviceInfo.processName;
        enqueueForProcess(queueKey, () -> {
            try {
                ProcessRecord processRecord = findProcessRecord(serviceInfo.packageName, serviceInfo.processName, userId);
                if (processRecord == null || processRecord.bActivityThread == null) {
                    processRecord = startProcess(serviceInfo.packageName, serviceInfo.processName, userId, callingPid);
                }
                if (processRecord == null) {
                    Log.w(TAG, "Unable to create process for service " + serviceInfo.name);
                    return;
                }
                Intent stubServiceIntent = createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
                dispatchStubService(stubServiceIntent);
            } catch (Throwable e) {
                Log.w(TAG, "Async startService failed for " + serviceInfo.name, e);
            }
        });
        return new ComponentName(serviceInfo.packageName, serviceInfo.name);
    }

    private void enqueueForProcess(String queueKey, Runnable task) {
        SerialQueue queue;
        synchronized (mProcessQueues) {
            queue = mProcessQueues.get(queueKey);
            if (queue == null) {
                queue = new SerialQueue(queueKey);
                mProcessQueues.put(queueKey, queue);
            }
            queue.enqueueLocked(task);
        }
    }

    private final class SerialQueue {
        private final String mKey;
        private final Queue<Runnable> mTasks = new ArrayDeque<>();
        private boolean mRunning;

        SerialQueue(String key) {
            mKey = key;
        }

        void enqueueLocked(Runnable task) {
            mTasks.add(task);
            if (!mRunning) {
                mRunning = true;
                mStartExecutor.execute(this::drain);
            }
        }

        private void drain() {
            while (true) {
                Runnable next;
                synchronized (mProcessQueues) {
                    next = mTasks.poll();
                    if (next == null) {
                        mRunning = false;
                        mProcessQueues.remove(mKey, this);
                        return;
                    }
                }
                try {
                    next.run();
                } catch (Throwable t) {
                    Log.w(TAG, "SerialQueue task error for " + mKey, t);
                }
            }
        }
    }

    ProcessRecord findProcessRecord(String packageName, String processName, int userId) {
        return BProcessManagerService.get().findProcessRecord(packageName, processName, userId);
    }

    ProcessRecord startProcess(String packageName, String processName, int userId, int callingPid) {
        return BProcessManagerService.get().startProcessLocked(packageName, processName, userId, -1, callingPid);
    }

    void dispatchStubService(Intent stubServiceIntent) {
        try {
            BlackBoxCore.getContext().startService(stubServiceIntent);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public int stopService(Intent intent, String resolvedType, int userId) {
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord runningServiceRecord = findRunningServiceRecord(intent);
            if (runningServiceRecord == null) {
                return 0;
            }
            if (runningServiceRecord.mBindCount.get() > 0) {
                Log.d(TAG, "There are also connections");
                return 0;
            }
            runningServiceRecord.mStartId.set(0);
        }
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return 0;
        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        ProcessRecord processRecord = BProcessManagerService.get().findProcessRecord(serviceInfo.packageName, serviceInfo.processName, userId);
        if (processRecord == null || processRecord.bActivityThread == null) {
            return 0;
        }
        try {
            processRecord.bActivityThread.stopService(intent);
        } catch (RemoteException ignored) {
        }
        return 0;
    }

    public Intent bindService(Intent intent, final IBinder binder, String resolvedType, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return intent;
        ServiceInfo serviceInfo = resolveInfo.serviceInfo;
        ProcessRecord processRecord = BProcessManagerService.get().startProcessLocked(
                serviceInfo.packageName,
                serviceInfo.processName,
                userId,
                -1, Binder.getCallingPid());

        if (processRecord == null) {
            throw new RuntimeException("Unable to create " + serviceInfo.name);
        }

        RunningServiceRecord runningServiceRecord;
        synchronized (mRunningServiceRecords) {
            runningServiceRecord = getOrCreateRunningServiceRecord(intent);
            runningServiceRecord.mServiceInfo = serviceInfo;

            if (binder != null) {
                ConnectedServiceRecord connectedService = mConnectedServices.get(binder);
                boolean isBound = false;
                if (connectedService != null) {
                    isBound = true;
                } else {
                    connectedService = new ConnectedServiceRecord();
                    try {
                        binder.linkToDeath(new IBinder.DeathRecipient() {
                            @Override
                            public void binderDied() {
                                binder.unlinkToDeath(this, 0);
                                synchronized (mRunningServiceRecords) {
                                    mConnectedServices.remove(binder);
                                }
                            }
                        }, 0);
                    } catch (RemoteException e) {
                        e.printStackTrace();
                    }
                    connectedService.mIBinder = binder;
                    connectedService.mIntent = intent;
                    mConnectedServices.put(binder, connectedService);
                }

                if (!isBound) {
                    runningServiceRecord.incrementBindCountAndGet();
                }
                runningServiceRecord.mConnectedServiceRecord = connectedService;
            }
        }
        return createStubServiceIntent(intent, serviceInfo, processRecord, runningServiceRecord);
    }

    public void unbindService(IBinder binder, int userId) {
        synchronized (mRunningServiceRecords) {
            ConnectedServiceRecord connectedService = mConnectedServices.get(binder);
            if (connectedService == null) {
                return;
            }
            RunningServiceRecord runningServiceRecord = getOrCreateRunningServiceRecord(connectedService.mIntent);
            runningServiceRecord.mConnectedServiceRecord = null;
            runningServiceRecord.mBindCount.decrementAndGet();
            mConnectedServices.remove(binder);
        }
    }

    public void stopServiceToken(ComponentName className, IBinder token, int userId) {
        Intent targetIntent;
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord runningServiceByToken = findRunningServiceByToken(token);
            targetIntent = runningServiceByToken == null ? null : runningServiceByToken.mIntent;
        }
        if (targetIntent != null) {
            stopService(targetIntent, null, userId);
        }
    }

    public void onStartCommand(Intent proxyIntent, int userId) {
    }

    public void onServiceDestroy(Intent proxyIntent, int userId) {
        if (proxyIntent == null)
            return;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        if (proxyServiceRecord.mServiceIntent != null) {
            proxyIntent = proxyServiceRecord.mServiceIntent;
        }
        synchronized (mRunningServiceRecords) {
            RunningServiceRecord remove = mRunningServiceRecords.remove(new Intent.FilterComparison(proxyIntent));
            if (remove != null) {
                mRunningTokens.remove(remove);
            }
        }
    }

    public UnbindRecord onServiceUnbind(Intent proxyIntent, int userId) throws RemoteException {
        if (proxyIntent == null)
            return null;
        ProxyServiceRecord proxyServiceRecord = ProxyServiceRecord.create(proxyIntent);
        ComponentName component = proxyServiceRecord.mServiceIntent.getComponent();

        synchronized (mRunningServiceRecords) {
            RunningServiceRecord runningServiceRecord = findRunningServiceRecord(proxyServiceRecord.mServiceIntent);
            if (runningServiceRecord == null)
                return null;
            UnbindRecord record = new UnbindRecord();
            record.setComponentName(component);
            record.setBindCount(runningServiceRecord.mBindCount.get());
            record.setStartId(runningServiceRecord.mStartId.get());
            return record;
        }
    }

    Intent createStubServiceIntent(Intent targetIntent, ServiceInfo serviceInfo, ProcessRecord processRecord, RunningServiceRecord runningServiceRecord) {
        Intent stub = new Intent();
        ComponentName stubComp = new ComponentName(BlackBoxCore.getHostPkg(), ProxyManifest.getProxyService(processRecord.bpid));
        stub.setComponent(stubComp);
        stub.setAction(UUID.randomUUID().toString());
        ProxyServiceRecord.saveStub(stub, targetIntent, serviceInfo, runningServiceRecord, processRecord.userId, runningServiceRecord.mStartId.get());
        return stub;
    }

    private RunningServiceRecord getOrCreateRunningServiceRecord(Intent intent) {
        RunningServiceRecord runningServiceRecord = findRunningServiceRecord(intent);
        if (runningServiceRecord == null) {
            runningServiceRecord = new RunningServiceRecord();
            runningServiceRecord.mIntent = intent;
            mRunningServiceRecords.put(new Intent.FilterComparison(intent), runningServiceRecord);
            mRunningTokens.put(runningServiceRecord, runningServiceRecord);
        }
        return runningServiceRecord;
    }

    private RunningServiceRecord findRunningServiceRecord(Intent intent) {
        return mRunningServiceRecords.get(new Intent.FilterComparison(intent));
    }

    private RunningServiceRecord findRunningServiceByToken(IBinder token) {
        return mRunningTokens.get(token);
    }

    public RunningServiceInfo getRunningServiceInfo(String callerPackage, int userId) {
        ActivityManager manager = (ActivityManager)
                BlackBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningServiceInfo> runningServices = manager.getRunningServices(Integer.MAX_VALUE);
        Map<Integer, ActivityManager.RunningServiceInfo> serviceInfoMap = new HashMap<>();
        if (runningServices != null) {
            for (ActivityManager.RunningServiceInfo runningService : runningServices) {
                serviceInfoMap.put(runningService.pid, runningService);
            }
        }

        RunningServiceInfo info = new RunningServiceInfo();
        List<RunningServiceRecord> snapshot;
        synchronized (mRunningServiceRecords) {
            snapshot = new java.util.ArrayList<>(mRunningServiceRecords.values());
        }
        for (RunningServiceRecord value : snapshot) {
            ServiceInfo serviceInfo = value.mServiceInfo;
            ProcessRecord processRecord = BProcessManagerService.get().findProcessRecord(callerPackage, serviceInfo.processName, userId);
            if (processRecord == null)
                continue;
            ActivityManager.RunningServiceInfo runningServiceInfo = serviceInfoMap.get(processRecord.pid);
            if (runningServiceInfo != null) {
                runningServiceInfo.process = processRecord.processName;
                runningServiceInfo.service = new ComponentName(serviceInfo.packageName, serviceInfo.name);
                info.mRunningServiceInfoList.add(runningServiceInfo);
            }
        }
        return info;
    }

    public IBinder peekService(Intent intent, String resolvedType, int userId) {
        ResolveInfo resolveInfo = resolveService(intent, resolvedType, userId);
        if (resolveInfo == null)
            return null;
        ProcessRecord processRecord =
                BProcessManagerService.get().findProcessRecord(resolveInfo.serviceInfo.packageName, resolveInfo.serviceInfo.processName, userId);
        if (processRecord == null || processRecord.bActivityThread == null)
            return null;
        try {
            return processRecord.bActivityThread.peekService(intent);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        return null;
    }

    ResolveInfo resolveService(Intent intent, String resolvedType, int userId) {
        return BPackageManagerService.get().resolveService(intent, 0, resolvedType, userId);
    }

    public static class RunningServiceRecord extends IEmpty.Stub {
        
        private final AtomicInteger mStartId = new AtomicInteger(1);
        private final AtomicInteger mBindCount = new AtomicInteger(0);
        
        private ConnectedServiceRecord mConnectedServiceRecord;

        private ServiceInfo mServiceInfo;
        private Intent mIntent;

        public int getAndIncrementStartId() {
            return mStartId.getAndIncrement();
        }

        public int decrementBindCountAndGet() {
            return mBindCount.decrementAndGet();
        }

        public int incrementBindCountAndGet() {
            return mBindCount.incrementAndGet();
        }
    }

    public static class ConnectedServiceRecord {
        private IBinder mIBinder;
        private Intent mIntent;
    }
}
