package com.shubham.BestBooks;

import android.content.Intent;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.shubham.BestBooks.Adapters.RecentPdfAdapter;
import com.shubham.BestBooks.databinding.ActivityMainBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentFileCache;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.PdfToolsHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements RecentPdfAdapter.OnItemActionListener {

    private static final String[] OFFICE_MIME_TYPES = {
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/x-msexcel",
            "application/excel",
            "text/csv",
            "text/comma-separated-values",
            "text/tab-separated-values",
            "application/csv",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
            "application/vnd.ms-powerpoint",
            "application/mspowerpoint",
            "application/powerpoint"
    };

    private static final String[] TEXT_MIME_TYPES = {
            "text/*",
            "application/json",
            "application/ld+json",
            "application/xml",
            "application/xhtml+xml",
            "application/javascript",
            "application/x-yaml",
            "application/sql",
            "application/csv"
    };

    private static final String[] ALL_DOC_MIME_TYPES = {
            "application/pdf",
            "text/*",
            "text/csv",
            "text/comma-separated-values",
            "text/tab-separated-values",
            "application/csv",
            "application/json",
            "application/xml",
            "application/javascript",
            "application/x-yaml",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/x-msexcel",
            "application/excel",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
            "application/vnd.ms-powerpoint",
            "application/mspowerpoint",
            "application/powerpoint"
    };

    private enum TabMode {
        RECENT, STARRED, TOOLS
    }

    private enum SortMode {
        NEWEST, NAME, SIZE
    }

    private ActivityMainBinding binding;
    private RecentPdfStore store;
    private RecentPdfAdapter adapter;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TabMode currentTab = TabMode.RECENT;
    private SortMode sortMode = SortMode.NEWEST;
    private String searchQuery = "";
    private String typeFilter = "ALL"; // ALL, PDF, OFFICE, TEXT

    // Pending tool state
    private List<Uri> pendingImagesForPdf;
    private int pendingImageFilterMode = PdfToolsHelper.FILTER_ORIGINAL;
    private Uri pendingCameraUri;

    private List<Uri> pendingMergeUris;

    private Uri pendingSplitSourceUri;
    private int pendingSplitFromPage = 1;
    private int pendingSplitToPage = 1;

    private Uri pendingWatermarkSourceUri;
    private String pendingWatermarkText;

    private Uri pendingCompressSourceUri;
    private int pendingCompressWidth = 1000;
    private int pendingCompressQuality = 75;

    private final ActivityResultLauncher<String[]> openAnyDocLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onDocumentPicked);

    private final ActivityResultLauncher<String[]> openTextOnlyLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onDocumentPicked);

    private final ActivityResultLauncher<String[]> openPdfOnlyLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onDocumentPicked);

    private final ActivityResultLauncher<String[]> openOfficeOnlyLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onDocumentPicked);

    private final ActivityResultLauncher<Uri> takeCameraScanLauncher =
            registerForActivityResult(new ActivityResultContracts.TakePicture(), this::onCameraPhotoCaptured);

    private final ActivityResultLauncher<String[]> pickImagesLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), this::onImagesPicked);

    private final ActivityResultLauncher<String> createImagesPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onImagesPdfOutputPicked);

    private final ActivityResultLauncher<String[]> pickMergePdfsLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), this::onMergePdfsPicked);

    private final ActivityResultLauncher<String> createMergedPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onMergedPdfOutputPicked);

    private final ActivityResultLauncher<String[]> pickPdfForSplitLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForSplit);

    private final ActivityResultLauncher<String> createSplitPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onSplitPdfOutputPicked);

    private final ActivityResultLauncher<String[]> pickPdfForSignLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForSign);

    private final ActivityResultLauncher<String[]> pickPdfForWatermarkLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForWatermark);

    private final ActivityResultLauncher<String> createWatermarkedPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onWatermarkedPdfOutputPicked);

    private final ActivityResultLauncher<String[]> pickPdfForCompressLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForCompress);

    private final ActivityResultLauncher<String> createCompressedPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onCompressedPdfOutputPicked);

    private final ActivityResultLauncher<String[]> pickPdfForImagesLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForImages);

    private final ActivityResultLauncher<String[]> pickPdfForOrganizeLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForOrganize);

    private final ActivityResultLauncher<String[]> pickPdfForAnnotateLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPdfPickedForAnnotate);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.bottomNav);

        store = new RecentPdfStore(this);
        adapter = new RecentPdfAdapter(this);

        binding.recyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerView.setAdapter(adapter);

        setupSearchAndFilters();
        setupBottomNavigation();
        setupQuickActions();
        setupToolsClickListeners();

        binding.fabOpenPdf.setOnClickListener(v -> launchAnyDocPicker());
        binding.btnOpenEmpty.setOnClickListener(v -> launchAnyDocPicker());

        refreshList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
    }

    private void setupSearchAndFilters() {
        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = (s == null) ? "" : s.toString().trim().toLowerCase(Locale.US);
                binding.btnClearSearch.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                refreshList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        binding.btnClearSearch.setOnClickListener(v -> binding.searchInput.setText(""));

        binding.filterChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.contains(R.id.chipPdf)) {
                typeFilter = PdfDocumentItem.TYPE_PDF;
            } else if (checkedIds.contains(R.id.chipOffice)) {
                typeFilter = "OFFICE";
            } else if (checkedIds.contains(R.id.chipText)) {
                typeFilter = PdfDocumentItem.TYPE_TEXT;
            } else {
                typeFilter = "ALL";
            }
            refreshList();
        });
    }

    private void setupBottomNavigation() {
        binding.bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_recent) {
                switchTab(TabMode.RECENT);
                return true;
            } else if (id == R.id.nav_starred) {
                switchTab(TabMode.STARRED);
                return true;
            } else if (id == R.id.nav_tools) {
                switchTab(TabMode.TOOLS);
                return true;
            }
            return false;
        });
    }

    private void switchTab(TabMode mode) {
        currentTab = mode;
        if (mode == TabMode.TOOLS) {
            binding.filesTabContainer.setVisibility(View.GONE);
            binding.toolsTabContainer.setVisibility(View.VISIBLE);
            binding.fabOpenPdf.setVisibility(View.GONE);
        } else {
            binding.toolsTabContainer.setVisibility(View.GONE);
            binding.filesTabContainer.setVisibility(View.VISIBLE);
            boolean isRecent = (mode == TabMode.RECENT);
            binding.quickActionStrip.setVisibility(isRecent ? View.VISIBLE : View.GONE);
            binding.filterChipGroup.setVisibility(isRecent ? View.VISIBLE : View.GONE);
            binding.sectionTitle.setText(mode == TabMode.STARRED
                    ? R.string.starred_documents
                    : R.string.recent_documents);
            refreshList();
        }
    }

    private void setupQuickActions() {
        binding.qaOpenPdf.setOnClickListener(v -> openPdfOnlyLauncher.launch(new String[]{"application/pdf"}));
        binding.qaImgToPdf.setOnClickListener(v -> pickImagesLauncher.launch(new String[]{"image/*"}));
        binding.qaMergePdf.setOnClickListener(v -> pickMergePdfsLauncher.launch(new String[]{"application/pdf"}));
        binding.qaSignPdf.setOnClickListener(v -> pickPdfForSignLauncher.launch(new String[]{"application/pdf"}));
    }

    private void setupToolsClickListeners() {
        binding.toolCameraScan.setOnClickListener(v -> launchCameraScan());
        binding.toolOpenOffice.setOnClickListener(v -> openOfficeOnlyLauncher.launch(OFFICE_MIME_TYPES));
        binding.toolOrganizePdf.setOnClickListener(v ->
                pickPdfForOrganizeLauncher.launch(new String[]{"application/pdf"}));
        binding.toolAnnotatePdf.setOnClickListener(v ->
                pickPdfForAnnotateLauncher.launch(new String[]{"application/pdf"}));
        binding.toolMergePdf.setOnClickListener(v ->
                pickMergePdfsLauncher.launch(new String[]{"application/pdf"}));
        binding.toolSplitPdf.setOnClickListener(v ->
                pickPdfForSplitLauncher.launch(new String[]{"application/pdf"}));
        binding.toolSignPdf.setOnClickListener(v ->
                pickPdfForSignLauncher.launch(new String[]{"application/pdf"}));
        binding.toolWatermarkPdf.setOnClickListener(v ->
                pickPdfForWatermarkLauncher.launch(new String[]{"application/pdf"}));
        binding.toolCompressPdf.setOnClickListener(v ->
                pickPdfForCompressLauncher.launch(new String[]{"application/pdf"}));
        binding.toolPdfToImages.setOnClickListener(v ->
                pickPdfForImagesLauncher.launch(new String[]{"application/pdf"}));
        binding.toolImagesToPdf.setOnClickListener(v ->
                pickImagesLauncher.launch(new String[]{"image/*"}));
        binding.toolTextToPdf.setOnClickListener(v ->
                startActivity(new Intent(this, TextToPdfActivity.class)));
        binding.toolOpenText.setOnClickListener(v ->
                openTextOnlyLauncher.launch(TEXT_MIME_TYPES));
        binding.toolOpenPdf.setOnClickListener(v ->
                openPdfOnlyLauncher.launch(new String[]{"application/pdf"}));
    }

    private void launchAnyDocPicker() {
        openAnyDocLauncher.launch(ALL_DOC_MIME_TYPES);
    }

    private void onDocumentPicked(Uri uri) {
        if (uri == null) {
            return;
        }
        executor.execute(() -> {
            PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), uri, 0);
            Uri persistentUri = RecentFileCache.resolvePersistentUri(
                    getApplicationContext(), uri, meta.getName()
            );
            PdfDocumentItem persistedMeta = meta.withUri(persistentUri.toString());
            store.saveOrUpdate(persistedMeta);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                openDocumentByType(persistentUri, persistedMeta.getDocType());
            });
        });
    }

    private void openDocumentByType(Uri uri, String docType) {
        if (PdfDocumentItem.TYPE_TEXT.equals(docType)) {
            Intent intent = new Intent(this, TextViewerActivity.class);
            intent.putExtra(TextViewerActivity.EXTRA_TEXT_URI, uri.toString());
            startActivity(intent);
        } else if (PdfDocumentItem.TYPE_DOCX.equals(docType)
                || PdfDocumentItem.TYPE_XLSX.equals(docType)
                || PdfDocumentItem.TYPE_PPTX.equals(docType)
                || PdfDocumentItem.TYPE_CSV.equals(docType)) {
            Intent intent = new Intent(this, OfficeViewerActivity.class);
            intent.putExtra(OfficeViewerActivity.EXTRA_OFFICE_URI, uri.toString());
            intent.putExtra(OfficeViewerActivity.EXTRA_DOC_TYPE, docType);
            startActivity(intent);
        } else {
            Intent intent = new Intent(this, PdfReader.class);
            intent.putExtra(PdfReader.EXTRA_PDF_URI, uri.toString());
            startActivity(intent);
        }
    }

    // --- Camera Scan to PDF ---
    private void launchCameraScan() {
        try {
            File scanDir = new File(getCacheDir(), "scans");
            if (!scanDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                scanDir.mkdirs();
            }
            File photoFile = new File(scanDir, "scan_" + System.currentTimeMillis() + ".jpg");
            pendingCameraUri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    photoFile
            );
            takeCameraScanLauncher.launch(pendingCameraUri);
        } catch (Exception e) {
            Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void onCameraPhotoCaptured(boolean success) {
        if (!success || pendingCameraUri == null) {
            pendingCameraUri = null;
            return;
        }
        List<Uri> list = new ArrayList<>();
        list.add(pendingCameraUri);
        pendingCameraUri = null;
        pendingImagesForPdf = list;
        chooseScanFilterAndCreate("Scan_" + System.currentTimeMillis() + ".pdf", true);
    }

    // --- Images to PDF with Scan Filter ---
    private void onImagesPicked(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) {
            return;
        }
        pendingImagesForPdf = new ArrayList<>(uris);
        chooseScanFilterAndCreate("Images_" + System.currentTimeMillis() + ".pdf", false);
    }

    private void chooseScanFilterAndCreate(String defaultFileName, boolean isCameraScan) {
        String[] filters = {
                getString(R.string.scan_filter_original),
                getString(R.string.scan_filter_bw),
                getString(R.string.scan_filter_gray),
                getString(R.string.scan_filter_contrast)
        };
        int defaultChoice = isCameraScan ? 1 : 0;
        pendingImageFilterMode = defaultChoice;

        new AlertDialog.Builder(this)
                .setTitle(R.string.scan_filter_title)
                .setSingleChoiceItems(filters, defaultChoice, (d, which) -> pendingImageFilterMode = which)
                .setPositiveButton(R.string.create, (d, w) -> createImagesPdfLauncher.launch(defaultFileName))
                .setNegativeButton(R.string.cancel, (d, w) -> pendingImagesForPdf = null)
                .show();
    }

    private void onImagesPdfOutputPicked(Uri outputUri) {
        if (outputUri == null || pendingImagesForPdf == null || pendingImagesForPdf.isEmpty()) {
            pendingImagesForPdf = null;
            return;
        }
        final List<Uri> sources = pendingImagesForPdf;
        final int filter = pendingImageFilterMode;
        pendingImagesForPdf = null;
        runPdfTask(() -> PdfToolsHelper.imagesToPdf(getContentResolver(), sources, outputUri, filter), outputUri);
    }

    // --- Organize & Annotate PDF ---
    private void onPdfPickedForOrganize(Uri uri) {
        if (queryPdfPageCount(uri) <= 0) {
            return;
        }
        Intent intent = new Intent(this, PdfOrganizerActivity.class);
        intent.putExtra(PdfOrganizerActivity.EXTRA_SOURCE_URI, uri.toString());
        startActivity(intent);
    }

    private void onPdfPickedForAnnotate(Uri uri) {
        if (queryPdfPageCount(uri) <= 0) {
            return;
        }
        Intent intent = new Intent(this, PdfAnnotateActivity.class);
        intent.putExtra(PdfAnnotateActivity.EXTRA_SOURCE_URI, uri.toString());
        startActivity(intent);
    }

    // --- Merge PDFs ---
    private void onMergePdfsPicked(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) {
            return;
        }
        if (uris.size() < 2) {
            Toast.makeText(this, R.string.merge_min_error, Toast.LENGTH_SHORT).show();
            return;
        }
        pendingMergeUris = new ArrayList<>(uris);
        createMergedPdfLauncher.launch("Merged_" + System.currentTimeMillis() + ".pdf");
    }

    private void onMergedPdfOutputPicked(Uri outputUri) {
        if (outputUri == null || pendingMergeUris == null || pendingMergeUris.size() < 2) {
            pendingMergeUris = null;
            return;
        }
        final List<Uri> sources = pendingMergeUris;
        pendingMergeUris = null;
        runPdfTask(() -> PdfToolsHelper.mergePdfs(getContentResolver(), sources, outputUri), outputUri);
    }

    // --- Split / Extract Pages ---
    private void onPdfPickedForSplit(Uri uri) {
        int totalPages = queryPdfPageCount(uri);
        if (totalPages <= 0) {
            return;
        }
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        EditText fromInput = new EditText(this);
        fromInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        fromInput.setHint(getString(R.string.from_page_hint));
        fromInput.setText("1");

        EditText toInput = new EditText(this);
        toInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        toInput.setHint(getString(R.string.to_page_hint, totalPages));
        toInput.setText(String.valueOf(totalPages));

        container.addView(fromInput);
        container.addView(toInput);

        new AlertDialog.Builder(this)
                .setTitle(R.string.split_pdf_title)
                .setMessage(getString(R.string.split_range_message, totalPages))
                .setView(container)
                .setPositiveButton(R.string.extract, (dialog, which) -> {
                    try {
                        int from = Integer.parseInt(fromInput.getText().toString().trim());
                        int to = Integer.parseInt(toInput.getText().toString().trim());
                        if (from < 1 || to > totalPages || from > to) {
                            Toast.makeText(this, getString(R.string.invalid_page_range, totalPages), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        pendingSplitSourceUri = uri;
                        pendingSplitFromPage = from;
                        pendingSplitToPage = to;
                        createSplitPdfLauncher.launch("Extracted_p" + from + "-" + to + ".pdf");
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, getString(R.string.invalid_page_range, totalPages), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void onSplitPdfOutputPicked(Uri outputUri) {
        if (outputUri == null || pendingSplitSourceUri == null) {
            pendingSplitSourceUri = null;
            return;
        }
        final Uri source = pendingSplitSourceUri;
        final int from = pendingSplitFromPage;
        final int to = pendingSplitToPage;
        pendingSplitSourceUri = null;
        runPdfTask(() -> PdfToolsHelper.extractPdfPages(getContentResolver(), source, from, to, outputUri), outputUri);
    }

    // --- Sign PDF Studio ---
    private void onPdfPickedForSign(Uri uri) {
        if (queryPdfPageCount(uri) <= 0) {
            return;
        }
        Intent intent = new Intent(this, PdfSignActivity.class);
        intent.putExtra(PdfSignActivity.EXTRA_SOURCE_URI, uri.toString());
        startActivity(intent);
    }

    // --- Add Watermark ---
    private void onPdfPickedForWatermark(Uri uri) {
        if (queryPdfPageCount(uri) <= 0) {
            return;
        }
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        EditText input = new EditText(this);
        input.setHint(R.string.watermark_hint);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new AlertDialog.Builder(this)
                .setTitle(R.string.watermark_title)
                .setView(input)
                .setPositiveButton(R.string.create, (dialog, which) -> {
                    String text = input.getText().toString().trim();
                    if (text.isEmpty()) {
                        Toast.makeText(this, R.string.watermark_empty_error, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    pendingWatermarkSourceUri = uri;
                    pendingWatermarkText = text;
                    createWatermarkedPdfLauncher.launch("Watermarked_" + System.currentTimeMillis() + ".pdf");
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void onWatermarkedPdfOutputPicked(Uri outputUri) {
        if (outputUri == null || pendingWatermarkSourceUri == null || pendingWatermarkText == null) {
            pendingWatermarkSourceUri = null;
            pendingWatermarkText = null;
            return;
        }
        final Uri source = pendingWatermarkSourceUri;
        final String text = pendingWatermarkText;
        pendingWatermarkSourceUri = null;
        pendingWatermarkText = null;
        runPdfTask(() -> PdfToolsHelper.addWatermark(getContentResolver(), source, text, outputUri), outputUri);
    }

    // --- Compress PDF ---
    private void onPdfPickedForCompress(Uri uri) {
        if (queryPdfPageCount(uri) <= 0) {
            return;
        }
        String[] options = {
                getString(R.string.compress_high),
                getString(R.string.compress_medium),
                getString(R.string.compress_low)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.compress_title)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        pendingCompressWidth = 1150;
                        pendingCompressQuality = 85;
                    } else if (which == 1) {
                        pendingCompressWidth = 920;
                        pendingCompressQuality = 70;
                    } else {
                        pendingCompressWidth = 720;
                        pendingCompressQuality = 55;
                    }
                    pendingCompressSourceUri = uri;
                    createCompressedPdfLauncher.launch("Compressed_" + System.currentTimeMillis() + ".pdf");
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void onCompressedPdfOutputPicked(Uri outputUri) {
        if (outputUri == null || pendingCompressSourceUri == null) {
            pendingCompressSourceUri = null;
            return;
        }
        final Uri source = pendingCompressSourceUri;
        final int width = pendingCompressWidth;
        final int quality = pendingCompressQuality;
        pendingCompressSourceUri = null;
        runPdfTask(() -> PdfToolsHelper.compressPdf(getContentResolver(), source, width, quality, outputUri), outputUri);
    }

    // --- PDF to Images ---
    private void onPdfPickedForImages(Uri uri) {
        if (queryPdfPageCount(uri) <= 0) {
            return;
        }
        PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), uri, 0);
        binding.busyOverlay.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                int exported = PdfToolsHelper.pdfToImages(this, uri, meta.getName());
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    binding.busyOverlay.setVisibility(View.GONE);
                    Toast.makeText(this, getString(R.string.pdf_to_img_success, exported), Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isFinishing()) {
                        binding.busyOverlay.setVisibility(View.GONE);
                        Toast.makeText(this, R.string.pdf_create_error, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private int queryPdfPageCount(Uri uri) {
        if (uri == null) {
            return 0;
        }
        try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) {
                Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
                return 0;
            }
            try (PdfRenderer renderer = new PdfRenderer(pfd)) {
                int count = renderer.getPageCount();
                if (count <= 0) {
                    Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
                    return 0;
                }
                return count;
            }
        } catch (Exception e) {
            Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
            return 0;
        }
    }

    private interface PdfTask {
        int run() throws Exception;
    }

    private void runPdfTask(PdfTask task, Uri outputUri) {
        binding.busyOverlay.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                int pages = task.run();
                saveAndOpenCreatedPdf(outputUri, pages);
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isFinishing()) {
                        binding.busyOverlay.setVisibility(View.GONE);
                        Toast.makeText(this, R.string.pdf_create_error, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void saveAndOpenCreatedPdf(Uri outputUri, int pages) {
        try {
            getContentResolver().takePersistableUriPermission(
                    outputUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            );
        } catch (SecurityException ignored) {
        }
        PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), outputUri, pages);
        store.saveOrUpdate(meta);

        mainHandler.post(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            binding.busyOverlay.setVisibility(View.GONE);
            Toast.makeText(this, R.string.pdf_created_success, Toast.LENGTH_SHORT).show();
            openDocumentByType(outputUri, PdfDocumentItem.TYPE_PDF);
        });
    }

    private void refreshList() {
        if (currentTab == TabMode.TOOLS) {
            return;
        }
        List<PdfDocumentItem> all = store.getAll();
        List<PdfDocumentItem> filtered = new ArrayList<>();

        for (PdfDocumentItem item : all) {
            if (currentTab == TabMode.STARRED && !item.isStarred()) {
                continue;
            }
            if (currentTab == TabMode.RECENT && !"ALL".equals(typeFilter)) {
                if ("OFFICE".equals(typeFilter)) {
                    if (!item.isOfficeType()) {
                        continue;
                    }
                } else if (!typeFilter.equals(item.getDocType())) {
                    continue;
                }
            }
            if (!searchQuery.isEmpty()
                    && !item.getName().toLowerCase(Locale.US).contains(searchQuery)) {
                continue;
            }
            filtered.add(item);
        }

        if (sortMode == SortMode.NAME) {
            Collections.sort(filtered, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        } else if (sortMode == SortMode.SIZE) {
            Collections.sort(filtered, (a, b) -> Long.compare(b.getSizeBytes(), a.getSizeBytes()));
        }

        adapter.submitList(filtered);

        boolean empty = filtered.isEmpty();
        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.recentHeader.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.fabOpenPdf.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.recentCount.setText(String.valueOf(filtered.size()));

        if (empty) {
            if (!searchQuery.isEmpty()) {
                binding.emptyTitle.setText(R.string.empty_search_title);
                binding.emptySubtitle.setText(R.string.empty_search_subtitle);
                binding.btnOpenEmpty.setVisibility(View.GONE);
            } else if (currentTab == TabMode.STARRED) {
                binding.emptyTitle.setText(R.string.empty_starred_title);
                binding.emptySubtitle.setText(R.string.empty_starred_subtitle);
                binding.btnOpenEmpty.setVisibility(View.GONE);
            } else {
                binding.emptyTitle.setText(R.string.empty_title);
                binding.emptySubtitle.setText(R.string.empty_subtitle);
                binding.btnOpenEmpty.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    public void onOpenDocument(PdfDocumentItem item) {
        try {
            Uri uri = Uri.parse(item.getUri());
            openDocumentByType(uri, item.getDocType());
        } catch (Exception e) {
            Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
            store.remove(item.getUri());
            refreshList();
        }
    }

    @Override
    public void onToggleStar(PdfDocumentItem item) {
        store.toggleStarred(item.getUri());
        refreshList();
    }

    @Override
    public void onRemoveDocument(PdfDocumentItem item) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remove_dialog_title)
                .setMessage(getString(R.string.remove_dialog_message, item.getName()))
                .setPositiveButton(R.string.remove_recent_only, (d, w) -> {
                    store.remove(item.getUri());
                    refreshList();
                })
                .setNeutralButton(R.string.delete_from_device, (d, w) -> deleteDocumentFromDevice(item))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void deleteDocumentFromDevice(PdfDocumentItem item) {
        Uri uri = Uri.parse(item.getUri());
        if (RecentFileCache.isOurCachedUri(this, uri)) {
            store.remove(item.getUri());
            refreshList();
            Toast.makeText(this, R.string.delete_cached_success, Toast.LENGTH_LONG).show();
            return;
        }
        boolean deleted = false;
        try {
            deleted = DocumentsContract.deleteDocument(getContentResolver(), uri);
        } catch (Exception ignored) {
        }
        store.remove(item.getUri());
        refreshList();
        Toast.makeText(
                this,
                deleted ? R.string.delete_device_success : R.string.delete_device_unsupported,
                Toast.LENGTH_LONG
        ).show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        UiInsetsHelper.tintToolbarIconsWhite(binding.toolbar);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_open_pdf) {
            launchAnyDocPicker();
            return true;
        } else if (id == R.id.action_sort) {
            showSortDialog();
            return true;
        } else if (id == R.id.action_clear_recents) {
            confirmClearRecents();
            return true;
        } else if (id == R.id.action_about) {
            showAboutDialog();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showSortDialog() {
        String[] options = {
                getString(R.string.sort_newest),
                getString(R.string.sort_name),
                getString(R.string.sort_size)
        };
        int checked = sortMode == SortMode.NEWEST ? 0 : (sortMode == SortMode.NAME ? 1 : 2);
        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_sort)
                .setSingleChoiceItems(options, checked, (dialog, which) -> {
                    if (which == 0) {
                        sortMode = SortMode.NEWEST;
                    } else if (which == 1) {
                        sortMode = SortMode.NAME;
                    } else {
                        sortMode = SortMode.SIZE;
                    }
                    refreshList();
                    dialog.dismiss();
                })
                .show();
    }

    private void confirmClearRecents() {
        if (store.getAll().isEmpty()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.clear_recents_title)
                .setMessage(R.string.clear_recents_message)
                .setPositiveButton(R.string.clear, (dialog, which) -> {
                    store.clear();
                    refreshList();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showAboutDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.about_title)
                .setMessage(R.string.about_message)
                .setNeutralButton(R.string.view_privacy_policy, (dialog, which) -> showPrivacyPolicyDialog())
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void showPrivacyPolicyDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.privacy_policy_title)
                .setMessage(R.string.privacy_policy_full)
                .setPositiveButton(R.string.close, null)
                .show();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
