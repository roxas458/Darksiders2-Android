package org.darksiders2.android;

import java.io.IOException;
import java.util.*;

final class NativeLinkPlan {
    static final int MAX_MODULES=32;
    static final long MAX_BYTES=64L*1024*1024;
    static final int MAX_WRITES=262144,MAX_SYMBOLS=131072;
    static final class Unit {
        final NsoLoader.Image image;final ElfLinkAnalysis.Module meta;
        Unit(NsoLoader.Image image,ElfLinkAnalysis.Module meta){this.image=image;this.meta=meta;}
    }
    static final class Ref {
        final int module;final ElfLinkAnalysis.Symbol symbol;
        Ref(int module,ElfLinkAnalysis.Symbol symbol){this.module=module;this.symbol=symbol;}
    }
    static final class Result {
        final long[][] rows;
        int relative,bindings,weakZero;
        Result(int count){rows=new long[count][];}
        String summary(){return "Prepared relative: "+relative+"; symbol-dependent: "+bindings+"; unresolved weak zero: "+weakZero;}
    }
    private static void require(boolean ok,String msg)throws IOException{if(!ok)throw new IOException(msg);}
    private static boolean ordinary(ElfLinkAnalysis.Symbol s){return s.type==0||s.type==1||s.type==2;}
    private static boolean defined(ElfLinkAnalysis.Symbol s){return s.section>0&&s.section<0xff00;}
    private static boolean address(Unit u,long v){return ElfLinkAnalysis.backed(u.image,v,1)||ElfLinkAnalysis.writable(u.image,v,1);}
    private static Ref choose(String name,Map<String,List<Ref>> registry)throws IOException{
        Ref strong=null,weak=null;int sc=0,wc=0;
        for(Ref r:registry.getOrDefault(name,Collections.emptyList())){
            if(r.symbol.bind==1){sc++;strong=r;}else{wc++;weak=r;}
        }
        require(sc<=1&&(sc!=0||wc<=1),"Ambiguous symbol: "+name);
        return strong!=null?strong:weak;
    }
    static Result build(List<Unit> units)throws IOException{
        require(!units.isEmpty()&&units.size()<=MAX_MODULES,"Module set budget");
        long bytes=0;int symbols=0,writes=0;
        Set<String> names=new HashSet<>();Map<String,List<Ref>> registry=new HashMap<>();
        for(int i=0;i<units.size();i++){
            Unit u=units.get(i);ElfLinkAnalysis.Module m=u.meta;
            bytes+=u.image.bytes.length;symbols+=m.symbols.size();
            require(bytes<=MAX_BYTES&&symbols<=MAX_SYMBOLS,"Aggregate linker budget");
            require(names.add(m.name),"Duplicate module name");
            require(!m.versioned&&!m.otherRelocations&&m.invalid==0&&m.unsupported==0,"Unsupported/invalid metadata: "+m.name);
            for(ElfLinkAnalysis.Symbol s:m.symbols)if(s.exported()){
                require(address(u,s.value),"Export outside segment: "+s.name);
                registry.computeIfAbsent(s.name,k->new ArrayList<>()).add(new Ref(i,s));
            }
        }
        Result result=new Result(units.size());
        for(int i=0;i<units.size();i++){
            Unit u=units.get(i);ElfLinkAnalysis.Module m=u.meta;
            List<Long> row=new ArrayList<>();Set<Long> targets=new HashSet<>();
            for(ElfLinkAnalysis.Reloc r:m.relativeRecords){
                require(r.type==1027&&r.symbol==0&&address(u,r.addend),"Invalid relative binding");
                add(u,row,targets,r.target,i,r.addend,0);
                result.relative++;require(++writes<=MAX_WRITES,"Aggregate relocation budget");
            }
            for(ElfLinkAnalysis.Reloc r:m.relocs){
                if(r.type==0||r.type==1027)continue;
                require(r.type==257||r.type==1025||r.type==1026,"Unsupported binding kind");
                require(r.symbol>0&&r.symbol<m.symbols.size(),"Invalid symbol index");
                ElfLinkAnalysis.Symbol s=m.symbols.get(r.symbol);
                require(ordinary(s)&&(s.bind==0||s.bind==1||s.bind==2),"Unsupported symbol type/binding");
                Ref ref;
                if(defined(s)&&(s.bind==0||s.visibility!=0)){
                    ref=new Ref(i,s);
                }else if(defined(s)||s.imported()){
                    require(!s.name.isEmpty()&&(defined(s)||s.visibility==0),"Unsupported undefined visibility");
                    ref=choose(s.name,registry);
                    require(ref!=null||(!defined(s)&&s.bind==2),"Missing strong symbol: "+s.name);
                }else throw new IOException("Unsupported symbol section");
                if(ref==null){
                    require(r.addend==0,"Nonzero addend for absent weak symbol");
                    add(u,row,targets,r.target,-1,0,0);result.weakZero++;
                }else{
                    require(s.type==0||ref.symbol.type==0||s.type==ref.symbol.type,"Incompatible symbol type: "+s.name);
                    long finalOffset;
                    try{finalOffset=Math.addExact(ref.symbol.value,r.addend);}catch(ArithmeticException e){throw new IOException("Symbol addend overflow",e);}
                    require(address(units.get(ref.module),ref.symbol.value)&&address(units.get(ref.module),finalOffset),"Symbol/addend outside mapped segment: "+s.name);
                    add(u,row,targets,r.target,ref.module,ref.symbol.value,r.addend);
                }
                result.bindings++;require(++writes<=MAX_WRITES,"Aggregate relocation budget");
            }
            long[] packed=new long[row.size()];for(int j=0;j<packed.length;j++)packed[j]=row.get(j);result.rows[i]=packed;
        }
        return result;
    }
    private static void add(Unit u,List<Long> row,Set<Long> targets,long target,int provider,long offset,long addend)throws IOException{
        require((target&7)==0&&ElfLinkAnalysis.writable(u.image,target,8)&&targets.add(target),"Invalid or overlapping target");
        row.add(target);row.add((long)provider);row.add(offset);row.add(addend);
    }
}
