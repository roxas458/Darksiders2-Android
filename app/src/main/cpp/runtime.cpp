#include <jni.h>
#include <dlfcn.h>
#include <vulkan/vulkan.h>
#include <string>

extern "C" JNIEXPORT jstring JNICALL
Java_org_darksiders2_android_MainActivity_probeNative(JNIEnv* env, jclass) {
#if defined(__aarch64__)
    std::string report = "Native runtime ABI: ARM64\n";
#else
    std::string report = "Native runtime ABI: unsupported\n";
#endif
    void* loader = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!loader) {
        report += "Vulkan loader: unavailable";
    } else {
        auto enumerate = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(
            dlsym(loader, "vkEnumerateInstanceVersion"));
        uint32_t version = VK_API_VERSION_1_0;
        VkResult result = enumerate ? enumerate(&version) : VK_SUCCESS;
        if (result == VK_SUCCESS) {
            report += "Vulkan loader API: " + std::to_string(VK_VERSION_MAJOR(version))
                + "." + std::to_string(VK_VERSION_MINOR(version))
                + "." + std::to_string(VK_VERSION_PATCH(version));
        } else {
            report += "Vulkan loader version query failed";
        }
        dlclose(loader);
    }
    report += "\nGPU compatibility: not tested\nGame runtime: not integrated";
    return env->NewStringUTF(report.c_str());
}
