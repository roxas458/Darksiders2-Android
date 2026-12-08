package org.darksiders2.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class ElfLinkAnalysis {
    static final int MAX_SYMBOLS=32768, MAX_RELOCS=131072;
    static final class Symbol {
        final String name; final int bind,type,visibility,section; final long value,size;
        Symbol(String name,int bind,int type,int visibility,int section,long value,long size){
            this.name=name;this.bind=bind;this.type=type;this.visibility=visibility;this.section=section;this.value=value;this.size=size;
        }
        boolean imported(){return section==0&&(bind==1||bind==2)&&!name.isEmpty();}
        boolean exported(){return section>0&&section<0xff00&&(bind==1||bind==2)&&(visibility==0||visibility==3)&&(type==0||type==1||type==2)&&!name.isEmpty();}
    }
    static final class Reloc {
        final long target,addend; final int symbol,type;
        Reloc(long target,long addend,int symbol,int type){this.target=target;this.addend=addend;this.symbol=symbol;this.type=type;}
    }
    static final class Module {
        final String name; final List<Symbol> symbols; final List<Reloc> relocs;
        final SortedMap<Integer,Integer> types; final int unsupported,invalid;
        final boolean relr,versioned,init;
        boolean otherRelocations=false; long initAddress=0, initArrayAddress=-1, initArraySize=0; boolean initMetadataValid=true, preinitPresent=false; int relrTargets=0; List<Reloc> relativeRecords=Collections.emptyList(); String initSummary="not inspected";
        Module(String name,List<Symbol> symbols,List<Reloc> relocs,SortedMap<Integer,Integer> types,int unsupported,int invalid,boolean relr,boolean versioned,boolean init){
            this.name=name;this.symbols=Collections.unmodifiableList(symbols);this.relocs=Collections.unmodifiableList(relocs);
            this.types=Collections.unmodifiableSortedMap(types);this.unsupported=unsupported;this.invalid=invalid;
            this.relr=relr;this.versioned=versioned;this.init=init;
        }
        String summary(){
            int imports=0,exports=0;
            for(Symbol s:symbols){if(s.imported())imports++;if(s.exported())exports++;}
            return "ELF64 dynamic analysis: "+symbols.size()+" symbols, "+imports+" imports, "+exports+" export candidates"+
                "\nRELA/PLT records: "+relocs.size()+"; types: "+types+
                "\nUnsupported relocations: "+unsupported+"; invalid records: "+invalid+
                "\nRELR present: "+relr+"; symbol version metadata: "+versioned+"; initializer metadata: "+init+
                "\nNo original relocations applied or code executed.";
        }
    }
    static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    static boolean backed(NsoLoader.Image m,long p,long n){
        if(p<0||n<0||p>m.bytes.length||n>m.bytes.length-p)return false;
        for(NsoLoader.Segment s:m.segments)if(p>=s.offset&&p<=(long)s.offset+s.size&&n<=(long)s.offset+s.size-p)return true;
        return false;
    }
    static boolean writable(NsoLoader.Image m,long p,long n){
        NsoLoader.Segment d=m.segments[2];long end=(long)d.offset+d.size+m.bssBytes;
        return p>=d.offset&&p<=end&&n>=0&&n<=end-p&&p<=m.bytes.length&&n<=m.bytes.length-p;
    }
    static long u32(ByteBuffer b,int p){return Integer.toUnsignedLong(b.getInt(p));}
    static long tag(Map<Long,Long> tags,long key,long fallback){return tags.getOrDefault(key,fallback);}
    static String symbolName(NsoLoader.Image m,long str,long size,long offset)throws IOException{
        require(offset>=0&&offset<size,"Symbol string index");
        long p=str+offset,end=p;
        while(end<str+size&&end-p<=1024&&m.bytes[(int)end]!=0)end++;
        require(end<str+size&&end-p<=1024,"Symbol string bounds");
        for(long i=p;i<end;i++)require((m.bytes[(int)i]&255)>=32&&(m.bytes[(int)i]&255)<127,"Unsupported symbol name");
        return new String(m.bytes,(int)p,(int)(end-p),StandardCharsets.US_ASCII);
    }
    private static void cancelled()throws IOException{
        if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Cancelled");
    }
    private static int symbolCount(NsoLoader.Image m,ByteBuffer b,Map<Long,Long> t)throws IOException{
        long hash=tag(t,4,-1);
        if(hash>=0){
            require(backed(m,hash,8),"DT_HASH header");
            long buckets=u32(b,(int)hash),count=u32(b,(int)hash+4);
            require(buckets>0&&buckets<=MAX_SYMBOLS&&count>0&&count<=MAX_SYMBOLS,"DT_HASH count budget");
            require(backed(m,hash,8+4*(buckets+count)),"DT_HASH bounds");
            return (int)count;
        }
        long g=tag(t,0x6ffffef5L,-1);
        require(g>=0&&backed(m,g,16),"No supported symbol-count hash table");
        long buckets=u32(b,(int)g),first=u32(b,(int)g+4),bloom=u32(b,(int)g+8);
        require(buckets>0&&buckets<=MAX_SYMBOLS&&first>0&&first<=MAX_SYMBOLS&&bloom>0&&bloom<=MAX_SYMBOLS,"GNU hash budget");
        long bucketStart=g+16+8*bloom,chainStart=bucketStart+4*buckets;
        require(backed(m,g,chainStart-g),"GNU hash header bounds");
        long highest=0;
        for(int i=0;i<buckets;i++){
            long index=u32(b,(int)(bucketStart+4L*i));
            require(index==0||(index>=first&&index<MAX_SYMBOLS),"GNU hash bucket");
            highest=Math.max(highest,index);
        }
        if(highest==0)return (int)first;
        for(long index=highest;index<MAX_SYMBOLS;index++){
            long p=chainStart+4*(index-first);require(backed(m,p,4),"GNU hash chain bounds");
            if((b.getInt((int)p)&1)!=0)return (int)index+1;
        }
        throw new IOException("GNU hash chain budget");
    }
    static Module parse(String name,NsoLoader.Image m)throws IOException{
        ByteBuffer b=ByteBuffer.wrap(m.bytes).order(ByteOrder.LITTLE_ENDIAN);
        int text=m.segments[0].offset;
        require(backed(m,text,8),"Missing text header");
        long mod=(long)text+b.getInt(text+4);
        require(backed(m,mod,28)&&b.getInt((int)mod)==0x30444f4d,"MOD0 unavailable");
        long dyn=mod+b.getInt((int)mod+4);
        require((dyn&7)==0,"Dynamic table alignment");
        Map<Long,Long> t=new HashMap<>();boolean end=false;
        for(int i=0;i<4096;i++){
            long pos=dyn+16L*i;require(backed(m,pos,16),"Dynamic table bounds");
            long k=b.getLong((int)pos),v=b.getLong((int)pos+8);
            if(k==0){end=true;break;}
            if(k!=1&&k!=0x7ffffffdL&&k!=0x7fffffffL){
                Long old=t.put(k,v);require(old==null||old==v,"Conflicting dynamic tag");
            }
        }
        require(end,"Missing DT_NULL");
        long str=tag(t,5,-1),strsz=tag(t,10,-1),sym=tag(t,6,-1);
        require(strsz>0&&backed(m,str,strsz)&&tag(t,11,-1)==24,"Dynamic symbol/string table metadata");
        int count=symbolCount(m,b,t);require(backed(m,sym,24L*count),"Dynamic symbol table bounds");
        List<Symbol> symbols=new ArrayList<>(count);
        for(int i=0;i<count;i++){
            if((i&1023)==0)cancelled();
            int p=(int)(sym+24L*i),info=b.get(p+4)&255;
            String n=symbolName(m,str,strsz,u32(b,p));
            symbols.add(new Symbol(n,info>>>4,info&15,b.get(p+5)&3,Short.toUnsignedInt(b.getShort(p+6)),b.getLong(p+8),b.getLong(p+16)));
        }
        long rela=tag(t,7,-1),rs=tag(t,8,0),plt=tag(t,23,-1),ps=tag(t,2,0);
        require(rs>=0&&ps>=0&&rs%24==0&&ps%24==0&&rs/24<=MAX_RELOCS&&ps/24<=MAX_RELOCS-rs/24,"RELA count/size");
        if(rs>0)require(tag(t,9,-1)==24&&backed(m,rela,rs),"RELA bounds/entry size");
        if(ps>0)require(tag(t,20,-1)==7&&backed(m,plt,ps),"PLT is not bounded RELA");
        if(rs>0&&ps>0)require(rela+rs<=plt||plt+ps<=rela,"Overlapping relocation tables");
        List<Reloc> records=new ArrayList<>();SortedMap<Integer,Integer> types=new TreeMap<>();
        int unsupported=0,invalid=0;Set<Long> targets=new HashSet<>();
        long[] starts={rela,plt},sizes={rs,ps};
        for(int table=0;table<2;table++)for(long off=0;off<sizes[table];off+=24){
            if((off&4095)==0)cancelled();
            int p=(int)(starts[table]+off);
            long target=b.getLong(p),info=b.getLong(p+8),addend=b.getLong(p+16);
            long index=info>>>32;int type=(int)info;
            records.add(new Reloc(target,addend,index>Integer.MAX_VALUE?-1:(int)index,type));
            types.merge(type,1,Integer::sum);
            if(type==0)continue;
            boolean supported=type==257||type==1025||type==1026||type==1027;
            if(!supported)unsupported++;
            boolean valid=index<count;
            if(supported)valid&=(target&7)==0&&writable(m,target,8)&&targets.add(target);
            if(type==1027)valid&=index==0&&addend>=0&&addend<m.bytes.length;
            if(type==257||type==1025||type==1026)valid&=index!=0;
            if(!valid)invalid++;
        }
        long relrSize=tag(t,35,0),relrAddr=tag(t,36,-1);
        require(relrSize>=0&&relrSize%8==0&&relrSize/8<=RelrTable.LIMIT,"RELR size budget");
        int relrTargets=0;
        List<Reloc> relativeRecords=new ArrayList<>();
        for(Reloc r:records)if(r.type==1027)relativeRecords.add(r);
        if(relrSize>0){
            require(tag(t,37,-1)==8&&backed(m,relrAddr,relrSize),"RELR table bounds/entry size");
            long[] words=new long[(int)(relrSize/8)];
            for(int i=0;i<words.length;i++)words[i]=b.getLong((int)(relrAddr+8L*i));
            List<Long> decoded=RelrTable.decode(words,p->writable(m,p,8)&&!targets.contains(p));
            relrTargets=decoded.size();
            for(long p:decoded){
                long addend=b.getLong((int)p);
                if(addend<0||addend>=m.bytes.length)invalid++;
                relativeRecords.add(new Reloc(p,addend,0,1027));
            }
        }
        long initAddr=tag(t,12,0),initArray=tag(t,25,-1),initSize=tag(t,27,0);
        NsoLoader.Segment textSeg=m.segments[0];
        boolean initValid=initAddr==0||(initAddr>=textSeg.offset&&initAddr<(long)textSeg.offset+textSeg.size&&(initAddr&3)==0);
        initValid&=initSize>=0&&initSize%8==0&&(initSize==0||backed(m,initArray,initSize));
        Module result=new Module(name,symbols,records,types,unsupported,invalid,
            tag(t,35,0)!=0||tag(t,36,0)!=0||tag(t,17,0)!=0||tag(t,18,0)!=0||tag(t,0x6000000fL,0)!=0||tag(t,0x60000011L,0)!=0,
            t.containsKey(0x6ffffff0L)||t.containsKey(0x6ffffffcL)||t.containsKey(0x6ffffffeL),
            t.containsKey(12L)||t.containsKey(25L)||t.containsKey(32L));
        result.otherRelocations=t.containsKey(17L)||t.containsKey(18L)||t.containsKey(0x6000000fL)||t.containsKey(0x60000011L)||t.containsKey(0x6fffe000L)||t.containsKey(0x6fffe001L);
        result.initAddress=initAddr;result.initArrayAddress=initArray;result.initArraySize=initSize;
        result.initMetadataValid=initValid;result.preinitPresent=t.containsKey(32L)||t.containsKey(33L);
        result.relrTargets=relrTargets;
        result.relativeRecords=Collections.unmodifiableList(relativeRecords);
        result.initSummary=(initValid?"DT_INIT/DT_INIT_ARRAY bounds plausible":"invalid initializer metadata")+"; array bytes: "+initSize+"; not called";
        return result;
    }
    static String inspect(String name,NsoLoader.Image image){
        try{return parse(name,image).summary();}catch(IOException|RuntimeException e){return "ELF64 link analysis unavailable: "+e.getMessage();}
    }
}
