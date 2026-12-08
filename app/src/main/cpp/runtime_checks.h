#pragma once
#include <string>
namespace ds2 {
struct Check { bool pass; std::string detail; };
Check checkExecution();
Check checkGraphics();
}
