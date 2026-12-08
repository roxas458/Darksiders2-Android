package org.darksiders2.android;

import java.util.Arrays;

final class LaunchReadiness {
    static final String[] FIXTURES={"Trusted ARM64 mapping","Host services","Vulkan offscreen resources","PCM & input","Horizon kernel & IPC","ARM64 instruction / SVC bridge"};
    enum State{NOT_RUN,PASS,FAIL,SKIPPED}
    private final State[] states=new State[FIXTURES.length];
    private final String[] details=new String[FIXTURES.length];
    LaunchReadiness(){Arrays.fill(states,State.NOT_RUN);}
    void record(int phase,String[] result){
        boolean valid=result!=null&&result.length==2&&("PASS".equals(result[0])||"FAIL".equals(result[0]));
        states[phase]=valid&&"PASS".equals(result[0])?State.PASS:State.FAIL;
        details[phase]=valid?String.valueOf(result[1]):"Malformed fixture response";
    }
    void unavailable(String message){for(int i=0;i<states.length;i++)if(states[i]==State.NOT_RUN){states[i]=State.SKIPPED;details[i]=message;}}
    boolean fixturesPassed(){for(State s:states)if(s!=State.PASS)return false;return true;}
    String summary(){
        StringBuilder out=new StringBuilder("HOST / FIXTURE CHECKS (not game readiness)\n");
        for(int i=0;i<states.length;i++){
            out.append(FIXTURES[i]).append(": ").append(states[i]).append('\n');
            if(details[i]!=null)out.append(details[i]).append('\n');
        }
        return out.append("\nFixture suite: ").append(fixturesPassed()?"PASS":"NOT PASSED")
            .append("\nOriginal menu: NOT REACHED\nOriginal game execution: BLOCKED\n").toString();
    }
}
