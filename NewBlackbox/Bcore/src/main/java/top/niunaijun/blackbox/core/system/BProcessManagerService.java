package top.niunaijun.blackbox.core.system;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.IBActivityThread;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.notification.BNotificationManagerService;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.entity.AppConfig;
import top.niunaijun.blackbox.proxy.ProxyManifest;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.ApplicationThreadCompat;
import top.niunaijun.blackbox.utils.compat.BundleCompat;
import top.niunaijun.blackbox.utils.provider.ProviderCall;


public class BProcessManagerService implements ISystemService {
    public static final String TAG = "BProcessManager";

    public static BProcessManagerService sBProcessManagerService = new BProcessManagerService();
    private final Map<Integer, Map<String, ProcessRecord>> mProcessMap = new HashMap<>();
    private final List<ProcessRecord> mPidsSelfLocked = new ArrayList<>();
    private final Object mProcessLock = new Object();

    public static BProcessManagerService get() {
        return sBProcessManagerService;
    }

    public ProcessRecord startProcessLocked(String packageName, String processName, int userId, int bpid, int callingPid) {
        ApplicationInfo info = BPackageManagerService.get().getApplicationInfo(packageName, 0, userId);
        if (info == null)
            return null;
        int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
        for (int attempt = 0; attempt < 2; attempt++) {
            ProcessRecord existing = null;
            ProcessRecord app = null;
            Map<String, ProcessRecord> bProcess;
            synchronized (mProcessLock) {
                bProcess = mProcessMap.get(buid);
                if (bProcess == null) {
                    bProcess = new HashMap<>();
                }
                if (bpid == -1) {
                    existing = bProcess.get(processName);
                    if (existing != null) {
                        if (existing.bActivityThread != null) {
                            return existing;
                        }
                    } else {
                        int allocated = getUsingBPidL();
                        Slog.d(TAG, "init bUid = " + buid + ", bPid = " + allocated);
                        if (allocated == -1) {
                            throw new RuntimeException("No processes available");
                        }
                        app = createProcessRecordLocked(info, packageName, processName, userId, buid, allocated, callingPid, bProcess);
                    }
                } else {
                    app = createProcessRecordLocked(info, packageName, processName, userId, buid, bpid, callingPid, bProcess);
                }
            }
            if (existing != null) {
                if (existing.initLock != null) {
                    existing.initLock.block(10_000L);
                }
                if (existing.bActivityThread != null) {
                    return existing;
                }
                continue;
            }
            // Run slow cross-process provider startup outside mProcessLock so other processes and
            // binder threads in :black are never starved while this child process boots.
            boolean initialized = false;
            try {
                initialized = initAppProcessL(app);
                if (initialized) {
                    app.pid = getPid(BlackBoxCore.getContext(), ProxyManifest.getProcessName(app.bpid));
                }
            } finally {
                if (!initialized) {
                    synchronized (mProcessLock) {
                        Map<String, ProcessRecord> current = mProcessMap.get(buid);
                        if (current != null && current.get(processName) == app) {
                            current.remove(processName);
                        }
                        synchronized (mPidsSelfLocked) {
                            mPidsSelfLocked.remove(app);
                        }
                    }
                }
                if (app.initLock != null) {
                    app.initLock.open();
                }
            }
            return initialized ? app : null;
        }
        return null;
    }

    private ProcessRecord createProcessRecordLocked(ApplicationInfo info, String packageName, String processName,
                                                    int userId, int buid, int bpid, int callingPid,
                                                    Map<String, ProcessRecord> bProcess) {
        ProcessRecord app = new ProcessRecord(info, processName);
        app.uid = Process.myUid();
        app.bpid = bpid;
        app.buid = BPackageManagerService.get().getAppId(packageName);
        app.callingBUid = getBUidByPidOrPackageName(callingPid, packageName);
        app.userId = userId;
        bProcess.put(processName, app);
        synchronized (mPidsSelfLocked) {
            mPidsSelfLocked.add(app);
        }
        synchronized (mProcessMap) {
            mProcessMap.put(buid, bProcess);
        }
        return app;
    }

    private int getUsingBPidL() {
        ActivityManager manager = (ActivityManager) BlackBoxCore.getContext().getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = manager.getRunningAppProcesses();
        Set<Integer> usingPs = new HashSet<>();
        if (runningAppProcesses != null) {
            for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
                int i = parseBPid(runningAppProcess.processName);
                if (i >= 0) {
                    usingPs.add(i);
                }
            }
        }
        synchronized (mPidsSelfLocked) {
            for (ProcessRecord record : mPidsSelfLocked) {
                if (record.bpid >= 0) {
                    usingPs.add(record.bpid);
                }
            }
        }
        for (int i = 0; i < ProxyManifest.FREE_COUNT; i++) {
            if (usingPs.contains(i)) {
                continue;
            }
            return i;
        }
        return -1;
    }

    public void restartAppProcess(String packageName, String processName, int userId) {
        int callingPid = Binder.getCallingPid();
        ProcessRecord app = findProcessByPid(callingPid);
        if (app == null) {
            String stubProcessName = getProcessName(BlackBoxCore.getContext(), callingPid);
            int bpid = parseBPid(stubProcessName);
            startProcessLocked(packageName, processName, userId, bpid, callingPid);
        }
    }

    private int parseBPid(String stubProcessName) {
        String prefix;
        if (stubProcessName == null) {
            return -1;
        } else {
            prefix = BlackBoxCore.getHostPkg() + ":p";
        }
        if (stubProcessName.startsWith(prefix)) {
            try {
                return Integer.parseInt(stubProcessName.substring(prefix.length()));
            } catch (NumberFormatException e) {
                
            }
        }
        return -1;
    }

    private boolean initAppProcessL(ProcessRecord record) {
        Log.d(TAG, "initProcess: " + record.processName);
        AppConfig appConfig = record.getClientConfig();
        Bundle bundle = new Bundle();
        bundle.putParcelable(AppConfig.KEY, appConfig);
        Bundle init = ProviderCall.callSafely(record.getProviderAuthority(), "_Black_|_init_process_", null, bundle);
        IBinder appThread = BundleCompat.getBinder(init, "_Black_|_client_");
        if (appThread == null || !appThread.isBinderAlive()) {
            return false;
        }
        attachClientL(record, appThread);

        createProc(record);
        return true;
    }

    private void attachClientL(final ProcessRecord app, final IBinder appThread) {
        IBActivityThread activityThread = IBActivityThread.Stub.asInterface(appThread);
        if (activityThread == null) {
            app.kill();
            return;
        }
        try {
            appThread.linkToDeath(new IBinder.DeathRecipient() {
                @Override
                public void binderDied() {
                    Log.d(TAG, "App Died: " + app.processName);
                    appThread.unlinkToDeath(this, 0);
                    onProcessDie(app);
                }
            }, 0);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        app.bActivityThread = activityThread;
        try {
            app.appThread = ApplicationThreadCompat.asInterface(activityThread.getActivityThread());
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        app.initLock.open();
    }

    public void onProcessDie(ProcessRecord record) {
        synchronized (mProcessLock) {
            record.kill();
            synchronized (mProcessMap) {
                int buid = BUserHandle.getUid(record.userId, record.buid);
                Map<String, ProcessRecord> process = mProcessMap.get(buid);
                if (process == null) {
                    process = mProcessMap.get(record.buid);
                }
                if (process != null) {
                    process.remove(record.processName);
                    if (process.isEmpty()) {
                        mProcessMap.remove(buid);
                        mProcessMap.remove(record.buid);
                    }
                }
            }
            synchronized (mPidsSelfLocked) {
                mPidsSelfLocked.remove(record);
            }
            if (record.initLock != null) {
                record.initLock.open();
            }

            removeProc(record);
            BNotificationManagerService.get().deletePackageNotification(record.getPackageName(), record.userId);
        }
    }

    public ProcessRecord findProcessRecord(String packageName, String processName, int userId) {
        synchronized (mProcessMap) {
            int appId = BPackageManagerService.get().getAppId(packageName);
            int buid = BUserHandle.getUid(userId, appId);
            Map<String, ProcessRecord> processRecordMap = mProcessMap.get(buid);
            if (processRecordMap == null)
                return null;
            return processRecordMap.get(processName);
        }
    }

    public void killAllByPackageName(String packageName) {
        synchronized (mProcessLock) {
            synchronized (mPidsSelfLocked) {
                List<ProcessRecord> tmp = new ArrayList<>(mPidsSelfLocked);
                int appId = BPackageManagerService.get().getAppId(packageName);
                for (ProcessRecord processRecord : mPidsSelfLocked) {
                    int appId1 = BUserHandle.getAppId(processRecord.buid);
                    if (appId == appId1) {
                        mProcessMap.remove(processRecord.buid);
                        tmp.remove(processRecord);
                        processRecord.kill();
                    }
                }
                mPidsSelfLocked.clear();
                mPidsSelfLocked.addAll(tmp);
            }
        }
    }

    public void killPackageAsUser(String packageName, int userId) {
        synchronized (mProcessLock) {
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process;
            synchronized (mProcessMap) {
                process = mProcessMap.remove(buid);
            }
            if (process == null)
                return;
            synchronized (mPidsSelfLocked) {
                for (ProcessRecord value : process.values()) {
                    value.kill();
                    if (value.initLock != null) {
                        value.initLock.open();
                    }
                    mPidsSelfLocked.remove(value);
                }
            }
        }
    }

    public List<ProcessRecord> getPackageProcessAsUser(String packageName, int userId) {
        synchronized (mProcessMap) {
            int buid = BUserHandle.getUid(userId, BPackageManagerService.get().getAppId(packageName));
            Map<String, ProcessRecord> process = mProcessMap.get(buid);
            if (process == null)
                return new ArrayList<>();
            return new ArrayList<>(process.values());
        }
    }

    public int getBUidByPidOrPackageName(int pid, String packageName) {
        ProcessRecord callingProcess = findProcessByPid(pid);
        if (callingProcess == null) {
            return BPackageManagerService.get().getAppId(packageName);
        }
        return BUserHandle.getAppId(callingProcess.buid);
    }

    public int getUserIdByCallingPid(int callingPid) {
        ProcessRecord callingProcess = findProcessByPid(callingPid);
        if (callingProcess == null) {
            return 0;
        }
        return callingProcess.userId;
    }

    public ProcessRecord findProcessByPid(int pid) {
        synchronized (mPidsSelfLocked) {
            for (ProcessRecord processRecord : mPidsSelfLocked) {
                if (processRecord.pid == pid)
                    return processRecord;
            }
            return null;
        }
    }

    private static String getProcessName(Context context, int pid) {
        String processName = null;
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningAppProcessInfo info : am.getRunningAppProcesses()) {
            if (info.pid == pid) {
                processName = info.processName;
                break;
            }
        }
        if (processName == null) {
            throw new RuntimeException("processName = null");
        }
        return processName;
    }

    public static int getPid(Context context, String processName) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> runningAppProcesses = manager.getRunningAppProcesses();
            for (ActivityManager.RunningAppProcessInfo runningAppProcess : runningAppProcesses) {
                if (runningAppProcess.processName.equals(processName)) {
                    return runningAppProcess.pid;
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return -1;
    }

    private static void createProc(ProcessRecord record) {
        File cmdline = new File(BEnvironment.getProcDir(record.bpid), "cmdline");
        try {
            FileUtils.writeToFile(record.processName.getBytes(), cmdline);
        } catch (IOException ignored) {
        }
    }

    private static void removeProc(ProcessRecord record) {
        FileUtils.deleteDir(BEnvironment.getProcDir(record.bpid));
    }

    @Override
    public void systemReady() {
        FileUtils.deleteDir(BEnvironment.getProcDir());
    }
}
