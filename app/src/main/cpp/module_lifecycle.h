#pragma once
#include <cstddef>
#include <functional>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace ds2 {
class ModuleLifecycle {
public:
    enum class State { Linked, Initializing, Initialized, Failed, Released };
private:
    struct Module {
        State state=State::Linked;
        std::vector<std::string> deps;
        std::function<void()> init;
        std::function<void()> fini;
    };
    std::unordered_map<std::string,Module> modules_;
    std::vector<std::string> initialized_;
    bool closed_=false,failed_=false;
public:
    void add(const std::string& name,std::vector<std::string> deps,std::function<void()> init,std::function<void()> fini){
        if(closed_||failed_||name.empty()||modules_.size()>=32||!init||!fini||
           !modules_.emplace(name,Module{State::Linked,std::move(deps),std::move(init),std::move(fini)}).second)
            throw std::runtime_error("Invalid lifecycle module");
    }
    State state(const std::string& name)const{return modules_.at(name).state;}
    void initialize(const std::string& name){
        if(closed_||failed_)throw std::runtime_error("Lifecycle closed or failed");
        auto it=modules_.find(name);
        if(it==modules_.end())throw std::runtime_error("Missing lifecycle module");
        auto& m=it->second;
        if(m.state==State::Initialized)return;
        if(m.state!=State::Linked)throw std::runtime_error("Cycle or invalid initialization state");
        m.state=State::Initializing;
        try{
            for(const auto& dep:m.deps)initialize(dep);
            m.init();
            initialized_.push_back(name);m.state=State::Initialized;
        }catch(...){m.state=State::Failed;failed_=true;throw;}
    }
    // Explicit shutdown; fixture owners keep mappings alive until callbacks finish.
    void shutdown(){
        if(closed_)return;
        closed_=true;bool error=false;
        for(auto it=initialized_.rbegin();it!=initialized_.rend();++it){
            auto& m=modules_.at(*it);
            try{m.fini();}catch(...){error=true;}
            m.state=State::Released;
        }
        initialized_.clear();
        if(error)throw std::runtime_error("Fixture finalization failed");
    }
};
}
