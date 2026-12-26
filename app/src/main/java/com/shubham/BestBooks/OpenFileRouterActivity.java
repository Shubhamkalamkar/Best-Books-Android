package com.shubham.BestBooks;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Translucent entry point that receives ACTION_SEND shares and unknown-MIME ACTION_VIEW intents
 * (e.g. application/octet-stream from WhatsApp/Telegram/Files) and routes them to the right viewer.
 */
public class OpenFileRouterActivity extends AppCompatActivity {

    private static final int MAX_HEADER_BYTES = 512;
    private static final int MAX_ZIP_ENTRIES_TO_INSPECT = 40;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        if (intent == null) {
            finish();
            return;
        }

        Uri uri = extractUri(intent);
        if (uri == null) {
            if (Intent.ACTION_SEND.equals(intent.getAction())) {
                CharSequence sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (sharedText != null && sharedText.toString().trim().length() > 0) {
                    Intent noteIntent = new Intent(this, TextToPdfActivity.class);
                    String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                    if (subject != null && !subject.trim().isEmpty()) {
                        noteIntent.putExtra(TextToPdfActivity.EXTRA_INIT_TITLE, subject.trim());
                    }
                    noteIntent.putExtra(TextToPdfActivity.EXTRA_INIT_BODY, sharedText.toString());
                    startActivity(noteIntent);
                    finish();
                    return;
                }
            }
            Toast.makeText(this, R.string.unsupported_file_type, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        final String intentMime = intent.getType();
        final ClipData clipData = intent.getClipData();

        executor.execute(() -> {
            String docType = resolveDocType(uri, intentMime);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (docType == null) {
                    Toast.makeText(this, R.string.unsupported_file_type, Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                launchViewer(uri, docType, clipData);
                finish();
            });
        });
    }

    private Uri extractUri(Intent intent) {
        if (intent.getData() != null) {
            return intent.getData();
        }
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri streamUri = getStreamUriCompat(intent);
            if (streamUri != null) {
                return streamUri;
            }
        }
        ClipData clip = intent.getClipData();
        if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getUri() != null) {
            return clip.getItemAt(0).getUri();
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private Uri getStreamUriCompat(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    private String resolveDocType(Uri uri, String intentMime) {
        ContentResolver resolver = getContentResolver();
        String name = queryDisplayName(resolver, uri);
        String resolverMime = null;
        try {
            resolverMime = resolver.getType(uri);
        } catch (Exception ignored) {
        }

        String byMeta = RecentPdfStore.detectKnownDocType(resolverMime, name);
        if (byMeta == null) {
            byMeta = RecentPdfStore.detectKnownDocType(intentMime, name);
        }
        if (byMeta != null) {
            return byMeta;
        }
        return sniffDocTypeFromUri(resolver, uri);
    }

    private String queryDisplayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && !cursor.isNull(idx)) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.trim().isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return uri.getLastPathSegment();
    }

    private String sniffDocTypeFromUri(ContentResolver resolver, Uri uri) {
        byte[] header = new byte[MAX_HEADER_BYTES];
        int read;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            read = in.read(header);
        } catch (Exception ignored) {
            return null;
        }
        if (read <= 0) {
            return null;
        }

        if (isZipSignature(header, read)) {
            return sniffOoxmlZipType(resolver, uri);
        }
        return detectDocTypeFromHeader(header, read);
    }

    static String detectDocTypeFromHeader(byte[] header, int len) {
        if (header == null || len <= 0) {
            return null;
        }
        int offset = 0;
        // Skip optional UTF-8 BOM
        if (len >= 3 && (header[0] & 0xFF) == 0xEF && (header[1] & 0xFF) == 0xBB && (header[2] & 0xFF) == 0xBF) {
            offset = 3;
        }
        int trimStart = offset;
        while (trimStart < len && (header[trimStart] == ' ' || header[trimStart] == '\t'
                || header[trimStart] == '\r' || header[trimStart] == '\n')) {
            trimStart++;
        }
        if (trimStart + 5 <= len) {
            String magic = new String(header, trimStart, 5, StandardCharsets.US_ASCII);
            if ("%PDF-".equals(magic)) {
                return PdfDocumentItem.TYPE_PDF;
            }
        }
        if (looksLikePlainText(header, offset, len)) {
            return PdfDocumentItem.TYPE_TEXT;
        }
        return null;
    }

    private static boolean isZipSignature(byte[] header, int len) {
        return len >= 4 && header[0] == 'P' && header[1] == 'K'
                && (header[2] == 3 || header[2] == 5 || header[2] == 7)
                && (header[3] == 4 || header[3] == 6 || header[3] == 8);
    }

    private static boolean looksLikePlainText(byte[] header, int offset, int len) {
        int total = len - offset;
        if (total <= 0) {
            return false;
        }
        int suspicious = 0;
        for (int i = offset; i < len; i++) {
            int b = header[i] & 0xFF;
            if (b == 0) {
                return false;
            }
            // Reject control bytes other than tab, LF, CR, FF
            if (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D && b != 0x0C) {
                suspicious++;
            }
        }
        return suspicious == 0;
    }

    private String sniffOoxmlZipType(ContentResolver resolver, Uri uri) {
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            try (ZipInputStream zip = new ZipInputStream(in)) {
                ZipEntry entry;
                int count = 0;
                while ((entry = zip.getNextEntry()) != null && count < MAX_ZIP_ENTRIES_TO_INSPECT) {
                    String name = entry.getName();
                    if (name != null) {
                        String lower = name.toLowerCase(Locale.US);
                        if (lower.startsWith("word/")) {
                            return PdfDocumentItem.TYPE_DOCX;
                        }
                        if (lower.startsWith("xl/")) {
                            return PdfDocumentItem.TYPE_XLSX;
                        }
                        if (lower.startsWith("ppt/")) {
                            return PdfDocumentItem.TYPE_PPTX;
                        }
                    }
                    zip.closeEntry();
                    count++;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void launchViewer(Uri uri, String docType, ClipData incomingClip) {
        Class<?> targetClass;
        if (PdfDocumentItem.TYPE_DOCX.equals(docType)
                || PdfDocumentItem.TYPE_XLSX.equals(docType)
                || PdfDocumentItem.TYPE_PPTX.equals(docType)
                || PdfDocumentItem.TYPE_CSV.equals(docType)) {
            targetClass = OfficeViewerActivity.class;
        } else if (PdfDocumentItem.TYPE_TEXT.equals(docType)) {
            targetClass = TextViewerActivity.class;
        } else {
            targetClass = PdfReader.class;
        }

        Intent target = new Intent(this, targetClass);
        target.setData(uri);
        if (targetClass == OfficeViewerActivity.class) {
            target.putExtra(OfficeViewerActivity.EXTRA_DOC_TYPE, docType);
        }
        if (incomingClip != null) {
            target.setClipData(incomingClip);
        } else {
            target.setClipData(ClipData.newRawUri("document", uri));
        }
        target.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(target);
    }

    @Override
    protected void onDestroy() {
        executor.shutdown();
        super.onDestroy();
    }
}
