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
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.shubham.BestBooks.databinding.ActivityPdfOrganizerBinding;
import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.ui.UiInsetsHelper;
import com.shubham.BestBooks.utils.PdfToolsHelper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PdfOrganizerActivity extends AppCompatActivity {

    public static final String EXTRA_SOURCE_URI = "source_uri";

    private ActivityPdfOrganizerBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Uri sourceUri;
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private final List<PageEntry> pages = new ArrayList<>();
    private OrganizerAdapter adapter;

    private final ActivityResultLauncher<String> saveOrganizedLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onSaveUriChosen);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiInsetsHelper.enableEdgeToEdgeWithDarkHeader(this);
        binding = ActivityPdfOrganizerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setDisplayHomeAsUpEnabled(true);
        }

        UiInsetsHelper.applyTopBarInsets(binding.appBarLayout);
        UiInsetsHelper.applyBottomPaddingInsets(binding.bottomActionBar);

        String raw = getIntent().getStringExtra(EXTRA_SOURCE_URI);
        sourceUri = (raw != null && !raw.isEmpty()) ? Uri.parse(raw) : null;
        if (sourceUri == null) {
            finish();
            return;
        }

        adapter = new OrganizerAdapter();
        binding.organizerRecycler.setLayoutManager(new LinearLayoutManager(this));
        binding.organizerRecycler.setAdapter(adapter);

        binding.btnSaveOrganized.setOnClickListener(v -> {
            if (pages.isEmpty()) {
                Toast.makeText(this, R.string.organizer_empty_error, Toast.LENGTH_SHORT).show();
                return;
            }
            saveOrganizedLauncher.launch("Organized_" + System.currentTimeMillis() + ".pdf");
        });

        loadPages();
    }

    private void loadPages() {
        binding.progressBar.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                pfd = getContentResolver().openFileDescriptor(sourceUri, "r");
                if (pfd == null) {
                    throw new IOException("Cannot open PDF");
                }
                renderer = new PdfRenderer(pfd);
                int count = renderer.getPageCount();
                List<PageEntry> loaded = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    try (PdfRenderer.Page page = renderer.openPage(i)) {
                        int w = 140;
                        int h = Math.max(1, Math.round(w * ((float) page.getHeight() / Math.max(1, page.getWidth()))));
                        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                        bmp.eraseColor(Color.WHITE);
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        loaded.add(new PageEntry(i, bmp));
                    }
                }
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    binding.progressBar.setVisibility(View.GONE);
                    pages.clear();
                    pages.addAll(loaded);
                    adapter.notifyDataSetChanged();
                    updateSubtitle();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isFinishing()) {
                        Toast.makeText(this, R.string.pdf_open_error, Toast.LENGTH_SHORT).show();
                        finish();
                    }
                });
            }
        });
    }

    private void updateSubtitle() {
        ActionBar bar = getSupportActionBar();
        if (bar != null) {
            bar.setSubtitle(getString(R.string.pages_count, pages.size()));
        }
    }

    private void onSaveUriChosen(Uri outputUri) {
        if (outputUri == null) {
            return;
        }
        List<Integer> order = new ArrayList<>(pages.size());
        for (PageEntry entry : pages) {
            order.add(entry.originalIndex);
        }
        binding.progressBar.setVisibility(View.VISIBLE);
        binding.btnSaveOrganized.setEnabled(false);

        executor.execute(() -> {
            try {
                int savedCount = PdfToolsHelper.reorderAndFilterPdf(getContentResolver(), sourceUri, order, outputUri);
                try {
                    getContentResolver().takePersistableUriPermission(outputUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                }
                PdfDocumentItem meta = RecentPdfStore.queryFileMeta(getContentResolver(), outputUri, savedCount);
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
                        binding.btnSaveOrganized.setEnabled(true);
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
        for (PageEntry e : pages) {
            if (e.thumb != null && !e.thumb.isRecycled()) {
                e.thumb.recycle();
            }
        }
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

    private static class PageEntry {
        final int originalIndex;
        final Bitmap thumb;

        PageEntry(int originalIndex, Bitmap thumb) {
            this.originalIndex = originalIndex;
            this.thumb = thumb;
        }
    }

    private class OrganizerAdapter extends RecyclerView.Adapter<OrganizerHolder> {
        @NonNull
        @Override
        public OrganizerHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_organizer_page, parent, false);
            return new OrganizerHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull OrganizerHolder holder, int position) {
            PageEntry item = pages.get(position);
            holder.thumb.setImageBitmap(item.thumb);
            holder.label.setText(getString(R.string.organizer_page_label, item.originalIndex + 1));

            holder.btnUp.setEnabled(position > 0);
            holder.btnDown.setEnabled(position < pages.size() - 1);

            holder.btnUp.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos > 0) {
                    Collections.swap(pages, pos, pos - 1);
                    notifyItemMoved(pos, pos - 1);
                    notifyItemRangeChanged(pos - 1, 2);
                }
            });

            holder.btnDown.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos >= 0 && pos < pages.size() - 1) {
                    Collections.swap(pages, pos, pos + 1);
                    notifyItemMoved(pos, pos + 1);
                    notifyItemRangeChanged(pos, 2);
                }
            });

            holder.btnDelete.setOnClickListener(v -> {
                if (pages.size() <= 1) {
                    Toast.makeText(PdfOrganizerActivity.this, R.string.organizer_min_one, Toast.LENGTH_SHORT).show();
                    return;
                }
                int pos = holder.getBindingAdapterPosition();
                if (pos >= 0 && pos < pages.size()) {
                    PageEntry removed = pages.remove(pos);
                    if (removed.thumb != null && !removed.thumb.isRecycled()) {
                        removed.thumb.recycle();
                    }
                    notifyItemRemoved(pos);
                    notifyItemRangeChanged(pos, pages.size() - pos);
                    updateSubtitle();
                }
            });
        }

        @Override
        public int getItemCount() {
            return pages.size();
        }
    }

    private static class OrganizerHolder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView label;
        final View btnUp;
        final View btnDown;
        final ImageButton btnDelete;

        OrganizerHolder(@NonNull View itemView) {
            super(itemView);
            thumb = itemView.findViewById(R.id.orgThumb);
            label = itemView.findViewById(R.id.orgLabel);
            btnUp = itemView.findViewById(R.id.btnMoveUp);
            btnDown = itemView.findViewById(R.id.btnMoveDown);
            btnDelete = itemView.findViewById(R.id.btnDeletePage);
        }
    }
}
