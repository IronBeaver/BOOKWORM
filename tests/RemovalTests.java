package com.bookworm.reader;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;

public class RemovalTests {
    static int count;
    static void check(boolean ok) { if (!ok) throw new AssertionError("Failed check " + (count+1)); count++; }
    public static void main(String[] args) throws Exception {
        File temp = Files.createTempDirectory("bookworm-roundtrip").toFile();
        try {
            File source = new File(temp, "source.epub"), root = new File(temp, "library");
            byte[] bytes = Files.readAllBytes(new File("app/src/main/assets/books/frankenstein.epub").toPath());
            Files.write(source.toPath(), bytes);
            EpubBook book = EpubParser.importBook(new FileInputStream(source), root);
            String id = book.id;
            new ReadingPosition(book.chapters.get(2), 731).save(book.directory);
            new CoverChoice(CoverChoice.Override.LEATHER, 3).save(book.directory);
            LibraryFiles.markRead(book.directory, 123456789L);
            File saved = new File(root, ".removed-" + id);
            EpubBook fake = new EpubBook(); fake.id = id; fake.directory = temp;
            try { RemovedBooks.remove(root, fake); throw new AssertionError(); } catch (IOException ok) { check(book.directory.exists()); }
            RemovedBooks.remove(root, book);
            check(Arrays.equals(bytes, Files.readAllBytes(source.toPath())));
            check(LibraryCatalog.scan(root).books.isEmpty());
            check(RemovedBooks.list(root).get(0).title.equals(book.title));
            check(!new File(saved,"content").exists() && !new File(saved,"original.epub").exists());
            File renamed = new File(temp,"renamed.epub");
            check(source.renameTo(renamed));
            EpubBook copy = EpubParser.importBook(new FileInputStream(renamed), root);
            check(!saved.exists() && copy.id.equals(id));
            check(ReadingPosition.load(copy.directory,"").offset==731);
            check(CoverChoice.load(copy.directory).color==3);
            check(copy.addedAt==book.addedAt && copy.lastRead>0);
            check(new File(copy.directory,"usage.properties").isFile());
            try { RemovedBooks.erase(root,id); throw new AssertionError(); } catch (IOException ok) { check(copy.directory.exists()); }
            check(copy.directory.renameTo(saved)); // interruption after hide
            RemovedBooks.recover(root);
            check(!new File(saved,"content").exists() && new File(saved,"position.properties").exists());
            RemovedBooks.erase(root,id);
            check(RemovedBooks.list(root).isEmpty());
            EpubBook fresh = EpubParser.importBook(new FileInputStream(renamed),root);
            check(ReadingPosition.load(fresh.directory,"").offset==0);
            check(CoverChoice.load(fresh.directory).color==-1 && fresh.lastRead==0);
            System.out.println(count+" removal checks passed");
        } finally { EpubParser.deleteTree(temp); }
    }
}
