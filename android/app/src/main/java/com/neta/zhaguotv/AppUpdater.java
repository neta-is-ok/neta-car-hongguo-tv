package com.neta.zhaguotv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.Button;
import androidx.core.content.ContextCompat;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Connects update checks, background downloads and the system installer to the app UI. */
final class AppUpdater {
    private static final int SAVE_APK_PERMISSION = 20401;
    interface Host {
        boolean trusted();
        boolean foreground();
        void restoreFocus();
    }
    private final Activity activity;
    private final Host host;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final File apk;
    private UpdateTransport checkTransport;
    private final UpdateDownloadService.Listener downloads = this::onDownloadChanged;
    private volatile boolean destroyed;
    private volatile String snapshot = "{}";
    private boolean started, checking, downloading, manualCheck, carCheck, notificationOpen;
    private boolean downloadWhenForeground, installWhenForeground, writingInstallSession;
    private String progressMessage;
    private UpdateManifest latest;
    private String state = "idle", message = "";
    private long downloaded;
    private AlertDialog dialog;
    private ProgressBar progress;
    private TextView progressText;
    private volatile int verifiedApkCode;
    private boolean cacheCheckComplete, pendingInstallResume;
    private boolean installResultReceiverRegistered;
    private boolean savingApk;
    private volatile boolean saveCancelled;
    private UpdateManifest pendingSavePermission, pendingSaveResume;
    private final BroadcastReceiver installResultReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { handleInstallResult(intent); }
    };

    AppUpdater(Activity activity, Host host) {
        this.activity = activity; this.host = host;
        preferences = activity.getSharedPreferences("HongguoTVUpdates", Activity.MODE_PRIVATE);
        apk = UpdateFiles.apk(activity);
        try { latest = new UpdateManifest(new JSONObject(preferences.getString("manifest", "{}")), activity.getPackageName()); }
        catch (Exception invalid) { latest = null; }
        IntentFilter installResultFilter = new IntentFilter(UpdateInstallReceiver.ACTION_RESULT);
        ContextCompat.registerReceiver(activity, installResultReceiver, installResultFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
        installResultReceiverRegistered = true;
        publish();
        UpdateDownloadService.observe(downloads);
    }

    final class Bridge {
        @JavascriptInterface public String getStatus() { return host.trusted() ? snapshot : "{}"; }
        @JavascriptInterface public void check() {
            if (host.trusted()) activity.runOnUiThread(() -> checkNow(true));
        }
        @JavascriptInterface public void install() {
            if (host.trusted()) activity.runOnUiThread(() -> {
                if (latest != null && "ready".equals(state)) launchInstaller(latest);
            });
        }
        @JavascriptInterface public void setPromptAllowed(boolean allowed) {
            if (allowed && host.trusted()) activity.runOnUiThread(() -> maybeInstallReady());
        }
    }

    void start() {
        initialize();
        maybeCheck();
        continueUpdate();
    }

    private boolean configured() {
        return !BuildConfig.DEBUG && !UpdatePolicy.REPOSITORY.isEmpty();
    }

    private void initialize() {
        if (started || destroyed) return;
        started = true;
        if (!configured()) {
            state = "unsupported";
            message = BuildConfig.DEBUG ? "调试版不覆盖更新，请使用正式版" : "尚未配置更新仓库";
            publish();
            return;
        }
        if (UpdateDownloadService.ownsApk()) cacheCheckComplete = true;
        else {
            UpdateManifest cached = latest;
            worker.execute(() -> restoreCachedApk(cached));
        }
    }

    private void restoreCachedApk(UpdateManifest target) {
        boolean ready = false;
        if (apk.isFile()) {
            try {
                if (target == null || apk.length() != target.bytes || !UpdateFiles.hash(apk).equals(target.sha256))
                    throw new IOException("安装包完整性校验失败");
                UpdateFiles.verifyArchive(activity, target, apk);
                ready = true;
            } catch (Exception invalid) { apk.delete(); }
        }
        boolean verified = ready;
        activity.runOnUiThread(() -> {
            cacheCheckComplete = true;
            if (destroyed) return;
            if (verified && latest == target && !checking && !downloading) {
                setReady(target);
            } else if (verified && latest == target) {
                verifiedApkCode = target.code;
            }
            if (pendingInstallResume && host.foreground()) {
                pendingInstallResume = false;
                resume();
            } else {
                continueUpdate();
                maybeCheck();
            }
        });
    }

    private void maybeCheck() {
        if (!started || !cacheCheckComplete || !configured() || !host.foreground() || !host.trusted()) return;
        if (!"idle".equals(state) && !"current".equals(state) && !"error".equals(state)) return;
        long now = System.currentTimeMillis();
        if (UpdatePolicy.automaticCheckDue(now, preferences.getLong("last_auto_attempt", 0))) checkNow(false);
    }

    void checkFromCarControls() {
        if (destroyed) return;
        initialize();
        if (!configured()) { toast(message); return; }
        if (!downloading && !checking && !"ready".equals(state)) toast("正在检查更新…");
        carCheck = true;
        checkNow(true);
    }

    void openDownloadNotification() {
        notificationOpen = true;
        continueUpdate();
    }

    void onHostWindowFocused() {
        continueUpdate();
        reportCarCheck();
    }

    private void reportCarCheck() {
        if (!carCheck || checking || !canOpenWindow()) return;
        carCheck = false;
        if (!downloading && !installWhenForeground && !"installing".equals(state)) toast(message);
    }

    private boolean canOpenWindow() {
        return !destroyed && host.foreground() && activity.hasWindowFocus() && !activity.isFinishing() && dialog == null;
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private void checkNow(boolean manual) {
        if (destroyed) return;
        initialize();
        if (!configured()) return;
        if (checking) { manualCheck |= manual; return; }
        if (downloading) {
            carCheck = false;
            if (manual && canOpenWindow()) showDownloadProgress();
            return;
        }
        if (savingApk || pendingSavePermission != null || pendingSaveResume != null || "installing".equals(state)
                || preferences.getBoolean("waiting_permission", false) || preferences.getBoolean("waiting_installer", false)) {
            reportCarCheck();
            return;
        }
        if (manual && "ready".equals(state) && latest != null) {
            carCheck = false;
            installWhenForeground = true;
            maybeInstallReady();
            return;
        }
        checking = true;
        manualCheck = manual;
        preferences.edit().putLong("last_auto_attempt", System.currentTimeMillis()).apply();
        state = "checking"; message = "正在检查更新…"; publish();
        UpdateTransport transport = new UpdateTransport(activity);
        checkTransport = transport;
        worker.execute(() -> {
            UpdateManifest result = null;
            String error = "";
            try {
                String url = UpdatePolicy.manifestUrl(BuildConfig.VARIANT_ID);
                result = transport.check(url + "?check=" + System.currentTimeMillis());
            } catch (Exception failure) { error = UpdateTransport.message(failure); }
            UpdateManifest response = result;
            String failure = error;
            activity.runOnUiThread(() -> {
                if (destroyed) return;
                checkTransport = null;
                checking = false;
                if (response == null) {
                    if (latest != null && verifiedApkCode == latest.code && apk.isFile()) {
                        setReady(latest);
                        installWhenForeground |= manualCheck;
                        continueUpdate();
                    } else {
                        state = "error"; message = failure; publish();
                    }
                    reportCarCheck();
                    return;
                }
                latest = response;
                preferences.edit().putString("manifest", response.json.toString()).apply();
                if (response.minSdk > Build.VERSION.SDK_INT) {
                    state = "incompatible"; message = "新版本需要更高版本的 Android";
                } else if (response.code <= BuildConfig.VERSION_CODE) {
                    state = "current"; message = "已是最新版本";
                } else if (verifiedApkCode == response.code && apk.isFile() && apk.length() == response.bytes) {
                    setReady(response);
                    installWhenForeground |= manualCheck;
                } else {
                    state = "available"; message = "发现新版本 " + response.name;
                    downloadWhenForeground = manualCheck || preferences.getInt("dismissed_code", 0) < response.code;
                }
                publish();
                continueUpdate();
                reportCarCheck();
            });
        });
    }

    private void continueUpdate() {
        if (destroyed || !host.trusted() || !host.foreground() || activity.isFinishing()) return;
        if (notificationOpen && canOpenWindow() && (downloading || cacheCheckComplete)) {
            notificationOpen = false;
            if (downloading) showDownloadProgress();
            else if ("ready".equals(state)) installWhenForeground = true;
            else if ("error".equals(state)) showFailure(message);
        }
        if (downloadWhenForeground && latest != null && !downloading) {
            downloadWhenForeground = false;
            carCheck = false;
            boolean showProgress = manualCheck;
            UpdateDownloadService.start(activity, latest);
            if (showProgress && downloading && canOpenWindow()) showDownloadProgress();
        }
        maybeInstallReady();
    }

    private void maybeInstallReady() {
        if (!installWhenForeground || !"ready".equals(state) || latest == null || !host.trusted() || !canOpenWindow()) return;
        installWhenForeground = false;
        launchInstaller(latest);
    }

    private void setReady(UpdateManifest target) {
        latest = target;
        verifiedApkCode = target.code;
        downloaded = target.bytes;
        state = "ready";
        message = "安装包已校验，可打开系统安装器";
        installWhenForeground = preferences.getInt("install_target_code", 0) != target.code
                && !preferences.getBoolean("waiting_permission", false);
        publish();
    }

    private void onDownloadChanged(UpdateDownloadService.Status status) {
        if (destroyed || status.target.code <= BuildConfig.VERSION_CODE) return;
        if (status.phase == UpdateDownloadService.Phase.DOWNLOADING) {
            latest = status.target;
            downloading = true;
            state = "downloading";
            progressMessage = status.message;
            downloaded = status.bytes;
            message = progressMessage;
            if (progress != null) updateProgressDialog();
            publish();
            return;
        }
        downloading = false;
        if (progress != null) dismissDialog();
        if (status.phase == UpdateDownloadService.Phase.READY) {
            setReady(status.target);
            continueUpdate();
        } else if (status.phase == UpdateDownloadService.Phase.CANCELLED) {
            state = "available"; message = status.message;
            preferences.edit().putInt("dismissed_code", status.target.code).apply();
            publish();
        } else {
            state = "error"; message = status.message; publish();
            if (manualCheck) showFailure(message);
        }
    }

    private void show(AlertDialog next, int focusButton) {
        dialog = next;
        next.setOnShowListener(d -> next.getButton(focusButton).requestFocus());
        next.setOnDismissListener(d -> {
            if (dialog == next) {
                dialog = null;
                progress = null;
                progressText = null;
            }
            if (!destroyed) {
                host.restoreFocus();
                activity.getWindow().getDecorView().post(this::onHostWindowFocused);
            }
        });
        next.show();
    }

    private void showDownloadProgress() {
        LinearLayout panel = new LinearLayout(activity); panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        progressText = new TextView(activity); progressText.setTextSize(17);
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        panel.addView(progressText); panel.addView(progress, new LinearLayout.LayoutParams(-1, -2));
        updateProgressDialog();
        AlertDialog next = new AlertDialog.Builder(activity).setTitle("下载更新").setView(panel)
                .setNegativeButton("取消下载", (d, which) -> UpdateDownloadService.cancel(activity))
                .setPositiveButton("后台下载", (d, which) -> dismissDialog()).create();
        show(next, AlertDialog.BUTTON_POSITIVE);
    }

    private void updateProgressDialog() {
        progress.setIndeterminate(downloaded == 0 || downloaded == latest.bytes);
        progress.setProgress((int) (downloaded * 100 / latest.bytes));
        progressText.setText(progressMessage);
    }

    private void launchInstaller(UpdateManifest target) {
        if (!apk.isFile() || apk.length() != target.bytes || verifiedApkCode != target.code || destroyed
                || savingApk || pendingSavePermission != null || pendingSaveResume != null || "installing".equals(state)) return;
        // Start with a session so Android can return the actual result. Some TV ROMs report
        // canRequestPackageInstalls() as false even though their system installer works.
        installWhenForeground = false;
        writingInstallSession = true;
        UpdateDownloadService.dismissNotification(activity);
        state = "installing"; message = "正在打开系统安装器…"; publish();
        worker.execute(() -> {
            Exception failure = null;
            try { installWithPackageInstaller(target); }
            catch (Exception sessionFailure) { failure = sessionFailure; }
            Exception error = failure;
            activity.runOnUiThread(() -> {
                writingInstallSession = false;
                if (destroyed || latest != target || error == null) return;
                clearInstallerAttempt();
                String reason = "安装会话不可用：" + friendly(error);
                if (host.foreground()) launchInstallerIntents(target, reason, false);
                else showInstallRecovery(target, reason);
            });
        });
    }

    void resume() {
        if (destroyed) return;
        if (pendingSaveResume != null) {
            completeSavePermission();
            return;
        }
        if (writingInstallSession) return;
        int targetCode = preferences.getInt("install_target_code", 0);
        if (targetCode <= 0) {
            continueUpdate();
            maybeCheck();
            return;
        }
        if (BuildConfig.VERSION_CODE >= targetCode) {
            clearInstallHandoff();
            state = "current"; message = "更新已安装"; publish(); return;
        }
        UpdateManifest target = latest != null && latest.code == targetCode ? latest : null;
        if (target == null || !apk.isFile() || apk.length() != target.bytes) {
            clearInstallHandoff();
            state = "error"; message = "已下载的更新包不可用，请重新检查更新"; publish(); return;
        }
        if (!cacheCheckComplete || verifiedApkCode != target.code) {
            pendingInstallResume = true;
            return;
        }
        if (preferences.getBoolean("waiting_permission", false)) {
            preferences.edit().putBoolean("waiting_permission", false).apply();
            state = "ready";
            launchInstaller(target);
            return;
        }
        if (preferences.getBoolean("waiting_installer", false)) {
            int status = preferences.getInt("install_status", Integer.MIN_VALUE);
            String detail = preferences.getString("install_message", "");
            preferences.edit().putBoolean("waiting_installer", false).remove("install_status").remove("install_message").apply();
            String reason = status == Integer.MIN_VALUE || status == PackageInstaller.STATUS_PENDING_USER_ACTION
                    ? "系统安装尚未完成。安装包已保留，可再次打开安装界面。"
                    : UpdateInstallStatus.message(status, detail, Build.VERSION.SDK_INT);
            showInstallRecovery(target, reason);
            return;
        }
        consumeInstallerResult();
        continueUpdate();
        maybeCheck();
        publish();
    }

    private void handleInstallResult(Intent intent) {
        if (intent == null) return;
        int targetCode = intent.getIntExtra(UpdateInstallReceiver.EXTRA_TARGET_CODE, 0);
        int status = intent.getIntExtra(UpdateInstallReceiver.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String detail = intent.getStringExtra(UpdateInstallReceiver.EXTRA_STATUS_MESSAGE);
        if (targetCode <= 0 || status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                state = "installing"; message = "等待系统确认安装…"; publish();
            }
            return;
        }
        handleTerminalInstallResult(targetCode, status, detail);
    }

    private void consumeInstallerResult() {
        int status = preferences.getInt("install_status", Integer.MIN_VALUE);
        if (status == Integer.MIN_VALUE) return;
        int targetCode = preferences.getInt("install_target_code", 0);
        String detail = preferences.getString("install_message", "");
        preferences.edit().remove("install_status").remove("install_message").putBoolean("waiting_installer", false).apply();
        handleTerminalInstallResult(targetCode, status, detail);
    }

    private void handleTerminalInstallResult(int targetCode, int status, String detail) {
        if (status == PackageInstaller.STATUS_SUCCESS) {
            clearInstallHandoff(); state = "current"; message = "更新已安装"; publish(); return;
        }
        if (latest == null || latest.code != targetCode) return;
        state = "ready";
        message = "安装未完成，已保留验证过的安装包";
        publish();
        if (host.foreground() && !destroyed) showInstallRecovery(latest,
                UpdateInstallStatus.message(status, detail, Build.VERSION.SDK_INT));
    }

    private void showInstallPermission(UpdateManifest target, String explanation) {
        state = "ready"; message = "请允许本应用安装未知来源的应用"; publish();
        if (!host.foreground() || destroyed) return;
        AlertDialog permission = new AlertDialog.Builder(activity).setTitle("允许安装更新")
                .setMessage(explanation)
                .setNegativeButton("稍后", null)
                .setNeutralButton("保存安装包", (d, which) -> exportAfterDialog(target))
                .setPositiveButton("去设置", (d, which) -> openInstallPermissionSettings(target))
                .create();
        show(permission, AlertDialog.BUTTON_NEGATIVE);
    }

    private void openInstallPermissionSettings(UpdateManifest target) {
        int attempts = preferences.getInt("permission_target_code", 0) == target.code
                ? preferences.getInt("permission_attempts", 0) : 0;
        if (attempts >= 2) {
            exportAfterDialog(target);
            return;
        }
        preferences.edit().putInt("permission_target_code", target.code).putInt("permission_attempts", attempts + 1)
                .putInt("install_target_code", target.code).putString("manifest", target.json.toString())
                .putBoolean("waiting_permission", true).putBoolean("waiting_installer", false).apply();
        Uri app = Uri.parse("package:" + activity.getPackageName());
        if (Build.VERSION.SDK_INT >= 26 && (startUpdateSettings(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
                || startUpdateSettings(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)))) return;
        if (startUpdateSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))) return;
        preferences.edit().putBoolean("waiting_permission", false).apply();
        exportAfterDialog(target);
    }

    private boolean startUpdateSettings(Intent intent) {
        try { activity.startActivity(intent); return true; }
        catch (RuntimeException unavailable) { return false; }
    }

    private void exportAfterDialog(UpdateManifest target) {
        dismissDialog();
        activity.getWindow().getDecorView().post(() -> saveApk(target));
    }

    private void showInstallRecovery(UpdateManifest target, String explanation) {
        preferences.edit().putBoolean("waiting_installer", false).remove("install_status").remove("install_message").apply();
        state = "ready"; message = "安装未完成，已保留验证过的安装包"; publish();
        if (!host.foreground() || destroyed || dialog != null) return;
        String attemptedRoute = preferences.getString("install_mode", "");
        boolean retryAlternative = UpdateInstallPolicy.INSTALL_PACKAGE.equals(
                UpdateInstallPolicy.retryRoute(attemptedRoute));
        AlertDialog.Builder retry = new AlertDialog.Builder(activity).setTitle("继续安装 " + target.name)
                .setMessage(explanation + "\n\n已校验的安装包仍保留，可以重试安装。")
                .setNegativeButton("稍后", null)
                .setPositiveButton(retryAlternative ? "尝试备用安装器" : "继续安装", (d, which) -> {
                    if (retryAlternative) launchInstallerIntents(target, explanation, true);
                    else launchInstaller(target);
                });
        LinearLayout exportPanel = new LinearLayout(activity);
        exportPanel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        exportPanel.setPadding(padding, 0, padding, 0);
        Button save = new Button(activity);
        save.setText("保存安装包");
        save.setOnClickListener(view -> exportAfterDialog(target));
        exportPanel.addView(save, new LinearLayout.LayoutParams(-1, -2));
        TextView hint = new TextView(activity);
        hint.setText("保存到下载目录后，请通过电视文件管理器自行安装。");
        hint.setTextSize(15);
        exportPanel.addView(hint);
        retry.setView(exportPanel);
        retry.setNeutralButton("备用安装器", (d, which) -> launchInstallerIntents(target, explanation, retryAlternative));
        show(retry.create(), AlertDialog.BUTTON_POSITIVE);
    }

    private void saveApk(UpdateManifest target) {
        if (destroyed || savingApk || pendingSavePermission != null || !host.foreground() || !host.trusted()) return;
        if (latest != target || verifiedApkCode != target.code || !apk.isFile() || apk.length() != target.bytes) {
            showFailure("已下载的安装包不可用，请重新检查更新。");
            return;
        }
        if (!hasSavePermission()) {
            pendingSavePermission = target;
            try {
                activity.requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, SAVE_APK_PERMISSION);
            } catch (RuntimeException failure) {
                pendingSavePermission = null;
                showSaveResult("安装包未保存", "无法申请存储权限，请允许存储权限后重试。原安装包仍保留。");
            }
            return;
        }
        savingApk = true; saveCancelled = false;
        message = "正在保存安装包…"; publish();
        AlertDialog saving = new AlertDialog.Builder(activity).setTitle("保存安装包")
                .setMessage("正在保存到下载目录…")
                .setNegativeButton("取消", (d, which) -> saveCancelled = true).create();
        saving.setOnCancelListener(d -> saveCancelled = true);
        show(saving, AlertDialog.BUTTON_NEGATIVE);
        worker.execute(() -> {
            UpdateApkSaver.SavedApk saved = null;
            String failure = null;
            try {
                UpdateFiles.verifyArchive(activity, target, apk);
                saved = UpdateApkSaver.save(activity, apk, Uri.parse(target.url).getLastPathSegment(),
                        target.bytes, target.sha256, new UpdateFiles.Monitor() {
                            public void check() throws IOException {
                                if (destroyed || saveCancelled || Thread.currentThread().isInterrupted()) throw new IOException("已取消保存");
                            }
                            public void progress(long bytes) { }
                        });
            } catch (Exception error) {
                failure = error instanceof SecurityException ? "无法写入下载目录，请检查存储权限" : friendly(error);
            }
            final UpdateApkSaver.SavedApk result = saved;
            final String detail = failure;
            activity.runOnUiThread(() -> {
                savingApk = false;
                if (destroyed) return;
                if (dialog == saving) dismissDialog();
                if (result != null) {
                    message = "安装包已保存：" + result.location + "，请自行安装"; publish();
                    showSaveResult("安装包已保存", "文件：" + result.name + "\n位置：" + result.location
                            + "\n\n请在电视文件管理器中打开该 APK，自行完成安装。");
                } else if (saveCancelled) {
                    message = "已取消保存，原安装包仍保留"; publish();
                } else {
                    message = "安装包保存失败，原安装包仍保留"; publish();
                    showSaveResult("安装包未保存", detail + "\n\n原安装包仍保留，可以重试保存或继续安装。");
                }
            });
        });
    }

    boolean onRequestPermissionsResult(int requestCode) {
        if (requestCode != SAVE_APK_PERMISSION) return false;
        UpdateManifest target = pendingSavePermission;
        pendingSavePermission = null;
        if (destroyed || target == null) return true;
        // Permission results may precede Activity.onResume on older Android.
        pendingSaveResume = target;
        if (host.foreground()) completeSavePermission();
        return true;
    }

    private void completeSavePermission() {
        UpdateManifest target = pendingSaveResume;
        pendingSaveResume = null;
        if (target == null || destroyed) return;
        if (hasSavePermission()) {
            saveApk(target);
        } else {
            message = "未获得存储权限，安装包未保存"; publish();
            showSaveResult("安装包未保存", "未获得存储权限，无法保存到下载目录。原安装包仍保留，您可以稍后重试。");
        }
    }

    private boolean hasSavePermission() {
        // Android 6 requires read access even for a write-only public storage operation.
        return Build.VERSION.SDK_INT < 23 || Build.VERSION.SDK_INT >= 29
                || ContextCompat.checkSelfPermission(activity, android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(activity, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void showSaveResult(String title, String text) {
        if (destroyed || !host.foreground() || dialog != null) return;
        show(new AlertDialog.Builder(activity).setTitle(title).setMessage(text)
                .setPositiveButton("知道了", null).create(), AlertDialog.BUTTON_POSITIVE);
    }

    private void rememberInstallHandoff(UpdateManifest target, String mode) {
        preferences.edit().putInt("install_target_code", target.code)
                .putString("install_mode", mode).putInt("install_status", Integer.MIN_VALUE)
                .putString("install_message", "").putString("manifest", target.json.toString())
                .putBoolean("waiting_permission", false).putBoolean("waiting_installer", true).apply();
    }

    private void clearInstallerAttempt() {
        preferences.edit().remove("install_target_code").putBoolean("waiting_installer", false)
                .remove("install_status").remove("install_message").remove("install_mode").apply();
    }

    private void clearInstallHandoff() {
        preferences.edit().remove("install_target_code").remove("install_mode")
                .remove("install_status").remove("install_message")
                .putBoolean("waiting_permission", false).putBoolean("waiting_installer", false).apply();
    }

    private void launchViewInstaller(UpdateManifest target) throws Exception {
        launchInstallerIntent(target, UpdateInstallPolicy.VIEW, Intent.ACTION_VIEW);
    }

    private void launchPackageInstaller(UpdateManifest target) throws Exception {
        launchInstallerIntent(target, UpdateInstallPolicy.INSTALL_PACKAGE, Intent.ACTION_INSTALL_PACKAGE);
    }

    private void launchInstallerIntent(UpdateManifest target, String mode, String action) throws Exception {
        rememberInstallHandoff(target, mode);
        Intent install = new Intent(action);
        Uri uri = Uri.parse("content://" + activity.getPackageName() + ".updates/apk");
        install.setDataAndType(uri, "application/vnd.android.package-archive");
        install.setClipData(ClipData.newUri(activity.getContentResolver(), "update", uri));
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(install);
        state = "installing"; message = "已打开系统安装器，请完成系统确认"; publish();
    }

    private void launchInstallerIntents(UpdateManifest target, String reason, boolean skipView) {
        if (!apk.isFile() || apk.length() != target.bytes || verifiedApkCode != target.code || destroyed) return;
        String detail = reason;
        for (String route : UpdateInstallPolicy.fallbackRoutes(skipView)) {
            try {
                if (UpdateInstallPolicy.VIEW.equals(route)) launchViewInstaller(target);
                else launchPackageInstaller(target);
                return;
            } catch (Exception unavailable) {
                clearInstallerAttempt();
                detail += "\n" + friendly(unavailable);
            }
        }
        showInstallPermission(target, "系统安装器无法启动，请允许吒友爱看红果版安装更新。\n" + detail);
    }

    private void installWithPackageInstaller(UpdateManifest target) throws Exception {
        PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(activity.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        int sessionId = installer.createSession(params);
        boolean committed = false;
        PackageInstaller.Session session = null;
        try {
            session = installer.openSession(sessionId);
            try (InputStream input = new FileInputStream(apk);
                 OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[32768]; int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                session.fsync(output);
            }
            rememberInstallHandoff(target, "session");
            Intent callback = new Intent(activity, UpdateInstallReceiver.class);
            callback.setAction(UpdateInstallReceiver.ACTION_STATUS);
            callback.setData(Uri.parse("hongguo-update://session/" + sessionId));
            callback.putExtra(UpdateInstallReceiver.EXTRA_TARGET_CODE, target.code);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent status = PendingIntent.getBroadcast(activity, sessionId, callback, flags);
            session.commit(status.getIntentSender());
            committed = true;
        } finally {
            if (session != null) {
                try { session.close(); } catch (Exception ignored) { }
            }
            if (!committed) {
                try { installer.abandonSession(sessionId); } catch (Exception ignored) { }
            }
        }
    }

    private void showFailure(String text) {
        if (!host.foreground() || destroyed || dialog != null) return;
        show(new AlertDialog.Builder(activity).setTitle("更新未完成").setMessage(text)
                .setPositiveButton("知道了", null).create(), AlertDialog.BUTTON_POSITIVE);
    }

    boolean back() {
        if (dialog == null || !dialog.isShowing()) return false;
        dialog.cancel(); return true;
    }

    private void dismissDialog() {
        if (dialog != null) { AlertDialog old = dialog; dialog = null; old.dismiss(); }
        progress = null; progressText = null;
    }

    private String friendly(Exception error) { return UpdateTransport.message(error); }

    private void publish() {
        try {
            JSONObject value = new JSONObject();
            value.put("supported", !BuildConfig.DEBUG); value.put("current_version", BuildConfig.VERSION_NAME);
            value.put("variant", BuildConfig.VARIANT_ID); value.put("edition", UpdatePolicy.edition(BuildConfig.VARIANT_ID));
            value.put("current_code", BuildConfig.VERSION_CODE); value.put("state", state); value.put("message", message);
            value.put("downloaded", downloaded);
            value.put("latest_version", latest == null ? "" : latest.name);
            value.put("latest_code", latest == null ? 0 : latest.code);
            value.put("release_notes", latest != null && latest.code > BuildConfig.VERSION_CODE ? latest.notes : "");
            value.put("size", latest == null ? 0 : latest.bytes); snapshot = value.toString();
        } catch (Exception ignored) { /* Keep the last complete status. */ }
    }

    void destroy() {
        destroyed = true;
        UpdateDownloadService.unobserve(downloads);
        if (checkTransport != null) checkTransport.cancel();
        if (installResultReceiverRegistered) {
            try { activity.unregisterReceiver(installResultReceiver); } catch (Exception ignored) { }
            installResultReceiverRegistered = false;
        }
        dismissDialog(); worker.shutdownNow();
    }
}
