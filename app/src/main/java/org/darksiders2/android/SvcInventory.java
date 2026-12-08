package org.darksiders2.android;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

final class SvcInventory {
    static final class Result {
        final SortedMap<Integer,Integer> counts=new TreeMap<>();
        int scanned,known,ipc,unknown;
        String summary(){
            StringBuilder s=new StringBuilder("SVC encoding inventory (linear scan, not disassembly): ").append(scanned).append(" aligned words");
            s.append("\n  Modeled call candidates: ").append(known).append("; IPC candidates: ").append(ipc).append("; other: ").append(unknown);
            int i=0;
            for(Map.Entry<Integer,Integer> e:counts.entrySet()){
                if(i++>=24){s.append("\n  Additional IDs omitted.");break;}
                s.append("\n  SVC 0x").append(Integer.toHexString(e.getKey())).append(": ").append(e.getValue()).append(" | ").append(label(e.getKey()));
            }
            return s.append("\n  No code patched or executed. Embedded data can match the instruction pattern.").toString();
        }
    }
    static String label(int id){
        switch(id){
            case 0x01:return "SetHeapSize (fixture modeled)";
            case 0x02:return "SetMemoryPermission (fixture modeled)";
            case 0x06:return "QueryMemory (fixture modeled)";
            case 0x11:return "SignalEvent (fixture modeled)";
            case 0x12:return "ClearEvent (fixture modeled)";
            case 0x17:return "ResetSignal (fixture modeled)";
            case 0x18:return "WaitSynchronization (event poll only)";
            case 0x45:return "CreateEvent (fixture modeled)";
            case 0x16:return "CloseHandle (fixture modeled)";
            case 0x1e:return "GetSystemTick (fixture modeled)";
            case 0x25:return "GetThreadId (fixture modeled)";
            case 0x1f:return "ConnectToNamedPort (sm: fixture)";
            case 0x21:return "SendSyncRequest (limited CMIF fixture)";
            default:return "not modeled";
        }
    }
    static Result scan(NsoLoader.Image image)throws IOException{
        NsoLoader.Segment t=image.segments[0];
        if(t.offset<0||t.size<0||t.offset>image.bytes.length||t.size>image.bytes.length-t.offset||(t.offset&3)!=0)throw new IOException("Text bounds/alignment");
        ByteBuffer b=ByteBuffer.wrap(image.bytes).order(ByteOrder.LITTLE_ENDIAN);
        Result r=new Result();
        for(int i=0;i<=t.size-4;i+=4){
            if((i&65535)==0&&Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");
            int word=b.getInt(t.offset+i);r.scanned++;
            if((word&0xffe0001f)!=0xd4000001)continue;
            int id=(word>>>5)&0xffff;r.counts.merge(id,1,Integer::sum);
            if(id==0x16||id==0x1e||id==0x25||id==1||id==2||id==6||id==0x11||id==0x12||id==0x17||id==0x18||id==0x45||id==0x1f)r.known++;
            else if(id==0x21)r.ipc++;else r.unknown++;
        }
        return r;
    }
}
