package com.shubham.BestBooks;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.speech.tts.TextToSpeech;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebSettings;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.tabs.TabLayout;
import com.shubham.BestBooks.databinding.ActivityOfficeViewerBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentFileCache;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.DocInfoHelper;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.OfficeParserHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class OfficeViewerActivity extends AppCompatActivity {

    public static final String EXTRA_OFFICE_URI = "office_uri";
    public static final String EXTRA_DOC_TYPE = "office_doc_type";

    private ActivityOfficeViewerBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private RecentPdfStore store;
    private Uri documentUri;
    private PdfDocumentItem documentMeta;
    private OfficeParserHelper.OfficeRenderResult renderResult;
    private MenuItem starMenuItem;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean isSpeaking = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityOfficeViewerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.viewerContainer);

        configureWebView();

        store = new RecentPdfStore(this);
        documentUri = resolveUri(getIntent());
        if (documentUri == null) {
            showErrorAndFinish();
            return;
        }

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.getDefault());
                ttsReady = true;
            }
        });

        loadOfficeDocument(documentUri);
    }

    private void configureWebView() {
        WebSettings settings = binding.officeWebView.getSettings();
        // Local pagination JS only; all document text is HTML-escaped and network access is blocked
        settings.setJavaScriptEnabled(true);
        settings.setBlockNetworkLoads(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setLoadsImagesAutomatically(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
    }

    private void loadHtmlInWebView(String html) {
        try {
            File previewFile = new File(getCacheDir(), "office_preview.html");
            try (FileOutputStream out = new FileOutputStream(previewFile)) {
                out.write(html.getBytes(StandardCharsets.UTF_8));
            }
            binding.officeWebView.loadUrl(Uri.fromFile(previewFile).toString());
        } catch (Exception e) {
            binding.officeWebView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
        }
    }

    private Uri resolveUri(Intent intent) {
        if (intent == null) {
            return null;
        }
        if (intent.getData() != null) {
            return intent.getData();
        }
        String raw = intent.getStringExtra(EXTRA_OFFICE_URI);
        return (raw != null && !raw.isEmpty()) ? Uri.parse(raw) : null;
    }

    private void loadOfficeDocument(Uri uri) {
        binding.progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                PdfDocumentItem queriedMeta = RecentPdfStore.queryFileMeta(getContentResolver(), uri, 0);
                String hintType = getIntent().getStringExtra(EXTRA_DOC_TYPE);
                String type = (hintType != null && !hintType.isEmpty()) ? hintType : queriedMeta.getDocType();
                PdfDocumentItem meta = type.equals(queriedMeta.getDocType())
                        ? queriedMeta
                        : new PdfDocumentItem(
                                queriedMeta.getUri(),
                                queriedMeta.getName(),
                                queriedMeta.getSizeBytes(),
                                queriedMeta.getPageCount(),
                                queriedMeta.getLastOpenedMillis(),
                                type,
                                queriedMeta.isStarred(),
                                queriedMeta.getLastPage()
                        );
                final OfficeParserHelper.OfficeRenderResult result;
                if (PdfDocumentItem.TYPE_XLSX.equals(type) || PdfDocumentItem.TYPE_CSV.equals(type)) {
                    result = OfficeParserHelper.renderSpreadsheet(
                            getContentResolver(),
                            uri,
                            meta.getName(),
                            PdfDocumentItem.TYPE_CSV.equals(type)
                    );
                } else if (PdfDocumentItem.TYPE_PPTX.equals(type)) {
                    result = OfficeParserHelper.renderPptx(getContentResolver(), uri);
                } else {
                    result = OfficeParserHelper.renderDocx(getContentResolver(), uri);
                }

                Uri persistentUri = RecentFileCache.resolvePersistentUri(
                        getApplicationContext(), uri, meta.getName()
                );
                PdfDocumentItem persistedMeta = meta.withUri(persistentUri.toString());
                store.saveOrUpdate(persistedMeta);

                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    binding.progressBar.setVisibility(View.GONE);
                    documentUri = persistentUri;
                    documentMeta = persistedMeta;
                    renderResult = result;

                    ActionBar bar = getSupportActionBar();
                    if (bar != null) {
                        bar.setTitle(persistedMeta.getName());
                        bar.setSubtitle(getSubtitleLabel(type, result));
                    }

                    setupSheetTabsIfNeeded(result);
                    loadHtmlInWebView(result.html);
                    syncStarIcon();
                });
            } catch (OfficeParserHelper.LegacyFormatException e) {
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        binding.progressBar.setVisibility(View.GONE);
                        String msgHtml = "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'/>"
                                + "<style>body{font-family:sans-serif;background:#F8FAFC;color:#0F172A;padding:32px;text-align:center;}"
                                + ".card{background:#fff;border-radius:16px;padding:28px;border:1px solid #E2E8F0;max-width:440px;margin:40px auto;}"
                                + "h2{color:#D9383A;margin:0 0 12px;}p{color:#475569;line-height:1.5;font-size:15px;}</style></head>"
                                + "<body><div class='card'><h2>Legacy Office Format</h2>"
                                + "<p>This file uses an older binary format (.ppt / .doc from Office 97–2003).</p>"
                                + "<p>Please save or convert it to <b>.pptx / .docx</b> or <b>PDF</b> to open it offline with full formatting.</p>"
                                + "</div></body></html>";
                        loadHtmlInWebView(msgHtml);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isFinishing()) {
                        store.remove(uri.toString());
                        showErrorAndFinish();
                    }
                });
            }
        });
    }

    private void setupSheetTabsIfNeeded(OfficeParserHelper.OfficeRenderResult result) {
        if (result.sheetNames == null || result.sheetNames.size() <= 1) {
            binding.sheetTabs.setVisibility(View.GONE);
            return;
        }
        binding.sheetTabs.removeAllTabs();
        for (String name : result.sheetNames) {
            binding.sheetTabs.addTab(binding.sheetTabs.newTab().setText(name));
        }
        binding.sheetTabs.setVisibility(View.VISIBLE);
        binding.sheetTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                int idx = tab.getPosition();
                if (idx >= 0 && idx < result.sheetHtmls.size()) {
                    loadHtmlInWebView(result.sheetHtmls.get(idx));
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
    }

    private String getSubtitleLabel(String type, OfficeParserHelper.OfficeRenderResult res) {
        String lowerName = (documentMeta != null && documentMeta.getName() != null)
                ? documentMeta.getName().toLowerCase(Locale.US) : "";
        if (PdfDocumentItem.TYPE_CSV.equals(type)) {
            int rowCount = (res.plainText == null || res.plainText.isEmpty())
                    ? 0
                    : Math.max(0, res.plainText.split("\n").length - 1);
            String label = lowerName.endsWith(".tsv") ? "TSV Spreadsheet" : "CSV Spreadsheet";
            return label + (rowCount > 0 ? (" • " + rowCount + " rows") : "");
        } else if (PdfDocumentItem.TYPE_XLSX.equals(type)) {
            String ext = lowerName.endsWith(".xls") ? ".xls" : ".xlsx";
            return "Excel (" + ext + " • " + Math.max(1, res.itemCount) + " sheets)";
        } else if (PdfDocumentItem.TYPE_PPTX.equals(type)) {
            return "PowerPoint (" + Math.max(1, res.itemCount) + " slides)";
        }
        return "Word Document (.docx)";
    }

    private void showErrorAndFinish() {
        binding.progressBar.setVisibility(View.GONE);
        Toast.makeText(this, R.string.office_load_error, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_office_viewer, menu);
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
        } else if (id == R.id.action_tts) {
            toggleSpeak();
            return true;
        } else if (id == R.id.action_export_pdf) {
            exportFormattedPdfViaPrint();
            return true;
        } else if (id == R.id.action_share_doc) {
            shareFile();
            return true;
        } else if (id == R.id.action_doc_info) {
            showInfo();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void exportFormattedPdfViaPrint() {
        if (documentMeta == null) {
            return;
        }
        PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
        if (printManager == null) {
            Toast.makeText(this, R.string.print_error, Toast.LENGTH_SHORT).show();
            return;
        }
        String jobName = documentMeta.getName();
        PrintDocumentAdapter adapter = binding.officeWebView.createPrintDocumentAdapter(jobName);
        printManager.print(jobName, adapter, new PrintAttributes.Builder().build());
    }

    private void toggleSpeak() {
        String plain = (renderResult != null) ? renderResult.plainText : "";
        if (!ttsReady || plain.isEmpty()) {
            Toast.makeText(this, R.string.tts_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        if (isSpeaking) {
            tts.stop();
            isSpeaking = false;
            Toast.makeText(this, R.string.tts_stopped, Toast.LENGTH_SHORT).show();
        } else {
            String snippet = plain.length() > 3800 ? plain.substring(0, 3800) : plain;
            tts.speak(snippet, TextToSpeech.QUEUE_FLUSH, null, "office_tts");
            isSpeaking = true;
            Toast.makeText(this, R.string.tts_started, Toast.LENGTH_SHORT).show();
        }
    }

    private void shareFile() {
        if (documentUri == null) {
            return;
        }
        try {
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("*/*");
            shareIntent.putExtra(Intent.EXTRA_STREAM, documentUri);
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_chooser_title)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.share_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void showInfo() {
        if (documentMeta == null) {
            return;
        }
        String detail = (renderResult != null)
                ? getSubtitleLabel(documentMeta.getDocType(), renderResult)
                : "";
        DocInfoHelper.show(this, documentMeta, detail, this::shareFile);
    }

    @Override
    public boolean onSupportNavigateUp() {
        getOnBackPressedDispatcher().onBackPressed();
        return true;
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        File previewFile = new File(getCacheDir(), "office_preview.html");
        if (previewFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            previewFile.delete();
        }
        binding.officeWebView.destroy();
        executor.shutdown();
        super.onDestroy();
    }
}
