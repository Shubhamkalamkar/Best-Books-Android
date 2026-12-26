package com.shubham.BestBooks.Adapters;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.shubham.BestBooks.R;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Renders small page thumbnails for the WPS-style Page Grid overview sheet.
 */
public class PdfThumbnailAdapter extends RecyclerView.Adapter<PdfThumbnailAdapter.ThumbHolder> {

    public interface OnPageSelectedListener {
        void onPageSelected(int pageIndex);
    }

    private final PdfRenderer renderer;
    private final Object renderLock = new Object();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Integer, Bitmap> thumbCache = new LruCache<>(64);
    private final OnPageSelectedListener listener;
    private volatile boolean released = false;

    public PdfThumbnailAdapter(PdfRenderer renderer, OnPageSelectedListener listener) {
        this.renderer = renderer;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ThumbHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_pdf_thumbnail, parent, false);
        return new ThumbHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ThumbHolder holder, int position) {
        holder.boundPosition = position;
        holder.pageNum.setText(String.valueOf(position + 1));
        holder.itemView.setOnClickListener(v -> listener.onPageSelected(position));

        Bitmap cached = thumbCache.get(position);
        if (cached != null && !cached.isRecycled()) {
            holder.thumbImage.setImageBitmap(cached);
            return;
        }

        holder.thumbImage.setImageBitmap(null);
        executor.execute(() -> {
            if (released || holder.boundPosition != position) {
                return;
            }
            Bitmap rendered = renderThumb(position);
            if (rendered == null) {
                return;
            }
            mainHandler.post(() -> {
                if (released) {
                    return;
                }
                thumbCache.put(position, rendered);
                if (holder.boundPosition == position) {
                    holder.thumbImage.setImageBitmap(rendered);
                }
            });
        });
    }

    private Bitmap renderThumb(int index) {
        synchronized (renderLock) {
            if (released) {
                return null;
            }
            try (PdfRenderer.Page page = renderer.openPage(index)) {
                int w = 240;
                int h = Math.max(1, Math.round(w * ((float) page.getHeight() / Math.max(1, page.getWidth()))));
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.WHITE);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return bmp;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    @Override
    public int getItemCount() {
        return renderer.getPageCount();
    }

    public void release() {
        released = true;
        executor.shutdownNow();
        synchronized (renderLock) {
            thumbCache.evictAll();
        }
    }

    static class ThumbHolder extends RecyclerView.ViewHolder {
        final ImageView thumbImage;
        final TextView pageNum;
        int boundPosition = RecyclerView.NO_POSITION;

        ThumbHolder(@NonNull View itemView) {
            super(itemView);
            thumbImage = itemView.findViewById(R.id.thumbImage);
            pageNum = itemView.findViewById(R.id.thumbPageNum);
        }
    }
}
