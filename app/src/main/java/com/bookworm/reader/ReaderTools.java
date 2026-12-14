package com.bookworm.reader;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.text.InputFilter;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;

final class ReaderTools {
    final ReaderActivity owner;
    final EpubBook book;
    private final ExecutorService worker;
    volatile List<Journal.Entry> saved = Collections.emptyList();
    volatile int status;
    Journal.Entry match;
    ReaderTools(ReaderActivity owner, EpubBook book, ExecutorService worker) throws IOException {
        this.owner=owner; this.book=book; this.worker=worker;
        try { saved=Journal.entries(book); }
        catch (IOException | IllegalArgumentException e) {
            journalUnavailable=true;
            toast("Cannot read annotations. Changes are disabled for this book.");
        }
        status=Journal.status(book);
    }
    String marks(String chapter) {
        JSONArray out=new JSONArray();
        for(Journal.Entry m:saved) if(m.color>=0 && chapter.equals(m.chapter))
            out.put(new JSONArray().put(m.offset).put(m.quote).put(m.color));
        if(match!=null && chapter.equals(match.chapter))
            out.put(new JSONArray().put(match.offset).put(match.quote).put(4));
        return out.toString().replace("\u2028","\\u2028").replace("\u2029","\\u2029");
    }
    void toast(String message) { Toast.makeText(owner,message,Toast.LENGTH_SHORT).show(); }
    interface Pick {void choose(int index);}
    void menu(String title,List<String> items,Pick pick) {
        ShelfUi.show(owner,new AlertDialog.Builder(owner).setCustomTitle(ShelfUi.dialogTitle(owner,title))
                .setAdapter(ShelfUi.menuAdapter(owner,items.toArray(new String[0]),false),(d,i)->pick.choose(i))
                .setNegativeButton("Close",null).create());
    }
    void open(ReadingPosition here) {
        ArrayList<String> items=new ArrayList<>(Arrays.asList("Add bookmark","Write a note","Bookmarks","Highlights","Notes",
                "Search this book","Reading status · "+Journal.STATES[status]));
        if(BundledBook.includes(owner,book.id)) items.add("Frankenstein source and license");
        menu("Reader tools",items,i->{
            if(i<2) write(new Journal.Entry(UUID.randomUUID().toString(),here.chapter,here.offset,i-2,"",""));
            else if(i<=4) list(i-2);
            else if(i==5) search();
            else if(i==6) menu("Reading status",Arrays.asList(Journal.STATES),this::status);
            else owner.sourceNotice();
        });
    }
    void finishBook() {
        ShelfUi.show(owner,new AlertDialog.Builder(owner).setCustomTitle(ShelfUi.dialogTitle(owner,"Mark as finished?"))
                .setView(ShelfUi.message(owner,book.title)).setNegativeButton("Cancel",null)
                .setPositiveButton("Completed",(d,i)->status(2)).create());
    }
    void status(int state) {
        worker.execute(()->{
            try {
                Journal.set(book,state); status=state;
                owner.runOnUiThread(()->{if(alive()){toast(Journal.STATES[state]);owner.repaint();}});
            } catch(IOException e){error();}
        });
    }
    boolean alive(){return !owner.isFinishing()&&!owner.isDestroyed();}
    void error(){owner.runOnUiThread(()->{if(alive())toast("Could not access saved reading data.");});}
    void selected(String path,int offset,String quote,boolean note) {
        String id=UUID.randomUUID().toString();
        if(note) write(new Journal.Entry(id,path,offset,-1,quote,""));
        else menu("Highlight colour",Arrays.asList(Journal.COLORS),color->
                change(new Journal.Entry(id,path,offset,color,quote,""),false));
    }
    private boolean journalUnavailable;
    void change(Journal.Entry item,boolean remove) {
        if(journalUnavailable){error();return;}
        worker.execute(()->{
            try {
                Journal.change(book,item,remove);
                saved=Journal.entries(book);
                owner.runOnUiThread(()->{
                    if(!alive())return;
                    toast(item.kind()+(remove?" deleted":" saved"));
                    if(item.color>=0)owner.repaint();
                });
            }catch(IOException e){error();}
        });
    }
    String place(Journal.Entry e) {
        int index=book.chapters.indexOf(e.chapter);
        return (index<0?"Linked text":"Section "+(index+1))+" · "+e.offset;
    }
    EditText field(String hint,int max) {
        EditText input=new EditText(owner);
        input.setHint(hint); input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        input.setMaxLines(7);input.setTextColor(owner.appearance.text);
        input.setHintTextColor(ShelfPresentation.muted(owner.appearance));
        return input;
    }
    void write(Journal.Entry item) {
        boolean bookmark=item.color==-2;
        EditText input=field(bookmark?place(item):"Your note",bookmark?160:16000);
        input.setText(item.text); input.setSingleLine(bookmark);
        LinearLayout body=owner.column();
        if(!item.quote.isEmpty()) {
            TextView q=owner.text(item.quote,false);q.setMaxLines(3);body.addView(q);
        }
        body.addView(input);
        AlertDialog d=new AlertDialog.Builder(owner).setCustomTitle(ShelfUi.dialogTitle(owner,bookmark?"Name bookmark":"Note"))
                .setView(body).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
        ShelfUi.show(owner,d);
        d.getButton(-1).setOnClickListener(v->{
            String text=input.getText().toString().trim();
            if(text.isEmpty()&&!bookmark){input.setError("Enter a note");return;}
            change(item.edit(text.isEmpty()?place(item):text),false); d.dismiss();
        });
    }
    void list(int type) {
        List<Journal.Entry> items=new ArrayList<>(); List<String> rows=new ArrayList<>();
        for(Journal.Entry e:saved) {
            if((e.color==-2?0:e.color>=0?1:2)!=type) continue;
            String line=e.color>=0?e.quote:e.text;
            rows.add((e.color>=0?Journal.COLORS[e.color]+" · ":"")+place(e)+"\n"+
                    (line.length()>92?line.substring(0,92)+"…":line));
            items.add(e);
        }
        if(items.isEmpty()){toast(new String[]{"No bookmarks yet","Select text and choose Highlight","No notes yet"}[type]);return;}
        menu(new String[]{"Bookmarks","Highlights","Notes"}[type],rows,i->detail(items.get(i)));
    }
    void detail(Journal.Entry e) {
        AlertDialog.Builder b=new AlertDialog.Builder(owner).setCustomTitle(ShelfUi.dialogTitle(owner,e.kind()+" · "+place(e)))
                .setView(ShelfUi.message(owner,(e.quote.isEmpty()?"":e.quote+"\n\n")+e.text))
                .setPositiveButton("Go to",(d,i)->owner.jump(e))
                .setNegativeButton("Delete",(d,i)->new AlertDialog.Builder(owner).setTitle("Delete this "+e.kind().toLowerCase(Locale.US)+"?")
                        .setNegativeButton("Cancel",null).setPositiveButton("Delete",(c,w)->change(e,true)).show());
        if(e.color<0)b.setNeutralButton("Edit",(d,i)->write(e));
        else b.setNeutralButton("Add note",(d,i)->selected(e.chapter,e.offset,e.quote,true));
        ShelfUi.show(owner,b.create());
    }
    void search() {
        EditText query=field("Word or phrase",128); query.setSingleLine();
        ShelfUi.show(owner,new AlertDialog.Builder(owner).setCustomTitle(ShelfUi.dialogTitle(owner,"Search this book"))
                .setView(query).setNegativeButton("Cancel",null).setPositiveButton("Find",(d,i)->find(query.getText().toString().trim())).create());
    }
    void find(String query) {
        if(query.isEmpty())return;
        AtomicBoolean cancel=new AtomicBoolean();
        ProgressDialog progress=ProgressDialog.show(owner,null,"Searching this book…",true,true,d->cancel.set(true));
        List<Journal.Entry> hits=new ArrayList<>();
        new Thread(()->{
            boolean complete=true;
            try { Journal.search(book,query,hits,cancel); } catch(Exception e){complete=false;}
            boolean success=complete;
            owner.runOnUiThread(()->{
                if(!alive()||cancel.get())return;
                progress.dismiss();
                if(!success){toast("Could not search this book.");return;}
                if(hits.isEmpty()){toast("No matches");return;}
                List<String> rows=new ArrayList<>();
                for(int i=0;i<Math.min(200,hits.size());i++)rows.add(place(hits.get(i))+"\n"+hits.get(i).text);
                menu(hits.size()>200?"First 200 matches":hits.size()+" matches",rows,i->owner.jump(hits.get(i)));
            });
        },"Bookworm-search").start();
    }
}
