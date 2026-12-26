package com.shubham.BestBooks;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;

import com.shubham.BestBooks.databinding.ActivityTextToPdfBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.PdfToolsHelper;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TextToPdfActivity extends AppCompatActivity {

    public static final String EXTRA_INIT_TITLE = "init_title";
    public static final String EXTRA_INIT_BODY = "init_body";

    private ActivityTextToPdfBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String> createPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onOutputUriChosen);

    private final ActivityResultLauncher<String> createTxtLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/plain"), this::onTxtOutputUriChosen);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityTextToPdfBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.editorScroll);

        String initTitle = getIntent().getStringExtra(EXTRA_INIT_TITLE);
        String initBody = getIntent().getStringExtra(EXTRA_INIT_BODY);
        if (initTitle != null) {
            binding.inputTitle.setText(initTitle);
        }
        if (initBody != null) {
            binding.inputBody.setText(initBody);
        }

        binding.btnSavePdf.setOnClickListener(v -> {
            if (getBodyText().trim().isEmpty()) {
                Toast.makeText(this, R.string.empty_text_error, Toast.LENGTH_SHORT).show();
                return;
            }
            createPdfLauncher.launch(buildSuggestedFileName(".pdf"));
        });

        binding.btnSaveTxt.setOnClickListener(v -> {
            if (getBodyText().trim().isEmpty()) {
                Toast.makeText(this, R.string.empty_text_error, Toast.LENGTH_SHORT).show();
                return;
            }
            createTxtLauncher.launch(buildSuggestedFileName(".txt"));
        });
    }

    private String buildSuggestedFileName(String ext) {
        String title = getTitleText();
        return title.isEmpty()
                ? "Note_" + System.currentTimeMillis() + ext
                : title.replaceAll("[^a-zA-Z0-9._-]", "_") + ext;
    }

    private String getTitleText() {
        return binding.inputTitle.getText() == null ? "" : binding.inputTitle.getText().toString().trim();
    }

    private String getBodyText() {
        return binding.inputBody.getText() == null ? "" : binding.inputBody.getText().toString();
    }

    private float getSelectedFontSizePt() {
        int checkedId = binding.fontChipGroup.getCheckedChipId();
        if (checkedId == R.id.chipSmall) {
            return 10.5f;
        } else if (checkedId == R.id.chipLarge) {
            return 15f;
        }
        return 12.5f;
    }

    private void onOutputUriChosen(Uri outputUri) {
        if (outputUri == null) {
            return;
        }
        binding.btnSavePdf.setEnabled(false);
        binding.btnSavePdf.setText(R.string.creating_pdf);

        String title = getTitleText();
        String body = getBodyText();
        float fontSize = getSelectedFontSizePt();

        executor.execute(() -> {
            try {
                int pages = PdfToolsHelper.textToPdf(getContentResolver(), title, body, fontSize, outputUri);
                try {
                    getContentResolver().takePersistableUriPermission(
                            outputUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                    );
                } catch (SecurityException ignored) {
                }
                PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), outputUri, pages);
                new RecentPdfStore(this).saveOrUpdate(meta);

                mainHandler.post(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    Toast.makeText(this, R.string.pdf_created_success, Toast.LENGTH_SHORT).show();
                    Intent openIntent = new Intent(this, PdfReader.class);
                    openIntent.putExtra(PdfReader.EXTRA_PDF_URI, outputUri.toString());
                    startActivity(openIntent);
                    finish();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    binding.btnSavePdf.setEnabled(true);
                    binding.btnSavePdf.setText(R.string.save_as_pdf);
                    Toast.makeText(this, R.string.pdf_create_error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void onTxtOutputUriChosen(Uri outputUri) {
        if (outputUri == null) {
            return;
        }
        String title = getTitleText();
        String body = getBodyText();
        String fullContent = title.isEmpty() ? body : (title + "\n\n" + body);

        executor.execute(() -> {
            try {
                try (OutputStream out = getContentResolver().openOutputStream(outputUri)) {
                    if (out == null) {
                        throw new IllegalStateException("No stream");
                    }
                    out.write(fullContent.getBytes(StandardCharsets.UTF_8));
                }
                try {
                    getContentResolver().takePersistableUriPermission(
                            outputUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                    );
                } catch (SecurityException ignored) {
                }
                PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), outputUri, 0);
                new RecentPdfStore(this).saveOrUpdate(meta);

                mainHandler.post(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    Toast.makeText(this, R.string.txt_created_success, Toast.LENGTH_SHORT).show();
                    Intent openIntent = new Intent(this, TextViewerActivity.class);
                    openIntent.putExtra(TextViewerActivity.EXTRA_TEXT_URI, outputUri.toString());
                    startActivity(openIntent);
                    finish();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isFinishing()) {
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
        executor.shutdownNow();
        super.onDestroy();
    }
}
