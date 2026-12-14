package com.bookworm.reader;

import java.io.*;
import java.util.*;

/** Rename commits removal. The hidden directory is both recovery journal and sidecar store.
 * All mutations share the importer lock. No external path or source URI is accepted. */
final class RemovedBooks {
    private static final String HASH = "[0-9a-f]{64}";
    private static final String PREFIX = ".removed-";
    private static final String ERASE = ".erase-";
    final String id, title, author;
    private RemovedBooks(String id, Properties p) {
        this.id = id;
        title = p.getProperty("title", "Untitled");
        author = p.getProperty("author", "Unknown author");
    }
    private static File child(File root, String name) throws IOException {
        File file = new File(root.getCanonicalFile(), name);
        if (!file.equals(file.getCanonicalFile())) throw new IOException("Unverified library path");
        return file;
    }
    private static File dir(File root, String prefix, String id) throws IOException {
        if (id == null || !id.matches(HASH)) throw new IOException("Invalid book identity");
        return child(root, prefix + id);
    }
    private static void delete(File file) throws IOException {
        if (!file.exists()) return;
        if (!file.equals(file.getCanonicalFile())) throw new IOException("Unsafe library entry");
        if (file.isDirectory()) {
            File[] entries = file.listFiles();
            if (entries == null) throw new IOException("Unreadable directory");
            for (File entry : entries) delete(entry);
        }
        if (!file.delete()) throw new IOException("Storage cleanup pending");
    }
    private static Properties info(File folder, String id) throws IOException {
        Properties p = LibraryFiles.read(child(folder, "book.properties"));
        if (!id.equals(p.getProperty("id"))) throw new IOException("Mismatched book identity");
        return p;
    }
    private static void trim(File folder) throws IOException {
        delete(child(folder, "original.epub"));
        delete(child(folder, "content"));
    }
    static void remove(File root, EpubBook book) throws IOException {
        synchronized (EpubParser.class) {
            File active = dir(root, "", book.id), saved = dir(root, PREFIX, book.id);
            if (!active.equals(book.directory.getCanonicalFile()) || saved.exists())
                throw new IOException("Book unavailable");
            info(active, book.id);
            if (!active.renameTo(saved)) throw new IOException("Could not move book");
            try { trim(saved); } catch (IOException pending) { /* Retry on shelf refresh. */ }
        }
    }
    static void recover(File root) throws IOException {
        synchronized (EpubParser.class) {
            String[] names = root.list();
            if (names == null) return;
            for (String name : names) {
                if (name.matches("\\.erase-" + HASH)) delete(child(root, name));
                if (!name.matches("\\.removed-" + HASH)) continue;
                String id = name.substring(PREFIX.length());
                File saved = child(root, name);
                File active = dir(root, "", id);
                if (active.isDirectory()) {
                    // Only discard old records after a completed reimport.
                    info(active, id);
                    delete(saved);
                } else if (new File(saved, "original.epub").exists() || new File(saved, "content").exists()) {
                    info(saved, id);
                    trim(saved);
                }
            }
        }
    }
    static List<RemovedBooks> list(File root) throws IOException {
        synchronized (EpubParser.class) {
            List<RemovedBooks> result = new ArrayList<>();
            String[] names = root.list();
            if (names != null) for (String name : names) {
                if (!name.matches("\\.removed-" + HASH)) continue;
                String id = name.substring(PREFIX.length());
                if (!dir(root, "", id).exists()) result.add(new RemovedBooks(id, info(child(root, name), id)));
            }
            Collections.sort(result, (a,b) -> a.title.compareToIgnoreCase(b.title));
            return result;
        }
    }
    static void erase(File root, String id) throws IOException {
        synchronized (EpubParser.class) {
            File saved = dir(root, PREFIX, id), trash = dir(root, ERASE, id);
            info(saved, id);
            if (dir(root, "", id).exists() || trash.exists() || !saved.renameTo(trash))
                throw new IOException("Book is no longer removed");
            delete(trash);
        }
    }
    static void committed(File root, String id) {
        try { delete(dir(root, PREFIX, id)); } catch (IOException pending) { /* Shelf retries cleanup. */ }
    }
    // Called under EpubParser.class before the staging directory becomes visible.
    static void restore(File root, EpubBook book) throws IOException {
        File saved = dir(root, PREFIX, book.id);
        if (!saved.exists()) return;
        Properties meta = info(saved, book.id);
        try { book.addedAt = Long.parseLong(meta.getProperty("addedAt","0")); }
        catch (NumberFormatException ignored) { /* Use import date for legacy records. */ }
        for (String name : new String[]{"position.properties","position.previous",
                "cover.properties","cover.properties.previous","usage.properties","usage.properties.previous",
                "journal.properties","journal.properties.previous","status.properties","status.properties.previous"}) {
            File source = child(saved, name);
            if (!source.exists()) continue;
            File target = child(book.directory, name);
            try (InputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) != -1) out.write(buf,0,n);
                out.getFD().sync();
            }
            if (source.length() != target.length()) throw new IOException("Incomplete reading data");
            target.setLastModified(source.lastModified());
        }
        book.lastRead = LibraryFiles.lastRead(book.directory);
    }
}
