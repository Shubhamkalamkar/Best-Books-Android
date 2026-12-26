package com.shubham.BestBooks.Adapters;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.shubham.BestBooks.R;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lazily renders crisp high-DPI PDF pages for smooth pinch and double-tap zooming.
 */
public class PdfPageAdapter extends RecyclerView.Adapter<PdfPageAdapter.PageViewHolder> {

    private static final int MAX_RENDER_WIDTH_PX = 1800;

    private static final ColorMatrixColorFilter NIGHT_INVERT_FILTER = new ColorMatrixColorFilter(new float[]{
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
    });

    private final PdfRenderer renderer;
    private final Object renderLock = new Object();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Integer, Bitmap> pageCache;

    private final int displayWidthPx;
    private final int renderWidthPx;
    private int rotationDegrees = 0;
    private boolean nightMode = false;
    private boolean horizontalMode = false;
    private volatile boolean released = false;

    public PdfPageAdapter(PdfRenderer renderer, int displayWidthPx) {
        this.renderer = renderer;
        this.displayWidthPx = Math.max(displayWidthPx, 480);
        // Render at ~1.6x display width so pinch-zoom & double-tap stay sharp
        this.renderWidthPx = Math.min(MAX_RENDER_WIDTH_PX, Math.round(this.displayWidthPx * 1.6f));

        int maxMemoryKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheSizeKb = Math.max(6144, maxMemoryKb / 4);
        this.pageCache = new LruCache<Integer, Bitmap>(cacheSizeKb) {
            @Override
            protected int sizeOf(@NonNull Integer key, @NonNull Bitmap bitmap) {
                return bitmap.getByteCount() / 1024;
            }
        };
    }

    public void rotateClockwise() {
        rotationDegrees = (rotationDegrees + 90) % 360;
        pageCache.evictAll();
        notifyDataSetChanged();
    }

    public int getRotationDegrees() {
        return rotationDegrees;
    }

    public void setNightMode(boolean enabled) {
        if (this.nightMode == enabled) {
            return;
        }
        this.nightMode = enabled;
        notifyDataSetChanged();
    }

    public boolean isNightMode() {
        return nightMode;
    }

    public void setHorizontalMode(boolean horizontal) {
        if (this.horizontalMode == horizontal) {
            return;
        }
        this.horizontalMode = horizontal;
        notifyDataSetChanged();
    }

    public boolean isHorizontalMode() {
        return horizontalMode;
    }

    @NonNull
    @Override
    public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_pdf_page, parent, false);
        return new PageViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
        holder.boundPosition = position;
        holder.pageImage.setColorFilter(nightMode ? NIGHT_INVERT_FILTER : null);

        ViewGroup.LayoutParams cardParams = holder.itemView.getLayoutParams();
        if (cardParams != null) {
            cardParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
            cardParams.height = horizontalMode
                    ? ViewGroup.LayoutParams.MATCH_PARENT
                    : ViewGroup.LayoutParams.WRAP_CONTENT;
            holder.itemView.setLayoutParams(cardParams);
        }

        Bitmap cached = pageCache.get(position);
        if (cached != null && !cached.isRecycled()) {
            applyBitmap(holder, cached);
            return;
        }

        int placeholderHeight = Math.round(displayWidthPx * 1.35f);
        ViewGroup.LayoutParams params = holder.pageImage.getLayoutParams();
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = horizontalMode ? ViewGroup.LayoutParams.MATCH_PARENT : placeholderHeight;
        holder.pageImage.setLayoutParams(params);
        holder.pageImage.setImageBitmap(null);

        final int requestedRotation = rotationDegrees;
        executor.execute(() -> {
            if (released || holder.boundPosition != position) {
                return;
            }
            Bitmap rendered = renderPage(position);
            if (rendered == null) {
                return;
            }
            mainHandler.post(() -> {
                if (released || requestedRotation != rotationDegrees) {
                    return;
                }
                pageCache.put(position, rendered);
                if (holder.boundPosition == position) {
                    applyBitmap(holder, rendered);
                }
            });
        });
    }

    private void applyBitmap(PageViewHolder holder, Bitmap bitmap) {
        ViewGroup.LayoutParams params = holder.pageImage.getLayoutParams();
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = horizontalMode
                ? ViewGroup.LayoutParams.MATCH_PARENT
                : ViewGroup.LayoutParams.WRAP_CONTENT;
        holder.pageImage.setLayoutParams(params);
        holder.pageImage.setImageBitmap(bitmap);
    }

    private Bitmap renderPage(int index) {
        synchronized (renderLock) {
            if (released) {
                return null;
            }
            try (PdfRenderer.Page page = renderer.openPage(index)) {
                int pageWidth = Math.max(1, page.getWidth());
                int pageHeight = Math.max(1, page.getHeight());
                int targetHeight = Math.max(1, Math.round(renderWidthPx * ((float) pageHeight / pageWidth)));

                Bitmap bitmap = Bitmap.createBitmap(renderWidthPx, targetHeight, Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

                if (rotationDegrees != 0) {
                    Matrix matrix = new Matrix();
                    matrix.postRotate(rotationDegrees);
                    Bitmap rotated = Bitmap.createBitmap(
                            bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true
                    );
                    if (rotated != bitmap) {
                        bitmap.recycle();
                    }
                    return rotated;
                }
                return bitmap;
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
            pageCache.evictAll();
        }
    }

    static class PageViewHolder extends RecyclerView.ViewHolder {
        final ImageView pageImage;
        int boundPosition = RecyclerView.NO_POSITION;

        PageViewHolder(@NonNull View itemView) {
            super(itemView);
            pageImage = itemView.findViewById(R.id.pageImage);
        }
    }
}
