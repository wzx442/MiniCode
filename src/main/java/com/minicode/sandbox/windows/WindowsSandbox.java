package com.mewcode.sandbox.windows;

import com.sun.jna.WString;
import com.mewcode.sandbox.Sandbox;
import com.mewcode.sandbox.SandboxAvailability;
import com.mewcode.sandbox.SandboxException;
import com.mewcode.sandbox.SandboxFailureStage;
import com.mewcode.sandbox.SandboxLaunchRequest;
import com.mewcode.sandbox.SandboxProcess;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Classic AppContainer + Job Object sandbox for Windows desktop. */
public final class WindowsSandbox implements Sandbox {
    private static final Pattern MSYS_OBJECT_ERROR = Pattern.compile(
            "NtCreateDirectoryObject\\(\\\\BaseNamedObjects\\\\([^\\)]+)\\)");
    private final WindowsSandboxProbe probe;
    private final WindowsPathPolicy pathPolicy;
    private final WindowsAppContainerManager appContainers;
    private final WindowsAclManager aclManager;
    private final WindowsProcessLauncher processLauncher;
    private volatile WindowsSandboxJournalStore journalStore;
    private final Path initialWorkDir;
    private volatile SandboxAvailability constructionFailure;
    private final AtomicBoolean recoveryAttempted = new AtomicBoolean();
    private volatile SandboxAvailability recoveryFailure;

    public WindowsSandbox() {
        this.initialWorkDir = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        this.probe = new WindowsSandboxProbe();
        this.pathPolicy = new WindowsPathPolicy();
        this.appContainers = new WindowsAppContainerManager();
        this.aclManager = new WindowsAclManager();
        this.processLauncher = new WindowsProcessLauncher();
    }

    @Override public SandboxAvailability availability() {
        ensureJournalStore();
        if (constructionFailure != null) return constructionFailure;
        var probed = probe.probe(initialWorkDir).availability();
        if (!probed.available()) return probed;
        recoverOnce();
        return recoveryFailure == null ? probed : recoveryFailure;
    }

    private void recoverOnce() {
        if (!recoveryAttempted.compareAndSet(false, true)) return;
        var report = journalStore.recoverAll(journal -> {
            if (journal.packageSid() != null && journal.aclPaths() != null) {
                WindowsAclManager.revokeSid(journal.packageSid(), journal.aclPaths());
            }
            var hr = WindowsNativeApi.userenv().DeleteAppContainerProfile(new WString(journal.profileName()));
            // HRESULT_FROM_WIN32(ERROR_NOT_FOUND) is safe during idempotent recovery.
            if (hr.intValue() < 0 && hr.intValue() != 0x80070490) {
                throw WindowsAppContainerManager.nativeFailure(SandboxFailureStage.CLEANUP_FAILED,
                        "Unable to delete residual AppContainer profile", hr.intValue());
            }
        });
        if (report.failed() > 0) {
            recoveryFailure = SandboxAvailability.unavailable(SandboxFailureStage.CLEANUP_FAILED,
                    "Windows sandbox recovery failed: " + String.join("; ", report.messages()));
        }
    }

    private synchronized void ensureJournalStore() {
        if (journalStore != null || constructionFailure != null) return;
        try { journalStore = new WindowsSandboxJournalStore(); }
        catch (SandboxException e) {
            constructionFailure = SandboxAvailability.unavailable(e.stage(), e.getMessage());
        }
    }

    @Override public SandboxProcess launch(SandboxLaunchRequest request) throws SandboxException {
        SandboxAvailability available = availability();
        if (!available.available()) throw new SandboxException(available.stage(), available.message());
        WindowsSandboxProbe.Result probeResult = probe.probe(request.workDir());
        if (!probeResult.availability().available()) {
            throw new SandboxException(probeResult.availability().stage(), probeResult.availability().message());
        }
        WindowsPathPolicy.Policy policy = pathPolicy.create(request.workDir(), probeResult.bashPath(), request.config());
        save(policy, null, WindowsSandboxJournalStore.Phase.PREPARING, List.of());
        WindowsAppContainerManager.AppContainerLease appContainer = null;
        WindowsAclManager.AclLease acl = null;
        String msysObjectName = null;
        try {
            appContainer = appContainers.create(policy.profileName(), request.config().isNetworkEnabled());
            save(policy, appContainer.sidString(), WindowsSandboxJournalStore.Phase.PROFILE_CREATED, List.of());
            acl = aclManager.apply(appContainer.sidString(), policy.rules());
            List<String> paths = acl.paths().stream().map(Path::toString).toList();
            save(policy, appContainer.sidString(), WindowsSandboxJournalStore.Phase.ACL_APPLIED, paths);
            msysObjectName = prepareMsysObjectName(policy, appContainer, acl);
            WindowsNativeProcess process = processLauncher.launch(policy.bashPath(), request.command(),
                    policy.workDir(), appContainer, acl, journalStore, policy.invocationId(),
                    true, msysObjectName);
            try {
                save(policy, appContainer.sidString(), WindowsSandboxJournalStore.Phase.PROCESS_STARTED, paths);
            } catch (SandboxException e) {
                process.close();
                throw e;
            }
            return process;
        } catch (Throwable e) {
            if (acl != null) acl.close();
            if (appContainer != null) appContainer.close();
            boolean cleanupComplete = (acl == null || acl.cleanupFailure() == null)
                    && (appContainer == null || appContainer.cleanupFailure() == null);
            if (cleanupComplete) {
                try { journalStore.delete(policy.invocationId()); } catch (SandboxException ignored) {}
            }
            if (e instanceof SandboxException sandboxException) throw sandboxException;
            throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                    "Unexpected Windows sandbox launch failure: " + e.getMessage(), e);
        }
    }

    private String prepareMsysObjectName(
            WindowsPathPolicy.Policy policy,
            WindowsAppContainerManager.AppContainerLease appContainer,
            WindowsAclManager.AclLease acl) throws SandboxException {
        String objectName = WindowsPathPolicy.readMsysObjectName(policy.bashPath());
        if (objectName != null) {
            throw gitBashAppContainerIncompatible();
        }
        if (objectName == null) {
            String output;
            try (WindowsNativeProcess probeProcess = processLauncher.launch(policy.bashPath(), "exit 0",
                    policy.workDir(), appContainer, acl, journalStore, policy.invocationId(), false, null)) {
                CompletableFuture<String> outputFuture = CompletableFuture.supplyAsync(() -> {
                    try {
                        return new String(probeProcess.combinedOutput().readAllBytes(), StandardCharsets.UTF_8);
                    } catch (java.io.IOException e) {
                        throw new java.util.concurrent.CompletionException(e);
                    }
                });
                if (!probeProcess.waitFor(10, TimeUnit.SECONDS)) {
                    probeProcess.terminateTree();
                    throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                            "Git Bash AppContainer compatibility probe timed out");
                }
                try { output = outputFuture.get(5, TimeUnit.SECONDS); }
                catch (Exception e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    throw new SandboxException(SandboxFailureStage.OUTPUT_PIPE_FAILED,
                            "Unable to read the Git Bash compatibility probe output", e);
                }
                if (probeProcess.exitValue() == 0) return null;
            }
            var matcher = MSYS_OBJECT_ERROR.matcher(output);
            if (!matcher.find()) {
                throw new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                        "Git Bash cannot initialize in AppContainer: " + output.strip());
            }
            objectName = matcher.group(1);
            WindowsPathPolicy.writeMsysObjectName(policy.bashPath(), objectName);
            throw gitBashAppContainerIncompatible();
        }
        return null;
    }

    private static SandboxException gitBashAppContainerIncompatible() {
        return new SandboxException(SandboxFailureStage.PROCESS_CREATE_FAILED,
                "Git Bash 的 MSYS2 运行时直接访问 \\BaseNamedObjects，"
                        + "与 Windows AppContainer 命名对象隔离不兼容；命令已拒绝执行，未回退为裸 Bash");
    }

    private void save(WindowsPathPolicy.Policy policy, String sid,
                      WindowsSandboxJournalStore.Phase phase, List<String> paths) throws SandboxException {
        journalStore.save(new WindowsSandboxJournalStore.Journal(policy.invocationId(), policy.profileName(),
                sid, phase, paths));
    }
}
