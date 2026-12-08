package org.darksiders2.android;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class ModMetadata {
    static final class Result {
        final String state,soname;
        final List<String> needed;
        final long relaBytes,pltBytes,relrBytes;
        Result(String state,String soname,List<String> needed,long rela,long plt,long relr){
            this.state=state;this.soname=soname;this.needed=Collections.unmodifiableList(new ArrayList<>(needed));
            this.relaBytes=rela;this.pltBytes=plt;this.relrBytes=relr;
        }
        String summary(){
            return "MOD0 analysis: "+state+"\nSONAME: "+(soname.isEmpty()?"not declared":soname)+
                "\nDT_NEEDED: "+(needed.isEmpty()?"none reported":String.join(", ",needed))+
                "\nRELA / PLT / RELR bytes: "+relaBytes+" / "+pltBytes+" / "+relrBytes+
                "\nDependencies not resolved; no relocation applied.";
        }
    }
    static Result inspect(NsoLoader.Image image){
        try{return parse(image);}catch(IOException|RuntimeException e){return new Result("unavailable: "+e.getMessage(),"",Collections.emptyList(),0,0,0);}
    }
    private static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    private static boolean backed(NsoLoader.Image m,long pos,long len){
        if(pos<0||len<0||pos>m.bytes.length||len>m.bytes.length-pos)return false;
        for(NsoLoader.Segment s:m.segments)
            if(pos>=s.offset && pos<=((long)s.offset+s.size) && len<=((long)s.offset+s.size)-pos)return true;
        return false;
    }
    private static String name(NsoLoader.Image m,long start,long size,long offset)throws IOException{
        require(offset>=0&&offset<size,"Invalid string index");
        long p=start+offset, end=p;
        while(end<start+size&&end-p<=1024&&m.bytes[(int)end]!=0)end++;
        require(end<start+size&&end-p<=1024&&end>p,"Unterminated/empty dynamic string");
        for(long i=p;i<end;i++)require((m.bytes[(int)i]&255)>=32&&(m.bytes[(int)i]&255)<127,"Unsupported dynamic string");
        return new String(m.bytes,(int)p,(int)(end-p),StandardCharsets.US_ASCII);
    }
    static Result parse(NsoLoader.Image m)throws IOException{
        ByteBuffer b=ByteBuffer.wrap(m.bytes).order(ByteOrder.LITTLE_ENDIAN);
        int text=m.segments[0].offset;
        require(backed(m,text,8),"Missing text header");
        long mod=(long)text+b.getInt(text+4);
        require(backed(m,mod,28),"MOD0 out of range");
        int off=(int)mod;
        require(b.getInt(off)==0x30444f4d,"MOD0 signature absent");
        long dyn=mod+b.getInt(off+4);
        require((dyn&7)==0&&backed(m,dyn,16),"Invalid dynamic table");
        ArrayList<Long> needed=new ArrayList<>();
        long str=-1,strsz=-1,soname=-1,rela=0,plt=0,relr=0;
        boolean terminated=false;
        for(int i=0;i<4096;i++){
            long pos=dyn+16L*i;require(backed(m,pos,16),"Dynamic table out of bounds");
            long tag=b.getLong((int)pos),val=b.getLong((int)pos+8);
            if(tag==0){terminated=true;break;}
            if(tag==1){require(needed.size()<128,"Too many dependencies");needed.add(val);}
            else if(tag==5)str=val;
            else if(tag==10)strsz=val;
            else if(tag==14)soname=val;
            else if(tag==8)rela=val;
            else if(tag==2)plt=val;
            else if(tag==35)relr=val;
        }
        require(terminated,"Missing DT_NULL");
        require(rela>=0&&plt>=0&&relr>=0,"Negative relocation size");
        ArrayList<String> names=new ArrayList<>();String own="";
        if(!needed.isEmpty()||soname!=-1){
            require(strsz>0&&backed(m,str,strsz),"Invalid dynamic string table");
            for(long n:needed)names.add(name(m,str,strsz,n));
            if(soname!=-1)own=name(m,str,strsz,soname);
        }
        return new Result("parsed (read-only)",own,names,rela,plt,relr);
    }
}
