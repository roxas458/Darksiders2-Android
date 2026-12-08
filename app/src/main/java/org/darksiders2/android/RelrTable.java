package org.darksiders2.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class RelrTable {
    static final int LIMIT=131072;
    interface TargetCheck { boolean valid(long address); }
    private static long plus(long a,long b)throws IOException{
        try{return Math.addExact(a,b);}catch(ArithmeticException e){throw new IOException("RELR address overflow",e);}
    }
    static List<Long> decode(long[] words,TargetCheck check)throws IOException{
        if(words.length>LIMIT)throw new IOException("RELR word budget");
        List<Long> out=new ArrayList<>();Set<Long> seen=new HashSet<>();
        long cursor=0;boolean started=false;
        for(int i=0;i<words.length;i++){
            if((i&1023)==0&&Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Cancelled");
            long word=words[i];
            if((word&1)==0){
                if(word<0||(word&7)!=0||(started&&word<cursor))throw new IOException("Invalid RELR direct address");
                add(out,seen,word,check);cursor=plus(word,8);started=true;
            }else{
                if(!started)throw new IOException("RELR bitmap before address");
                for(int bit=1;bit<64;bit++)if(((word>>>bit)&1)!=0)add(out,seen,plus(cursor,8L*(bit-1)),check);
                cursor=plus(cursor,63*8L);
            }
        }
        return out;
    }
    private static void add(List<Long> out,Set<Long> seen,long target,TargetCheck check)throws IOException{
        if(out.size()>=LIMIT||!check.valid(target)||!seen.add(target))throw new IOException("RELR target rejected: "+Long.toHexString(target));
        out.add(target);
    }
}
