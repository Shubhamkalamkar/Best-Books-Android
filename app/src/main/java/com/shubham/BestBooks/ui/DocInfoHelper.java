package com.shubham.BestBooks.ui;

import android.content.Context;
import android.net.Uri;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.shubham.BestBooks.R;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;

/**
 * Shared styled Document Info BottomSheet across PDF, Office, and Text viewers.
 */
public final class DocInfoHelper {

    private DocInfoHelper() {
    }

    public static void show(
            Context context,
            PdfDocumentItem meta,
            String detailLabel,
            Runnable onShareClicked
    ) {
        if (meta == null) {
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_doc_info, null);

        FrameLayout badge = view.findViewById(R.id.infoBadge);
        ImageView icon = view.findViewById(R.id.infoIcon);
        TextView fileName = view.findViewById(R.id.infoFileName);
        TextView subtitle = view.findViewById(R.id.infoSubtitle);
        TextView formatVal = view.findViewById(R.id.infoFormatValue);
        TextView pagesVal = view.findViewById(R.id.infoPagesValue);
        TextView sizeVal = view.findViewById(R.id.infoSizeValue);
        TextView openedVal = view.findViewById(R.id.infoOpenedValue);
        TextView sourceVal = view.findViewById(R.id.infoSourceValue);

        String type = meta.getDocType();
        if (PdfDocumentItem.TYPE_TEXT.equals(type)) {
            badge.setBackgroundResource(R.drawable.bg_text_badge);
            icon.setImageResource(R.drawable.ic_text_doc);
            formatVal.setText("Plain Text / Notes");
        } else if (PdfDocumentItem.TYPE_DOCX.equals(type)) {
            badge.setBackgroundResource(R.drawable.bg_tool_blue);
            icon.setImageResource(R.drawable.ic_word_doc);
            formatVal.setText("Word Document (.docx)");
        } else if (PdfDocumentItem.TYPE_XLSX.equals(type)) {
            badge.setBackgroundResource(R.drawable.bg_text_badge);
            icon.setImageResource(R.drawable.ic_excel_doc);
            String lower = meta.getName() != null ? meta.getName().toLowerCase(java.util.Locale.US) : "";
            formatVal.setText(lower.endsWith(".xls") ? "Excel Spreadsheet (.xls)" : "Excel Spreadsheet (.xlsx)");
        } else if (PdfDocumentItem.TYPE_CSV.equals(type)) {
            badge.setBackgroundResource(R.drawable.bg_text_badge);
            icon.setImageResource(R.drawable.ic_excel_doc);
            String lower = meta.getName() != null ? meta.getName().toLowerCase(java.util.Locale.US) : "";
            formatVal.setText(lower.endsWith(".tsv") ? "TSV Spreadsheet (.tsv)" : "CSV Spreadsheet (.csv)");
        } else if (PdfDocumentItem.TYPE_PPTX.equals(type)) {
            badge.setBackgroundResource(R.drawable.bg_tool_amber);
            icon.setImageResource(R.drawable.ic_ppt_doc);
            formatVal.setText("PowerPoint (.pptx)");
        } else {
            badge.setBackgroundResource(R.drawable.bg_pdf_badge);
            icon.setImageResource(R.drawable.ic_pdf_doc);
            formatVal.setText("PDF Document (.pdf)");
        }

        fileName.setText(meta.getName());
        subtitle.setText("100% Offline • Local File");
        pagesVal.setText(detailLabel != null && !detailLabel.isEmpty()
                ? detailLabel
                : (meta.getPageCount() > 0 ? context.getString(R.string.pages_count, meta.getPageCount()) : "—"));

        String size = RecentPdfStore.formatFileSize(meta.getSizeBytes());
        sizeVal.setText(size.isEmpty() ? context.getString(R.string.unknown_size) : size);

        long ts = meta.getLastOpenedMillis() > 0 ? meta.getLastOpenedMillis() : System.currentTimeMillis();
        openedVal.setText(DateFormat.format("dd MMM yyyy, hh:mm a", ts));

        String prettyPath = formatUriDisplay(meta.getUri());
        sourceVal.setText(prettyPath);

        View btnShare = view.findViewById(R.id.btnInfoShare);
        if (onShareClicked == null) {
            btnShare.setVisibility(View.GONE);
        } else {
            btnShare.setOnClickListener(v -> {
                dialog.dismiss();
                onShareClicked.run();
            });
        }
        view.findViewById(R.id.btnInfoClose).setOnClickListener(v -> dialog.dismiss());

        dialog.setContentView(view);
        dialog.show();
    }

    private static String formatUriDisplay(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) {
            return "Device Storage";
        }
        try {
            Uri uri = Uri.parse(rawUri);
            String last = uri.getLastPathSegment();
            if (last != null && !last.isEmpty()) {
                return Uri.decode(last);
            }
        } catch (Exception ignored) {
        }
        return rawUri;
    }
}
