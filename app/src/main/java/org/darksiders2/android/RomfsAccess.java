package org.darksiders2.android;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

final class RomfsAccess {
    private static final String[] COLS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
    private final ContentResolver resolver;private final Uri tree;private final String root;
    private static native String probeNative(RomfsAccess access,byte[] path);
    private static final class Node{
        final String id,name;final boolean dir;final long size;
        Node(String id,String name,boolean dir,long size){this.id=id;this.name=name;this.dir=dir;this.size=size;}
    }
    RomfsAccess(ContentResolver resolver,Uri tree,String root){this.resolver=resolver;this.tree=tree;this.root=root;}
    static String decode(byte[] path)throws IOException{
        if(path.length>1024)throw new IOException("Path budget");
        String s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(path)).toString();
        if(!s.startsWith("/")||s.indexOf('\\')>=0||s.indexOf('\0')>=0)throw new IOException("Invalid path");
        if(!s.equals("/"))for(String part:s.substring(1).split("/",-1))if(!validName(part))throw new IOException("Invalid path component");
        return s;
    }
    private static boolean validName(String s){
        if(s.isEmpty()||s.equals(".")||s.equals("..")||s.indexOf('/')>=0||s.indexOf('\\')>=0)return false;
        for(int i=0;i<s.length();i++)if(s.charAt(i)<32||s.charAt(i)==127)return false;
        return s.getBytes(StandardCharsets.UTF_8).length<=1024;
    }
    private static void cancelled()throws InterruptedIOException{if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");}
    private List<Node> children(String id)throws IOException{
        cancelled();List<Node> nodes=new ArrayList<>();Set<String> names=new HashSet<>();
        Uri uri=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        try(Cursor c=resolver.query(uri,COLS,null,null,null)){
            if(c==null)throw new IOException("Directory unavailable");
            int visited=0;
            while(c.moveToNext()){
                cancelled();if(++visited>20000)throw new IOException("Directory budget");
                String child=c.getString(0),name=c.getString(1);
                if(child==null||name==null||!validName(name)||!names.add(name))throw new IOException("Invalid or ambiguous directory entry");
                nodes.add(new Node(child,name,Document.MIME_TYPE_DIR.equals(c.getString(2)),c.isNull(3)?-1:c.getLong(3)));
            }
        }
        nodes.sort(Comparator.comparing(n->n.name));return nodes;
    }
    private Node resolve(byte[] path)throws IOException{
        String name=decode(path);Node node=new Node(root,"",true,-1);
        Set<String> seen=new HashSet<>();seen.add(root);
        if(name.equals("/"))return node;
        String[] parts=name.substring(1).split("/");
        if(parts.length>64)throw new IOException("Path depth budget");
        for(String part:parts){
            if(!node.dir)throw new IOException("Not a directory");
            Node found=null;for(Node n:children(node.id))if(n.name.equals(part)){found=n;break;}
            if(found==null||!seen.add(found.id))throw new IOException("Missing or cyclic entry");
            node=found;
        }
        return node;
    }
    public long stat(byte[] path)throws IOException{
        Node n=resolve(path);if(n.dir)return -1;
        if(n.size>=0)return n.size;
        try(ParcelFileDescriptor fd=resolver.openFileDescriptor(DocumentsContract.buildDocumentUriUsingTree(tree,n.id),"r")){
            if(fd==null||fd.getStatSize()<0)throw new IOException("Unknown file size");return fd.getStatSize();
        }
    }
    public byte[] read(byte[] path,long offset,int count)throws IOException{
        cancelled();if(offset<0||count<0||count>65536)throw new IOException("Read bounds");
        Node n=resolve(path);if(n.dir)throw new IOException("Not a file");
        ParcelFileDescriptor fd=resolver.openFileDescriptor(DocumentsContract.buildDocumentUriUsingTree(tree,n.id),"r");
        if(fd==null)throw new IOException("File unavailable");
        try(ParcelFileDescriptor.AutoCloseInputStream in=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
            in.getChannel().position(offset);
            byte[] data=in.readNBytes(count);cancelled();return data;
        }
    }
    public byte[] list(byte[] path)throws IOException{
        Node n=resolve(path);if(!n.dir)throw new IOException("Not a directory");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(Node entry:children(n.id)){
            byte[] name=entry.name.getBytes(StandardCharsets.UTF_8);
            if(out.size()+3+name.length>65536)throw new IOException("Directory snapshot budget");
            out.write(entry.dir?1:0);out.write(name.length&255);out.write(name.length>>>8);out.write(name);
        }
        return out.toByteArray();
    }
    String probe(String path){
        try{System.loadLibrary("ds2runtime");return probeNative(this,path.getBytes(StandardCharsets.UTF_8));}
        catch(LinkageError|RuntimeException e){return "ROMFS IPC PROBE: unavailable: "+e.getMessage();}
    }
}
