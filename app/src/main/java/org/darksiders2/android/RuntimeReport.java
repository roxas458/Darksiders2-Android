package org.darksiders2.android;

import java.util.ArrayList;
import java.util.List;

final class RuntimeReport {
    private final List<String> lines=new ArrayList<>();
    private boolean failed=false;
    private int count=0;
    void record(String name,boolean pass,String detail){
        count++;failed|=!pass;lines.add(name+": "+(pass?"PASS":"FAIL")+"\n"+detail);
    }
    boolean fixturesPassed(){return count==5&&!failed;}
    String summary(){
        return String.join("\n\n",lines)+"\n\nFixture suite: "+(fixturesPassed()?"PASS":failed?"FAIL":"INCOMPLETE")+
            "\nOriginal game launch: BLOCKED\n- Guest module dynamic linking and relocations\n- Horizon SVC/IPC and guest ABI\n- NVN and Maxwell shader translation\n- Game resource/audio/input binding\n- Game/device validation";
    }
}
