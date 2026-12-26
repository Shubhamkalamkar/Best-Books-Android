package com.shubham.BestBooks.storage;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.net.Uri;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Ensures documents opened via temporary external grants (ACTION_VIEW / ACTION_SEND from
 * WhatsApp, Files, Telegram, Gmail, etc.) remain reopenable from Recents by caching a local
 * copy inside app-private storage (filesDir/recent_docs) when persistable URI permission is denied.
 */
public final class RecentFileCache {

    public static final String DIR_NAME = "recent_docs";
    private static final long MAX_SINGLE_FILE_BYTES = 40L * 1024 * 1024;   // 40 MB per file
    private static final long MAX_TOTAL_CACHE_BYTES = 150L * 1024 * 1024;  // 150 MB total cache

    private RecentFileCache() {
    }

    public static boolean isOurCachedUri(Context context, Uri uri) {
        if (context == null || uri == null || !"content".equals(uri.getScheme())) {
            return false;
        }
        String expectedAuthority = context.getPackageName() + ".fileprovider";
        String path = uri.getPath();
        return expectedAuthority.equals(uri.getAuthority())
                && path != null
                && path.contains("/" + DIR_NAME + "/");
    }

    public static boolean hasPersistedReadPermission(ContentResolver resolver, Uri uri) {
        if (resolver == null || uri == null) {
            return false;
        }
        try {
            List<UriPermission> perms = resolver.getPersistedUriPermissions();
            for (UriPermission perm : perms) {
                if (perm.isReadPermission() && uri.equals(perm.getUri())) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * Returns a permanently readable URI for Recents (calling off the main thread).
     * Reuses the original URI when already persisted or persistable; otherwise caches
     * a copy under filesDir/recent_docs and returns a FileProvider URI.
     */
    public static Uri resolvePersistentUri(Context context, Uri sourceUri, String displayName) {
        if (context == null || sourceUri == null) {
            return sourceUri;
        }
        Context app = context.getApplicationContext();
        if (isOurCachedUri(app, sourceUri)) {
            return sourceUri;
        }

        ContentResolver resolver = app.getContentResolver();
        if ("content".equals(sourceUri.getScheme())) {
            if (hasPersistedReadPermission(resolver, sourceUri)) {
                return sourceUri;
            }
            try {
                resolver.takePersistableUriPermission(sourceUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                return sourceUri;
            } catch (SecurityException | IllegalArgumentException ignored) {
                // External app only granted temporary access — fall through to local cache copy
            }
        }

        return copyIntoCache(app, resolver, sourceUri, displayName);
    }

    private static Uri copyIntoCache(Context app, ContentResolver resolver, Uri sourceUri, String displayName) {
        File cacheDir = new File(app.getFilesDir(), DIR_NAME);
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            return sourceUri;
        }

        String targetName = buildCacheFileName(sourceUri.toString(), displayName);
        File targetFile = new File(cacheDir, targetName);
        File tempFile = new File(cacheDir, targetName + ".tmp");

        try (InputStream in = resolver.openInputStream(sourceUri)) {
            if (in == null) {
                return sourceUri;
            }
            long total = 0L;
            try (OutputStream out = new FileOutputStream(tempFile)) {
                byte[] buf = new byte[16 * 1024];
                int read;
                while ((read = in.read(buf)) != -1) {
                    total += read;
                    if (total > MAX_SINGLE_FILE_BYTES) {
                        //noinspection ResultOfMethodCallIgnored
                        tempFile.delete();
                        return sourceUri;
                    }
                    out.write(buf, 0, read);
                }
            }
            if (total == 0L) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
                return sourceUri;
            }
            if (targetFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                targetFile.delete();
            }
            if (!tempFile.renameTo(targetFile)) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
                return sourceUri;
            }
            //noinspection ResultOfMethodCallIgnored
            targetFile.setLastModified(System.currentTimeMillis());
            evictIfOverBudget(cacheDir, targetFile);
            return FileProvider.getUriForFile(app, app.getPackageName() + ".fileprovider", targetFile);
        } catch (Exception ignored) {
            if (tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
            if (targetFile.exists() && targetFile.length() > 0) {
                try {
                    return FileProvider.getUriForFile(app, app.getPackageName() + ".fileprovider", targetFile);
                } catch (Exception ignored2) {
                }
            }
            return sourceUri;
        }
    }

    public static boolean deleteIfCached(Context context, String uriString) {
        if (context == null || uriString == null || uriString.isEmpty()) {
            return false;
        }
        try {
            Uri uri = Uri.parse(uriString);
            if (!isOurCachedUri(context, uri)) {
                return false;
            }
            String last = uri.getLastPathSegment();
            if (last == null || last.isEmpty()) {
                return false;
            }
            File file = new File(new File(context.getApplicationContext().getFilesDir(), DIR_NAME), last);
            return file.exists() && file.delete();
        } catch (Exception ignored) {
            return false;
        }
    }

    public static void clearCache(Context context) {
        if (context == null) {
            return;
        }
        try {
            File cacheDir = new File(context.getApplicationContext().getFilesDir(), DIR_NAME);
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile()) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void evictIfOverBudget(File cacheDir, File keepFile) {
        File[] files = cacheDir.listFiles();
        if (files == null || files.length <= 1) {
            return;
        }
        long total = 0L;
        for (File f : files) {
            if (f.isFile()) {
                total += f.length();
            }
        }
        if (total <= MAX_TOTAL_CACHE_BYTES) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (total <= MAX_TOTAL_CACHE_BYTES) {
                break;
            }
            if (f.isFile() && !f.equals(keepFile)) {
                long len = f.length();
                if (f.delete()) {
                    total -= len;
                }
            }
        }
    }

    public static String buildCacheFileName(String uriKey, String displayName) {
        String hash = sha256Hex16(uriKey != null ? uriKey : "");
        String safe = sanitizeFileName(displayName);
        return hash + "_" + safe;
    }

    static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "document";
        }
        String trimmed = name.trim();
        String ext = "";
        int dot = trimmed.lastIndexOf('.');
        String base = trimmed;
        if (dot > 0 && dot >= trimmed.length() - 12) {
            ext = trimmed.substring(dot).replaceAll("[^A-Za-z0-9.]", "").toLowerCase(Locale.US);
            base = trimmed.substring(0, dot);
        }
        String cleanedBase = base.replaceAll("[^A-Za-z0-9._-]", "_")
                .replaceAll("_+", "_");
        if (cleanedBase.isEmpty() || "_".equals(cleanedBase)) {
            cleanedBase = "document";
        }
        if (cleanedBase.length() > 48) {
            cleanedBase = cleanedBase.substring(0, 48);
        }
        return cleanedBase + ext;
    }

    private static String sha256Hex16(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format(Locale.US, "%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.format(Locale.US, "%08x", input.hashCode());
        }
    }
}
