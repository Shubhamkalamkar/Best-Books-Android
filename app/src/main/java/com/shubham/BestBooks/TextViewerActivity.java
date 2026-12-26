package com.shubham.BestBooks;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;

import com.shubham.BestBooks.databinding.ActivityTextViewerBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentFileCache;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.DocInfoHelper;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.PdfToolsHelper;
import com.shubham.BestBooks.utils.TextFormatHelper;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TextViewerActivity extends AppCompatActivity {

    public static final String EXTRA_TEXT_URI = "text_uri";
    private static final int MAX_PREVIEW_CHARS = 350_000;

    private ActivityTextViewerBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private RecentPdfStore store;
    private Uri documentUri;
    private PdfDocumentItem documentMeta;
    private String rawText = "";
    private String formattedText = "";
    private boolean isJson = false;
    private boolean isXml = false;
    private boolean prettyEnabled = true;

    private float fontSizeSp = 14f;
    private MenuItem starMenuItem;
    private MenuItem togglePrettyItem;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean isSpeaking = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityTextViewerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.textScrollView);
        UiInsetsHelper.applyBottomMarginInsets(binding.fontControls);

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

        binding.btnFontIncrease.setOnClickListener(v -> adjustFontSize(2f));
        binding.btnFontDecrease.setOnClickListener(v -> adjustFontSize(-2f));

        loadDocument(documentUri);
    }

    private Uri resolveUri(Intent intent) {
        if (intent == null) {
            return null;
        }
        if (intent.getData() != null) {
            return intent.getData();
        }
        String raw = intent.getStringExtra(EXTRA_TEXT_URI);
        return (raw != null && !raw.isEmpty()) ? Uri.parse(raw) : null;
    }

    private void adjustFontSize(float delta) {
        fontSizeSp = Math.max(10f, Math.min(28f, fontSizeSp + delta));
        binding.textContent.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
    }

    private void loadDocument(Uri uri) {
        binding.progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), uri, 0);
                if (PdfDocumentItem.TYPE_CSV.equals(meta.getDocType())) {
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        Intent spreadsheetIntent = new Intent(this, OfficeViewerActivity.class);
                        spreadsheetIntent.setData(uri);
                        spreadsheetIntent.putExtra(OfficeViewerActivity.EXTRA_DOC_TYPE, PdfDocumentItem.TYPE_CSV);
                        if (getIntent().getClipData() != null) {
                            spreadsheetIntent.setClipData(getIntent().getClipData());
                        }
                        spreadsheetIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(spreadsheetIntent);
                        finish();
                    });
                    return;
                }
                String content = PdfToolsHelper.readTextFile(getContentResolver(), uri, MAX_PREVIEW_CHARS);
                boolean json = TextFormatHelper.isJsonFile(meta.getName(), content);
                boolean xml = !json && TextFormatHelper.isXmlFile(meta.getName(), content);
                String pretty = json
                        ? TextFormatHelper.prettyPrintJson(content)
                        : (xml ? TextFormatHelper.prettyPrintXml(content) : content);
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
                    rawText = content;
                    formattedText = pretty;
                    isJson = json;
                    isXml = xml;
                    documentUri = persistentUri;
                    documentMeta = persistedMeta;

                    if (togglePrettyItem != null) {
                        togglePrettyItem.setVisible(isJson || isXml);
                    }
                    renderCurrentText();
                    syncStarIcon();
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

    private void renderCurrentText() {
        String active = (prettyEnabled && (isJson || isXml)) ? formattedText : rawText;
        boolean isDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;

        CharSequence display;
        if (prettyEnabled && isJson) {
            display = TextFormatHelper.highlightJson(active, isDark);
        } else if (prettyEnabled && isXml) {
            display = TextFormatHelper.highlightXml(active, isDark);
        } else {
            display = active;
        }
        binding.textContent.setText(display);

        ActionBar bar = getSupportActionBar();
        if (bar != null && documentMeta != null) {
            bar.setTitle(documentMeta.getName());
            int lines = active.isEmpty() ? 0 : active.split("\r\n|\r|\n").length;
            int words = active.trim().isEmpty() ? 0 : active.trim().split("\\s+").length;
            String prefix = isJson ? "JSON • " : (isXml ? "XML • " : "");
            bar.setSubtitle(prefix + getString(R.string.text_stats, lines, words));
        }
    }

    private void showErrorAndFinish() {
        binding.progressBar.setVisibility(View.GONE);
        Toast.makeText(this, R.string.text_load_error, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_text_viewer, menu);
        starMenuItem = menu.findItem(R.id.action_star_doc);
        togglePrettyItem = menu.findItem(R.id.action_toggle_pretty);
        if (togglePrettyItem != null) {
            togglePrettyItem.setVisible(isJson || isXml);
        }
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
        } else if (id == R.id.action_toggle_pretty) {
            prettyEnabled = !prettyEnabled;
            renderCurrentText();
            Toast.makeText(this, prettyEnabled ? R.string.format_pretty_on : R.string.format_raw_on, Toast.LENGTH_SHORT).show();
            return true;
        } else if (id == R.id.action_export_pdf) {
            Intent intent = new Intent(this, TextToPdfActivity.class);
            if (documentMeta != null) {
                intent.putExtra(TextToPdfActivity.EXTRA_INIT_TITLE, documentMeta.getName());
            }
            intent.putExtra(TextToPdfActivity.EXTRA_INIT_BODY, prettyEnabled ? formattedText : rawText);
            startActivity(intent);
            return true;
        } else if (id == R.id.action_share_text) {
            shareFile();
            return true;
        } else if (id == R.id.action_doc_info) {
            showInfo();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void toggleSpeak() {
        String active = (prettyEnabled && (isJson || isXml)) ? formattedText : rawText;
        if (!ttsReady || active.isEmpty()) {
            Toast.makeText(this, R.string.tts_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        if (isSpeaking) {
            tts.stop();
            isSpeaking = false;
            Toast.makeText(this, R.string.tts_stopped, Toast.LENGTH_SHORT).show();
        } else {
            String snippet = active.length() > 3800 ? active.substring(0, 3800) : active;
            tts.speak(snippet, TextToSpeech.QUEUE_FLUSH, null, "text_tts");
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
            shareIntent.setType("text/plain");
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
        String active = (prettyEnabled && (isJson || isXml)) ? formattedText : rawText;
        int lines = active.isEmpty() ? 0 : active.split("\r\n|\r|\n").length;
        int words = active.trim().isEmpty() ? 0 : active.trim().split("\\s+").length;
        DocInfoHelper.show(this, documentMeta, getString(R.string.text_stats, lines, words), this::shareFile);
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
        executor.shutdown();
        super.onDestroy();
    }
}
