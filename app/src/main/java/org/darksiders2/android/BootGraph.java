package org.darksiders2.android;

import java.util.*;

final class BootGraph {
    static final class Module {
        final String file,soname;
        final List<String> needed;
        final boolean parsed;
        Module(String file,String soname,List<String> needed,boolean parsed){
            this.file=file;this.soname=soname;this.needed=new ArrayList<>(needed);this.parsed=parsed;
        }
    }
    static final class Result {
        final List<String> issues=new ArrayList<>(),order=new ArrayList<>();
        int declaredEdges,resolvedEdges;
        boolean complete(){return issues.isEmpty();}
    }
    static Result analyze(List<Module> modules){
        Result r=new Result();
        if(modules.isEmpty()){r.issues.add("No staged modules");return r;}
        if(modules.size()>32){r.issues.add("Module count exceeds analysis budget");return r;}
        Map<String,Set<Integer>> aliases=new TreeMap<>();
        for(int i=0;i<modules.size();i++){
            Module m=modules.get(i);
            aliases.computeIfAbsent(m.file,k->new TreeSet<>()).add(i);
            if(!m.soname.isEmpty())aliases.computeIfAbsent(m.soname,k->new TreeSet<>()).add(i);
            if(!m.parsed)r.issues.add(m.file+": dynamic metadata unavailable");
        }
        for(Map.Entry<String,Set<Integer>> e:aliases.entrySet())if(e.getValue().size()>1)r.issues.add("Ambiguous alias: "+e.getKey());
        List<Set<Integer>> deps=new ArrayList<>();
        for(int i=0;i<modules.size();i++){
            Module m=modules.get(i);Set<Integer> set=new TreeSet<>();deps.add(set);
            if(!m.parsed)continue;
            for(String name:new LinkedHashSet<>(m.needed)){
                r.declaredEdges++;
                Set<Integer> candidates=aliases.get(name);
                if(candidates==null)r.issues.add(m.file+": missing declared dependency "+name);
                else if(candidates.size()!=1)r.issues.add(m.file+": ambiguous dependency "+name);
                else{set.add(candidates.iterator().next());r.resolvedEdges++;}
            }
        }
        boolean[] done=new boolean[modules.size()];
        boolean progress=true;
        while(progress){
            progress=false;
            for(int i=0;i<modules.size();i++){
                if(done[i])continue;
                boolean ready=true;for(int d:deps.get(i))if(!done[d]){ready=false;break;}
                if(ready){done[i]=true;progress=true;r.order.add(modules.get(i).file);}
            }
        }
        if(r.order.size()!=modules.size())r.issues.add("Declared dependency cycle; no complete acyclic ordering");
        if(!r.complete())r.order.clear();
        return r;
    }
}
