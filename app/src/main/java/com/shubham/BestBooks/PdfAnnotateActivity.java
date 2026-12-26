package com.shubham.BestBooks;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;

import com.shubham.BestBooks.databinding.ActivityPdfAnnotateBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.PdfToolsHelper;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PdfAnnotateActivity extends AppCompatActivity {

    public static final String EXTRA_SOURCE_URI = "source_uri";

    private ActivityPdfAnnotateBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Uri sourceUri;
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private int currentPageIdx = 0;
    private int totalPages = 0;
    private Bitmap pendingOverlay;

    private final ActivityResultLauncher<String> saveAnnotatedLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onSaveUriChosen);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityPdfAnnotateBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.bottomToolsBar);

        String raw = getIntent().getStringExtra(EXTRA_SOURCE_URI);
        sourceUri = (raw != null && !raw.isEmpty()) ? Uri.parse(raw) : null;
        if (sourceUri == null) {
            finish();
            return;
        }

        // Default Red pen
        selectPen(Color.parseColor("#DC2626"), 6f);

        binding.btnPenRed.setOnClickListener(v -> selectPen(Color.parseColor("#DC2626"), 6f));
        binding.btnPenBlue.setOnClickListener(v -> selectPen(Color.parseColor("#2563EB"), 6f));
        binding.btnHighlight.setOnClickListener(v -> selectPen(Color.argb(115, 250, 204, 21), 28f));
        binding.btnClearDraw.setOnClickListener(v -> binding.annotatePad.clear());

        binding.btnPrevPage.setOnClickListener(v -> {
            if (currentPageIdx > 0) {
                currentPageIdx--;
                binding.annotatePad.clear();
                renderPreviewPage();
            }
        });
        binding.btnNextPage.setOnClickListener(v -> {
            if (currentPageIdx < totalPages - 1) {
                currentPageIdx++;
                binding.annotatePad.clear();
                renderPreviewPage();
            }
        });

        binding.btnSaveAnnotated.setOnClickListener(v -> {
            if (!binding.annotatePad.hasSignature()) {
                Toast.makeText(this, R.string.annotate_empty_error, Toast.LENGTH_SHORT).show();
                return;
            }
            Bitmap bmp = binding.annotatePad.exportBitmap();
            if (bmp == null) {
                Toast.makeText(this, R.string.annotate_empty_error, Toast.LENGTH_SHORT).show();
                return;
            }
            pendingOverlay = bmp;
            saveAnnotatedLauncher.launch("Annotated_" + System.currentTimeMillis() + ".pdf");
        });

        openPdf();
    }

    private void selectPen(int color, float widthPx) {
        binding.annotatePad.setInkColor(color);
        binding.annotatePad.setStrokeWidth(widthPx);
    }

    private void openPdf() {
        try {
            pfd = getContentResolver().openFileDescriptor(sourceUri, "r");
            if (pfd == null) {
                throw new IOException("Cannot open PDF");
            }
            renderer = new PdfRenderer(pfd);
            totalPages = renderer.getPageCount();
            if (totalPages <= 0) {
                throw new IOException("Empty PDF");
            }
            binding.canvasContainer.post(this::renderPreviewPage);
        } catch (Exception e) {
            Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void renderPreviewPage() {
        if (renderer == null || currentPageIdx < 0 || currentPageIdx >= totalPages) {
            return;
        }
        binding.annotatePageLabel.setText(getString(R.string.page_indicator, currentPageIdx + 1, totalPages));
        binding.btnPrevPage.setEnabled(currentPageIdx > 0);
        binding.btnNextPage.setEnabled(currentPageIdx < totalPages - 1);

        binding.progressBar.setVisibility(View.VISIBLE);
        final int idx = currentPageIdx;
        executor.execute(() -> {
            Bitmap bmp = null;
            int pageW = 1;
            int pageH = 1;
            synchronized (this) {
                try (PdfRenderer.Page page = renderer.openPage(idx)) {
                    pageW = Math.max(1, page.getWidth());
                    pageH = Math.max(1, page.getHeight());
                    int renderW = 900;
                    int renderH = Math.max(1, Math.round(renderW * ((float) pageH / pageW)));
                    bmp = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(Color.WHITE);
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } catch (Throwable ignored) {
                }
            }
            final Bitmap finalBmp = bmp;
            final float aspect = (float) pageH / pageW;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                binding.progressBar.setVisibility(View.GONE);
                if (finalBmp != null) {
                    View parent = (View) binding.canvasContainer.getParent();
                    int maxW = Math.max(300, parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight());
                    int maxH = Math.max(300, parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom());
                    int targetW = maxW;
                    int targetH = Math.round(targetW * aspect);
                    if (targetH > maxH) {
                        targetH = maxH;
                        targetW = Math.round(targetH / aspect);
                    }
                    ViewGroup.LayoutParams lp = binding.canvasContainer.getLayoutParams();
                    lp.width = targetW;
                    lp.height = targetH;
                    binding.canvasContainer.setLayoutParams(lp);
                    binding.pageBackground.setImageBitmap(finalBmp);
                }
            });
        });
    }

    private void onSaveUriChosen(Uri outputUri) {
        if (outputUri == null || pendingOverlay == null) {
            if (pendingOverlay != null) {
                pendingOverlay.recycle();
                pendingOverlay = null;
            }
            return;
        }
        final Bitmap overlay = pendingOverlay;
        pendingOverlay = null;
        final int targetIdx = currentPageIdx;

        binding.progressBar.setVisibility(View.VISIBLE);
        binding.btnSaveAnnotated.setEnabled(false);

        executor.execute(() -> {
            try {
                int pages = PdfToolsHelper.annotatePdfPage(getContentResolver(), sourceUri, targetIdx, overlay, outputUri);
                try {
                    getContentResolver().takePersistableUriPermission(outputUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                }
                PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), outputUri, pages);
                new RecentPdfStore(this).saveOrUpdate(meta);

                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    binding.progressBar.setVisibility(View.GONE);
                    Toast.makeText(this, R.string.pdf_created_success, Toast.LENGTH_SHORT).show();
                    Intent intent = new Intent(this, PdfReader.class);
                    intent.putExtra(PdfReader.EXTRA_PDF_URI, outputUri.toString());
                    startActivity(intent);
                    finish();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isFinishing()) {
                        binding.progressBar.setVisibility(View.GONE);
                        binding.btnSaveAnnotated.setEnabled(true);
                        Toast.makeText(this, R.string.pdf_create_error, Toast.LENGTH_LONG).show();
                    }
                });
            } finally {
                overlay.recycle();
            }
        });
    }

    @Override
    public boolean onSupportNavigateUp() {
        getOnBackPressedDispatcher().onBackPressed();
        return true;
    }

    @Override
    protected void onDestroy() {
        if (pendingOverlay != null) {
            pendingOverlay.recycle();
        }
        executor.shutdownNow();
        if (renderer != null) {
            try {
                renderer.close();
            } catch (Exception ignored) {
            }
        }
        if (pfd != null) {
            try {
                pfd.close();
            } catch (IOException ignored) {
            }
        }
        super.onDestroy();
    }
}
