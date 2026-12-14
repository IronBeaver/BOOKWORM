package com.bookworm.reader;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.widget.*;
import java.io.*;
import java.util.*;

final class BackupPicker {
    private static final int PERSONAL=710, FULL=711, RESTORE=712;
    private final SettingsActivity a;
    private static final String[] GROUPS={"reading","appearance","bookshelf"};
    private static final Set<String> STRINGS=new HashSet<>(Arrays.asList("reading.font_id","reading.palette_id","appearance.cover_policy","bookshelf.sort","bookshelf.presentation"));
    private static final Set<String> NUMBERS=new HashSet<>(Arrays.asList("reading.size","reading.margin","reading.spacing","reading.scroll_mode","reading.orientation","appearance.background","appearance.text","appearance.accent","appearance.size"));
    private static final Set<String> FLAGS=new HashSet<>(Arrays.asList("reading.paged","reading.serif","reading.continue_on_launch","reading.controls_on_open","reading.show_progress","appearance.classic","appearance.serif","bookshelf.depth"));
    BackupPicker(SettingsActivity owner){a=owner;}
    private Properties preferences(){
        Properties result=new Properties();
        for(String g:GROUPS) for(Map.Entry<String,?> pair:a.getSharedPreferences(g,0).getAll().entrySet()){
            String key=g+"."+pair.getKey();
            if(STRINGS.contains(key)||NUMBERS.contains(key)||FLAGS.contains(key))result.setProperty(key,String.valueOf(pair.getValue()));
        }
        return result;
    }
    private void settings(Properties p,boolean apply)throws IOException{
        for(String g:GROUPS){
            SharedPreferences prefs=a.getSharedPreferences(g,0);
            SharedPreferences.Editor edit=prefs.edit();
            for(String key:p.stringPropertyNames()){
                if(!key.startsWith(g+"."))continue;
                String shortKey=key.substring(g.length()+1),value=p.getProperty(key);
                if(value.length()>128)throw new IOException();
                if(NUMBERS.contains(key))edit.putInt(shortKey,Integer.parseInt(value));
                else if(FLAGS.contains(key)){
                    if(!value.equals("true")&&!value.equals("false"))throw new IOException();
                    edit.putBoolean(shortKey,Boolean.parseBoolean(value));
                } else if(STRINGS.contains(key))edit.putString(shortKey,value);
            }
            if(apply&&!edit.commit())throw new IOException();
        }
    }
    void menu(){
        new AlertDialog.Builder(a).setTitle("Backup & restore")
                .setItems(new String[]{"Back up personal data","Back up with EPUBs","Restore a backup"},(d,i)->{
                    if(i==2)pick(RESTORE);
                    else new AlertDialog.Builder(a).setTitle("Save an unencrypted backup?")
                            .setMessage("Includes positions, journal, cover choices, status and settings"+(i==1?" plus books on your shelf.":". EPUBs are excluded.")+
                                    " Select a private local folder. Anyone with this file can read your notes. Dragon pairing stays on this device.")
                            .setNegativeButton("Cancel",null).setPositiveButton("Choose location",(x,w)->pick(i==1?FULL:PERSONAL)).show();
                }).setNegativeButton("Close",null).show();
    }
    private void pick(int code){
        Intent intent=new Intent(code==RESTORE?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(code==RESTORE?"*/*":"application/octet-stream")
                .putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        if(code!=RESTORE)intent.putExtra(Intent.EXTRA_TITLE,"BOOKWORM-"+(code==FULL?"library-":"journal-")+System.currentTimeMillis()+".bookworm");
        try{a.startActivityForResult(intent,code);}catch(ActivityNotFoundException e){message("No compatible file picker found.");}
    }
    private void message(String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    private boolean alive(){return !a.isFinishing()&&!a.isDestroyed();}
    private interface Task {void run() throws Exception;}
    private void work(Task task,String failure) {
        ProgressDialog wait=ProgressDialog.show(a,null,"Checking reading data…",true,false);
        new Thread(()->{
            try{task.run();}
            catch(Exception error){a.runOnUiThread(()->{if(alive())message(failure);});}
            finally{a.runOnUiThread(()->{if(alive())wait.dismiss();});}
        },"Bookworm-backup").start();
    }
    void result(int code, Uri uri) {
        if(code<PERSONAL||code>RESTORE||uri==null||!"content".equals(uri.getScheme()))return;
        work(()->{
            File tmp=File.createTempFile("bw-", ".zip",a.getCacheDir());
            boolean preview=false;
            try{
                if(code==RESTORE){
                    try(InputStream in=a.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(tmp)){
                        ReadingBackup.copy(in,out,ReadingBackup.LIMIT);
                    }
                    ReadingBackup.Plan p=ReadingBackup.inspect(tmp);
                    settings(p.prefs,false);
                    a.runOnUiThread(()->{if(alive())preview(tmp,p);else tmp.delete();});
                    preview=true;
                }else{
                    ReadingBackup.export(LibraryStore.root(a),tmp,preferences(),code==FULL);
                    ReadingBackup.Plan p=ReadingBackup.inspect(tmp);
                    try(InputStream in=new FileInputStream(tmp);OutputStream out=a.getContentResolver().openOutputStream(uri,"wt")){
                        if(out==null)throw new IOException();
                        ReadingBackup.copy(in,out,ReadingBackup.LIMIT);
                    }
                    a.runOnUiThread(()->{if(alive())message("Backup saved · "+p.books+" book records and "+p.epubs+" EPUBs");});
                }
            }finally{if(!preview)tmp.delete();}
        },code==RESTORE?"Cannot read or validate this backup. Nothing restored.":"Backup failed. Check space and choose another location.");
    }
    private void preview(File file,ReadingBackup.Plan plan) {
        CheckBox prefs=new CheckBox(a);prefs.setText("Also apply appearance and reading preferences");
        boolean[] accepted={false};
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Merge reading data?")
                .setMessage(plan.books+" book records · "+plan.entries+" journal entries · "+plan.epubs+" EPUBs\n\nExisting positions, status and cover choices win. Missing entries are added. Books without EPUBs reconnect when you import the same files.")
                .setView(prefs).setNegativeButton("Cancel",null).setPositiveButton("Merge",(d,i)->{
                    accepted[0]=true; boolean apply=prefs.isChecked();
                    work(()->{
                        try{
                            ReadingBackup.merge(LibraryStore.root(a),file);
                            if(apply)settings(plan.prefs,true);
                            a.runOnUiThread(()->{if(alive()){message("Reading data merged");a.finish();}});
                        }finally{file.delete();}
                    },"Merge incomplete. Existing records kept. You can retry this backup.");
                }).create();
        dialog.setOnDismissListener(d->{if(!accepted[0])file.delete();});
        dialog.show();
    }
}
