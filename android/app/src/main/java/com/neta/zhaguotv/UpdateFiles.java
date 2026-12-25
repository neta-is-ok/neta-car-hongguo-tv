package com.neta.zhaguotv;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;

final class UpdateFiles {
    static File directory(Context context) { return new File(context.getCacheDir(), "app-updates"); }

    static File apk(Context context) { return new File(directory(context), "update.apk"); }

    static void verifyArchive(Context context, UpdateManifest target, File file) throws Exception {
        PackageManager manager = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo archive = manager.getPackageArchiveInfo(file.getPath(), flags);
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        if (archive == null || !UpdatePolicy.matchingArchive(installed.packageName, installed.versionCode,
                archive.packageName, archive.versionCode, archive.versionName, target.code, target.name,
                signerHashes(installed), signerHashes(archive)))
            throw new IOException("安装包的应用、版本或签名不匹配，已拒绝安装");
        if (Build.VERSION.SDK_INT >= 24 && archive.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)
            throw new IOException("设备 Android 版本不满足安装要求");
    }

    private static String[] signerHashes(PackageInfo info) throws Exception {
        Signature[] signatures = Build.VERSION.SDK_INT >= 28 && info.signingInfo != null
                ? info.signingInfo.getApkContentsSigners() : info.signatures;
        if (signatures == null) return new String[0];
        String[] result = new String[signatures.length];
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < signatures.length; i++) result[i] = UpdatePolicy.hex(digest.digest(signatures[i].toByteArray()));
        return result;
    }

    static String hash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[32768];
            for (int count; (count = input.read(buffer)) != -1; ) digest.update(buffer, 0, count);
        }
        return UpdatePolicy.hex(digest.digest());
    }

    interface Monitor { void check() throws IOException; void progress(long bytes); }
    static void copyChecked(InputStream input, File partial, long size, String sha, Monitor monitor) throws Exception {
        boolean complete = false;
        try (FileOutputStream output = new FileOutputStream(partial)) {
            copyChecked(input, output, size, sha, monitor);
            output.getFD().sync();
            complete = true;
        } finally { if (!complete) partial.delete(); }
    }

    /** The caller owns both streams and publishes the destination only after this succeeds. */
    static void copyChecked(InputStream input, OutputStream output, long size, String sha, Monitor monitor) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[32768]; int count; long total = 0;
        while ((count = input.read(buffer)) != -1) {
            monitor.check(); total += count;
            if (total > size || total > UpdatePolicy.MAX_APK_BYTES) throw new IOException("安装包超过预期大小");
            output.write(buffer, 0, count); digest.update(buffer, 0, count); monitor.progress(total);
        }
        monitor.check();
        if (total != size || !UpdatePolicy.hex(digest.digest()).equals(sha)) throw new IOException("安装包完整性校验失败");
    }

    /** Never overwrite another download or expose an unchecked APK under its final name. */
    static File saveVerified(InputStream input, File downloads, String name, long size, String sha, Monitor monitor) throws Exception {
        if (!name.endsWith(".apk") || !new File(name).getName().equals(name)) throw new IOException("安装包文件名无效");
        if (!downloads.isDirectory() && !downloads.mkdirs()) throw new IOException("无法写入下载目录，请检查存储空间和权限");
        File temporary = File.createTempFile(".hongguo-update-", ".part", downloads);
        File destination = null;
        boolean complete = false;
        try {
            copyChecked(input, temporary, size, sha, monitor);
            for (int i = 0; i < 100; i++) {
                String candidate = i == 0 ? name : name.substring(0, name.length() - 4) + "-" + i + ".apk";
                File file = new File(downloads, candidate);
                if (file.createNewFile()) { destination = file; break; }
            }
            if (destination == null) throw new IOException("同名安装包过多，请清理下载目录后重试");
            monitor.check();
            if (!temporary.renameTo(destination)) throw new IOException("无法保存安装包，请检查下载目录");
            complete = true;
            return destination;
        } finally {
            temporary.delete();
            if (!complete && destination != null) destination.delete();
        }
    }
}
