package com.bookworm.reader;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;

/** Navigation only: existing screens remain the sole owners of their preferences. */
public final class SettingsActivity extends ThemedActivity {
    private final BackupPicker backup = new BackupPicker(this);
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if(result==RESULT_OK && data!=null) backup.result(request,data.getData());
    }
    @Override protected void onCreate(Bundle state) { super.onCreate(state); }
    @Override protected void onResume() {
        super.onResume(); loadAppearance();
        LinearLayout root = column(); root.setPadding(dp(12), 0, dp(12), dp(12)); root.addView(ShelfUi.toolbar(this, "Settings", true));
        ScrollView scroll = new ScrollView(this); LinearLayout groups = new LinearLayout(this); groups.setOrientation(LinearLayout.VERTICAL);
        section(groups, "Appearance", "Theme & Bindery", "Colours, interface type and global cover policy", () -> startActivity(new Intent(this, AppearanceActivity.class)));
        section(groups, "Bookshelf", "Shelf presentation & depth", "Grid, classic covers or experimental spines; dimensional cover effects", () -> startActivity(new Intent(this, AppearanceActivity.class).putExtra("focus_bookshelf", true)));
        section(groups, "Library", "Removed books", "Manage saved reading data or restore Frankenstein", this::removedBooks);
        section(groups, "Reading", "Reading appearance", "Mode, font, size, margins and line spacing", () -> startActivity(new Intent(this, ReadingSettingsActivity.class)));
        section(groups, "Personal data", "Backup & restore", "Save reading data locally, with or without EPUBs", backup::menu);
        section(groups, "About", "About BOOKWORM", "Application information and Frankenstein attribution", this::about);
        scroll.addView(groups); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(root);
    }
    private void section(LinearLayout parent, String heading, String title, String detail, Runnable open) {
        TextView label = text(heading, false); label.setTextSize(13); label.setTextColor(appearance.accent); label.setPadding(dp(12), dp(22), dp(12), dp(8)); parent.addView(label);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL); row.setPadding(dp(12), dp(10), dp(12), dp(10)); row.setMinimumHeight(dp(64));
        TextView name = text(title, false); name.setTextSize(16); name.setPadding(0, 0, 0, dp(4)); row.addView(name);
        TextView description = text(detail, false); description.setTextSize(13); description.setTextColor(ShelfPresentation.muted(appearance)); description.setPadding(0, 0, 0, 0); row.addView(description);
        row.setBackground(ShelfUi.feedback(this)); row.setFocusable(true); row.setClickable(true); row.setContentDescription(title + ". " + detail); row.setOnClickListener(v -> open.run()); parent.addView(row);
    }
    private interface Work { void run() throws java.io.IOException; }
    private void libraryWork(Work work) {
        new Thread(() -> {
            try { work.run(); }
            catch (java.io.IOException problem) {
                runOnUiThread(() -> Toast.makeText(this, "Library action incomplete. Check the shelf and try again.", Toast.LENGTH_LONG).show());
            }
        }, "Bookworm-library").start();
    }
    private void removedBooks() {
        libraryWork(() -> {
            java.io.File root = LibraryStore.root(this);
            java.util.List<RemovedBooks> books = RemovedBooks.list(root);
            boolean missing = !new java.io.File(root, BundledBook.ID).isDirectory();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                String[] labels = new String[books.size()];
                for (int i=0; i<labels.length; i++) {
                    RemovedBooks book = books.get(i);
                    labels[i] = book.title + "\n" + book.author;
                }
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                        .setCustomTitle(ShelfUi.dialogTitle(this, "Removed books"))
                        .setNegativeButton("Close", null);
                if (labels.length == 0) b.setView(ShelfUi.message(this, "No saved data for removed books."));
                else b.setAdapter(ShelfUi.menuAdapter(this, labels, false), (dialog, i) -> removedDetails(books.get(i)));
                if (missing) b.setPositiveButton("Restore Frankenstein", (dialog, which) -> libraryWork(() -> {
                    BundledBook.ensure(this);
                    getSharedPreferences("bookshelf",0).edit().remove("removed_seed").commit();
                    runOnUiThread(() -> Toast.makeText(this, "Frankenstein restored", Toast.LENGTH_SHORT).show());
                }));
                ShelfUi.show(this, b.create());
            });
        });
    }
    private void removedDetails(RemovedBooks book) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setCustomTitle(ShelfUi.dialogTitle(this, book.title))
                .setView(ShelfUi.message(this, book.author + "\n\nImport the identical EPUB to restore your place, history and cover choice. A renamed file works too.\n\nEdition " + book.id.substring(0, 10)))
                .setNegativeButton("Keep data", null)
                .setPositiveButton("Erase saved data…", (d, which) -> {
                    AlertDialog confirm = new AlertDialog.Builder(this)
                            .setCustomTitle(ShelfUi.dialogTitle(this, "Permanently erase data?"))
                            .setView(ShelfUi.message(this, book.title + "\n" + book.author + "\n\nThis deletes the saved position, reading history and cover choice on this device. Reimporting the book will start fresh. This cannot be undone."))
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Erase permanently", (c, w) -> libraryWork(() -> {
                                RemovedBooks.erase(LibraryStore.root(this), book.id);
                                runOnUiThread(() -> Toast.makeText(this, "Saved data erased", Toast.LENGTH_SHORT).show());
                            })).create();
                    ShelfUi.show(this, confirm);
                }).create();
        ShelfUi.show(this, dialog);
    }
    private void about() {
        String version;
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException impossible) { version = ""; }
        LinearLayout content = column(); content.addView(text("BOOKWORM " + version + "\n" + getString(R.string.welcome_subtitle) + "\n\nAn offline EPUB reader. Frankenstein is included at no charge from Project Gutenberg. Its original notice and complete license are available offline.", false));
        ScrollView scroll = new ScrollView(this); scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setCustomTitle(ShelfUi.dialogTitle(this, "About BOOKWORM")).setView(scroll)
                .setPositiveButton("Frankenstein · source & license", (d, which) -> startActivity(new Intent(this, BundledBookActivity.class)))
                .setNegativeButton("Close", null).create(); ShelfUi.show(this, dialog);
    }
}
