package com.bookworm.reader;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/** One property per stable entry, with book-relative UTF-16 offsets. */
final class Journal {
    static final String[] STATES = {"Unread","Currently reading","Completed","Rereading"};
    static final String[] COLORS = {"Honey","Mint","Sky","Rose"};
    static final String FILE = "journal.properties", STATUS = "status.properties";
    static final class Entry {
        final String id, chapter, quote, text;
        final int offset, color;
        Entry(String id, String chapter, int offset, int color, String quote, String text) {
            this.id=id; this.chapter=chapter; this.offset=offset; this.color=color; this.quote=quote; this.text=text;
        }
        String kind() { return color >= 0 ? "Highlight" : color == -1 ? "Note" : "Bookmark"; }
        String encode() { return offset+"\0"+color+"\0"+chapter+"\0"+quote+"\0"+text; }
        Entry edit(String value) { return new Entry(id,chapter,offset,color,quote,value); }
        static Entry decode(String key,String value) throws IOException {
            try {
                String[] x=value.split("\0",5);
                int pos=Integer.parseInt(x[0]), c=Integer.parseInt(x[1]);
                if (!UUID.fromString(key).toString().equals(key) || pos<0 || pos>16777216 ||
                        c < -2 || c>=COLORS.length || x[2].isEmpty() || x[2].length()>4096 ||
                        x[3].length()>8192 || x[4].length()>16000 || (c>=0 && x[3].isEmpty()))
                    throw new IllegalArgumentException();
                return new Entry(key,x[2],pos,c,x[3],x[4]);
            } catch (RuntimeException e) { throw new IOException("Invalid journal entry",e); }
        }
    }
    static Properties read(File folder, String name) throws IOException {
        File f=new File(folder,name);
        return f.exists() || new File(folder,name+".previous").exists() ? LibraryFiles.read(f) : new Properties();
    }
    static int status(EpubBook book) {
        try {
            String value=read(book.directory,STATUS).getProperty("state");
            int i=Arrays.asList(STATES).indexOf(value);
            if(i>=0) return i;
        } catch(IOException | IllegalArgumentException ignored) {}
        return book.lastRead>0 ? 1 : 0;
    }
    static void set(EpubBook b,int state) throws IOException {
        Properties p=new Properties(); p.setProperty("state",STATES[state]);
        LibraryFiles.write(new File(b.directory,STATUS),p);
    }
    static List<Entry> entries(EpubBook b) throws IOException {
        Properties p=read(b.directory,FILE);
        List<Entry> result=new ArrayList<>();
        for (String key:p.stringPropertyNames()) result.add(Entry.decode(key,p.getProperty(key)));
        Collections.sort(result,(x,y)->{
            int d=b.chapters.indexOf(x.chapter)-b.chapters.indexOf(y.chapter);
            return d!=0 ? d : x.offset-y.offset;
        });
        return result;
    }
    static synchronized void change(EpubBook book,Entry item,boolean remove) throws IOException {
        Properties p=read(book.directory,FILE);
        if(remove) p.remove(item.id);
        else {
            Entry.decode(item.id,item.encode());
            p.setProperty(item.id,item.encode());
        }
        LibraryFiles.write(new File(book.directory,FILE),p);
    }
    static void search(EpubBook b,String query,List<Entry> hits,java.util.concurrent.atomic.AtomicBoolean cancelled) throws IOException {
        StringBuilder pattern=new StringBuilder();
        for(String part:query.trim().split("\\s+")) {
            if(pattern.length()>0) pattern.append("[\\s\\u00a0]+");
            pattern.append(Pattern.quote(part));
        }
        if(query.trim().isEmpty()) return;
        Pattern find=Pattern.compile(pattern.toString(),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
        for(String chapter:b.chapters) {
            if(cancelled.get()) return;
            String s=EpubHtml.searchText(b,chapter);
            Matcher m=find.matcher(s);
            while(m.find()) {
                if(cancelled.get() || hits.size()>=201) return;
                int start=m.start(), end=m.end();
                String context=s.substring(Math.max(0,start-42),Math.min(s.length(),end+65)).replaceAll("\\s+"," ");
                hits.add(new Entry("",chapter,start,-3,m.group(),context));
            }
        }
    }
}
