package org.darksiders2.android;

final class NativeNsoBridge {
    private static native String inspectNative(byte[] image,int[] layout,int bss,long[] relative);
    static String inspect(NsoLoader.Image image){
        int[] layout=new int[6];
        for(int i=0;i<3;i++){layout[2*i]=image.segments[i].offset;layout[2*i+1]=image.segments[i].size;}
        long[] plan=new long[0];String note;
        try{
            ElfLinkAnalysis.Module m=ElfLinkAnalysis.parse("native staging",image);
            if(m.invalid!=0)note="Relative plan skipped: invalid relocation records.";
            else{
                plan=new long[m.relativeRecords.size()*2];int i=0;
                for(ElfLinkAnalysis.Reloc r:m.relativeRecords){plan[i++]=r.target;plan[i++]=r.addend;}
                note="Relative-only plan: "+m.relativeRecords.size()+" entries; symbol-dependent relocations and other formats not applied.";
            }
        }catch(Exception e){note="Relative plan unavailable: "+e.getMessage();}
        try{
            System.loadLibrary("ds2runtime");
            return note+"\n"+inspectNative(image.bytes,layout,image.bssBytes,plan);
        }catch(LinkageError|RuntimeException e){return note+"\nNative staging unavailable: "+e.getMessage();}
    }
}
