package com.shubham.BestBooks;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.shubham.BestBooks.Adapters.PdfPageAdapter;
import com.shubham.BestBooks.Adapters.PdfThumbnailAdapter;
import com.shubham.BestBooks.databinding.ActivityPdfreaderBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentFileCache;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.DocInfoHelper;
import com.shubham.BestBooks.ui.UiInsetsHelper;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PdfReader extends AppCompatActivity {

    public static final String EXTRA_PDF_URI = "uri";

    private ActivityPdfreaderBinding binding;
    private ParcelFileDescriptor fileDescriptor;
    private PdfRenderer pdfRenderer;
    private PdfPageAdapter pageAdapter;
    private LinearLayoutManager layoutManager;
    private PagerSnapHelper snapHelper;

    private RecentPdfStore store;
    private final ExecutorService cacheExecutor = Executors.newSingleThreadExecutor();
    private Uri documentUri;
    private PdfDocumentItem documentMeta;
    private MenuItem starMenuItem;

    private boolean isNightReading = false;
    private boolean isHorizontalPaging = false;
    private boolean isImmersive = false;
    private boolean isScrubbing = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityPdfreaderBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.pdfRecyclerView);
        UiInsetsHelper.applyBottomMarginInsets(binding.readerHud);

        store = new RecentPdfStore(this);
        documentUri = resolveDocumentUri(getIntent());
        if (documentUri == null) {
            showErrorAndFinish();
            return;
        }

        openDocument(documentUri);
    }

    private Uri resolveDocumentUri(Intent intent) {
        if (intent == null) {
            return null;
        }
        if (intent.getData() != null) {
            return intent.getData();
        }
        String raw = intent.getStringExtra(EXTRA_PDF_URI);
        return (raw != null && !raw.isEmpty()) ? Uri.parse(raw) : null;
    }

    private void openDocument(Uri uri) {
        binding.progressBar.setVisibility(View.VISIBLE);
        try {
            fileDescriptor = getContentResolver().openFileDescriptor(uri, "r");
            if (fileDescriptor == null) {
                showErrorAndFinish();
                return;
            }
            pdfRenderer = new PdfRenderer(fileDescriptor);
            int pageCount = pdfRenderer.getPageCount();
            if (pageCount <= 0) {
                showErrorAndFinish();
                return;
            }

            final PdfDocumentItem initialMeta = RecentPdfStore.queryFileMeta(getContentResolver(), uri, pageCount);
            documentMeta = initialMeta;

            ActionBar actionBar = getSupportActionBar();
            if (actionBar != null) {
                actionBar.setTitle(documentMeta.getName());
                actionBar.setSubtitle(getString(R.string.pages_count, pageCount));
            }

            DisplayMetrics metrics = getResources().getDisplayMetrics();
            int baseWidth = metrics.widthPixels - Math.round(20 * metrics.density);

            layoutManager = new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false);
            pageAdapter = new PdfPageAdapter(pdfRenderer, baseWidth);

            binding.pdfRecyclerView.setLayoutManager(layoutManager);
            binding.pdfRecyclerView.setAdapter(pageAdapter);
            binding.pdfRecyclerView.setOnSingleTapListener(this::toggleImmersiveMode);
            binding.pdfRecyclerView.setOnZoomChangedListener(this::updateZoomBadge);
            binding.pdfRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (!isScrubbing) {
                        updatePageIndicator();
                    }
                }
            });

            setupHudControls(pageCount);

            int savedPage = store.getLastPage(uri.toString());
            if (savedPage > 0 && savedPage < pageCount) {
                layoutManager.scrollToPositionWithOffset(savedPage, 0);
            }

            binding.progressBar.setVisibility(View.GONE);
            binding.readerHud.setVisibility(View.VISIBLE);
            updateZoomBadge(1.0f);
            updatePageIndicator();

            // Persist or cache external URIs in background so Recents & Sign work later
            cacheExecutor.execute(() -> {
                Uri persistentUri = RecentFileCache.resolvePersistentUri(
                        getApplicationContext(), uri, initialMeta.getName()
                );
                PdfDocumentItem persistedMeta = initialMeta.withUri(persistentUri.toString());
                store.saveOrUpdate(persistedMeta);
                int cachedLastPage = store.getLastPage(persistentUri.toString());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    documentUri = persistentUri;
                    documentMeta = persistedMeta;
                    if (cachedLastPage > 0 && cachedLastPage < pageCount
                            && layoutManager != null && layoutManager.findFirstVisibleItemPosition() == 0) {
                        layoutManager.scrollToPositionWithOffset(cachedLastPage, 0);
                        updatePageIndicator();
                    }
                    syncStarIcon();
                });
            });
        } catch (SecurityException | IOException | IllegalArgumentException e) {
            store.remove(uri.toString());
            showErrorAndFinish();
        }
    }

    private void setupHudControls(int pageCount) {
        binding.pageIndicator.setOnClickListener(v -> showJumpToPageDialog());
        binding.zoomBadge.setOnClickListener(v -> binding.pdfRecyclerView.resetZoom());

        binding.pageScrubber.setMax(Math.max(0, pageCount - 1));
        binding.pageScrubber.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && pdfRenderer != null) {
                    binding.pageIndicator.setText(getString(R.string.page_indicator, progress + 1, pageCount));
                    layoutManager.scrollToPositionWithOffset(progress, 0);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                isScrubbing = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                isScrubbing = false;
                updatePageIndicator();
            }
        });

        binding.btnHudPages.setOnClickListener(v -> showPageGridSheet());
        binding.btnHudRotate.setOnClickListener(v -> {
            if (pageAdapter != null) {
                pageAdapter.rotateClockwise();
            }
        });
        binding.btnHudPaging.setOnClickListener(v -> toggleScrollDirection());
        binding.btnHudNight.setOnClickListener(v -> toggleNightMode());
    }

    private void toggleImmersiveMode() {
        isImmersive = !isImmersive;
        if (isImmersive) {
            binding.appBarLayout.animate()
                    .translationY(-binding.appBarLayout.getHeight())
                    .alpha(0f)
                    .setDuration(180)
                    .start();
            binding.readerHud.animate()
                    .translationY(binding.readerHud.getHeight() + 64f)
                    .alpha(0f)
                    .setDuration(180)
                    .start();
        } else {
            binding.appBarLayout.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .start();
            binding.readerHud.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .start();
        }
    }

    private void toggleScrollDirection() {
        if (pageAdapter == null || layoutManager == null) {
            return;
        }
        int currentPos = Math.max(0, layoutManager.findFirstVisibleItemPosition());
        isHorizontalPaging = !isHorizontalPaging;
        binding.pdfRecyclerView.resetZoom();

        if (isHorizontalPaging) {
            layoutManager.setOrientation(LinearLayoutManager.HORIZONTAL);
            if (snapHelper == null) {
                snapHelper = new PagerSnapHelper();
            }
            snapHelper.attachToRecyclerView(binding.pdfRecyclerView);
            binding.btnHudPaging.setText(R.string.hud_scroll);
        } else {
            if (snapHelper != null) {
                snapHelper.attachToRecyclerView(null);
            }
            layoutManager.setOrientation(LinearLayoutManager.VERTICAL);
            binding.btnHudPaging.setText(R.string.hud_paging);
        }

        pageAdapter.setHorizontalMode(isHorizontalPaging);
        layoutManager.scrollToPositionWithOffset(currentPos, 0);
        styleHudToggleButton(binding.btnHudPaging, isHorizontalPaging);
    }

    private void toggleNightMode() {
        if (pageAdapter == null) {
            return;
        }
        isNightReading = !isNightReading;
        pageAdapter.setNightMode(isNightReading);
        int bgColor = isNightReading
                ? Color.parseColor("#090D16")
                : ContextCompat.getColor(this, R.color.reader_canvas);
        binding.readerRoot.setBackgroundColor(bgColor);
        styleHudToggleButton(binding.btnHudNight, isNightReading);
    }

    private void styleHudToggleButton(com.google.android.material.button.MaterialButton button, boolean active) {
        int color = ContextCompat.getColor(this, active ? R.color.brand_primary : R.color.text_primary);
        button.setTextColor(color);
        button.setIconTint(ColorStateList.valueOf(color));
    }

    private void showPageGridSheet() {
        if (pdfRenderer == null) {
            return;
        }
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        int pad = Math.round(14 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView header = new TextView(this);
        header.setText(getString(R.string.page_grid_title, pdfRenderer.getPageCount()));
        header.setTextSize(17f);
        header.setTypeface(null, android.graphics.Typeface.BOLD);
        header.setPadding(pad / 2, 0, pad / 2, pad / 2);

        RecyclerView grid = new RecyclerView(this);
        grid.setLayoutManager(new GridLayoutManager(this, 3));
        PdfThumbnailAdapter thumbAdapter = new PdfThumbnailAdapter(pdfRenderer, pageIndex -> {
            layoutManager.scrollToPositionWithOffset(pageIndex, 0);
            updatePageIndicator();
            sheet.dismiss();
        });
        grid.setAdapter(thumbAdapter);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.round(420 * getResources().getDisplayMetrics().density)
        );
        grid.setLayoutParams(gridLp);

        root.addView(header);
        root.addView(grid);
        sheet.setContentView(root);
        sheet.setOnDismissListener(d -> thumbAdapter.release());
        sheet.show();
    }

    private void updateZoomBadge(float scale) {
        int percent = Math.round(scale * 100f);
        binding.zoomBadge.setText(getString(R.string.zoom_percent, percent));
    }

    private void updatePageIndicator() {
        if (pdfRenderer == null || layoutManager == null) {
            return;
        }
        int total = pdfRenderer.getPageCount();
        int first = layoutManager.findFirstVisibleItemPosition();
        int current = (first >= 0) ? (first + 1) : 1;
        binding.pageIndicator.setText(getString(R.string.page_indicator, current, total));
        binding.pageScrubber.setProgress(Math.max(0, current - 1));
    }

    private void showJumpToPageDialog() {
        if (pdfRenderer == null || layoutManager == null) {
            return;
        }
        final int total = pdfRenderer.getPageCount();
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint(getString(R.string.jump_page_hint, total));
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new AlertDialog.Builder(this)
                .setTitle(R.string.jump_to_page)
                .setView(input)
                .setPositiveButton(R.string.go, (dialog, which) -> {
                    String raw = input.getText().toString().trim();
                    try {
                        int pageNum = Integer.parseInt(raw);
                        if (pageNum >= 1 && pageNum <= total) {
                            layoutManager.scrollToPositionWithOffset(pageNum - 1, 0);
                            updatePageIndicator();
                        } else {
                            Toast.makeText(this, getString(R.string.invalid_page, total), Toast.LENGTH_SHORT).show();
                        }
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, getString(R.string.invalid_page, total), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showErrorAndFinish() {
        binding.progressBar.setVisibility(View.GONE);
        Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_pdf_reader, menu);
        starMenuItem = menu.findItem(R.id.action_star_doc);
        UiInsetsHelper.tintToolbarIconsWhite(binding.toolbar);
        syncStarIcon();
        return true;
    }

    private void syncStarIcon() {
        if (starMenuItem == null || documentUri == null) {
            return;
        }
        boolean starred = store.isStarred(documentUri.toString());
        starMenuItem.setIcon(starred ? R.drawable.ic_star_filled : R.drawable.ic_star_outline);
        if (!starred && starMenuItem.getIcon() != null) {
            starMenuItem.getIcon().setTint(Color.WHITE);
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_star_doc) {
            if (documentUri != null) {
                store.toggleStarred(documentUri.toString());
                syncStarIcon();
            }
            return true;
        } else if (id == R.id.action_sign_pdf) {
            if (documentUri != null) {
                Intent signIntent = new Intent(this, PdfSignActivity.class);
                signIntent.putExtra(PdfSignActivity.EXTRA_SOURCE_URI, documentUri.toString());
                startActivity(signIntent);
            }
            return true;
        } else if (id == R.id.action_print_pdf) {
            printPdf();
            return true;
        } else if (id == R.id.action_share_pdf) {
            sharePdf();
            return true;
        } else if (id == R.id.action_doc_info) {
            showDocumentInfo();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void printPdf() {
        if (documentUri == null || documentMeta == null) {
            return;
        }
        PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
        if (printManager == null) {
            Toast.makeText(this, R.string.print_error, Toast.LENGTH_SHORT).show();
            return;
        }
        String jobName = documentMeta.getName();
        PrintDocumentAdapter adapter = new PrintDocumentAdapter() {
            @Override
            public void onLayout(
                    PrintAttributes oldAttributes,
                    PrintAttributes newAttributes,
                    CancellationSignal cancellationSignal,
                    LayoutResultCallback callback,
                    Bundle extras
            ) {
                if (cancellationSignal.isCanceled()) {
                    callback.onLayoutCancelled();
                    return;
                }
                PrintDocumentInfo info = new PrintDocumentInfo.Builder(jobName)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(documentMeta.getPageCount())
                        .build();
                callback.onLayoutFinished(info, true);
            }

            @Override
            public void onWrite(
                    PageRange[] pages,
                    ParcelFileDescriptor destination,
                    CancellationSignal cancellationSignal,
                    WriteResultCallback callback
            ) {
                try (InputStream in = getContentResolver().openInputStream(documentUri);
                     OutputStream out = new FileOutputStream(destination.getFileDescriptor())) {
                    if (in == null) {
                        callback.onWriteFailed(getString(R.string.print_error));
                        return;
                    }
                    byte[] buf = new byte[8192];
                    int read;
                    while ((read = in.read(buf)) > 0) {
                        if (cancellationSignal.isCanceled()) {
                            callback.onWriteCancelled();
                            return;
                        }
                        out.write(buf, 0, read);
                    }
                    callback.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                } catch (Exception e) {
                    callback.onWriteFailed(e.getMessage());
                }
            }
        };
        printManager.print(jobName, adapter, new PrintAttributes.Builder().build());
    }

    private void sharePdf() {
        if (documentUri == null) {
            return;
        }
        try {
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("application/pdf");
            shareIntent.putExtra(Intent.EXTRA_STREAM, documentUri);
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_chooser_title)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.share_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void showDocumentInfo() {
        if (documentMeta == null) {
            return;
        }
        String detail = getString(R.string.pages_count, documentMeta.getPageCount());
        DocInfoHelper.show(this, documentMeta, detail, this::sharePdf);
    }

    @Override
    public boolean onSupportNavigateUp() {
        getOnBackPressedDispatcher().onBackPressed();
        return true;
    }

    @Override
    protected void onPause() {
        if (documentUri != null && layoutManager != null) {
            int pos = layoutManager.findFirstVisibleItemPosition();
            if (pos >= 0) {
                store.updateLastPage(documentUri.toString(), pos);
            }
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (pageAdapter != null) {
            pageAdapter.release();
        }
        if (pdfRenderer != null) {
            try {
                pdfRenderer.close();
            } catch (Exception ignored) {
            }
        }
        if (fileDescriptor != null) {
            try {
                fileDescriptor.close();
            } catch (IOException ignored) {
            }
        }
        cacheExecutor.shutdown();
        super.onDestroy();
    }
}
