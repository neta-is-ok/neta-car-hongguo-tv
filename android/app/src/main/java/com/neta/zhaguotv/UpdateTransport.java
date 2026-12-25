package com.neta.zhaguotv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

/** Same mirror list and per-line timeout/throughput rules as 吒友爱听. */
final class UpdateTransport {
    private static final String TAG = "HongguoUpdate";
    private static final long SLOW_WINDOW_MS = 10_000L;
    private static final long MIN_BYTES_PER_SECOND = 100 * 1024L;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
            .followSslRedirects(false).retryOnConnectionFailure(false).build();
    private static final OkHttpClient CHECK_CLIENT = CLIENT.newBuilder().callTimeout(10, TimeUnit.SECONDS).build();
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor();

    static final class NoRelease extends IOException {
        NoRelease() { super("还没有发布正式版本"); }
    }

    private static final class Mirror {
        final String name, prefix;
        Mirror(String name, String prefix) { this.name = name; this.prefix = prefix; }
    }

    interface Progress {
        void status(String message, long bytes);
    }

    private final Context context;
    private final SharedPreferences preferences;
    private final List<Mirror> mirrors;
    private volatile Call active;
    private volatile boolean cancelled;

    UpdateTransport(Context context) {
        this.context = context.getApplicationContext();
        preferences = context.getSharedPreferences("HongguoTVUpdates", Context.MODE_PRIVATE);
        mirrors = loadMirrors();
    }

    private List<Mirror> loadMirrors() {
        List<Mirror> result = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        try (InputStream input = context.getAssets().open("cdn-providers.json")) {
            JSONArray entries = new JSONArray(readText(input));
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                String prefix = entry.getString("prefix").trim().replaceAll("/+$", "");
                if (prefix.isEmpty()) continue;
                prefix += "/";
                if (seen.add(prefix)) {
                    result.add(new Mirror(entry.getString("name"), prefix));
                }
            }
        } catch (Exception invalid) {
            Log.w(TAG, "无法读取更新镜像配置", invalid);
        }
        result.add(new Mirror("GitHub 直连", ""));
        return result;
    }

    private List<Mirror> orderedMirrors() {
        List<Mirror> ordered = new ArrayList<>(mirrors);
        String last = preferences.getString("last_successful_cdn", null);
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).prefix.equals(last)) {
                ordered.add(0, ordered.remove(i));
                break;
            }
        }
        return ordered;
    }

    UpdateManifest check(String url) throws Exception {
        Exception last = new IOException("检查更新失败：所有线路均不可用");
        NoRelease missing = null;
        for (Mirror mirror : orderedMirrors()) {
            ensureActive();
            Call call = open(CHECK_CLIENT, mirror.prefix + url);
            try (Response response = call.execute()) {
                if (mirror.prefix.isEmpty() && response.code() == 404) throw new NoRelease();
                checkStatus(response);
                UpdateManifest manifest = new UpdateManifest(new JSONObject(readText(response.body().byteStream())),
                        context.getPackageName());
                Log.i(TAG, "已读取清单 · " + mirror.name);
                return manifest;
            } catch (NoRelease error) {
                // A cached mirror can lack the asset; only GitHub can report no release.
                missing = error;
                Log.i(TAG, "GitHub 直连 · " + error.getMessage());
            } catch (Exception error) {
                last = error;
                Log.i(TAG, "清单不可用 · " + mirror.name + " · " + message(error));
            } finally {
                active = null;
            }
        }
        ensureActive();
        throw missing != null ? missing : last;
    }

    void download(UpdateManifest target, Progress progress) throws Exception {
        File directory = UpdateFiles.directory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建更新目录");
        File apk = UpdateFiles.apk(context);
        if (apk.isFile() && apk.length() == target.bytes && UpdateFiles.hash(apk).equals(target.sha256)) {
            UpdateFiles.verifyArchive(context, target, apk);
            return;
        }
        if (directory.getUsableSpace() < target.bytes + 8L * 1024 * 1024) throw new IOException("可用空间不足，无法下载更新");
        File partial = new File(directory, "update.part.apk");
        List<Mirror> ordered = orderedMirrors();
        Exception last = new IOException("所有下载线路均不可用");
        for (int i = 0; i < ordered.size(); i++) {
            ensureActive();
            Mirror mirror = ordered.get(i);
            String route = (i == 0 ? "正在下载" : "已切换线路") + " · " + mirror.name
                    + "（" + (i + 1) + "/" + ordered.size() + "）";
            progress.status(route, 0);
            try {
                downloadFrom(mirror.prefix + target.url, partial, target, bytes -> progress.status(route, bytes));
                ensureActive();
                progress.status("正在核对安装包", target.bytes);
                UpdateFiles.verifyArchive(context, target, partial);
                ensureActive();
                if (!partial.renameTo(apk)) throw new IOException("无法保存更新安装包");
                preferences.edit().putString("last_successful_cdn", mirror.prefix).apply();
                return;
            } catch (Exception error) {
                last = error;
                Log.i(TAG, "下载线路失败 · " + mirror.name + " · " + message(error));
            } finally {
                partial.delete();
            }
        }
        ensureActive();
        throw last;
    }

    private interface BytesReceived { void update(long bytes); }

    private void downloadFrom(String url, File partial, UpdateManifest target, BytesReceived callback) throws Exception {
        Call call = open(CLIENT, url);
        AtomicLong received = new AtomicLong();
        AtomicBoolean slow = new AtomicBoolean();
        ScheduledFuture<?> monitor = WATCHDOG.scheduleAtFixedRate(new Runnable() {
            private long previous;
            private long sampledAt = SystemClock.elapsedRealtime();

            @Override public void run() {
                long now = SystemClock.elapsedRealtime(), bytes = received.get();
                long elapsed = Math.max(1, now - sampledAt);
                if (bytes < target.bytes && (bytes - previous) * 1000 / elapsed < MIN_BYTES_PER_SECOND) {
                    slow.set(true);
                    call.cancel();
                }
                sampledAt = now;
                previous = bytes;
            }
        }, SLOW_WINDOW_MS, SLOW_WINDOW_MS, TimeUnit.MILLISECONDS);
        try (Response response = call.execute()) {
            checkStatus(response);
            long length = response.body().contentLength();
            if (length != -1 && length != target.bytes) throw new IOException("安装包大小与清单不一致");
            try (InputStream input = response.body().byteStream()) {
                UpdateFiles.copyChecked(input, partial, target.bytes, target.sha256, new UpdateFiles.Monitor() {
                    private long lastProgress;
                    @Override public void check() throws IOException { ensureActive(); }
                    @Override public void progress(long bytes) {
                        received.set(bytes);
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastProgress >= 250 || bytes == target.bytes) {
                            lastProgress = now;
                            callback.update(bytes);
                        }
                    }
                });
            }
        } catch (IOException error) {
            if (slow.get()) throw new IOException("下载速度持续低于 100 KiB/s", error);
            throw error;
        } finally {
            monitor.cancel(false);
            active = null;
        }
    }

    private Call open(OkHttpClient client, String url) throws IOException {
        ensureActive();
        Request request = new Request.Builder().url(url)
                .header("Cache-Control", "no-cache")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "Neta-Hongguo-Android/" + BuildConfig.VERSION_NAME).build();
        Call call = client.newCall(request);
        active = call;
        if (cancelled) call.cancel();
        return call;
    }

    private static void checkStatus(Response response) throws IOException {
        if (!response.isSuccessful()) throw new IOException("更新服务返回 HTTP " + response.code());
    }

    void cancel() {
        cancelled = true;
        Call call = active;
        if (call != null) call.cancel();
    }

    private void ensureActive() throws IOException {
        if (cancelled) throw new IOException("更新操作已取消");
    }

    private static String readText(InputStream input) throws IOException {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1; ) {
            if (text.size() + count > 65536) throw new IOException("更新信息超过大小限制");
            text.write(buffer, 0, count);
        }
        return text.toString("UTF-8");
    }

    static String message(Exception error) {
        if (error instanceof java.io.InterruptedIOException) return "连接超时，请稍后重试";
        if (error instanceof java.net.UnknownHostException) return "无法连接更新服务，请检查网络";
        return error.getMessage() == null ? "网络或文件校验失败" : error.getMessage();
    }
}
