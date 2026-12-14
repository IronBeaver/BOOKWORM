package com.bookworm.reader;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import java.util.*;

/** The shelf is a view of the persistent library, without a separate demo catalogue. */
public final class MainActivity extends ThemedActivity {
    private ListView list;
    private TextView status, empty;
    private Button retry;
    private BookshelfAdapter adapter;
    private LinearLayout selectionPanel;
    private String selectedBook;
    private int rowPosition, rowTop;
    private List<EpubBook> books = Collections.emptyList();
    private LibrarySort sort;
    private boolean loaded;
    private String query="";
    private int filter=-1;
    private Map<String,Integer> statuses=Collections.emptyMap();
    private List<EpubBook> visible() {
        if(filter<0 && query.isEmpty()) return books;
        List<EpubBook> result=new ArrayList<>();
        for(EpubBook b:books) {
            if(filter>=0 && !Integer.valueOf(filter).equals(statuses.get(b.id)))continue;
            if((b.title+" "+b.author).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))result.add(b);
        }
        return result;
    }
    private void filterShelf() {
        LinearLayout panel=column();
        EditText search=new EditText(this); style(search); search.setSingleLine(true);
        search.setHint("Title or author"); search.setHintTextColor(ShelfPresentation.muted(appearance));
        search.setText(query);panel.addView(search);
        RadioGroup choices=new RadioGroup(this);
        for(int i=-1;i<Journal.STATES.length;i++){
            RadioButton b=new RadioButton(this);b.setId(View.generateViewId());style(b);
            b.setText(i<0?"All books":Journal.STATES[i]);b.setMinHeight(dp(48));choices.addView(b);
            if(filter==i)choices.check(b.getId());
        }
        panel.addView(choices);
        ScrollView scroll=new ScrollView(this);scroll.addView(panel);
        AlertDialog d=new AlertDialog.Builder(this).setCustomTitle(ShelfUi.dialogTitle(this,"Search & filter"))
                .setView(scroll).setNegativeButton("Cancel",null)
                .setNeutralButton("Clear",(v,i)->applyFilter("",-1))
                .setPositiveButton("Apply",(v,i)->applyFilter(search.getText().toString().trim(),
                        choices.indexOfChild(choices.findViewById(choices.getCheckedRadioButtonId()))-1)).create();
        ShelfUi.show(this,d);
    }
    private void applyFilter(String term,int state) {
        query=term; filter=state; dismissSelection(); rowTop=rowPosition=0;
        adapter.submit(visible(),sort);list.setSelection(0);updateSummary();
    }
    private void changeStatus(EpubBook book) {
        int current=statuses.containsKey(book.id)?statuses.get(book.id):0;
        AlertDialog d=new AlertDialog.Builder(this).setCustomTitle(ShelfUi.dialogTitle(this,"Reading status"))
                .setSingleChoiceItems(ShelfUi.menuAdapter(this,Journal.STATES,true),current,(dialog,i)->{
                    dialog.dismiss();
                    worker.execute(()->{
                        try { Journal.set(book,i); }
                        catch(java.io.IOException e){runOnUiThread(()->Toast.makeText(this,"Could not save status",Toast.LENGTH_SHORT).show());}
                        runOnUiThread(()->{if(!isDestroyed())refreshLibrary();});
                    });
                }).setNegativeButton("Cancel",null).create();
        ShelfUi.show(this,d);
    }
    private int unavailable;
    private String seedMessage = "";
    private LaunchAttempt launchAttempt;
    private final android.os.Handler dragonHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService dragonWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean dragonActive, checkingDrops;
    private final Runnable dragonPoll = this::checkDragonDrops;

    private void checkDragonDrops() {
        if (!dragonActive || checkingDrops || !DragonClient.paired(this)) return;
        checkingDrops = true;
        dragonWorker.execute(() -> {
            int downloaded = 0;
            try {
                downloaded = DragonClient.saved(getApplicationContext()).receive(getApplicationContext());
            } catch (Exception offline) {
                // The family library can be offline while local books stay available.
            }
            final int count = downloaded;
            runOnUiThread(() -> {
                checkingDrops = false;
                if (!dragonActive || isDestroyed()) return;
                if (count > 0) {
                    refreshLibrary();
                    Toast.makeText(this, "New books in Just Arrived: " + count, Toast.LENGTH_LONG).show();
                }
                dragonHandler.postDelayed(dragonPoll, 7000);
            });
        });
    }
    private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        launchAttempt = new LaunchAttempt(state == null && isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER));
        sort = LibrarySort.fromKey(getSharedPreferences("bookshelf", MODE_PRIVATE).getString("sort", LibrarySort.TITLE_ASC.name()));
        if (state != null) { query=state.getString("query",""); filter=state.getInt("filter",-1); rowPosition = state.getInt("row"); rowTop = state.getInt("top"); selectedBook=state.getString("selectedBook"); }
    }
    @Override protected void onResume() {
        super.onResume(); launchAttempt.resume(); loadAppearance(); buildShelf(); LibraryStore.observe(this::refreshLibrary); refreshLibrary(); dragonActive = true; checkDragonDrops();
    }
    private void refreshLibrary() {
        final int launchTicket = launchAttempt.claim();
        worker.execute(() -> {
            String seedError = "";
            try { BundledBook.prepare(getApplicationContext()); }
            catch (java.io.IOException failed) { seedError = "Library maintenance incomplete: " + failed.getMessage(); }
            final String message = seedError;
            LibraryCatalog.Snapshot snapshot = LibraryCatalog.scan(LibraryStore.root(getApplicationContext()));
            Map<String,Integer> states=new HashMap<>();
            for(EpubBook b:snapshot.books)states.put(b.id,Journal.status(b));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (list.getChildCount() > 0) remember();
                statuses=states; books = snapshot.books; adapter.submit(visible(), sort);
                restoreSelection();
                loaded = true; unavailable = snapshot.unavailable; seedMessage = message; updateSummary();

                retry.setVisibility(snapshot.unavailable > 0 || !message.isEmpty() ? View.VISIBLE : View.GONE);
                list.setSelectionFromTop(Math.min(rowPosition, Math.max(0, adapter.getCount() - 1)), rowTop);
                if (launchAttempt.allowed(launchTicket)) {
                    String id = ContinueReadingStore.begin(this, snapshot, ReaderPreferences.load(this).continueOnLaunch);
                    if (id != null) startActivity(new Intent(this, ReaderActivity.class).putExtra("book", id).putExtra(ContinueReadingStore.AUTO, true));
                }
            });
        });
    }
    private void remember() {
        if (list != null && list.getChildCount() > 0) { rowPosition = list.getFirstVisiblePosition(); rowTop = list.getChildAt(0).getTop(); }
    }
    @Override protected void onPause() { dragonActive = false; dragonHandler.removeCallbacks(dragonPoll); launchAttempt.pause(); LibraryStore.observe(null); remember(); super.onPause(); }
    @Override protected void onDestroy() { dragonWorker.shutdownNow(); worker.shutdown(); super.onDestroy(); }
    @Override protected void onSaveInstanceState(Bundle state) { remember(); state.putString("query",query);state.putInt("filter",filter); state.putInt("row", rowPosition); state.putInt("top", rowTop); state.putString("selectedBook",selectedBook); super.onSaveInstanceState(state); }
    private void buildShelf() {
        LinearLayout root = column(); root.setPadding(dp(12), 0, dp(12), dp(8));
        LinearLayout toolbar = ShelfUi.toolbar(this, "BOOKWORM", false);
        toolbar.addView(ShelfUi.action(this, ShelfIcon.Kind.SORT, "Sort bookshelf", v -> chooseSort()), new LinearLayout.LayoutParams(dp(48), dp(48)));
        toolbar.addView(ShelfUi.action(this, ShelfIcon.Kind.IMPORT, "Import EPUB", v -> startActivity(new Intent(this, ImportActivity.class))), new LinearLayout.LayoutParams(dp(48), dp(48)));
        toolbar.addView(ShelfUi.action(this, ShelfIcon.Kind.SETTINGS, "Settings", v -> startActivity(new Intent(this, SettingsActivity.class))), new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(toolbar);
        LinearLayout tools=new LinearLayout(this);
        tools.addView(button("Search & filter",v->filterShelf()),new LinearLayout.LayoutParams(0,-2,1));
        tools.addView(button("Family Library", v -> {
            startActivity(new Intent(this, FamilyLibraryActivity.class));
        }),new LinearLayout.LayoutParams(0,-2,1)); root.addView(tools);
        status = text("Loading library…", false); status.setTextSize(12); status.setTextColor(ShelfPresentation.muted(appearance)); status.setPadding(dp(8), dp(4), dp(8), dp(4));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); root.addView(status); if (loaded) updateSummary();
        retry = button("Reload library", v -> refreshLibrary()); retry.setVisibility(View.GONE); root.addView(retry);
        selectionPanel=new LinearLayout(this); selectionPanel.setOrientation(LinearLayout.HORIZONTAL); selectionPanel.setVisibility(View.GONE);
        root.addView(selectionPanel,new LinearLayout.LayoutParams(-1,-2));
        FrameLayout frame = new FrameLayout(this);
        list = new ListView(this); list.setDivider(null); list.setCacheColorHint(appearance.background); list.setItemsCanFocus(true);
        adapter = new BookshelfAdapter(this, this::openBook, this::bookOptions, this::selectBook);
        final ListView shelf = list;
        final BookshelfAdapter shelfAdapter = adapter;
        Runnable updateShelfWidth = () -> {
            if (list != shelf || adapter != shelfAdapter || isFinishing() || isDestroyed()) return;
            int usableWidth = shelf.getWidth() - shelf.getPaddingLeft() - shelf.getPaddingRight();
            if (usableWidth > 0) shelfAdapter.width(usableWidth);
        };
        list.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            // Coalesce width updates and notify the adapter outside the active layout pass.
            shelf.removeCallbacks(updateShelfWidth);
            shelf.post(updateShelfWidth);
        });
        list.setAdapter(adapter); adapter.submit(visible(), sort);
        empty = text("Preparing your library…", false); empty.setGravity(android.view.Gravity.CENTER);
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1)); frame.addView(empty, new FrameLayout.LayoutParams(-1, -1)); list.setEmptyView(empty);
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(root); list.setSelectionFromTop(rowPosition, rowTop);
        restoreSelection(); if(loaded)updateSummary();
    }
    private void restoreSelection() {
        if(BookshelfPreferences.load(this,appearance.classic).presentation!=PhysicalShelf.Presentation.SPINES) { dismissSelection(); return; }
        if(selectedBook!=null) {
            for(EpubBook book:visible()) if(book.id.equals(selectedBook)) { selectBook(book); return; }
            dismissSelection();
        }
    }
    private void selectBook(EpubBook book) {
        selectedBook=book.id; adapter.selected(book.id); selectionPanel.removeAllViews();
        selectionPanel.setPadding(dp(8),dp(6),dp(8),dp(6));
        selectionPanel.setBackgroundColor(ShelfPresentation.blend(appearance.background,appearance.accent,.08f));
        CoverThumbnailView cover=new CoverThumbnailView(this); cover.bind(book,CoverRepository.global(this),null);
        selectionPanel.addView(cover,new LinearLayout.LayoutParams(dp(64),dp(96)));
        LinearLayout information=new LinearLayout(this); information.setOrientation(LinearLayout.VERTICAL); information.setPadding(dp(12),0,0,0);
        TextView title=text(book.title,false); title.setTextSize(16); title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END); information.addView(title);
        TextView author=text(book.author,false); author.setTextSize(12); author.setSingleLine(true); author.setEllipsize(android.text.TextUtils.TruncateAt.END); information.addView(author);
        LinearLayout actions=new LinearLayout(this);
        Button read=button("Read",v -> openBook(book)); actions.addView(read,new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(ShelfUi.action(this,ShelfIcon.Kind.MORE,"Book options for "+book.title,v -> bookOptions(book)),new LinearLayout.LayoutParams(dp(48),dp(48)));
        actions.addView(ShelfUi.action(this,ShelfIcon.Kind.BACK,"Dismiss selected book",v -> dismissSelection()),new LinearLayout.LayoutParams(dp(48),dp(48)));
        information.addView(actions); selectionPanel.addView(information,new LinearLayout.LayoutParams(0,-2,1));
        selectionPanel.setVisibility(View.VISIBLE); selectionPanel.setContentDescription("Selected book: "+book.title+", by "+book.author);
        selectionPanel.announceForAccessibility(selectionPanel.getContentDescription());
    }
    private void dismissSelection() {
        selectedBook=null; if(adapter!=null) adapter.selected(null);
        if(selectionPanel!=null) { selectionPanel.removeAllViews(); selectionPanel.setVisibility(View.GONE); }
    }
    @Override public void onBackPressed() { if(selectedBook!=null) dismissSelection(); else super.onBackPressed(); }
    private void chooseSort() {
        LibrarySort[] values = LibrarySort.values(); String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = values[i].label;
        AlertDialog menu = new AlertDialog.Builder(this).setCustomTitle(ShelfUi.dialogTitle(this, "Sort bookshelf"))
                .setSingleChoiceItems(ShelfUi.menuAdapter(this, labels, true), sort.ordinal(), (dialog, selected) -> {
            LibrarySort next = values[selected];
            if (!getSharedPreferences("bookshelf", MODE_PRIVATE).edit().putString("sort", next.name()).commit()) {
                Toast.makeText(this, "Could not save sort preference", Toast.LENGTH_LONG).show(); return;
            }
            sort = next; updateSummary(); adapter.submit(visible(), sort); rowPosition = 0; rowTop = 0; list.setSelection(0); dialog.dismiss();
        }).setNegativeButton("Cancel", null).create(); ShelfUi.show(this, menu);
    }
    private void updateSummary() {
        boolean filtered=filter>=0 || !query.isEmpty();
        String summary = ShelfPresentation.summary(visible().size(), sort);
        if(filtered) summary+=" · "+(filter<0?"All":Journal.STATES[filter])+(query.isEmpty()?"":" · "+query);
        if(empty!=null) empty.setText(filtered?"No matches. Open Search & filter to clear.":"Your library is empty. Import an EPUB or restore Frankenstein in Settings.");
        if (unavailable > 0) summary += "\n" + unavailable + " unavailable record(s). Files and reading positions kept.";
        if (!seedMessage.isEmpty()) summary += "\n" + seedMessage; status.setText(summary);
    }
    private void openBook(EpubBook book) {
        boolean included = BundledBook.includes(this, book.id);
        startActivity(new Intent(this, included ? BundledBookActivity.class : ReaderActivity.class).putExtra("book", book.id).putExtra("read", included));
    }
    private void bookOptions(EpubBook book) {
        AlertDialog menu = new AlertDialog.Builder(this).setCustomTitle(ShelfUi.dialogTitle(this, book.title))
                .setAdapter(ShelfUi.menuAdapter(this, new String[]{"Read", "Cover options", "Book details", "Reading status", "Remove from bookshelf"}, false), (dialog, choice) -> {
                    if (choice == 0) openBook(book);
                    else if (choice == 1) BinderyDialog.show(this, book, () -> { adapter.notifyDataSetChanged(); restoreSelection(); });
                    else if (choice == 2) bookDetails(book);
                    else if (choice == 3) changeStatus(book);
                    else confirmRemoval(book);
                }).setNegativeButton("Cancel", null).create(); ShelfUi.show(this, menu);
    }
    private void confirmRemoval(EpubBook book) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setCustomTitle(ShelfUi.dialogTitle(this, "Remove from bookshelf?"))
                .setView(ShelfUi.message(this, book.title + "\n" + book.author + "\n\nOnly BOOKWORM’s copy on this device will be removed. Your original EPUB and Family Library are untouched.\n\nYour place, reading history and cover choice will return when you import the same EPUB."))
                .setNegativeButton("Cancel", null).setPositiveButton("Remove", (d, which) -> {
                    android.app.ProgressDialog wait = android.app.ProgressDialog.show(this, null, "Removing book…", true, false);
                    worker.execute(() -> {
                        boolean done = false;
                        try {
                            synchronized (EpubParser.class) {
                                if (BundledBook.includes(this, book.id)
                                        && !getSharedPreferences("bookshelf",0).edit().putBoolean("removed_seed",true).commit())
                                    throw new java.io.IOException("Cannot save preference");
                                RemovedBooks.remove(LibraryStore.root(this), book);
                                ContinueReadingStore.removed(this, book.id);
                                DragonClient.removed(this, book.id);
                            }
                            done = true;
                        } catch (java.io.IOException failed) { /* Refresh actual state below. */ }
                        final boolean removed = done;
                        runOnUiThread(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            wait.dismiss();
                            if (removed) dismissSelection();
                            Toast.makeText(this, removed ? "Removed from bookshelf" : "Could not remove this book", Toast.LENGTH_SHORT).show();
                            refreshLibrary();
                        });
                    });
                }).create();
        ShelfUi.show(this, dialog);
    }
    private void bookDetails(EpubBook book) {
        java.text.DateFormat dates = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT);
        String detail = book.title + "\n" + book.author + "\n\nEPUB · " + book.chapters.size() + " chapters\n"
                + book.tocLinks.size() + " contents entries\nAdded: " + (book.addedAt > 0 ? dates.format(new Date(book.addedAt)) : "Unknown")
                + "\nLast read: " + (book.lastRead > 0 ? dates.format(new Date(book.lastRead)) : "Not yet");
        long bytes = new java.io.File(book.directory, "original.epub").length();
        if (bytes > 0) detail += "\nFile size: " + Math.max(1, (bytes + 1023) / 1024) + " KiB";
        LinearLayout body = column(); TextView content = text(detail, false); content.setTextIsSelectable(true); body.addView(content);
        ScrollView scroll = new ScrollView(this); scroll.addView(body);
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setCustomTitle(ShelfUi.dialogTitle(this, "Book details"))
                .setView(scroll).setPositiveButton("Read", (d, which) -> openBook(book)).setNegativeButton("Close", null);
        if (BundledBook.includes(this, book.id)) builder.setNeutralButton("Source & license", (d, which) -> startActivity(new Intent(this, BundledBookActivity.class)));
        ShelfUi.show(this, builder.create());
    }
}
