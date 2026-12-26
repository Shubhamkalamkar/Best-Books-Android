package com.shubham.BestBooks.storage;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.shubham.BestBooks.models.PdfDocumentItem;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persists recently opened local document URIs, reading progress, starred flags, and metadata.
 */
public final class RecentPdfStore {

    private static final String PREFS_NAME = "recent_pdfs_prefs";
    private static final String KEY_ITEMS = "recent_items_json";
    private static final int MAX_ITEMS = 60;

    private final Context appContext;
    private final SharedPreferences prefs;

    public RecentPdfStore(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = this.appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public List<PdfDocumentItem> getAll() {
        String raw = prefs.getString(KEY_ITEMS, "[]");
        List<PdfDocumentItem> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj != null) {
                    PdfDocumentItem item = PdfDocumentItem.fromJson(obj);
                    if (item != null) {
                        result.add(item);
                    }
                }
            }
        } catch (JSONException ignored) {
        }
        return result;
    }

    public int getLastPage(String uriString) {
        if (uriString == null) {
            return 0;
        }
        for (PdfDocumentItem item : getAll()) {
            if (uriString.equals(item.getUri())) {
                return item.getLastPage();
            }
        }
        return 0;
    }

    public void updateLastPage(String uriString, int pageIndex0Based) {
        if (uriString == null || pageIndex0Based < 0) {
            return;
        }
        List<PdfDocumentItem> items = getAll();
        List<PdfDocumentItem> updated = new ArrayList<>(items.size());
        for (PdfDocumentItem item : items) {
            if (uriString.equals(item.getUri())) {
                updated.add(item.withLastPage(pageIndex0Based));
            } else {
                updated.add(item);
            }
        }
        persist(updated);
    }

    public boolean isStarred(String uriString) {
        if (uriString == null) {
            return false;
        }
        for (PdfDocumentItem item : getAll()) {
            if (uriString.equals(item.getUri())) {
                return item.isStarred();
            }
        }
        return false;
    }

    public boolean toggleStarred(String uriString) {
        if (uriString == null) {
            return false;
        }
        List<PdfDocumentItem> items = getAll();
        boolean newState = false;
        List<PdfDocumentItem> updated = new ArrayList<>(items.size());
        for (PdfDocumentItem item : items) {
            if (uriString.equals(item.getUri())) {
                newState = !item.isStarred();
                updated.add(item.withStarred(newState));
            } else {
                updated.add(item);
            }
        }
        persist(updated);
        return newState;
    }

    public void saveOrUpdate(PdfDocumentItem item) {
        if (item == null || item.getUri() == null || item.getUri().isEmpty()) {
            return;
        }
        List<PdfDocumentItem> items = getAll();
        boolean wasStarred = item.isStarred();
        int prevLastPage = item.getLastPage();
        for (PdfDocumentItem existing : items) {
            if (existing.getUri().equals(item.getUri())) {
                wasStarred = wasStarred || existing.isStarred();
                if (prevLastPage == 0) {
                    prevLastPage = existing.getLastPage();
                }
                break;
            }
        }

        List<PdfDocumentItem> updated = new ArrayList<>();
        updated.add(item.withStarred(wasStarred).withLastPage(prevLastPage));
        for (PdfDocumentItem existing : items) {
            if (!existing.getUri().equals(item.getUri())) {
                if (updated.size() < MAX_ITEMS) {
                    updated.add(existing);
                } else {
                    RecentFileCache.deleteIfCached(appContext, existing.getUri());
                }
            }
        }
        persist(updated);
    }

    public void remove(String uriString) {
        if (uriString == null) {
            return;
        }
        List<PdfDocumentItem> items = getAll();
        List<PdfDocumentItem> updated = new ArrayList<>();
        for (PdfDocumentItem item : items) {
            if (!uriString.equals(item.getUri())) {
                updated.add(item);
            }
        }
        persist(updated);
        RecentFileCache.deleteIfCached(appContext, uriString);
    }

    public void clear() {
        prefs.edit().remove(KEY_ITEMS).apply();
        RecentFileCache.clearCache(appContext);
    }

    private void persist(List<PdfDocumentItem> items) {
        JSONArray array = new JSONArray();
        for (PdfDocumentItem item : items) {
            try {
                array.put(item.toJson());
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    public static PdfDocumentItem queryFileMeta(ContentResolver resolver, Uri uri, int pageCount) {
        String name = null;
        long size = -1L;

        try (Cursor cursor = resolver.query(uri, new String[]{
                OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE
        }, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    name = cursor.getString(nameIndex);
                }
                int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex);
                }
            }
        } catch (Exception ignored) {
        }

        if (name == null || name.trim().isEmpty()) {
            String last = uri.getLastPathSegment();
            name = (last != null && !last.trim().isEmpty()) ? last : "Document.pdf";
        }

        String mimeType = null;
        try {
            mimeType = resolver.getType(uri);
        } catch (Exception ignored) {
        }
        String docType = detectDocType(mimeType, name);
        return new PdfDocumentItem(uri.toString(), name, size, pageCount, System.currentTimeMillis(), docType, false, 0);
    }

    public static String detectDocType(String mimeType, String fileName) {
        String known = detectKnownDocType(mimeType, fileName);
        return known != null ? known : PdfDocumentItem.TYPE_PDF;
    }

    /**
     * Classifies a document only when its filename extension or MIME type is explicitly supported.
     * Returns {@code null} for unknown or non-document types (e.g. .mp4, .apk, .zip, octet-stream).
     */
    public static String detectKnownDocType(String mimeType, String fileName) {
        if (fileName != null) {
            String lower = fileName.toLowerCase(Locale.US);
            if (lower.endsWith(".docx") || lower.endsWith(".doc") || lower.endsWith(".dotx") || lower.endsWith(".docm")) {
                return PdfDocumentItem.TYPE_DOCX;
            }
            if (lower.endsWith(".xlsx") || lower.endsWith(".xls") || lower.endsWith(".xltx") || lower.endsWith(".xlsm")) {
                return PdfDocumentItem.TYPE_XLSX;
            }
            if (lower.endsWith(".pptx") || lower.endsWith(".ppt") || lower.endsWith(".ppsx") || lower.endsWith(".pps")
                    || lower.endsWith(".potx") || lower.endsWith(".pptm") || lower.endsWith(".ppsm")) {
                return PdfDocumentItem.TYPE_PPTX;
            }
            if (lower.endsWith(".csv") || lower.endsWith(".tsv")) {
                return PdfDocumentItem.TYPE_CSV;
            }
            if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".json")
                    || lower.endsWith(".log") || lower.endsWith(".xml") || lower.endsWith(".yaml")
                    || lower.endsWith(".yml") || lower.endsWith(".toml") || lower.endsWith(".html")
                    || lower.endsWith(".htm") || lower.endsWith(".css") || lower.endsWith(".js")
                    || lower.endsWith(".ts") || lower.endsWith(".java") || lower.endsWith(".kt")
                    || lower.endsWith(".py") || lower.endsWith(".sql") || lower.endsWith(".ini")
                    || lower.endsWith(".conf") || lower.endsWith(".cfg") || lower.endsWith(".properties")
                    || lower.endsWith(".sh") || lower.endsWith(".bat") || lower.endsWith(".c")
                    || lower.endsWith(".cpp") || lower.endsWith(".h")) {
                return PdfDocumentItem.TYPE_TEXT;
            }
            if (lower.endsWith(".pdf")) {
                return PdfDocumentItem.TYPE_PDF;
            }
        }
        if (mimeType != null) {
            String lowerMime = mimeType.toLowerCase(Locale.US);
            if (lowerMime.contains("wordprocessingml") || lowerMime.contains("msword") || lowerMime.contains("ms-word")) {
                return PdfDocumentItem.TYPE_DOCX;
            }
            if (lowerMime.contains("spreadsheetml") || lowerMime.contains("ms-excel")
                    || lowerMime.contains("msexcel") || lowerMime.equals("application/excel")
                    || lowerMime.equals("application/x-excel")) {
                return PdfDocumentItem.TYPE_XLSX;
            }
            if (lowerMime.contains("presentationml") || lowerMime.contains("powerpoint")) {
                return PdfDocumentItem.TYPE_PPTX;
            }
            if (lowerMime.contains("pdf")) {
                return PdfDocumentItem.TYPE_PDF;
            }
            if (lowerMime.contains("csv") || lowerMime.contains("comma-separated-values")
                    || lowerMime.contains("tab-separated-values") || lowerMime.equals("text/tsv")) {
                return PdfDocumentItem.TYPE_CSV;
            }
            if (lowerMime.startsWith("text/") || lowerMime.contains("json") || lowerMime.contains("xml")
                    || lowerMime.contains("yaml") || lowerMime.contains("toml")
                    || lowerMime.contains("javascript") || lowerMime.contains("sql")
                    || lowerMime.contains("x-sh") || lowerMime.contains("properties")) {
                return PdfDocumentItem.TYPE_TEXT;
            }
        }
        return null;
    }

    public static String formatFileSize(long bytes) {
        if (bytes < 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format(Locale.US, "%.1f MB", mb);
    }
}
