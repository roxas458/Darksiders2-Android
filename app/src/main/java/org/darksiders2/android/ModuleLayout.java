package org.darksiders2.android;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

final class ModuleLayout {
    static final long PAGE=65536, START=0x10000000L, END=0x1000000000L;
    static final class Region {
        final long base,size,span;
        Region(long base,long size,long span){this.base=base;this.size=size;this.span=span;}
        long address(long offset)throws IOException{
            if(offset<0||offset>=size)throw new IOException("Symbol outside module image");
            return base+offset;
        }
    }
    private final Map<String,Region> regions=new LinkedHashMap<>();
    private long cursor=START;
    Region reserve(String name,long size)throws IOException{
        if(name.isEmpty()||regions.containsKey(name)||size<=0||size>0x100000000L||regions.size()>=32)
            throw new IOException("Invalid module reservation: "+name);
        long span=((size+PAGE-1)/PAGE)*PAGE;
        if(span>END-cursor-PAGE)throw new IOException("Virtual address budget");
        Region region=new Region(cursor,size,span);regions.put(name,region);cursor+=span+PAGE;
        return region;
    }
    String summary(){
        return "Simulated module address plan: "+regions.size()+" regions; reserved span "+(cursor-START)+" bytes (including gaps); no native mappings.";
    }
}
