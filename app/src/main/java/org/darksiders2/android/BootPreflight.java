package org.darksiders2.android;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

final class BootPreflight {
    static final int MAX_MODULES=32, MAX_CHILDREN=20000;
    private static final String[] COLS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
    private static final class Entry {
        final String id,name;
        final boolean directory;
        final long size;
        Entry(String id,String name,boolean directory,long size){this.id=id;this.name=name;this.directory=directory;this.size=size;}
    }
    private final ContentResolver resolver;
    private final Uri tree;
    private final StringBuilder log=new StringBuilder("GAME BOOT PREFLIGHT — 0.14.0-alpha.1\n");
    private int visited=0;
    private final List<NativeLinkPlan.Unit> nativeUnits=new ArrayList<>();
    private long retainedBytes=0;
    private boolean nativeBudgetExceeded=false;
    private final ModuleLayout layout=new ModuleLayout();
    private final List<ElfLinkAnalysis.Module> linkModules=new ArrayList<>();
    BootPreflight(ContentResolver resolver,Uri tree){this.resolver=resolver;this.tree=tree;}
    private static void cancelled()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");
    }
    private void line(String s){log.append(s).append('\n');}
    private List<Entry> children(String id)throws IOException{
        cancelled();
        Uri u=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        List<Entry> entries=new ArrayList<>();
        try(Cursor c=resolver.query(u,COLS,null,null,null)){
            if(c==null)throw new IOException("Folder unreadable");
            while(c.moveToNext()){
                cancelled();
                if(++visited>MAX_CHILDREN)throw new IOException("Directory entry budget exceeded");
                String child=c.getString(0),name=c.getString(1);
                if(child==null||name==null)throw new IOException("Invalid document entry");
                entries.add(new Entry(child,name,Document.MIME_TYPE_DIR.equals(c.getString(2)),c.isNull(3)?-1:c.getLong(3)));
            }
        }
        entries.sort(Comparator.comparing(e->e.name));return entries;
    }
    private static Entry folder(List<Entry> entries,String name)throws IOException{
        Entry result=null;
        for(Entry e:entries)if(e.directory&&e.name.equalsIgnoreCase(name)){
            if(result!=null)throw new IOException("Ambiguous folder: "+name);
            result=e;
        }
        return result;
    }
    private BootGraph.Module stage(Entry e)throws IOException{
        cancelled();
        Runtime rt=Runtime.getRuntime();
        long free=rt.maxMemory()-(rt.totalMemory()-rt.freeMemory());
        int fileBudget=(int)Math.min(NsoLoader.MAX_FILE,Math.max(0,free/4));
        int imageBudget=(int)Math.min(NsoLoader.MAX_IMAGE,Math.max(0,free/3));
        if(fileBudget<256 || e.size>fileBudget)throw new IOException("File exceeds diagnostic budget");
        Uri u=DocumentsContract.buildDocumentUriUsingTree(tree,e.id);
        byte[] bytes;
        try(InputStream in=resolver.openInputStream(u)){
            if(in==null)throw new IOException("Module unreadable");
            bytes=in.readNBytes(fileBudget+1);
        }
        cancelled();
        if(bytes.length>fileBudget || (e.size>=0&&bytes.length!=e.size))throw new IOException("Module size invalid or changed");
        NsoLoader.Image image=NsoLoader.load(bytes,imageBudget);
        ModuleLayout.Region region=layout.reserve(e.name,image.bytes.length);
        line("    Simulated base: 0x"+Long.toHexString(region.base));
        ModMetadata.Result meta=ModMetadata.inspect(image);
        boolean parsed=meta.state.equals("parsed (read-only)");
        line("  "+e.name+": staged "+image.bytes.length+" bytes; "+meta.state);
        line("    RELA/PLT/RELR bytes: "+meta.relaBytes+"/"+meta.pltBytes+"/"+meta.relrBytes);
        try{
            ElfLinkAnalysis.Module link=ElfLinkAnalysis.parse(e.name,image);
            linkModules.add(link);line("    "+link.summary());
            long remaining=rt.maxMemory()-(rt.totalMemory()-rt.freeMemory());
            if(!nativeBudgetExceeded&&image.bytes.length<=NativeLinkPlan.MAX_BYTES-retainedBytes&&remaining>16L*1024*1024){
                nativeUnits.add(new NativeLinkPlan.Unit(image,link));retainedBytes+=image.bytes.length;
            }else{nativeBudgetExceeded=true;nativeUnits.clear();retainedBytes=0;}
        }catch(InterruptedIOException interrupted){throw interrupted;}
        catch(IOException|RuntimeException failure){line("    ELF64 analysis unavailable: "+failure.getMessage());}
        line("    "+NativeNsoBridge.inspect(image));
        line("    "+SvcInventory.scan(image).summary());
        return new BootGraph.Module(e.name,meta.soname,meta.needed,parsed);
    }
    private String inspectRomfs(Entry root)throws IOException{
        // Test a single real file via SAF; do not mount or extract it.
        ArrayDeque<Entry> queue=new ArrayDeque<>();queue.add(root);
        Map<String,String> paths=new HashMap<>();paths.put(root.id,"");
        Set<String> seen=new HashSet<>();
        while(!queue.isEmpty()){
            cancelled();
            Entry dir=queue.remove();
            if(!seen.add(dir.id))continue;
            for(Entry e:children(dir.id)){
                String path=paths.get(dir.id)+"/"+e.name;
                if(path.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1024)continue;
                if(e.directory){if(!paths.containsKey(e.id)){paths.put(e.id,path);queue.add(e);}}
                else if(e.size!=0){
                    Uri u=DocumentsContract.buildDocumentUriUsingTree(tree,e.id);
                    try(InputStream in=resolver.openInputStream(u)){
                        if(in!=null&&in.read()!=-1)return new RomfsAccess(resolver,tree,root.id).probe(path);
                    }
                }
            }
        }
        return "ROMFS IPC PROBE: no readable nonempty resource";
    }
    String run(){
        try{
            line("01 — Folder discovery");
            List<Entry> roots=children(DocumentsContract.getTreeDocumentId(tree));
            Entry exe=folder(roots,"exefs"),rom=folder(roots,"romfs");
            line("  ExeFS directory: "+(exe==null?"missing":"found"));
            line("  RomFS directory: "+(rom==null?"missing":"found"));
            line("02 — Module staging");
            List<BootGraph.Module> modules=new ArrayList<>();
            boolean main=false,rtld=false,bindingPassed=false,constructorsPlanned=false;int rejected=0,candidates=0;
            if(exe!=null){
                for(Entry e:children(exe.id)){
                    cancelled();
                    if(e.directory)continue;
                    Uri u=DocumentsContract.buildDocumentUriUsingTree(tree,e.id);
                    byte[] magic;
                    try(InputStream in=resolver.openInputStream(u)){
                        if(in==null){rejected++;continue;}magic=in.readNBytes(4);
                    }
                    if(magic.length!=4||magic[0]!='N'||magic[1]!='S'||magic[2]!='O'||magic[3]!='0')continue;
                    if(++candidates>MAX_MODULES)throw new IOException("NSO candidate count exceeds budget");
                    try{
                        BootGraph.Module module=stage(e);modules.add(module);
                        main|=e.name.equals("main")||e.name.equals("main.nso");
                        rtld|=e.name.equals("rtld")||e.name.equals("rtld.nso");
                    }catch(InterruptedIOException interrupted){throw interrupted;}
                    catch(IOException|RuntimeException failure){rejected++;line("  "+e.name+": rejected ("+failure.getClass().getSimpleName()+": "+failure.getMessage()+")");}
                }
            }
            line("  Staged/rejected: "+modules.size()+"/"+rejected);
            line("  main candidate: "+main+"; rtld candidate: "+rtld);
            line("03 — Declared dependency matching");
            BootGraph.Result graph=BootGraph.analyze(modules);
            line("  Matched "+graph.resolvedEdges+"/"+graph.declaredEdges+" declared edges");
            for(String issue:graph.issues)line("  "+issue);
            if(graph.complete())line("  Candidate order: "+String.join(" -> ",graph.order));
            line("  "+layout.summary());
            line("  Symbol table coverage: "+linkModules.size()+"/"+modules.size());
            line("  "+LinkCandidates.analyze(linkModules).summary());
            line("  Native multi-module data binding:");
            if(!nativeBudgetExceeded&&rejected==0&&nativeUnits.size()==modules.size()&&!nativeUnits.isEmpty()){
                try{
                    String binding=NativeLinkBridge.run(nativeUnits);line(binding);
                    bindingPassed=binding.contains("NATIVE DATA LINK: PASS\n");
                    if(bindingPassed)try{line(InitializationPlan.build(nativeUnits,NativeLinkPlan.build(nativeUnits),graph).summary());constructorsPlanned=true;}
                    catch(IOException e){line("Constructor plan rejected: "+e.getMessage());}
                }
                catch(Exception|LinkageError e){line("  Link plan rejected: "+e.getMessage());}
            }else line("  Skipped: incomplete module set or aggregate memory budget");
            nativeUnits.clear();retainedBytes=0;
            line("  Full guest linking and execution NOT IMPLEMENTED");
            line("04 — RomFS read probe");
            String resourceReport=rom==null?"ROMFS IPC PROBE: directory missing":inspectRomfs(rom);
            line(resourceReport);
            boolean resource=resourceReport.startsWith("ROMFS IPC PROBE: PASS");
            line("05 — Data preflight: "+(main&&rtld&&resource&&rejected==0&&graph.complete()&&bindingPassed&&constructorsPlanned?"candidate checks passed":"incomplete or rejected"));
        }catch(InterruptedIOException e){line("Cancelled");}
        catch(OutOfMemoryError e){line("Preflight failed: memory budget exhausted");}
        catch(Exception e){line("Preflight stopped: "+e.getClass().getSimpleName()+": "+e.getMessage());}
        line("06 — Guest dynamic linker: BLOCKED (temporary data linking is not execution)");
        line("07 — Horizon guest SVC interception / real IPC services / scheduler / TLS: BLOCKED (IPC and kernel fixtures only)");
        line("08 — NVN/Maxwell translation: BLOCKED");
        line("09 — Original game entry point: NOT CALLED");
        line("10 — Original main menu: NOT REACHED");
        line("Game identity/version: unverified");
        line("Original game launch: BLOCKED");
        return log.toString();
    }
}
