package org.darksiders2.android;
import java.util.*;
import java.io.IOException;

final class NativeLinkBridge {
    private static native String linkNative(byte[][] bytes,int[][] layouts,int[] bss,long[][] plans);
    static String run(List<NativeLinkPlan.Unit> units)throws IOException{
        NativeLinkPlan.Result plan=NativeLinkPlan.build(units);
        int n=units.size();byte[][] bytes=new byte[n][];int[][] layouts=new int[n][6];int[] bss=new int[n];
        for(int i=0;i<n;i++){
            NsoLoader.Image m=units.get(i).image;bytes[i]=m.bytes;bss[i]=m.bssBytes;
            for(int j=0;j<3;j++){layouts[i][2*j]=m.segments[j].offset;layouts[i][2*j+1]=m.segments[j].size;}
        }
        System.loadLibrary("ds2runtime");
        return plan.summary()+"\n"+linkNative(bytes,layouts,bss,plan.rows);
    }
    static List<NativeLinkPlan.Unit> fixture(){
        List<NativeLinkPlan.Unit> units=new ArrayList<>();
        NsoLoader.Segment[] ranges={new NsoLoader.Segment(".text",0,16,16,false,false),
            new NsoLoader.Segment(".rodata",4096,16,16,false,false),
            new NsoLoader.Segment(".data",8192,64,64,false,false)};
        ElfLinkAnalysis.Symbol zero=new ElfLinkAnalysis.Symbol("",0,0,0,0,0,0);
        ElfLinkAnalysis.Symbol imported=new ElfLinkAnalysis.Symbol("fixture_api",1,2,0,0,0,0);
        ElfLinkAnalysis.Symbol weak=new ElfLinkAnalysis.Symbol("optional",2,0,0,0,0,0);
        ElfLinkAnalysis.Symbol exported=new ElfLinkAnalysis.Symbol("fixture_api",1,2,0,1,0,4);
        ElfLinkAnalysis.Reloc relative=new ElfLinkAnalysis.Reloc(8192,4096,0,1027);
        ElfLinkAnalysis.Module main=new ElfLinkAnalysis.Module("main_fixture",Arrays.asList(zero,imported,weak),Arrays.asList(relative,
            new ElfLinkAnalysis.Reloc(8200,4,1,257),new ElfLinkAnalysis.Reloc(8208,0,1,1025),
            new ElfLinkAnalysis.Reloc(8216,0,1,1026),new ElfLinkAnalysis.Reloc(8224,0,2,1025)),
            new TreeMap<>(),0,0,false,false,false);
        main.relativeRecords=Collections.singletonList(relative);
        ElfLinkAnalysis.Module sdk=new ElfLinkAnalysis.Module("sdk_fixture",Arrays.asList(zero,exported),Collections.emptyList(),new TreeMap<>(),0,0,false,false,false);
        units.add(new NativeLinkPlan.Unit(new NsoLoader.Image(new byte[8256],ranges,"fixture-main",0),main));
        units.add(new NativeLinkPlan.Unit(new NsoLoader.Image(new byte[8256],ranges,"fixture-sdk",0),sdk));
        return units;
    }
}
