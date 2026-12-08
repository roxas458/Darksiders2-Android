package org.darksiders2.android;

import java.io.IOException;

/** Bounded raw LZ4 decoder. Writes only into the supplied data array. */
final class Lz4Block {
    private Lz4Block(){}
    private static int u(byte b){return b&255;}
    static void decode(byte[] input,int start,int length,byte[] out,int dest,int expected) throws IOException {
        if(start<0 || length<0 || start>input.length-length || dest<0 || expected<0 || dest>out.length-expected)
            throw new IOException("LZ4 range");
        int s=start,end=start+length,d=dest,limit=dest+expected;
        while(s<end) {
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Cancelled");
            int token=u(input[s++]); long literals=token>>>4;
            if(literals==15) {
                int n;
                do {if(s==end)throw new IOException("Truncated literal length");n=u(input[s++]);literals+=n;}while(n==255);
            }
            if(literals>end-s || literals>limit-d)throw new IOException("Literal bounds");
            System.arraycopy(input,s,out,d,(int)literals);s+=(int)literals;d+=(int)literals;
            if(s==end) {
                if(d!=limit)throw new IOException("LZ4 output length mismatch");
                return;
            }
            if(end-s<2)throw new IOException("Truncated match offset");
            int offset=u(input[s])|(u(input[s+1])<<8);s+=2;
            if(offset==0 || offset>d-dest)throw new IOException("Invalid match offset");
            long match=(token&15)+4;
            if((token&15)==15){
                int n;
                do {if(s==end)throw new IOException("Truncated match length");n=u(input[s++]);match+=n;}while(n==255);
            }
            if(match>limit-d)throw new IOException("Match bounds");
            for(int i=0;i<(int)match;i++){
                if((i&65535)==0 && Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Cancelled");
                out[d]=out[d-offset];d++;
            }
        }
        throw new IOException("Missing final literal sequence");
    }
}
