package com.rebirthroot;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import rikka.shizuku.Shizuku;

/**
 * Owns the Shizuku bind. The actual exploit runs in Shizuku's UserService
 * process (uid 2000 with an ADB-started Shizuku), which survives this
 * activity and is daemon-backed.
 */
public final class EngineManager {

    public interface Listener {
        void onEngineUpdate();
    }

    public static final String EXPLOIT_PATH = "/data/local/tmp/rebirthroot/pwn_stage";
    public static final String PAYLOAD_PATH = "/data/local/tmp/rebirthroot/root_payload";
    public static final String SU_HELPER_PATH = "/data/local/tmp/rebirthroot/rebirth_su";
    public static final String SOCKET_HOLDER_PATH = "/data/local/tmp/rebirthroot/socket_holder";
    public static final String SOCKET_HOLDER_ACTIVE_PATH = "/data/local/tmp/rebirthroot/socket_holder.active";
    public static final String SOCKET_HOLDER_ERROR_PATH = "/data/local/tmp/rebirthroot/socket_holder.error";
    public static final String PWN_PID_PATH = "/data/local/tmp/rebirthroot/pwn_stage.pid";
    public static final int ROOT_SHELL_PORT = 14444;
    public static final int SHIZUKU_REQUEST_CODE = 4107;

    private static final int CHUNK_SIZE = 32 * 1024;
    private static EngineManager instance;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Object stateLock = new Object();
    private final Shizuku.UserServiceArgs userServiceArgs;

    private volatile IRebirthService service;
    private volatile Listener listener;
    private volatile boolean binding;
    private volatile boolean startedOrStarting;
    private volatile boolean starting;
    private volatile boolean startRequested;
    private volatile boolean running;
    private volatile int exitCode = Integer.MIN_VALUE;
    private volatile String logText = "";
    private volatile String identity = "";
    private volatile String lastError;
    private volatile String diagnosticsText = "";
    private volatile boolean diagnosticsRunning;
    private volatile boolean prepareRunning;
    private volatile boolean ksuLoaded;
    private volatile boolean socketHolderActive;

    private volatile boolean rootAchieved;
    private volatile boolean failed;
    private volatile String phaseLine = "Idle";

    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);
    private volatile boolean pollingActive;
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!pollingActive) return;
            pollOnce();
            main.postDelayed(this, 250);
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        if (hasShizukuPermission()) ensureBound();
        notifyUi();
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        service = null;
        binding = false;
        notifyUi();
    };

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            (requestCode, grantResult) -> {
                if (requestCode == SHIZUKU_REQUEST_CODE &&
                        grantResult == PackageManager.PERMISSION_GRANTED) {
                    ensureBound();
                }
                notifyUi();
            };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IRebirthService.Stub.asInterface(binder);
            binding = false;
            lastError = null;
            main.post(() -> {
                if (startRequested) {
                    startRequested = false;
                    performStart();
                } else {
                    refreshState();
                }
                startPolling();
                notifyUi();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            binding = false;
            notifyUi();
        }
    };

    private EngineManager(Context context) {
        app = context.getApplicationContext();
        userServiceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(app.getPackageName(), RebirthUserService.class.getName()))
                .daemon(true)
                .processNameSuffix("engine")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
                .tag("rebirthroot-engine");
        initShizukuListeners();
        if (hasShizukuPermission()) ensureBound();
    }

    public static synchronized EngineManager get(Context context) {
        if (instance == null) instance = new EngineManager(context);
        return instance;
    }

    private void initShizukuListeners() {
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
            Shizuku.addRequestPermissionResultListener(permissionListener);
        } catch (Throwable t) {
            lastError = "shizuku_listener: " + t;
        }
    }

    public void setListener(Listener value) {
        listener = value;
        if (value != null) {
            startPolling();
        } else {
            pollingActive = false;
        }
    }

    private void notifyUi() {
        Listener current = listener;
        if (current != null) main.post(current::onEngineUpdate);
    }

    public boolean hasShizukuBinder() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean hasShizukuPermission() {
        try {
            return hasShizukuBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public int getShizukuUid() {
        try {
            return hasShizukuBinder() ? Shizuku.getUid() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    public int getShizukuVersion() {
        try {
            return hasShizukuBinder() ? Shizuku.getVersion() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    public void requestShizukuPermission() {
        try {
            if (hasShizukuBinder()) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE);
            }
        } catch (Throwable t) {
            lastError = "request_permission: " + t;
            notifyUi();
        }
    }

    public boolean isShizukuInstalled() {
        try {
            app.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public void ensureBound() {
        if (service != null || binding) return;
        if (!hasShizukuPermission()) return;
        binding = true;
        try {
            Shizuku.bindUserService(userServiceArgs, connection);
        } catch (Throwable t) {
            binding = false;
            lastError = "bind_service: " + t;
        }
        notifyUi();
    }

    public void startExploit() {
        rootAchieved = false;
        failed = false;
        phaseLine = "Waiting for engine service";
        lastError = null;
        starting = false;
        socketHolderActive = false;

        if (service == null) {
            startRequested = true;
            ensureBound();
            notifyUi();
            return;
        }
        if (running && isServiceBusy()) return;
        performStart();
    }

    private boolean isServiceBusy() {
        try {
            return service != null && service.isRunning();
        } catch (Throwable t) {
            return false;
        }
    }

    private void performStart() {
        final IRebirthService current = service;
        if (current == null || starting) return;
        starting = true;
        startedOrStarting = true;
        DeviceProfile profile = DeviceProfile.current();
        logText = "";
        rootAchieved = false;
        failed = false;
        phaseLine = "Installing engine";
        socketHolderActive = false;
        notifyUi();

        io.execute(() -> {
            String error = null;
            boolean actuallyStarted = false;
            try {
                if (current.isPwnStageAlive()) {
                    error = "Previous attempt is still running — reboot required";
                } else if (profile == null) {
                    error = "No root profile for this device/kernel";
                } else if (!profile.hasExploitProfile()) {
                    error = "This exploit is not enabled for this device/kernel";
                } else {
                    installAsset(current, profile.exploitAsset, EXPLOIT_PATH);
                    installAsset(current, "root_payload", PAYLOAD_PATH);
                    installAsset(current, "rebirth_su", SU_HELPER_PATH);
                    installAsset(current, "socket_holder", SOCKET_HOLDER_PATH);
                    actuallyStarted = current.startExploit(EXPLOIT_PATH, PAYLOAD_PATH);
                    if (!actuallyStarted) error = "Engine refused to start";
                }
            } catch (Throwable t) {
                error = "Install/start failed: " + t;
            }
            final String finalError = error;
            final boolean started = actuallyStarted;
            main.post(() -> {
                starting = false;
                startedOrStarting = started;
                lastError = finalError;
                if (!started) {
                    failed = true;
                    phaseLine = finalError != null ? finalError : "Engine start failed";
                } else {
                    running = true;
                    phaseLine = "Exploit running";
                }
                startPolling();
                notifyUi();
            });
        });
    }

    private void installAsset(IRebirthService current, String assetName, String path)
            throws Exception {
        AssetManager assets = app.getAssets();
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        try (InputStream in = assets.open(assetName)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) all.write(buffer, 0, read);
        }
        byte[] bytes = all.toByteArray();
        int offset = 0;
        while (offset < bytes.length) {
            int count = Math.min(CHUNK_SIZE, bytes.length - offset);
            byte[] chunk = Arrays.copyOfRange(bytes, offset, offset + count);
            boolean last = offset + count >= bytes.length;
            if (!current.writeFile(path, offset, chunk, last)) {
                throw new IOException("writeFile failed at " + offset + " for " + path);
            }
            offset += count;
        }
    }

    public void startPolling() {
        if (pollingActive) return;
        pollingActive = true;
        main.post(pollRunnable);
    }

    private void refreshState() {
        pollOnce();
    }

    private void pollOnce() {
        final IRebirthService current = service;
        if (current == null || !pollInFlight.compareAndSet(false, true)) return;
        io.execute(() -> {
            try {
                final String newLog = current.getLog();
                final boolean nowRunning = current.isRunning();
                final int nowExit = current.getExitCode();
                final boolean nowKsu = current.isKernelSuLoaded();
                final String newIdentity = identity.isEmpty() ? current.getIdentity() : identity;
                final String holderMarker = current.readMarker(SOCKET_HOLDER_ACTIVE_PATH);
                final boolean nowHolderActive =
                        holderMarker != null && !holderMarker.trim().isEmpty();
                main.post(() -> {
                    boolean changed = nowRunning != running || nowExit != exitCode
                            || nowKsu != ksuLoaded
                            || nowHolderActive != socketHolderActive;
                    if (!newLog.equals(logText)) {
                        logText = newLog;
                        changed = true;
                        analyzeLog();
                    }
                    if (newIdentity != null && !newIdentity.equals(identity)) {
                        identity = newIdentity;
                        changed = true;
                    }
                    running = nowRunning;
                    exitCode = nowExit;
                    ksuLoaded = nowKsu;
                    socketHolderActive = nowHolderActive;
                    if (changed) notifyUi();
                    pollInFlight.set(false);
                });
            } catch (Throwable t) {
                lastError = "poll: " + t;
                pollInFlight.set(false);
                notifyUi();
            }
        });
    }

    private void analyzeLog() {
        String text = logText;
        rootAchieved = text.contains("PWN_SUCCESS");
        boolean exploitFailed =
                text.contains("cred/slide leak failed")
                || text.contains("bad slide")
                || text.contains("bad mapping")
                || text.contains("map failed")
                || text.contains("no cred")
                || text.contains("[O] memstart calibration failed")
                || text.contains("[SAFE] cap write missed verified pages")
                || text.contains("selinux write did not land")
                || text.contains("ptrace handoff failed");
        failed = !rootAchieved && exploitFailed;
        phaseLine = nextPhaseLine(text);
    }

    private String nextPhaseLine(String text) {
        if (rootAchieved) return "Root achieved";
        if (failed) return "Exploit failed";
        if (text.contains("[SAFE] ptrace handoff")) return "Root handoff";
        if (text.contains("[SAFE] cap_eff=")) return "Capability write";
        if (text.contains("[SAFE] candidate pages")) return "Writing capabilities";
        if (text.contains("[S] mapped=")) return "Socket mapping";
        if (text.contains("[S] cred=")) return "Credential / KASLR leak";
        if (startedOrStarting && text.trim().isEmpty()) return "Exploit starting";
        return phaseLine;
    }

    public String getLog() { return logText; }
    public boolean isRunning() { return running; }
    public boolean isStarting() { return starting || startRequested; }
    public boolean isRootAchieved() { return rootAchieved; }
    public boolean isFailed() { return failed; }
    public int getExitCode() { return exitCode; }
    public String getPhaseLine() { return phaseLine; }
    public String getLastError() { return lastError; }
    public String getIdentity() { return identity; }

    public int getPwnPid() {
        final IRebirthService current = service;
        if (current == null) return -1;
        try {
            return current.getPwnPid();
        } catch (Throwable t) {
            return -1;
        }
    }

    public boolean isSocketHolderActive() { return socketHolderActive; }
    public boolean hasService() { return service != null; }
    public boolean isBinding() { return binding; }

    public void installEngineFilesOnly() {
        final IRebirthService current = service;
        if (current == null) {
            diagnosticsText = "Engine service is not connected yet.";
            notifyUi();
            return;
        }
        if (prepareRunning || starting) return;
        prepareRunning = true;
        DeviceProfile profile = DeviceProfile.current();
        diagnosticsText = "Installing bundled engine files…";
        notifyUi();
        io.execute(() -> {
            String result;
            try {
                String asset = profile == null ? null : profile.exploitAsset;
                if (profile == null || !profile.hasExploitProfile()
                        || asset == null || asset.isEmpty()) {
                    result = "No enabled exploit profile for this device/kernel; pwn_stage was not installed.";
                } else {
                    installAsset(current, asset, EXPLOIT_PATH);
                    installAsset(current, "root_payload", PAYLOAD_PATH);
                    installAsset(current, "rebirth_su", SU_HELPER_PATH);
                    installAsset(current, "socket_holder", SOCKET_HOLDER_PATH);
                    result = "Installed " + profile.id + " / " + RootMethod.NAME
                            + ", root payload, SU helper and socket holder under /data/local/tmp.\n" +
                            "Run checks to verify permissions.";
                }
            } catch (Throwable t) {
                result = "Install failed: " + t;
            }
            final String text = result;
            main.post(() -> {
                prepareRunning = false;
                diagnosticsText = text;
                notifyUi();
            });
        });
    }

    public boolean isPrepareRunning() { return prepareRunning; }

    public boolean installSuHelperBlocking() {
        final IRebirthService current = service;
        if (current == null) return false;
        try {
            installAsset(current, "rebirth_su", SU_HELPER_PATH);
            return true;
        } catch (Throwable t) {
            lastError = "su helper install: " + t;
            return false;
        }
    }

    public String runSuCommandBlocking(String command) {
        final IRebirthService current = service;
        if (current == null) return "SU_ERROR: engine service not connected";
        try {
            return current.runSuCommand(command);
        } catch (Throwable t) {
            return "SU_ERROR: " + t;
        }
    }
    public String runShellCommandBlocking(String command) {
        final IRebirthService current = service;
        if (current == null) return "SHELL_ERROR: engine service not connected";
        try {
            return current.runShellCommand(command);
        } catch (Throwable t) {
            return "SHELL_ERROR: " + t;
        }
    }

    public boolean isKernelSuLoaded() { return ksuLoaded; }
    public boolean isPwnStageAlive() {
        IRebirthService current = service;
        if (current == null) return false;
        try {
            return current.isPwnStageAlive();
        } catch (Throwable t) {
            return false;
        }
    }
    public void runDiagnostics() {
        final IRebirthService current = service;
        if (current == null) {
            diagnosticsText = "Engine service is not connected yet.";
            notifyUi();
            return;
        }
        if (diagnosticsRunning) return;
        diagnosticsRunning = true;
        diagnosticsText = "Running shell checks…";
        notifyUi();
        io.execute(() -> {
            String text;
            try {
                text = current.getDiagnostics();
            } catch (Throwable t) {
                text = "Diagnostics failed: " + t;
            }
            final String result = text;
            main.post(() -> {
                diagnosticsRunning = false;
                diagnosticsText = result;
                notifyUi();
            });
        });
    }

    public String getDiagnosticsText() { return diagnosticsText; }
    public boolean isDiagnosticsRunning() { return diagnosticsRunning; }

    public void rebootDevice() {
        final IRebirthService current = service;
        if (current == null) return;
        io.execute(() -> {
            try {
                current.rebootDevice();
            } catch (Throwable ignored) {
            }
        });
    }
}
