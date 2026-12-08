package org.darksiders2.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

final class InitializationPlan {
    static final int MAX_CALLS=16384;
    static final class Call {
        final String owner,kind,target;
        final long offset;
        Call(String owner,String kind,String target,long offset){
            this.owner=owner;this.kind=kind;this.target=target;this.offset=offset;
        }
    }
    static final class Result {
        final List<Call> calls=new ArrayList<>();
        int emptySlots;
        String summary(){
            StringBuilder out=new StringBuilder("Constructor plan (diagnostic only): "+calls.size()+" candidates, "+emptySlots+" null/sentinel slots");
            for(int i=0;i<Math.min(32,calls.size());i++){
                Call c=calls.get(i);
                out.append("\n  ").append(c.owner).append(" ").append(c.kind).append(" -> ").append(c.target).append("+0x").append(Long.toHexString(c.offset));
            }
            if(calls.size()>32)out.append("\n  Additional candidates omitted from log.");
            return out.append("\nOriginal constructors: NOT CALLED").toString();
        }
    }
    private static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    private static boolean code(NsoLoader.Image image,long off){
        NsoLoader.Segment t=image.segments[0];
        return off>=t.offset&&(off&3)==0&&off<=(long)t.offset+t.size-4;
    }
    static Result build(List<NativeLinkPlan.Unit> units,NativeLinkPlan.Result bindings,BootGraph.Result graph)throws IOException{
        require(graph.complete()&&graph.order.size()==units.size()&&bindings.rows.length==units.size(),"Incomplete dependency or binding plan");
        Map<String,Integer> ids=new HashMap<>();
        for(int i=0;i<units.size();i++)require(ids.put(units.get(i).meta.name,i)==null,"Duplicate module");
        Result result=new Result();Set<String> seen=new HashSet<>();
        long slots=0;
        for(String name:graph.order){
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Cancelled");
            Integer index=ids.get(name);
            require(index!=null&&seen.add(name),"Invalid initialization order");
            NativeLinkPlan.Unit u=units.get(index);ElfLinkAnalysis.Module m=u.meta;
            require(m.initMetadataValid&&!m.preinitPresent,"Unsupported initializer metadata: "+name);
            if(m.initAddress!=0)add(result,u,"DT_INIT",u,m.initAddress);
            require(m.initArraySize>=0&&m.initArraySize%8==0&&m.initArraySize/8<=MAX_CALLS-slots,"Initializer array budget");
            slots+=m.initArraySize/8;
            if(m.initArraySize==0)continue;
            require(ElfLinkAnalysis.backed(u.image,m.initArrayAddress,m.initArraySize),"Initializer table outside backed segment");
            require((m.initArrayAddress&7)==0,"Initializer array alignment");
            Map<Long,long[]> patches=new HashMap<>();long[] row=bindings.rows[index];
            require(row.length%4==0,"Invalid binding row");
            for(int i=0;i<row.length;i+=4){
                long target=row[i];
                if(target>=m.initArrayAddress&&target-m.initArrayAddress<m.initArraySize)
                    require(patches.put(target,new long[]{row[i+1],row[i+2],row[i+3]})==null,"Duplicate initializer relocation");
            }
            ByteBuffer b=ByteBuffer.wrap(u.image.bytes).order(ByteOrder.LITTLE_ENDIAN);
            for(long j=0;j<m.initArraySize;j+=8){
                long off=m.initArrayAddress+j;long[] patch=patches.get(off);
                if(patch==null){
                    long raw=b.getLong((int)off);
                    if(raw==0||raw==-1){result.emptySlots++;continue;}
                    // Raw nonzero values without relocation are not assumed to be callable.
                    throw new IOException("Unrelocated initializer slot: "+name+"+0x"+Long.toHexString(off));
                }
                if(patch[0]==-1){
                    require(patch[1]==0&&patch[2]==0,"Invalid null constructor");result.emptySlots++;continue;
                }
                require(patch[0]>=0&&patch[0]<units.size(),"Invalid constructor provider");
                long target;
                try{target=Math.addExact(patch[1],patch[2]);}catch(ArithmeticException e){throw new IOException("Constructor offset overflow",e);}
                add(result,u,"DT_INIT_ARRAY",units.get((int)patch[0]),target);
            }
        }
        return result;
    }
    private static void add(Result result,NativeLinkPlan.Unit owner,String kind,NativeLinkPlan.Unit provider,long offset)throws IOException{
        require(result.calls.size()<MAX_CALLS,"Constructor call budget");
        require(code(provider.image,offset),"Constructor outside code segment: "+owner.meta.name);
        result.calls.add(new Call(owner.meta.name,kind,provider.meta.name,offset));
    }
}
