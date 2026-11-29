package org.foxholers.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AppUpdater {
    private static final String RELEASES_URL = "https://github.com/block-p/foxray-releases/releases";
    private static final Pattern TAG_VERSION = Pattern.compile("/releases/tag/v?(\\d+\\.\\d+\\.\\d+)");

    static final class ReleaseInfo {
        final String version;
        final String apkUrl;

        ReleaseInfo(String version, String apkUrl) {
            this.version = version;
            this.apkUrl = apkUrl;
        }
    }

    static final class ReadyUpdate {
        final String version;
        final File apk;

        ReadyUpdate(String version, File apk) {
            this.version = version;
            this.apk = apk;
        }
    }

    private static final Pattern APK_NAME = Pattern.compile("(?:foxray-(?:android-)?|phone-and-TV-android-foxhole-|foxhole-)(\\d+\\.\\d+\\.\\d+)\\.apk");

    private static File updateDirectory(Context context) {
        return new File(context.getFilesDir(), "updates");
    }

    static ReleaseInfo releaseForVersion(String version) {
        if (version == null || !version.matches("\\d+\\.\\d+\\.\\d+")) return null;
        String apkUrl = RELEASES_URL + "/download/v" + version
            + "/foxray-android-" + version + ".apk";
        return new ReleaseInfo(version, apkUrl);
    }

    static ReadyUpdate findDownloadedUpdate(Context context) {
        String installed = installedVersion(context);
        ReadyUpdate newest = null;
        File persistent = updateDirectory(context);
        // Older versions downloaded into cache before asking for installation permission.
        for (File dir : new File[] { persistent, new File(context.getCacheDir(), "updates") }) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File file : files) {
                Matcher name = APK_NAME.matcher(file.getName());
                if (!file.isFile() || !name.matches()) continue;
                String version = name.group(1);
                if (!isNewer(version, installed)) {
                    file.delete();
                    continue;
                }
                if (newest != null && !isNewer(version, newest.version)) continue;
                try {
                    verifyApk(context, file, version);
                    if (!dir.equals(persistent) && (persistent.isDirectory() || persistent.mkdirs())) {
                        File durableFile = new File(persistent, file.getName());
                        if (file.renameTo(durableFile)) file = durableFile;
                    }
                    newest = new ReadyUpdate(version, file);
                } catch (Exception ignored) {
                    // A failed verification cannot turn into an install prompt.
                }
            }
        }
        return newest;
    }

    interface ProgressListener {
        void onProgress(int percent);
    }

    static String installedVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "0.0.0";
        } catch (Exception e) {
            return "0.0.0";
        }
    }

    static ReleaseInfo checkLatest(Context context) {
        try {
            URL url = new URL(RELEASES_URL + "/latest");
            for (int i = 0; i < 6; i++) {
                if (!"https".equalsIgnoreCase(url.getProtocol())
                    || !"github.com".equalsIgnoreCase(url.getHost())) return null;
                Matcher match = TAG_VERSION.matcher(url.getPath());
                if (match.find()) {
                    String latest = match.group(1);
                    return isNewer(latest, installedVersion(context)) ? releaseForVersion(latest) : null;
                }
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                try {
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    conn.setRequestProperty("User-Agent", "Foxray-Android/" + installedVersion(context));
                    int code = conn.getResponseCode();
                    String location = conn.getHeaderField("Location");
                    if (code < 300 || code >= 400 || location == null) return null;
                    url = new URL(url, location);
                } finally {
                    conn.disconnect();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    static boolean isNewer(String candidate, String current) {
        int[] a = parseSemver(candidate);
        int[] b = parseSemver(current);
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return a[i] > b[i];
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        int[] out = new int[]{0, 0, 0};
        if (raw == null) return out;
        String clean = raw.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) clean = clean.substring(1);
        int dash = clean.indexOf('-');
        if (dash >= 0) clean = clean.substring(0, dash);
        String[] parts = clean.split("\\.");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    static final class DownloadCancellation {
        private volatile boolean cancelled;
        private volatile HttpURLConnection connection;

        void cancel() {
            cancelled = true;
            HttpURLConnection active = connection;
            if (active != null) java.util.concurrent.CompletableFuture.runAsync(active::disconnect);
        }

        private void check() throws java.io.InterruptedIOException {
            if (cancelled) throw new java.io.InterruptedIOException("Download cancelled");
        }
    }

    static File downloadAndVerify(Context context, ReleaseInfo release, DownloadCancellation cancellation,
                                  ProgressListener listener) throws Exception {
        cancellation.check();
        File dir = updateDirectory(context);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new Exception("Could not create updates directory");
        }
        File part = new File(dir, "foxray-" + release.version + ".part.apk");
        File target = new File(dir, "foxray-" + release.version + ".apk");
        if (target.isFile()) {
            try {
                verifyApk(context, target, release.version);
                return target;
            } catch (Exception ignored) {
                // Restore an invalid saved download only by fetching it again.
            }
        }

        try {
            HttpURLConnection conn = openFollowingRedirects(release.apkUrl, context, cancellation);
            try {
                long total = conn.getContentLengthLong();
                long downloaded = 0;
                int lastPercent = -1;
                byte[] buf = new byte[16384];
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(part)) {
                    for (;;) {
                        cancellation.check();
                        int n = in.read(buf);
                        if (n == -1) break;
                        out.write(buf, 0, n);
                        downloaded += n;
                        if (total > 0 && listener != null) {
                            int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            if (pct != lastPercent) {
                                lastPercent = pct;
                                listener.onProgress(pct);
                            }
                        }
                    }
                }
            } finally {
                cancellation.connection = null;
                conn.disconnect();
            }
            cancellation.check();
            verifyApk(context, part, release.version);
            cancellation.check();
            if (!part.renameTo(target)) throw new Exception("Could not finalize downloaded APK");
            return target;
        } finally {
            part.delete();
        }
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, Context context,
                                                            DownloadCancellation cancellation) throws Exception {
        String current = urlStr;
        for (int i = 0; i < 6; i++) {
            cancellation.check();
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            cancellation.connection = conn;
            boolean keep = false;
            try {
                cancellation.check();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "Foxray-Android/" + installedVersion(context));
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null) throw new Exception("Redirect without location");
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                keep = true;
                return conn;
            } finally {
                if (!keep) {
                    cancellation.connection = null;
                    conn.disconnect();
                }
            }
        }
        throw new Exception("Too many redirects");
    }

    @SuppressWarnings("deprecation")
    private static void verifyApk(Context context, File apkFile, String version) throws Exception {
        PackageManager pm = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28
            ? PackageManager.GET_SIGNING_CERTIFICATES
            : PackageManager.GET_SIGNATURES;
        PackageInfo archive = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
        if (archive == null || !context.getPackageName().equals(archive.packageName)) {
            apkFile.delete();
            throw new Exception("Downloaded APK is not Foxray");
        }
        PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
        long installedCode = Build.VERSION.SDK_INT >= 28 ? installed.getLongVersionCode() : installed.versionCode;
        long archiveCode = Build.VERSION.SDK_INT >= 28 ? archive.getLongVersionCode() : archive.versionCode;
        if (!version.equals(archive.versionName) || archiveCode <= installedCode) {
            apkFile.delete();
            throw new Exception("Downloaded APK does not match the requested update");
        }
        byte[] expectedDigest = signingDigest(installed);
        byte[] actualDigest = signingDigest(archive);
        if (expectedDigest == null || actualDigest == null || !Arrays.equals(expectedDigest, actualDigest)) {
            apkFile.delete();
            throw new Exception("Update signing key does not match this build");
        }
    }

    @SuppressWarnings("deprecation")
    private static byte[] signingDigest(PackageInfo info) {
        try {
            Signature[] sigs = null;
            if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
                sigs = info.signingInfo.hasMultipleSigners()
                    ? info.signingInfo.getApkContentsSigners()
                    : info.signingInfo.getSigningCertificateHistory();
            } else {
                sigs = info.signatures;
            }
            if (sigs == null || sigs.length == 0) return null;
            return MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
        } catch (Exception e) {
            return null;
        }
    }

    static boolean canInstallPackages(Context context) {
        return Build.VERSION.SDK_INT < 26 || context.getPackageManager().canRequestPackageInstalls();
    }

    static Intent unknownSourcesIntent(Context context) {
        return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + context.getPackageName()));
    }

    static Intent installIntent(Context context, File apkFile) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", apkFile);
        return new Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
