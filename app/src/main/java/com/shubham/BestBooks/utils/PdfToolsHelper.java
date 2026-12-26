package com.shubham.BestBooks.utils;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Offline PDF creation, merge, split, sign, watermark, compress, and image export helpers.
 */
public final class PdfToolsHelper {

    private static final int A4_WIDTH_PT = 595;
    private static final int A4_HEIGHT_PT = 842;

    private static final int IMAGE_PAGE_WIDTH = 1240;
    private static final int IMAGE_PAGE_HEIGHT = 1754;
    private static final int DEFAULT_RENDER_WIDTH = 1240;

    public static final int FILTER_ORIGINAL = 0;
    public static final int FILTER_BW_SCAN = 1;
    public static final int FILTER_GRAYSCALE = 2;
    public static final int FILTER_CONTRAST = 3;

    private interface PageCanvasDecorator {
        void decorate(Canvas canvas, int pageIndex0Based, int width, int height);
    }

    private PdfToolsHelper() {
    }

    public static int imagesToPdf(ContentResolver resolver, List<Uri> imageUris, Uri outputUri) throws IOException {
        return imagesToPdf(resolver, imageUris, outputUri, FILTER_ORIGINAL);
    }

    public static int imagesToPdf(
            ContentResolver resolver,
            List<Uri> imageUris,
            Uri outputUri,
            int filterMode
    ) throws IOException {
        if (imageUris == null || imageUris.isEmpty()) {
            throw new IOException("No images selected");
        }
        Paint filterPaint = buildScanFilterPaint(filterMode);
        PdfDocument document = new PdfDocument();
        int createdPages = 0;
        try {
            int margin = 40;
            int contentW = IMAGE_PAGE_WIDTH - (margin * 2);
            int contentH = IMAGE_PAGE_HEIGHT - (margin * 2);

            for (Uri imgUri : imageUris) {
                Bitmap bitmap = decodeSampledBitmap(resolver, imgUri, contentW, contentH);
                if (bitmap == null) {
                    continue;
                }
                createdPages++;
                PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(
                        IMAGE_PAGE_WIDTH, IMAGE_PAGE_HEIGHT, createdPages).create();
                PdfDocument.Page page = document.startPage(pageInfo);
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);

                float scale = Math.min(
                        (float) contentW / bitmap.getWidth(),
                        (float) contentH / bitmap.getHeight()
                );
                float drawW = bitmap.getWidth() * scale;
                float drawH = bitmap.getHeight() * scale;
                float left = (IMAGE_PAGE_WIDTH - drawW) / 2f;
                float top = (IMAGE_PAGE_HEIGHT - drawH) / 2f;

                canvas.drawBitmap(bitmap, null, new RectF(left, top, left + drawW, top + drawH), filterPaint);
                document.finishPage(page);
                bitmap.recycle();
            }

            if (createdPages == 0) {
                throw new IOException("Unable to decode selected images");
            }
            writePdfDocument(resolver, document, outputUri);
            return createdPages;
        } finally {
            document.close();
        }
    }

    private static Paint buildScanFilterPaint(int filterMode) {
        if (filterMode == FILTER_ORIGINAL) {
            return null;
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ColorMatrix cm = new ColorMatrix();
        if (filterMode == FILTER_GRAYSCALE) {
            cm.setSaturation(0f);
        } else if (filterMode == FILTER_CONTRAST) {
            float contrast = 1.45f;
            float translate = (-0.5f * contrast + 0.5f) * 255f;
            cm.set(new float[]{
                    contrast, 0f, 0f, 0f, translate,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
            });
        } else if (filterMode == FILTER_BW_SCAN) {
            ColorMatrix gray = new ColorMatrix();
            gray.setSaturation(0f);
            float contrast = 2.4f;
            float translate = (-0.5f * contrast + 0.5f) * 255f + 24f;
            ColorMatrix boost = new ColorMatrix(new float[]{
                    contrast, 0f, 0f, 0f, translate,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
            });
            gray.postConcat(boost);
            cm = gray;
        }
        paint.setColorFilter(new ColorMatrixColorFilter(cm));
        return paint;
    }

    public static int textToPdf(
            ContentResolver resolver,
            String title,
            String body,
            float bodyFontSizePt,
            Uri outputUri
    ) throws IOException {
        String safeBody = (body == null) ? "" : body;
        String safeTitle = (title == null) ? "" : title.trim();

        int marginX = 48;
        int marginTop = 52;
        int marginBottom = 52;
        int textWidth = A4_WIDTH_PT - (marginX * 2);

        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setColor(Color.parseColor("#0F172A"));
        titlePaint.setTextSize(18f);
        titlePaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bodyPaint.setColor(Color.parseColor("#1E293B"));
        bodyPaint.setTextSize(bodyFontSizePt);

        TextPaint footerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        footerPaint.setColor(Color.parseColor("#64748B"));
        footerPaint.setTextSize(10f);
        footerPaint.setTextAlign(Paint.Align.CENTER);

        StaticLayout bodyLayout = StaticLayout.Builder
                .obtain(safeBody, 0, safeBody.length(), bodyPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2f, 1.25f)
                .build();

        StaticLayout titleLayout = safeTitle.isEmpty() ? null : StaticLayout.Builder
                .obtain(safeTitle, 0, safeTitle.length(), titlePaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2f, 1.15f)
                .build();

        PdfDocument document = new PdfDocument();
        try {
            int lineIndex = 0;
            int pageNumber = 0;
            int totalLines = bodyLayout.getLineCount();

            do {
                pageNumber++;
                PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(
                        A4_WIDTH_PT, A4_HEIGHT_PT, pageNumber).create();
                PdfDocument.Page page = document.startPage(pageInfo);
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);

                int y = marginTop;
                if (pageNumber == 1 && titleLayout != null) {
                    canvas.save();
                    canvas.translate(marginX, y);
                    titleLayout.draw(canvas);
                    canvas.restore();
                    y += titleLayout.getHeight() + 14;

                    Paint divider = new Paint();
                    divider.setColor(Color.parseColor("#E2E8F0"));
                    divider.setStrokeWidth(1f);
                    canvas.drawLine(marginX, y, A4_WIDTH_PT - marginX, y, divider);
                    y += 14;
                }

                int maxBottom = A4_HEIGHT_PT - marginBottom - 16;
                while (lineIndex < totalLines) {
                    int lineTop = bodyLayout.getLineTop(lineIndex);
                    int lineBottom = bodyLayout.getLineBottom(lineIndex);
                    int lineHeight = lineBottom - lineTop;
                    if (y + lineHeight > maxBottom && lineIndex > 0) {
                        break;
                    }
                    int start = bodyLayout.getLineStart(lineIndex);
                    int end = bodyLayout.getLineEnd(lineIndex);
                    float baseline = y + (bodyLayout.getLineBaseline(lineIndex) - lineTop);
                    canvas.drawText(safeBody, start, end, marginX, baseline, bodyPaint);
                    y += lineHeight;
                    lineIndex++;
                }

                canvas.drawText(String.valueOf(pageNumber), A4_WIDTH_PT / 2f, A4_HEIGHT_PT - 24f, footerPaint);
                document.finishPage(page);
            } while (lineIndex < totalLines);

            writePdfDocument(resolver, document, outputUri);
            return pageNumber;
        } finally {
            document.close();
        }
    }

    public static int extractPdfPages(
            ContentResolver resolver,
            Uri sourcePdfUri,
            int fromPage1Based,
            int toPage1Based,
            Uri outputUri
    ) throws IOException {
        return transformSinglePdf(
                resolver,
                sourcePdfUri,
                fromPage1Based,
                toPage1Based,
                DEFAULT_RENDER_WIDTH,
                100,
                null,
                outputUri
        );
    }

    public static int mergePdfs(ContentResolver resolver, List<Uri> sourceUris, Uri outputUri) throws IOException {
        if (sourceUris == null || sourceUris.size() < 2) {
            throw new IOException("Select at least 2 PDF files");
        }
        PdfDocument outDoc = new PdfDocument();
        int outPageNum = 0;
        try {
            for (Uri srcUri : sourceUris) {
                try (ParcelFileDescriptor pfd = resolver.openFileDescriptor(srcUri, "r")) {
                    if (pfd == null) {
                        continue;
                    }
                    try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                        int count = renderer.getPageCount();
                        for (int i = 0; i < count; i++) {
                            outPageNum++;
                            appendRenderedPage(renderer, i, outPageNum, DEFAULT_RENDER_WIDTH, 100, null, outDoc);
                        }
                    }
                }
            }
            if (outPageNum == 0) {
                throw new IOException("No pages found in selected PDFs");
            }
            writePdfDocument(resolver, outDoc, outputUri);
            return outPageNum;
        } finally {
            outDoc.close();
        }
    }

    public static int signPdf(
            ContentResolver resolver,
            Uri sourcePdfUri,
            int targetPage1Based,
            Bitmap signatureBitmap,
            Uri outputUri
    ) throws IOException {
        return signPdfAt(resolver, sourcePdfUri, Math.max(0, targetPage1Based - 1),
                signatureBitmap, null, 0.66f, 0.80f, 0.28f, 0.12f, outputUri);
    }

    public static int signPdfAt(
            ContentResolver resolver,
            Uri sourcePdfUri,
            int pageIndex0Based,
            Bitmap signatureBitmap,
            String dateStamp,
            float leftFrac,
            float topFrac,
            float widthFrac,
            float heightFrac,
            Uri outputUri
    ) throws IOException {
        if (signatureBitmap == null) {
            throw new IOException("Empty signature");
        }
        Paint datePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        datePaint.setColor(Color.parseColor("#334155"));
        datePaint.setTextAlign(Paint.Align.CENTER);

        return transformSinglePdf(
                resolver,
                sourcePdfUri,
                1,
                Integer.MAX_VALUE,
                DEFAULT_RENDER_WIDTH,
                100,
                (canvas, pageIdx, w, h) -> {
                    if (pageIdx != pageIndex0Based) {
                        return;
                    }
                    float left = Math.max(0f, Math.min(1f, leftFrac)) * w;
                    float top = Math.max(0f, Math.min(1f, topFrac)) * h;
                    float drawW = Math.max(0.05f, Math.min(1f, widthFrac)) * w;
                    float drawH = Math.max(0.03f, Math.min(1f, heightFrac)) * h;
                    canvas.drawBitmap(signatureBitmap, null, new RectF(left, top, left + drawW, top + drawH), null);

                    if (dateStamp != null && !dateStamp.trim().isEmpty()) {
                        datePaint.setTextSize(Math.max(16f, w * 0.018f));
                        canvas.drawText(dateStamp.trim(), left + drawW / 2f, top + drawH + datePaint.getTextSize() + 4f, datePaint);
                    }
                },
                outputUri
        );
    }

    public static int addWatermark(
            ContentResolver resolver,
            Uri sourcePdfUri,
            String watermarkText,
            Uri outputUri
    ) throws IOException {
        String text = (watermarkText == null) ? "" : watermarkText.trim();
        if (text.isEmpty()) {
            throw new IOException("Empty watermark");
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.argb(48, 217, 56, 58));
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);

        return transformSinglePdf(
                resolver,
                sourcePdfUri,
                1,
                Integer.MAX_VALUE,
                DEFAULT_RENDER_WIDTH,
                100,
                (canvas, pageIdx, w, h) -> {
                    paint.setTextSize(Math.max(48f, w * 0.085f));
                    canvas.save();
                    canvas.translate(w / 2f, h / 2f);
                    canvas.rotate(-35f);
                    canvas.drawText(text, 0f, 0f, paint);
                    canvas.restore();
                },
                outputUri
        );
    }

    public static int compressPdf(
            ContentResolver resolver,
            Uri sourcePdfUri,
            int targetWidthPx,
            int jpegQuality,
            Uri outputUri
    ) throws IOException {
        return transformSinglePdf(
                resolver,
                sourcePdfUri,
                1,
                Integer.MAX_VALUE,
                targetWidthPx,
                jpegQuality,
                null,
                outputUri
        );
    }

    public static int reorderAndFilterPdf(
            ContentResolver resolver,
            Uri sourcePdfUri,
            List<Integer> pageIndices0Based,
            Uri outputUri
    ) throws IOException {
        if (pageIndices0Based == null || pageIndices0Based.isEmpty()) {
            throw new IOException("No pages remaining");
        }
        try (ParcelFileDescriptor pfd = resolver.openFileDescriptor(sourcePdfUri, "r")) {
            if (pfd == null) {
                throw new IOException("Cannot open source PDF");
            }
            try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                int total = renderer.getPageCount();
                PdfDocument outDoc = new PdfDocument();
                int outPageNum = 0;
                try {
                    for (int idx : pageIndices0Based) {
                        if (idx >= 0 && idx < total) {
                            outPageNum++;
                            appendRenderedPage(renderer, idx, outPageNum, DEFAULT_RENDER_WIDTH, 100, null, outDoc);
                        }
                    }
                    if (outPageNum == 0) {
                        throw new IOException("No valid pages selected");
                    }
                    writePdfDocument(resolver, outDoc, outputUri);
                    return outPageNum;
                } finally {
                    outDoc.close();
                }
            }
        }
    }

    public static int annotatePdfPage(
            ContentResolver resolver,
            Uri sourcePdfUri,
            int pageIndex0Based,
            Bitmap overlayBitmap,
            Uri outputUri
    ) throws IOException {
        if (overlayBitmap == null) {
            throw new IOException("Nothing drawn");
        }
        return transformSinglePdf(
                resolver,
                sourcePdfUri,
                1,
                Integer.MAX_VALUE,
                DEFAULT_RENDER_WIDTH,
                100,
                (canvas, pageIdx, w, h) -> {
                    if (pageIdx == pageIndex0Based) {
                        canvas.drawBitmap(overlayBitmap, null, new RectF(0f, 0f, w, h), null);
                    }
                },
                outputUri
        );
    }

    public static int pdfToImages(Context context, Uri sourcePdfUri, String baseName) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        String safeBase = (baseName == null || baseName.trim().isEmpty())
                ? "PDFPage"
                : baseName.replaceAll("\\.pdf$", "").replaceAll("[^a-zA-Z0-9._-]", "_");

        try (ParcelFileDescriptor pfd = resolver.openFileDescriptor(sourcePdfUri, "r")) {
            if (pfd == null) {
                throw new IOException("Cannot open PDF");
            }
            try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                int count = renderer.getPageCount();
                int exported = 0;
                for (int i = 0; i < count; i++) {
                    try (PdfRenderer.Page page = renderer.openPage(i)) {
                        int targetW = DEFAULT_RENDER_WIDTH;
                        int targetH = Math.max(1, Math.round(targetW * ((float) page.getHeight() / Math.max(1, page.getWidth()))));
                        Bitmap bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
                        bitmap.eraseColor(Color.WHITE);
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

                        String fileName = safeBase + "_page_" + (i + 1) + ".png";
                        saveImageToPictures(context, resolver, bitmap, fileName);
                        bitmap.recycle();
                        exported++;
                    }
                }
                return exported;
            }
        }
    }

    private static void saveImageToPictures(
            Context context,
            ContentResolver resolver,
            Bitmap bitmap,
            String fileName
    ) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PDFSuite");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            Uri itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (itemUri == null) {
                throw new IOException("MediaStore insert failed");
            }
            try (OutputStream out = resolver.openOutputStream(itemUri)) {
                if (out == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IOException("Failed to write PNG");
                }
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(itemUri, values, null, null);
        } else {
            File dir = new File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "PDFSuite");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File outFile = new File(dir, fileName);
            try (OutputStream out = new FileOutputStream(outFile)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IOException("Failed to write PNG");
                }
            }
        }
    }

    private static int transformSinglePdf(
            ContentResolver resolver,
            Uri sourcePdfUri,
            int fromPage1Based,
            int toPage1Based,
            int targetWidthPx,
            int jpegQuality,
            PageCanvasDecorator decorator,
            Uri outputUri
    ) throws IOException {
        try (ParcelFileDescriptor pfd = resolver.openFileDescriptor(sourcePdfUri, "r")) {
            if (pfd == null) {
                throw new IOException("Cannot open source PDF");
            }
            try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                int total = renderer.getPageCount();
                int startIdx = Math.max(0, fromPage1Based - 1);
                int endIdx = Math.min(total - 1, toPage1Based - 1);
                if (startIdx > endIdx) {
                    throw new IOException("Invalid page range");
                }

                PdfDocument outDoc = new PdfDocument();
                int outPageNum = 0;
                try {
                    for (int i = startIdx; i <= endIdx; i++) {
                        outPageNum++;
                        appendRenderedPage(renderer, i, outPageNum, targetWidthPx, jpegQuality, decorator, outDoc);
                    }
                    writePdfDocument(resolver, outDoc, outputUri);
                    return outPageNum;
                } finally {
                    outDoc.close();
                }
            }
        }
    }

    private static void appendRenderedPage(
            PdfRenderer renderer,
            int srcIndex0Based,
            int outPageNum,
            int targetWidthPx,
            int jpegQuality,
            PageCanvasDecorator decorator,
            PdfDocument outDoc
    ) {
        try (PdfRenderer.Page srcPage = renderer.openPage(srcIndex0Based)) {
            int srcW = Math.max(1, srcPage.getWidth());
            int srcH = Math.max(1, srcPage.getHeight());
            int targetW = targetWidthPx;
            int targetH = Math.max(1, Math.round(targetW * ((float) srcH / srcW)));

            Bitmap bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            srcPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);

            Bitmap finalBitmap = bitmap;
            if (jpegQuality < 100) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos);
                byte[] bytes = baos.toByteArray();
                Bitmap compressed = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (compressed != null) {
                    bitmap.recycle();
                    finalBitmap = compressed;
                }
            }

            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(
                    targetW, targetH, outPageNum).create();
            PdfDocument.Page outPage = outDoc.startPage(info);
            Canvas canvas = outPage.getCanvas();
            canvas.drawBitmap(finalBitmap, 0f, 0f, null);
            if (decorator != null) {
                decorator.decorate(canvas, srcIndex0Based, targetW, targetH);
            }
            outDoc.finishPage(outPage);
            finalBitmap.recycle();
        }
    }

    private static void writePdfDocument(ContentResolver resolver, PdfDocument document, Uri outputUri)
            throws IOException {
        try (OutputStream out = resolver.openOutputStream(outputUri)) {
            if (out == null) {
                throw new IOException("Cannot open output stream");
            }
            document.writeTo(out);
        }
    }

    public static String readTextFile(ContentResolver resolver, Uri uri, int maxChars) throws IOException {
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Cannot open file");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                int remaining = maxChars - sb.length();
                if (remaining <= 0) {
                    sb.append("\n\n… [Preview truncated for very large file]");
                    break;
                }
                sb.append(buffer, 0, Math.min(read, remaining));
            }
            return sb.toString();
        }
    }

    private static Bitmap decodeSampledBitmap(ContentResolver resolver, Uri uri, int reqWidth, int reqHeight)
            throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            BitmapFactory.decodeStream(in, null, bounds);
        }

        int inSampleSize = 1;
        if (bounds.outHeight > reqHeight || bounds.outWidth > reqWidth) {
            int halfHeight = bounds.outHeight / 2;
            int halfWidth = bounds.outWidth / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = inSampleSize;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            return BitmapFactory.decodeStream(in, null, opts);
        }
    }
}
