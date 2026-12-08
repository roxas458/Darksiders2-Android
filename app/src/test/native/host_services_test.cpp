#include "../../main/cpp/host_services.h"
#include <iostream>
#include <exception>
int main(){
    try{std::cout<<ds2::host::runServiceTests()<<'\n';}
    catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}
    return 0;
}
