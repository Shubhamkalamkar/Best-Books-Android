package com.shubham.BestBooks.Adapters;

import android.content.Context;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.shubham.BestBooks.R;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;

import java.util.ArrayList;
import java.util.List;

/**
 * Displays recently opened or starred local PDF, Office, and text documents.
 */
public class RecentPdfAdapter extends RecyclerView.Adapter<RecentPdfAdapter.ViewHolder> {

    public interface OnItemActionListener {
        void onOpenDocument(PdfDocumentItem item);
        void onToggleStar(PdfDocumentItem item);
        void onRemoveDocument(PdfDocumentItem item);
    }

    private final List<PdfDocumentItem> items = new ArrayList<>();
    private final OnItemActionListener listener;

    public RecentPdfAdapter(OnItemActionListener listener) {
        this.listener = listener;
    }

    public void submitList(List<PdfDocumentItem> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_recent_pdf, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        PdfDocumentItem item = items.get(position);
        Context context = holder.itemView.getContext();

        holder.title.setText(item.getName());
        holder.meta.setText(buildMetaText(context, item));

        String type = item.getDocType();
        if (PdfDocumentItem.TYPE_TEXT.equals(type)) {
            holder.iconBadge.setBackgroundResource(R.drawable.bg_text_badge);
            holder.icon.setImageResource(R.drawable.ic_text_doc);
        } else if (PdfDocumentItem.TYPE_DOCX.equals(type)) {
            holder.iconBadge.setBackgroundResource(R.drawable.bg_tool_blue);
            holder.icon.setImageResource(R.drawable.ic_word_doc);
        } else if (PdfDocumentItem.TYPE_XLSX.equals(type) || PdfDocumentItem.TYPE_CSV.equals(type)) {
            holder.iconBadge.setBackgroundResource(R.drawable.bg_text_badge);
            holder.icon.setImageResource(R.drawable.ic_excel_doc);
        } else if (PdfDocumentItem.TYPE_PPTX.equals(type)) {
            holder.iconBadge.setBackgroundResource(R.drawable.bg_tool_amber);
            holder.icon.setImageResource(R.drawable.ic_ppt_doc);
        } else {
            holder.iconBadge.setBackgroundResource(R.drawable.bg_pdf_badge);
            holder.icon.setImageResource(R.drawable.ic_pdf_doc);
        }

        holder.btnStar.setImageResource(
                item.isStarred() ? R.drawable.ic_star_filled : R.drawable.ic_star_outline
        );

        holder.itemView.setOnClickListener(v -> listener.onOpenDocument(item));
        holder.btnStar.setOnClickListener(v -> listener.onToggleStar(item));
        holder.btnRemove.setOnClickListener(v -> listener.onRemoveDocument(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private String buildMetaText(Context context, PdfDocumentItem item) {
        List<String> parts = new ArrayList<>();
        String type = item.getDocType();
        if (PdfDocumentItem.TYPE_TEXT.equals(type)) {
            parts.add(context.getString(R.string.text_doc_label));
        } else if (PdfDocumentItem.TYPE_DOCX.equals(type)) {
            parts.add("Word");
        } else if (PdfDocumentItem.TYPE_XLSX.equals(type)) {
            parts.add("Excel");
        } else if (PdfDocumentItem.TYPE_CSV.equals(type)) {
            parts.add(item.getName().toLowerCase(java.util.Locale.US).endsWith(".tsv") ? "TSV" : "CSV");
        } else if (PdfDocumentItem.TYPE_PPTX.equals(type)) {
            parts.add("PPT");
        } else if (item.getPageCount() > 0) {
            parts.add(context.getString(R.string.pages_count, item.getPageCount()));
        }
        String size = RecentPdfStore.formatFileSize(item.getSizeBytes());
        if (!size.isEmpty()) {
            parts.add(size);
        }
        if (item.getLastOpenedMillis() > 0) {
            CharSequence rel = DateUtils.getRelativeTimeSpanString(
                    item.getLastOpenedMillis(),
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS
            );
            parts.add(rel.toString());
        }
        return String.join(" • ", parts);
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final FrameLayout iconBadge;
        final ImageView icon;
        final TextView title;
        final TextView meta;
        final ImageButton btnStar;
        final ImageButton btnRemove;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            iconBadge = itemView.findViewById(R.id.iconBadge);
            icon = itemView.findViewById(R.id.pdfIcon);
            title = itemView.findViewById(R.id.pdfTitle);
            meta = itemView.findViewById(R.id.pdfMeta);
            btnStar = itemView.findViewById(R.id.btnStar);
            btnRemove = itemView.findViewById(R.id.btnRemove);
        }
    }
}
