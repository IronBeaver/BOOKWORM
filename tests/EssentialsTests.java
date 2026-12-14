package com.bookworm.reader;

import java.io.*;
import java.util.*;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

public class EssentialsTests {
    static int checks;
    static void check(boolean ok) { if(!ok)throw new AssertionError("Check "+(checks+1));checks++; }
    public static void main(String[] args)throws Exception{
        File temp=Files.createTempDirectory("bw-journal").toFile();
        File file=new File("app/src/main/assets/books/frankenstein.epub");
        try {
            File root=new File(temp,"library");
            EpubBook b=EpubParser.importBook(new FileInputStream(file),root);
            List<Journal.Entry> hits=new ArrayList<>();
            Journal.search(b,"fRaNkEnSteIn",hits,new AtomicBoolean());
            check(hits.size()>2);
            Journal.Entry m=hits.get(0);
            check(EpubHtml.searchText(b,m.chapter).startsWith(m.quote,m.offset));
            check(Journal.status(b)==0);
            Journal.set(b,2);
            check(Journal.status(b)==2);
            new ReadingPosition(m.chapter,m.offset).save(b.directory);
            new CoverChoice(CoverChoice.Override.LEATHER,2).save(b.directory);
            for(int i=-2;i<=3;i++)Journal.change(b,new Journal.Entry(UUID.randomUUID().toString(),m.chapter,m.offset,i,m.quote,"line\n2 & \u2605"),false);
            check(Journal.entries(b).size()==6);
            Properties prefs=new Properties();prefs.setProperty("reading.size","24");
            File full=new File(temp,"full.zip"),small=new File(temp,"data.zip");
            ReadingBackup.export(root,full,prefs,true);
            ReadingBackup.export(root,small,prefs,false);
            check(ReadingBackup.inspect(full).epubs==1);
            check(ReadingBackup.inspect(small).epubs==0);
            check(ReadingBackup.inspect(full).prefs.equals(prefs));
            File target=new File(temp,"new");
            ReadingBackup.merge(target,full);
            EpubBook c=EpubBook.load(new File(target,b.id));
            check(Journal.entries(c).size()==6);
            check(Journal.status(c)==2 && CoverChoice.load(c.directory).color==2);
            check(ReadingPosition.load(c.directory,"").chapter.equals(m.chapter));
            Journal.Entry edited=Journal.entries(c).get(0).edit("updated");
            Journal.change(c,edited,false);
            Journal.set(c,3);
            ReadingBackup.merge(target,full);
            check(Journal.entries(c).size()==6 && Journal.status(c)==3);
            check(Journal.read(c.directory,Journal.FILE).getProperty(edited.id).equals(edited.encode()));
            Journal.change(c,edited,true);check(Journal.entries(c).size()==5);
            RemovedBooks.remove(target,c);
            c=EpubParser.importBook(new FileInputStream(file),target);
            check(Journal.entries(c).size()==5 && Journal.status(c)==3);
            File other=new File(temp,"empty");
            ReadingBackup.merge(other,small);
            check(RemovedBooks.list(other).size()==1);
            c=EpubParser.importBook(new FileInputStream(file),other);
            check(Journal.entries(c).size()==6);
            try(RandomAccessFile corrupt=new RandomAccessFile(full,"rw")){corrupt.setLength(full.length()/2);}
            try {ReadingBackup.merge(target,full);throw new AssertionError("truncation");}
            catch(IOException expected){check(Journal.entries(EpubBook.load(new File(target,b.id))).size()==5);}
            System.out.println(checks+" journal/search/restore checks passed");
        }finally{EpubParser.deleteTree(temp);}
    }
}
