package com.bookworm.reader;

import java.io.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Portable user data. Input paths are identifiers only, never extraction paths. */
final class ReadingBackup {
    static final long LIMIT=1024L*1024*1024;
    static final int MAX_RECORD=4*1024*1024;
    static final String[] RECORDS={"position.properties","usage.properties","cover.properties",Journal.STATUS,Journal.FILE};
    static final String FORMAT="BOOKWORM-1";
    static final class Plan {
        int books, epubs, entries;
        Properties prefs;
    }
    private static void check(boolean good) throws IOException {
        if(!good)throw new IOException("Invalid, damaged or unsupported backup");
    }
    private static MessageDigest digest() {
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    static String copy(InputStream in,OutputStream out,long limit) throws IOException {
        MessageDigest md=digest(); byte[] buf=new byte[16384];int n;
        while((n=in.read(buf))!=-1){
            limit-=n; if(limit<0)throw new IOException("Backup size limit exceeded");
            md.update(buf,0,n);if(out!=null)out.write(buf,0,n);
        }
        StringBuilder hex=new StringBuilder();
        for(byte b:md.digest())hex.append(String.format(Locale.US,"%02x",b&255));
        return hex.toString();
    }
    private static byte[] encode(Properties p)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();p.store(out,null);
        check(out.size()<=MAX_RECORD);return out.toByteArray();
    }
    private static void put(ZipOutputStream z,Properties manifest,String name,Properties data)throws IOException{
        z.putNextEntry(new ZipEntry(name));
        String hash=copy(new ByteArrayInputStream(encode(data)),z,MAX_RECORD);
        z.closeEntry();manifest.setProperty(name,hash);
    }
    private static Properties read(ZipFile z,String name,Properties manifest)throws IOException{
        ZipEntry entry=z.getEntry(name);check(entry!=null);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(InputStream in=z.getInputStream(entry)){
            String hash=copy(in,bytes,MAX_RECORD);
            if(manifest!=null)check(hash.equals(manifest.getProperty(name)));
        }
        Properties data=new Properties();
        try{data.load(new ByteArrayInputStream(bytes.toByteArray()));}catch(IllegalArgumentException e){throw new IOException(e);}
        return data;
    }
    static void export(File root,File file,Properties prefs,boolean full)throws IOException{
        Properties manifest=new Properties();manifest.setProperty("format",FORMAT);
        synchronized(EpubParser.class){
            try(ZipOutputStream z=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(file)))){
                z.setLevel(1);
                put(z,manifest,"preferences",prefs);
                File[] folders=root.listFiles();check(folders!=null);
                for(File folder:folders){
                    if(!folder.getName().matches("(\\.removed-)?[0-9a-f]{64}"))continue;
                    String id=folder.getName().replace(".removed-","");
                    if(!id.equals(folder.getName()) && new File(root,id).exists()) continue;
                    Properties meta=LibraryFiles.read(new File(folder,"book.properties"));
                    check(id.equals(meta.getProperty("id")));
                    Properties slim=new Properties();
                    for(String k:new String[]{"id","title","author","addedAt"})slim.setProperty(k,meta.getProperty(k,""));
                    put(z,manifest,id+"/book",slim);
                    for(String key:RECORDS){
                        if(key.equals("position.properties")&&!new File(folder,key).exists()&&new File(folder,"position.previous").exists()){
                            put(z,manifest,id+"/"+key,LibraryFiles.read(new File(folder,"position.previous")));continue;
                        }
                        Properties record=Journal.read(folder,key);
                        if(!record.isEmpty())put(z,manifest,id+"/"+key,record);
                    }
                    if(full && id.equals(folder.getName())){
                        String entry=id+"/epub";
                        z.putNextEntry(new ZipEntry(entry));
                        try(InputStream in=new FileInputStream(new File(folder,"original.epub"))){
                            check(id.equals(copy(in,z,EpubParser.MAX_ARCHIVE)));
                        }
                        z.closeEntry();manifest.setProperty(entry,id);
                    }
                }
                put(z,new Properties(),"manifest",manifest);
            }
        }
    }
    static Plan inspect(File file)throws IOException {
        Plan plan=new Plan();
        try(ZipFile z=new ZipFile(file)){
            check(z.size()<=30000 && file.length()<=LIMIT);
            Properties manifest=read(z,"manifest",null);
            check(FORMAT.equals(manifest.getProperty("format")) && z.size()==manifest.size());
            plan.prefs=read(z,"preferences",manifest);
            HashSet<String> seen=new HashSet<>();
            long remaining=LIMIT;
            Enumeration<? extends ZipEntry> all=z.entries();
            while(all.hasMoreElements()){
                ZipEntry e=all.nextElement();String name=e.getName();
                check(seen.add(name)&&e.getSize()>=0&&e.getSize()<=EpubParser.MAX_ARCHIVE);
                remaining-=e.getSize();check(remaining>=0);
                if(name.equals("manifest")||name.equals("preferences"))continue;
                check(name.matches("[0-9a-f]{64}/[a-z.]+"));
                String id=name.substring(0,64), key=name.substring(65);
                check(z.getEntry(id+"/book")!=null);
                if(key.equals("epub")){
                    try(InputStream in=z.getInputStream(e)){
                        check(id.equals(manifest.getProperty(name))&&id.equals(copy(in,null,EpubParser.MAX_ARCHIVE)));
                    }
                    plan.epubs++;continue;
                }
                Properties p=read(z,name,manifest);
                if(key.equals("book")){
                    check(id.equals(p.getProperty("id")) && p.containsKey("title") && p.containsKey("author"));
                    plan.books++;
                } else if(key.equals(Journal.FILE)){
                    for(String k:p.stringPropertyNames()){
                        Journal.Entry item=Journal.Entry.decode(k,p.getProperty(k));
                        EpubParser.safeFile(file.getParentFile(),item.chapter);
                        plan.entries++;
                    }
                } else if(key.equals(Journal.STATUS))check(Arrays.asList(Journal.STATES).contains(p.getProperty("state")));
                else if(key.equals("position.properties")){
                    EpubParser.safeFile(file.getParentFile(),p.getProperty("chapter"));
                    int offset=Integer.parseInt(p.getProperty("offset"));check(offset>=0&&offset<=EpubParser.MAX_ENTRY);
                } else if(key.equals("usage.properties"))check(Long.parseLong(p.getProperty("lastRead"))>=0);
                else if(key.equals("cover.properties")){
                    CoverChoice.Override.valueOf(p.getProperty("policy",""));
                    int c=Integer.parseInt(p.getProperty("color","-1"));check(c>=-1 && c<CoverChoice.COLORS.length);
                } else check(false);
            }
        } catch(IllegalArgumentException e){throw new IOException("Invalid backup record",e);}
        return plan;
    }
    // Add missing data only. An interrupted merge can be run again without duplicating entries.
    static void merge(File root,File file)throws IOException{
        inspect(file);
        synchronized(EpubParser.class){
            check(root.isDirectory()||root.mkdirs());
            try(ZipFile z=new ZipFile(file)){
                Properties manifest=read(z,"manifest",null);
                for(String name:manifest.stringPropertyNames()){
                    if(!name.endsWith("/book"))continue;
                    String id=name.substring(0,64);
                    File folder=new File(root,id);
                    if(!folder.exists())folder=new File(root,".removed-"+id);
                    if (!folder.getCanonicalFile().getParentFile().equals(root.getCanonicalFile()))throw new IOException("Invalid folder");
                    if(!folder.exists()){
                        File tmp=new File(root,".import-"+UUID.randomUUID());
                        check(tmp.mkdir());
                        try{
                            LibraryFiles.write(new File(tmp,"book.properties"),read(z,name,manifest));
                            check(tmp.renameTo(folder));
                        }finally{if(tmp.exists())EpubParser.deleteTree(tmp);}
                    }
                    check(id.equals(LibraryFiles.read(new File(folder,"book.properties")).getProperty("id")));
                    for(String key:RECORDS){
                        String path=id+"/"+key;
                        if(z.getEntry(path)==null)continue;
                        Properties local=Journal.read(folder,key);
                        if(!local.isEmpty()&&!key.equals(Journal.FILE))continue;
                        if(key.equals("position.properties")&&new File(folder,"position.previous").exists())continue;
                        Properties incoming=read(z,path,manifest);
                        int before=local.size();
                        for(String k:incoming.stringPropertyNames())if(!local.containsKey(k))local.put(k,incoming.get(k));
                        if(local.size()!=before)LibraryFiles.write(new File(folder,key),local);
                    }
                    ZipEntry epub=z.getEntry(id+"/epub");
                    if(epub!=null&&!new File(root,id).exists()){
                        try(InputStream in=z.getInputStream(epub)){EpubParser.importBook(in,root);}
                    }
                }
            }
        }
    }
}
