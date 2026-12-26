package com.shubham.BestBooks.models;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Metadata for a locally opened PDF, text, or Office document stored in the recent documents list.
 */
public class PdfDocumentItem {

    public static final String TYPE_PDF = "PDF";
    public static final String TYPE_TEXT = "TEXT";
    public static final String TYPE_DOCX = "DOCX";
    public static final String TYPE_XLSX = "XLSX";
    public static final String TYPE_PPTX = "PPTX";
    public static final String TYPE_CSV = "CSV";

    private final String uri;
    private final String name;
    private final long sizeBytes;
    private final int pageCount;
    private final long lastOpenedMillis;
    private final String docType;
    private final boolean starred;
    private final int lastPage;

    public PdfDocumentItem(
            String uri,
            String name,
            long sizeBytes,
            int pageCount,
            long lastOpenedMillis,
            String docType,
            boolean starred,
            int lastPage
    ) {
        this.uri = uri;
        this.name = name;
        this.sizeBytes = sizeBytes;
        this.pageCount = pageCount;
        this.lastOpenedMillis = lastOpenedMillis;
        this.docType = (docType == null || docType.isEmpty()) ? TYPE_PDF : docType;
        this.starred = starred;
        this.lastPage = Math.max(0, lastPage);
    }

    public String getUri() {
        return uri;
    }

    public String getName() {
        return name;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public int getPageCount() {
        return pageCount;
    }

    public long getLastOpenedMillis() {
        return lastOpenedMillis;
    }

    public String getDocType() {
        return docType;
    }

    public boolean isStarred() {
        return starred;
    }

    public int getLastPage() {
        return lastPage;
    }

    public PdfDocumentItem withStarred(boolean newStarred) {
        return new PdfDocumentItem(uri, name, sizeBytes, pageCount, lastOpenedMillis, docType, newStarred, lastPage);
    }

    public PdfDocumentItem withLastPage(int newLastPage) {
        return new PdfDocumentItem(uri, name, sizeBytes, pageCount, lastOpenedMillis, docType, starred, newLastPage);
    }

    public PdfDocumentItem withUri(String newUri) {
        return new PdfDocumentItem(newUri, name, sizeBytes, pageCount, lastOpenedMillis, docType, starred, lastPage);
    }

    public PdfDocumentItem withSizeAndUri(String newUri, long newSizeBytes) {
        return new PdfDocumentItem(newUri, name, newSizeBytes, pageCount, lastOpenedMillis, docType, starred, lastPage);
    }

    public boolean isOfficeType() {
        return TYPE_DOCX.equals(docType) || TYPE_XLSX.equals(docType)
                || TYPE_PPTX.equals(docType) || TYPE_CSV.equals(docType);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("uri", uri);
        obj.put("name", name);
        obj.put("sizeBytes", sizeBytes);
        obj.put("pageCount", pageCount);
        obj.put("lastOpenedMillis", lastOpenedMillis);
        obj.put("docType", docType);
        obj.put("starred", starred);
        obj.put("lastPage", lastPage);
        return obj;
    }

    public static PdfDocumentItem fromJson(JSONObject obj) {
        String uri = obj.optString("uri", "");
        if (uri.isEmpty()) {
            return null;
        }
        String name = obj.optString("name", "Document.pdf");
        long sizeBytes = obj.optLong("sizeBytes", -1L);
        int pageCount = obj.optInt("pageCount", 0);
        long lastOpened = obj.optLong("lastOpenedMillis", 0L);
        String docType = obj.optString("docType", TYPE_PDF);
        boolean starred = obj.optBoolean("starred", false);
        int lastPage = obj.optInt("lastPage", 0);
        return new PdfDocumentItem(uri, name, sizeBytes, pageCount, lastOpened, docType, starred, lastPage);
    }
}
