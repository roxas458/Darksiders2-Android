#pragma once
#include <cstdint>
#include <cstddef>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace ds2::host {
// Project-local ABI, NOT Horizon svc numbers or Nintendo Result values.
enum class Status { Ok, InvalidArgument, NotFound, BadHandle, Limit, ReadOnly, TimedOut, Unsupported, Internal };
enum class Op { OpenService, OpenFile, ReadFile, SeekFile, Close, Allocate, WriteMemory, ReadMemory, Time, TlsSet, TlsGet };
struct Request {
    Op op;
    uint32_t handle=0;
    uint64_t value=0;
    uint64_t offset=0;
    std::string name;
    std::vector<uint8_t> bytes;
};
struct Response {
    Status status;
    uint64_t value=0;
    std::vector<uint8_t> bytes;
};
Status fromErrno(int error);
const char* statusName(Status);
class Services {
    enum class Kind { Service, File, Memory };
    struct Object {
        Kind kind;
        std::string name;
        size_t cursor=0;
        std::vector<uint8_t> bytes;
    };
    std::mutex mutex_;
    std::unordered_map<uint32_t,Object> objects_;
    uint32_t next_=1;
    size_t memory_=0;
    Response insert(Object object);
    static thread_local uint64_t tls_;
public:
    static constexpr size_t memoryLimit=1024*1024;
    static constexpr size_t ioLimit=64*1024;
    static constexpr size_t handleLimit=64;
    Response call(const Request&);
};
class Event {
    std::mutex mutex_;
    std::condition_variable cv_;
    bool signaled_=false;
public:
    void signal();
    bool wait(std::chrono::milliseconds timeout);
    void reset();
};
std::string runServiceTests();
}
