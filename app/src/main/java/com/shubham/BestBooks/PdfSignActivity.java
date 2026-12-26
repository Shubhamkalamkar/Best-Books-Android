package com.shubham.BestBooks;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.shubham.BestBooks.databinding.ActivityPdfSignBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.SignaturePadView;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.PdfToolsHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PdfSignActivity extends AppCompatActivity {

    public static final String EXTRA_SOURCE_URI = "source_uri";
    private static final String SAVED_SIG_FILE = "saved_signature.png";

    private ActivityPdfSignBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Uri sourceUri;
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private int currentPageIdx = 0;
    private int totalPages = 0;

    private Bitmap currentSignatureBitmap;
    private boolean includeDateStamp = false;
    private float dragDownX;
    private float dragDownY;

    private final ActivityResultLauncher<String> saveSignedLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onSaveUriChosen);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityPdfSignBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.bottomSignBar);

        String raw = getIntent().getStringExtra(EXTRA_SOURCE_URI);
        sourceUri = (raw != null && !raw.isEmpty()) ? Uri.parse(raw) : null;
        if (sourceUri == null) {
            finish();
            return;
        }

        setupControls();
        openPdf();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupControls() {
        binding.btnDrawSign.setOnClickListener(v -> showDrawSignatureDialog());
        binding.btnUseSaved.setOnClickListener(v -> loadSavedSignature());
        binding.btnToggleDate.setOnClickListener(v -> toggleDateStamp());

        binding.btnPrevPage.setOnClickListener(v -> {
            if (currentPageIdx > 0) {
                currentPageIdx--;
                renderPreviewPage();
            }
        });
        binding.btnNextPage.setOnClickListener(v -> {
            if (currentPageIdx < totalPages - 1) {
                currentPageIdx++;
                renderPreviewPage();
            }
        });

        binding.sigSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateSignatureBoxSize(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        binding.draggableSigBox.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragDownX = v.getX() - event.getRawX();
                    dragDownY = v.getY() - event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float maxX = Math.max(0f, binding.pageStage.getWidth() - v.getWidth());
                    float maxY = Math.max(0f, binding.pageStage.getHeight() - v.getHeight());
                    float nextX = Math.max(0f, Math.min(maxX, event.getRawX() + dragDownX));
                    float nextY = Math.max(0f, Math.min(maxY, event.getRawY() + dragDownY));
                    v.setX(nextX);
                    v.setY(nextY);
                    return true;
                default:
                    return false;
            }
        });

        binding.btnSaveSigned.setOnClickListener(v -> {
            if (currentSignatureBitmap == null) {
                Toast.makeText(this, R.string.sign_place_first, Toast.LENGTH_SHORT).show();
                return;
            }
            saveSignedLauncher.launch("Signed_" + System.currentTimeMillis() + ".pdf");
        });
    }

    private void updateSignatureBoxSize(int progress) {
        if (binding.pageStage.getWidth() <= 0 || currentSignatureBitmap == null) {
            return;
        }
        float widthFrac = 0.16f + (progress / 100f) * 0.44f; // 16% to 60% of page width
        int boxW = Math.round(binding.pageStage.getWidth() * widthFrac);
        float aspect = (float) currentSignatureBitmap.getHeight() / Math.max(1, currentSignatureBitmap.getWidth());
        int imgH = Math.max(40, Math.round(boxW * aspect));

        ViewGroup.LayoutParams boxLp = binding.draggableSigBox.getLayoutParams();
        boxLp.width = boxW;
        binding.draggableSigBox.setLayoutParams(boxLp);

        ViewGroup.LayoutParams imgLp = binding.signatureOverlay.getLayoutParams();
        imgLp.height = imgH;
        binding.signatureOverlay.setLayoutParams(imgLp);
    }

    private void showDrawSignatureDialog() {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_signature, null);
        SignaturePadView pad = dialogView.findViewById(R.id.signaturePad);
        CheckBox chkRemember = dialogView.findViewById(R.id.chkRememberSig);

        dialogView.findViewById(R.id.btnInkBlack).setOnClickListener(v -> pad.setInkColor(Color.parseColor("#0F172A")));
        dialogView.findViewById(R.id.btnInkBlue).setOnClickListener(v -> pad.setInkColor(Color.parseColor("#1D4ED8")));
        dialogView.findViewById(R.id.btnInkRed).setOnClickListener(v -> pad.setInkColor(Color.parseColor("#DC2626")));
        dialogView.findViewById(R.id.btnClearSig).setOnClickListener(v -> pad.clear());

        new AlertDialog.Builder(this)
                .setTitle(R.string.tool_sign_pdf)
                .setView(dialogView)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    if (!pad.hasSignature()) {
                        Toast.makeText(this, R.string.sign_empty_error, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Bitmap bmp = pad.exportBitmap();
                    if (bmp == null) {
                        return;
                    }
                    if (chkRemember.isChecked()) {
                        persistSignatureBitmap(bmp);
                    }
                    applySignatureToStage(bmp);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void persistSignatureBitmap(Bitmap bmp) {
        executor.execute(() -> {
            File file = new File(getFilesDir(), SAVED_SIG_FILE);
            try (FileOutputStream out = new FileOutputStream(file)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            } catch (IOException ignored) {
            }
        });
    }

    private void loadSavedSignature() {
        File file = new File(getFilesDir(), SAVED_SIG_FILE);
        if (!file.exists()) {
            Toast.makeText(this, R.string.sign_no_saved, Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bmp == null) {
            Toast.makeText(this, R.string.sign_no_saved, Toast.LENGTH_SHORT).show();
            return;
        }
        applySignatureToStage(bmp);
    }

    private void applySignatureToStage(Bitmap bmp) {
        if (currentSignatureBitmap != null && currentSignatureBitmap != bmp && !currentSignatureBitmap.isRecycled()) {
            currentSignatureBitmap.recycle();
        }
        currentSignatureBitmap = bmp;
        binding.signatureOverlay.setImageBitmap(bmp);
        binding.draggableSigBox.setVisibility(View.VISIBLE);
        binding.sizeSliderRow.setVisibility(View.VISIBLE);

        updateSignatureBoxSize(binding.sigSizeSeek.getProgress());
        binding.draggableSigBox.post(() -> {
            float x = Math.max(0f, binding.pageStage.getWidth() - binding.draggableSigBox.getWidth() - 24f);
            float y = Math.max(0f, binding.pageStage.getHeight() - binding.draggableSigBox.getHeight() - 32f);
            binding.draggableSigBox.setX(x);
            binding.draggableSigBox.setY(y);
        });
    }

    private void toggleDateStamp() {
        includeDateStamp = !includeDateStamp;
        if (includeDateStamp) {
            String today = DateFormat.format("dd MMM yyyy", System.currentTimeMillis()).toString();
            binding.dateOverlayText.setText(today);
            binding.dateOverlayText.setVisibility(View.VISIBLE);
        } else {
            binding.dateOverlayText.setVisibility(View.GONE);
        }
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
            binding.pageStage.post(this::renderPreviewPage);
        } catch (Exception e) {
            Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void renderPreviewPage() {
        if (renderer == null || currentPageIdx < 0 || currentPageIdx >= totalPages) {
            return;
        }
        binding.signPageLabel.setText(getString(R.string.page_indicator, currentPageIdx + 1, totalPages));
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
                    View parent = (View) binding.pageStage.getParent();
                    int maxW = Math.max(300, parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight());
                    int maxH = Math.max(300, parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom());
                    int targetW = maxW;
                    int targetH = Math.round(targetW * aspect);
                    if (targetH > maxH) {
                        targetH = maxH;
                        targetW = Math.round(targetH / aspect);
                    }
                    ViewGroup.LayoutParams lp = binding.pageStage.getLayoutParams();
                    lp.width = targetW;
                    lp.height = targetH;
                    binding.pageStage.setLayoutParams(lp);
                    binding.pageBackground.setImageBitmap(finalBmp);
                }
            });
        });
    }

    private void onSaveUriChosen(Uri outputUri) {
        if (outputUri == null || currentSignatureBitmap == null) {
            return;
        }
        float stageW = Math.max(1f, binding.pageStage.getWidth());
        float stageH = Math.max(1f, binding.pageStage.getHeight());

        float leftFrac = (binding.draggableSigBox.getX() + binding.signatureOverlay.getX()) / stageW;
        float topFrac = (binding.draggableSigBox.getY() + binding.signatureOverlay.getY()) / stageH;
        float widthFrac = binding.signatureOverlay.getWidth() / stageW;
        float heightFrac = binding.signatureOverlay.getHeight() / stageH;
        String dateText = includeDateStamp ? binding.dateOverlayText.getText().toString() : null;
        int pageIdx = currentPageIdx;

        binding.progressBar.setVisibility(View.VISIBLE);
        binding.btnSaveSigned.setEnabled(false);

        executor.execute(() -> {
            try {
                int pages = PdfToolsHelper.signPdfAt(
                        getContentResolver(),
                        sourceUri,
                        pageIdx,
                        currentSignatureBitmap,
                        dateText,
                        leftFrac,
                        topFrac,
                        widthFrac,
                        heightFrac,
                        outputUri
                );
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
                        binding.btnSaveSigned.setEnabled(true);
                        Toast.makeText(this, R.string.pdf_create_error, Toast.LENGTH_LONG).show();
                    }
                });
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
        if (currentSignatureBitmap != null && !currentSignatureBitmap.isRecycled()) {
            currentSignatureBitmap.recycle();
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
