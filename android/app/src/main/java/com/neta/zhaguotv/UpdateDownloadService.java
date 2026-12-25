package com.neta.zhaguotv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns the download across Activity recreation; the system installer remains a foreground UI action. */
public final class UpdateDownloadService extends Service {
    static final String ACTION_OPEN = "com.neta.zhaguotv.OPEN_APP_UPDATE";
    private static final String CHANNEL = "app_update_download";
    private static final int NOTIFICATION_ID = 18767;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Set<Listener> LISTENERS = new LinkedHashSet<>();

    enum Phase { DOWNLOADING, READY, ERROR, CANCELLED }

    interface Listener { void changed(Status status); }

    static final class Status {
        final UpdateManifest target;
        final Phase phase;
        final String message;
        final long bytes;

        Status(UpdateManifest target, Phase phase, String message, long bytes) {
            this.target = target;
            this.phase = phase;
            this.message = message;
            this.bytes = bytes;
        }
    }

    private static final class Job {
        final UpdateManifest target;
        final UpdateTransport transfer;
        Job(Context context, UpdateManifest target) {
            this.target = target;
            this.transfer = new UpdateTransport(context);
        }
    }

    // Service lifecycle, status and observers are confined to the main thread.
    private static Job active;
    private static Status status;
    private Job job;
    private boolean foreground;

    static void observe(Listener listener) {
        LISTENERS.add(listener);
        if (status != null) listener.changed(status);
    }

    static void unobserve(Listener listener) { LISTENERS.remove(listener); }

    static boolean ownsApk() { return active != null || status != null && status.phase == Phase.READY; }

    static void start(Context context, UpdateManifest target) {
        if (active != null) return;
        active = new Job(context, target);
        publish(new Status(target, Phase.DOWNLOADING, "正在准备下载", 0));
        try {
            ContextCompat.startForegroundService(context, new Intent(context, UpdateDownloadService.class));
        } catch (RuntimeException unavailable) {
            active = null;
            publish(new Status(target, Phase.ERROR, "无法在后台开始下载，请回到应用后重试。", 0));
        }
    }

    static void cancel(Context context) {
        if (active == null) return;
        Job cancelled = active;
        active = null;
        cancelled.transfer.cancel();
        publish(new Status(cancelled.target, Phase.CANCELLED, "已取消下载", 0));
        context.stopService(new Intent(context, UpdateDownloadService.class));
    }

    static void dismissNotification(Context context) {
        context.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
    }

    private static void publish(Status value) {
        status = value;
        for (Listener listener : new ArrayList<>(LISTENERS)) listener.changed(value);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (job == active && job != null) return START_NOT_STICKY;
        if (active == null) { stopSelf(); return START_NOT_STICKY; }
        job = active;
        Job request = job;
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
                    new NotificationChannel(CHANNEL, "应用更新", NotificationManager.IMPORTANCE_LOW));
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(status),
                    Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0);
            foreground = true;
        } catch (RuntimeException unavailable) {
            finish(request, Phase.ERROR, "无法启动更新下载，请回到应用后重试");
            return START_NOT_STICKY;
        }
        WORKER.execute(() -> {
            try {
                request.transfer.download(request.target, (message, bytes) -> MAIN.post(() -> {
                    if (active != request) return;
                    publish(new Status(request.target, Phase.DOWNLOADING, progress(message, bytes, request.target.bytes), bytes));
                    getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(status));
                }));
                MAIN.post(() -> finish(request, Phase.READY, "安装包已校验，可打开系统安装器"));
            } catch (Exception error) {
                MAIN.post(() -> finish(request, Phase.ERROR, "下载失败：" + UpdateTransport.message(error)));
            }
        });
        return START_NOT_STICKY;
    }

    private static String progress(String message, long bytes, long total) {
        return bytes > 0 && bytes < total ? message + " · " + (bytes * 100 / total) + "%" : message;
    }

    private void finish(Job request, Phase phase, String message) {
        if (active != request) return;
        active = null;
        if (foreground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH);
            foreground = false;
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(
                    new Status(request.target, phase, message, phase == Phase.READY ? request.target.bytes : 0)));
        }
        publish(new Status(request.target, phase, message, phase == Phase.READY ? request.target.bytes : 0));
        stopSelf();
    }

    private Notification notification(Status state) {
        Intent open = new Intent(this, MainActivity.class).setAction(ACTION_OPEN).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, NOTIFICATION_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean working = state.phase == Phase.DOWNLOADING;
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_core).setContentIntent(content)
                .setContentTitle(working ? "正在下载应用更新" : state.phase == Phase.READY ? "更新已下载" : "更新未完成")
                .setContentText(state.message).setOnlyAlertOnce(true).setSilent(true)
                .setOngoing(working).setAutoCancel(!working);
        if (working) builder.setProgress(100, (int) (state.bytes * 100 / state.target.bytes),
                state.bytes == 0 || state.bytes == state.target.bytes);
        return builder.build();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (job != null && job == active) {
            job.transfer.cancel();
            active = null;
            publish(new Status(job.target, Phase.ERROR, "下载已中断，请重新检查更新", 0));
        }
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
