package com.bookworm.reader;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class FamilyLibraryActivity extends ThemedActivity {
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    private final ExecutorService artwork = Executors.newFixedThreadPool(2);
    private LinearLayout page, results;
    private TextView status;
    private EditText search;
    private Button more;
    private String query = "", series = "";
    private int offset;
    private volatile int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        loadAppearance();
        showHome();
        if (state == null && Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            Uri invite = getIntent().getData();
            if (invite != null) pairing(invite.toString());
        }
    }

    @Override protected void onDestroy() {
        requests.shutdownNow();
        artwork.shutdownNow();
        super.onDestroy();
    }

    private void showHome() {
        generation++;
        LinearLayout root = column();
        root.setPadding(dp(16), dp(10), dp(16), dp(12));
        root.addView(text("Family Library", true));
        status = text("", false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(status);
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(button("Back to bookshelf", view -> finish()));
        setContentView(root);
        if (!DragonClient.paired(this)) {
            status.setText("Connect to the same Wi-Fi as Bookworm. Scan the Dragon Drop QR with your camera or paste the invitation here.");
            page.addView(button("Paste pairing invitation", view -> pairing("")));
            arrivals();
            return;
        }
        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Title, author, series, or Signal");
        search.setTextColor(appearance.text);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            startSearch(search.getText().toString(), "");
            return true;
        });
        page.addView(search);
        page.addView(button("Search family catalogue", view -> startSearch(search.getText().toString(), "")));
        page.addView(button("Check Dragon Drops", view -> receive()));
        arrivals();
        page.addView(button("Manage pairing", view -> new AlertDialog.Builder(this)
                .setTitle("Library pairing")
                .setItems(new String[]{"Enter a new invitation", "Forget this library"}, (dialog, which) -> {
                    if (which == 0) pairing("");
                    else { DragonClient.forget(this); showHome(); }
                }).show()));
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        page.addView(results);
        more = button("More books", view -> loadPage());
        more.setVisibility(View.GONE);
        page.addView(more);
        startSearch("", "");
    }

    private void arrivals() {
        if (DragonClient.recent(this).isEmpty()) return;
        page.addView(button("Just Arrived", view -> {
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(list);
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Just Arrived")
                    .setView(scroll).setNegativeButton("Close", null).create();
            for (String id : DragonClient.recent(this)) {
                try {
                    EpubBook book = LibraryStore.open(this, id);
                    list.addView(button(book.title, row -> {
                        dialog.dismiss();
                        read(book);
                    }));
                } catch (java.io.IOException removed) {
                    // The reader deleted this book after it arrived.
                }
            }
            if (list.getChildCount() == 0) list.addView(text("No recent downloads on this device.", false));
            dialog.show();
        }));
    }

    private void pairing(String invitation) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), 0, dp(20), 0);
        EditText link = new EditText(this);
        link.setHint("Pairing invitation");
        link.setSingleLine(true);
        link.setText(invitation);
        fields.addView(link);
        EditText name = new EditText(this);
        name.setHint("Name on Bookworm");
        name.setSingleLine(true);
        name.setText(Build.MODEL);
        fields.addView(name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Pair with Bookworm")
                .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Pair", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String deviceName = name.getText().toString().trim();
            if (deviceName.isEmpty() || deviceName.length() > 48) { name.setError("Enter a name up to 48 characters"); return; }
            try {
                DragonClient.Invite invite = new DragonClient.Invite(link.getText().toString());
                dialog.dismiss();
                status.setText("Pairing with Bookworm…");
                requests.execute(() -> {
                    try {
                        DragonClient.pair(getApplicationContext(), invite, deviceName);
                        ui(this::showHome);
                    } catch (Exception failed) { report(failed); }
                });
            } catch (IllegalArgumentException invalid) { link.setError(invalid.getMessage()); }
        }));
        dialog.show();
    }

    private void startSearch(String words, String selectedSeries) {
        generation++;
        query = words.trim();
        series = selectedSeries;
        offset = 0;
        results.removeAllViews();
        if (!series.isEmpty()) {
            results.addView(text(series + " · Reading order", true));
            results.addView(button("Back to catalogue", view -> startSearch(search.getText().toString(), "")));
        }
        loadPage();
    }

    private void loadPage() {
        final int ticket = generation, position = offset;
        final String words = query, selectedSeries = series;
        more.setVisibility(View.GONE);
        status.setText("Loading family catalogue…");
        requests.execute(() -> {
            try {
                DragonClient client = DragonClient.saved(getApplicationContext());
                JSONObject response = client.catalogue(words, selectedSeries, position);
                ui(() -> {
                    if (ticket != generation) return;
                    JSONArray books = response.optJSONArray("books");
                    if (books != null) {
                        for (int i = 0; i < books.length(); i++) addBook(client, books.optJSONObject(i), ticket);
                    }
                    offset = response.optInt("next", -1);
                    more.setVisibility(offset >= 0 ? View.VISIBLE : View.GONE);
                    status.setText(books == null || books.length() == 0 ? "No books found." : "Family catalogue");
                });
            } catch (Exception failed) {
                ui(() -> {
                    if (ticket != generation) return;
                    status.setText(error(failed));
                    more.setText("Retry");
                    more.setVisibility(View.VISIBLE);
                });
            }
        });
        more.setText("More books");
    }

    private void addBook(DragonClient client, JSONObject book, int ticket) {
        if (book == null) return;
        String title = book.optString("title");
        String author = book.optString("author");
        String volume = book.isNull("volume") ? "" : "Book " + book.optString("volume") + " · ";
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        android.widget.FrameLayout coverFrame = new android.widget.FrameLayout(this);
        TextView fallback = text(title.isEmpty() ? "•" : new String(Character.toChars(title.codePointAt(0))), false);
        fallback.setGravity(android.view.Gravity.CENTER);
        fallback.setTextColor(appearance.accent);
        fallback.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.drawable.GradientDrawable leather = new android.graphics.drawable.GradientDrawable();
        leather.setColor(ShelfPresentation.blend(appearance.background, appearance.accent, .17f));
        leather.setCornerRadius(dp(3));
        leather.setStroke(dp(1), appearance.accent);
        fallback.setBackground(leather);
        coverFrame.addView(fallback, new android.widget.FrameLayout.LayoutParams(-1, -1));
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        coverFrame.addView(cover, new android.widget.FrameLayout.LayoutParams(-1, -1));
        row.addView(coverFrame, new LinearLayout.LayoutParams(dp(44), dp(64)));
        row.addView(button(volume + title + "\n" + author, view -> detail(book)),
                new LinearLayout.LayoutParams(0, -2, 1));
        results.addView(row);
        artwork.execute(() -> {
            if (ticket != generation) return;
            try {
                Bitmap image = client.cover(book.optString("id"));
                if (image != null) ui(() -> {
                    if (ticket == generation) {
                        fallback.setVisibility(View.INVISIBLE);
                        cover.setImageBitmap(image);
                    }
                });
            } catch (Exception unavailable) {
                // The title stays browsable when this edition has no usable artwork.
            }
        });
    }

    private void detail(JSONObject book) {
        String seriesName = book.optString("series");
        String synopsis = book.optString("synopsis");
        StringBuilder description = new StringBuilder(book.optString("author"));
        if (!seriesName.isEmpty()) {
            description.append("\n").append(seriesName);
            if (!book.isNull("volume")) description.append(" · Book ").append(book.optString("volume"));
        }
        if (!synopsis.isEmpty()) description.append("\n\n").append(synopsis);
        JSONArray signals = book.optJSONArray("signals");
        if (signals != null && signals.length() > 0) {
            description.append("\n\nSignals");
            for (int i = 0; i < signals.length(); i++) description.append(i == 0 ? "\n" : " · ").append(signals.optString(i));
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(book.optString("title"))
                .setMessage(description).setNegativeButton("Close", null)
                .setPositiveButton("Send to this device", (ignored, which) -> download(book.optString("id")));
        if (!seriesName.isEmpty()) dialog.setNeutralButton("Series Atlas", (ignored, which) -> startSearch("", seriesName));
        dialog.show();
    }

    private void download(String id) {
        status.setText("Downloading EPUB…");
        requests.execute(() -> {
            try {
                EpubBook book = DragonClient.saved(getApplicationContext()).download(getApplicationContext(), id);
                ui(() -> {
                    showHome();
                    new AlertDialog.Builder(this).setTitle(book.title).setMessage("Ready to read offline.")
                            .setPositiveButton("Read now", (dialog, button) -> read(book))
                            .setNegativeButton("Back to catalogue", null).show();
                });
            } catch (Exception failed) { report(failed); }
        });
    }

    private void receive() {
        status.setText("Checking for Dragon Drops…");
        requests.execute(() -> {
            try {
                int count = DragonClient.saved(getApplicationContext()).receive(getApplicationContext());
                ui(() -> {
                    if (count > 0) showHome();
                    Toast.makeText(this, count == 0 ? "No Dragon Drops waiting." : "New books in Just Arrived: " + count,
                            Toast.LENGTH_LONG).show();
                    if (count == 0) status.setText("Family catalogue");
                });
            } catch (Exception failed) { report(failed); }
        });
    }

    private void read(EpubBook book) {
        startActivity(new Intent(this, ReaderActivity.class).putExtra("book", book.id));
    }

    private void ui(Runnable action) {
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) action.run(); });
    }

    private void report(Exception failure) { ui(() -> status.setText(error(failure))); }

    private static String error(Exception failure) {
        if (failure instanceof java.net.ConnectException || failure instanceof java.net.SocketTimeoutException)
            return "Could not reach Bookworm. Check Wi-Fi and keep Dragon Drop sharing on.";
        return failure.getMessage() == null ? "Could not contact the family library." : failure.getMessage();
    }
}
