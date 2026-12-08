package org.darksiders2.android;
import java.util.*;

final class LinkCandidates {
    static final class Result {
        int unique,missingStrong,missingWeak,ambiguous,imports;
        final List<String> examples=new ArrayList<>();
        void issue(String text){if(examples.size()<40)examples.add(text);}
        String summary(){
            return "Import name candidates: "+unique+"/"+imports+
                "; missing strong: "+missingStrong+"; missing weak: "+missingWeak+"; ambiguous: "+ambiguous+
                (examples.isEmpty()?"":"\n  "+String.join("\n  ",examples))+
                "\nCandidate matching only; no ELF scope/version/visibility binding or relocation applied.";
        }
    }
    static Result analyze(List<ElfLinkAnalysis.Module> modules){
        Map<String,List<String>> strong=new HashMap<>(),weak=new HashMap<>();
        for(ElfLinkAnalysis.Module m:modules)for(ElfLinkAnalysis.Symbol s:m.symbols)
            if(s.exported())(s.bind==1?strong:weak).computeIfAbsent(s.name,k->new ArrayList<>()).add(m.name);
        Result r=new Result();
        for(ElfLinkAnalysis.Module m:modules)for(ElfLinkAnalysis.Symbol s:m.symbols)if(s.imported()){
            r.imports++;
            List<String> candidates=strong.get(s.name);if(candidates==null)candidates=weak.get(s.name);
            if(candidates==null){
                if(s.bind==2)r.missingWeak++;else r.missingStrong++;
                r.issue(m.name+": missing "+s.name);
            }else if(candidates.size()==1)r.unique++;
            else{r.ambiguous++;r.issue(m.name+": ambiguous "+s.name);}
        }
        return r;
    }
}
