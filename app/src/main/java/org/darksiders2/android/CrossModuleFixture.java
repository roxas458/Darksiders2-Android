package org.darksiders2.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

final class CrossModuleFixture {
    static final class Export {
        final ModuleLayout.Region region;final long offset;final boolean weak;
        Export(ModuleLayout.Region region,long offset,boolean weak){this.region=region;this.offset=offset;this.weak=weak;}
    }
    static long resolve(String name,boolean weakImport,Map<String,List<Export>> exports)throws IOException{
        List<Export> candidates=exports.getOrDefault(name,Collections.emptyList());
        Export chosen=null;int strong=0,weak=0;
        for(Export e:candidates){
            if(e.weak){weak++;if(chosen==null)chosen=e;}
            else{strong++;chosen=e;}
        }
        if(strong>1||(strong==0&&weak>1))throw new IOException("Ambiguous fixture symbol: "+name);
        if(chosen==null){if(weakImport)return 0;throw new IOException("Missing fixture symbol: "+name);}
        return chosen.region.address(chosen.offset);
    }
    // All writes are into a new non-executable byte array; inputs are never mutated.
    static byte[] apply(byte[] original,ModuleLayout.Region region,long[] relr,List<ElfLinkAnalysis.Reloc> rela,
                        long[] symbols,boolean[] weakUndefined)throws IOException{
        if(region.size!=original.length||symbols.length!=weakUndefined.length)throw new IOException("Fixture layout mismatch");
        byte[] copy=original.clone();ByteBuffer out=ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN);
        Set<Long> targets=new HashSet<>();
        List<Long> relative=RelrTable.decode(relr,p->p>=0&&p<=copy.length-8);
        try{
            for(long p:relative){
                targets.add(p);long a=out.getLong((int)p);
                out.putLong((int)p,region.address(a));
            }
            for(ElfLinkAnalysis.Reloc r:rela){
                if(r.type==0)continue;
                if(r.target<0||r.target>copy.length-8||(r.target&7)!=0||!targets.add(r.target))throw new IOException("Overlapping or invalid fixture relocation");
                long value;
                if(r.type==1027){
                    if(r.symbol!=0)throw new IOException("Relative symbol must be zero");
                    value=region.address(r.addend);
                }else if(r.type==257||r.type==1025||r.type==1026){
                    if(r.symbol<=0||r.symbol>=symbols.length||(symbols[r.symbol]==0&&!weakUndefined[r.symbol]))throw new IOException("Missing fixture import");
                    value=Math.addExact(symbols[r.symbol],r.addend);
                }else throw new IOException("Unsupported fixture relocation");
                out.putLong((int)r.target,value);
            }
        }catch(ArithmeticException e){throw new IOException("Fixture address overflow",e);}
        return copy;
    }
    static String selfTest()throws IOException{
        ModuleLayout layout=new ModuleLayout();
        ModuleLayout.Region main=layout.reserve("main",1024),sdk=layout.reserve("sdk",256);
        Map<String,List<Export>> exports=new HashMap<>();
        exports.put("fixture_api",Arrays.asList(new Export(sdk,64,false),new Export(main,512,true)));
        long symbol=resolve("fixture_api",false,exports),weak=resolve("optional",true,exports);
        byte[] original=new byte[1024];ByteBuffer b=ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
        b.putLong(0,128);b.putLong(8,160);b.putLong(24,192);
        byte[] linked=apply(original,main,new long[]{0,11},Arrays.asList(
            new ElfLinkAnalysis.Reloc(32,0,1,1026),
            new ElfLinkAnalysis.Reloc(40,4,1,257),
            new ElfLinkAnalysis.Reloc(48,0,2,1025),
            new ElfLinkAnalysis.Reloc(56,224,0,1027)),new long[]{0,symbol,weak},new boolean[]{false,false,true});
        ByteBuffer out=ByteBuffer.wrap(linked).order(ByteOrder.LITTLE_ENDIAN);
        if(out.getLong(0)!=main.base+128||out.getLong(8)!=main.base+160||out.getLong(24)!=main.base+192||
           out.getLong(32)!=sdk.base+64||out.getLong(40)!=sdk.base+68||out.getLong(48)!=0||
           out.getLong(56)!=main.base+224||b.getLong(32)!=0)throw new IOException("Cross-module fixture mismatch");
        return "Cross-module relocation fixture: PASS\n"+layout.summary()+
            "\nRELR direct + bitmap: 3 writes\nRELA / simulated GOT: 4 writes\nStrong export priority and optional weak import: PASS\nInput bytes unchanged. No imported code executed.";
    }
}
