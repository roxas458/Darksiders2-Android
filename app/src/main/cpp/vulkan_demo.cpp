#define VK_USE_PLATFORM_ANDROID_KHR
#include <android/native_window_jni.h>
#include <android/asset_manager_jni.h>
#include <vulkan/vulkan.h>
#include <jni.h>
#include <vector>
#include <string>
#include <stdexcept>
#include <memory>
#include <algorithm>
#include <cstring>
#include <cstdint>

namespace {
void require(VkResult r,const char* operation) {
    if(r!=VK_SUCCESS) throw std::runtime_error(std::string(operation)+": VkResult "+std::to_string(r));
}
void ensure(bool ok,const char* reason) { if(!ok) throw std::runtime_error(reason); }
struct Renderer {
    ANativeWindow* window=nullptr;
    VkInstance instance=VK_NULL_HANDLE;
    VkSurfaceKHR surface=VK_NULL_HANDLE;
    VkPhysicalDevice gpu=VK_NULL_HANDLE;
    VkPhysicalDeviceProperties props{};
    VkDevice device=VK_NULL_HANDLE;
    VkQueue queue=VK_NULL_HANDLE;
    uint32_t family=0;
    VkSwapchainKHR swap=VK_NULL_HANDLE;
    VkExtent2D extent{};
    VkRenderPass pass=VK_NULL_HANDLE;
    VkPipelineLayout layout=VK_NULL_HANDLE;
    VkPipeline pipeline=VK_NULL_HANDLE;
    VkShaderModule vert=VK_NULL_HANDLE,frag=VK_NULL_HANDLE;
    VkCommandPool pool=VK_NULL_HANDLE;
    VkCommandBuffer cmd=VK_NULL_HANDLE;
    VkFence fence=VK_NULL_HANDLE;
    VkSemaphore acquired=VK_NULL_HANDLE;
    std::vector<VkImageView> views;
    std::vector<VkFramebuffer> buffers;
    std::vector<VkSemaphore> rendered;
    ~Renderer() {
        if(device) {
            vkDeviceWaitIdle(device);
            if(fence) vkDestroyFence(device,fence,nullptr);
            if(acquired) vkDestroySemaphore(device,acquired,nullptr);
            for(auto s:rendered) if(s) vkDestroySemaphore(device,s,nullptr);
            if(pool) vkDestroyCommandPool(device,pool,nullptr);
            for(auto b:buffers) if(b) vkDestroyFramebuffer(device,b,nullptr);
            if(pipeline) vkDestroyPipeline(device,pipeline,nullptr);
            if(layout) vkDestroyPipelineLayout(device,layout,nullptr);
            if(vert) vkDestroyShaderModule(device,vert,nullptr);
            if(frag) vkDestroyShaderModule(device,frag,nullptr);
            if(pass) vkDestroyRenderPass(device,pass,nullptr);
            for(auto v:views) if(v) vkDestroyImageView(device,v,nullptr);
            if(swap) vkDestroySwapchainKHR(device,swap,nullptr);
            vkDestroyDevice(device,nullptr);
        }
        if(surface) vkDestroySurfaceKHR(instance,surface,nullptr);
        if(instance) vkDestroyInstance(instance,nullptr);
        if(window) ANativeWindow_release(window);
    }
    VkShaderModule shader(AAssetManager* assets,const char* path) {
        std::unique_ptr<AAsset,decltype(&AAsset_close)> asset(AAssetManager_open(assets,path,AASSET_MODE_BUFFER),AAsset_close);
        ensure(asset!=nullptr,"Missing compiled shader");
        auto bytes=AAsset_getLength(asset.get());
        ensure(bytes>=20 && bytes<=1024*1024 && bytes%4==0,"Invalid SPIR-V length");
        std::vector<uint32_t> data(static_cast<size_t>(bytes)/4);
        ensure(AAsset_read(asset.get(),data.data(),static_cast<size_t>(bytes))==bytes,"Cannot read SPIR-V");
        ensure(data[0]==0x07230203,"Invalid SPIR-V magic");
        VkShaderModuleCreateInfo ci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        ci.codeSize=static_cast<size_t>(bytes); ci.pCode=data.data();
        VkShaderModule module=VK_NULL_HANDLE;
        require(vkCreateShaderModule(device,&ci,nullptr,&module),"vkCreateShaderModule");
        return module;
    }
    void init(AAssetManager* assets) {
        const char* ie[]={VK_KHR_SURFACE_EXTENSION_NAME,VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.pApplicationName="DS2 Vulkan diagnostic"; app.apiVersion=VK_API_VERSION_1_0;
        VkInstanceCreateInfo ic{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        ic.pApplicationInfo=&app; ic.enabledExtensionCount=2; ic.ppEnabledExtensionNames=ie;
        require(vkCreateInstance(&ic,nullptr,&instance),"vkCreateInstance");
        VkAndroidSurfaceCreateInfoKHR sc{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR}; sc.window=window;
        require(vkCreateAndroidSurfaceKHR(instance,&sc,nullptr,&surface),"vkCreateAndroidSurfaceKHR");
        uint32_t n=0;
        require(vkEnumeratePhysicalDevices(instance,&n,nullptr),"enumerate GPUs");
        ensure(n>0,"No Vulkan GPU");
        std::vector<VkPhysicalDevice> devices(n);
        require(vkEnumeratePhysicalDevices(instance,&n,devices.data()),"enumerate GPUs");
        for(auto candidate:devices) {
            uint32_t ec=0;
            if(vkEnumerateDeviceExtensionProperties(candidate,nullptr,&ec,nullptr)!=VK_SUCCESS) continue;
            std::vector<VkExtensionProperties> ex(ec);
            if(vkEnumerateDeviceExtensionProperties(candidate,nullptr,&ec,ex.data())!=VK_SUCCESS) continue;
            bool hasSwap=false;
            for(const auto& e:ex) if(std::strcmp(e.extensionName,VK_KHR_SWAPCHAIN_EXTENSION_NAME)==0) hasSwap=true;
            if(!hasSwap) continue;
            uint32_t qn=0; vkGetPhysicalDeviceQueueFamilyProperties(candidate,&qn,nullptr);
            std::vector<VkQueueFamilyProperties> qs(qn); vkGetPhysicalDeviceQueueFamilyProperties(candidate,&qn,qs.data());
            for(uint32_t q=0;q<qn;q++) {
                VkBool32 present=VK_FALSE;
                if(vkGetPhysicalDeviceSurfaceSupportKHR(candidate,q,surface,&present)!=VK_SUCCESS) continue;
                if(qs[q].queueCount && (qs[q].queueFlags&VK_QUEUE_GRAPHICS_BIT) && present) { gpu=candidate; family=q; break; }
            }
            if(gpu) break;
        }
        ensure(gpu!=VK_NULL_HANDLE,"No combined graphics/present queue");
        vkGetPhysicalDeviceProperties(gpu,&props);
        float priority=1;
        VkDeviceQueueCreateInfo qc{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
        qc.queueFamilyIndex=family; qc.queueCount=1; qc.pQueuePriorities=&priority;
        const char* de[]={VK_KHR_SWAPCHAIN_EXTENSION_NAME};
        VkDeviceCreateInfo dc{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
        dc.queueCreateInfoCount=1; dc.pQueueCreateInfos=&qc; dc.enabledExtensionCount=1; dc.ppEnabledExtensionNames=de;
        require(vkCreateDevice(gpu,&dc,nullptr,&device),"vkCreateDevice");
        vkGetDeviceQueue(device,family,0,&queue);
        VkSurfaceCapabilitiesKHR caps{};
        require(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu,surface,&caps),"surface capabilities");
        ensure((caps.supportedUsageFlags&VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)!=0,"Color attachment unsupported");
        n=0; require(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu,surface,&n,nullptr),"surface formats");
        ensure(n>0,"No surface format");
        std::vector<VkSurfaceFormatKHR> formats(n);
        require(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu,surface,&n,formats.data()),"surface formats");
        auto format=formats[0];
        if(format.format==VK_FORMAT_UNDEFINED) format.format=VK_FORMAT_R8G8B8A8_UNORM;
        for(const auto& v:formats) if(v.format==VK_FORMAT_R8G8B8A8_UNORM || v.format==VK_FORMAT_B8G8R8A8_UNORM) { format=v; break; }
        extent=caps.currentExtent;
        if(extent.width==UINT32_MAX) {
            extent.width=std::clamp(static_cast<uint32_t>(std::max(1,ANativeWindow_getWidth(window))),caps.minImageExtent.width,caps.maxImageExtent.width);
            extent.height=std::clamp(static_cast<uint32_t>(std::max(1,ANativeWindow_getHeight(window))),caps.minImageExtent.height,caps.maxImageExtent.height);
        }
        ensure(extent.width && extent.height,"Empty surface");
        uint32_t images=caps.minImageCount+1;
        if(caps.maxImageCount) images=std::min(images,caps.maxImageCount);
        VkCompositeAlphaFlagBitsKHR alpha=VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
        for(auto a:{VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR,VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR,VK_COMPOSITE_ALPHA_POST_MULTIPLIED_BIT_KHR,VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR})
            if(caps.supportedCompositeAlpha&a) {alpha=a;break;}
        VkSwapchainCreateInfoKHR sw{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
        sw.surface=surface; sw.minImageCount=images; sw.imageFormat=format.format; sw.imageColorSpace=format.colorSpace; sw.imageExtent=extent;
        sw.imageArrayLayers=1; sw.imageUsage=VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT; sw.imageSharingMode=VK_SHARING_MODE_EXCLUSIVE;
        sw.preTransform=caps.currentTransform; sw.compositeAlpha=alpha; sw.presentMode=VK_PRESENT_MODE_FIFO_KHR; sw.clipped=VK_TRUE;
        require(vkCreateSwapchainKHR(device,&sw,nullptr,&swap),"vkCreateSwapchainKHR");
        n=0; require(vkGetSwapchainImagesKHR(device,swap,&n,nullptr),"swapchain images");
        ensure(n>0,"Empty swapchain");
        std::vector<VkImage> imgs(n); require(vkGetSwapchainImagesKHR(device,swap,&n,imgs.data()),"swapchain images");
        views.resize(n); buffers.resize(n); rendered.resize(n);
        VkAttachmentDescription ad{}; ad.format=format.format; ad.samples=VK_SAMPLE_COUNT_1_BIT; ad.loadOp=VK_ATTACHMENT_LOAD_OP_CLEAR; ad.storeOp=VK_ATTACHMENT_STORE_OP_STORE;
        ad.stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE; ad.stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
        ad.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED; ad.finalLayout=VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        VkAttachmentReference ar{0,VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
        VkSubpassDescription sub{}; sub.pipelineBindPoint=VK_PIPELINE_BIND_POINT_GRAPHICS; sub.colorAttachmentCount=1; sub.pColorAttachments=&ar;
        VkSubpassDependency dep{}; dep.srcSubpass=VK_SUBPASS_EXTERNAL; dep.dstSubpass=0;
        dep.srcStageMask=VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT; dep.dstStageMask=VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        dep.dstAccessMask=VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        VkRenderPassCreateInfo rp{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
        rp.attachmentCount=1; rp.pAttachments=&ad; rp.subpassCount=1; rp.pSubpasses=&sub; rp.dependencyCount=1; rp.pDependencies=&dep;
        require(vkCreateRenderPass(device,&rp,nullptr,&pass),"vkCreateRenderPass");
        VkSemaphoreCreateInfo si{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        for(uint32_t i=0;i<n;i++) {
            VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
            vi.image=imgs[i]; vi.viewType=VK_IMAGE_VIEW_TYPE_2D; vi.format=format.format;
            vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
            require(vkCreateImageView(device,&vi,nullptr,&views[i]),"vkCreateImageView");
            VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
            fi.renderPass=pass; fi.attachmentCount=1; fi.pAttachments=&views[i]; fi.width=extent.width; fi.height=extent.height; fi.layers=1;
            require(vkCreateFramebuffer(device,&fi,nullptr,&buffers[i]),"vkCreateFramebuffer");
            require(vkCreateSemaphore(device,&si,nullptr,&rendered[i]),"present semaphore");
        }
        vert=shader(assets,"shaders/demo.vert.spv"); frag=shader(assets,"shaders/demo.frag.spv");
        VkPushConstantRange range{VK_SHADER_STAGE_VERTEX_BIT,0,8};
        VkPipelineLayoutCreateInfo li{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO}; li.pushConstantRangeCount=1; li.pPushConstantRanges=&range;
        require(vkCreatePipelineLayout(device,&li,nullptr,&layout),"vkCreatePipelineLayout");
        VkPipelineShaderStageCreateInfo stages[2]{};
        stages[0].sType=stages[1].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
        stages[0].stage=VK_SHADER_STAGE_VERTEX_BIT; stages[0].module=vert; stages[0].pName="main";
        stages[1].stage=VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module=frag; stages[1].pName="main";
        VkPipelineVertexInputStateCreateInfo vin{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
        VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO}; ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
        VkViewport vp{0,0,static_cast<float>(extent.width),static_cast<float>(extent.height),0,1};
        VkRect2D rect{{0,0},extent};
        VkPipelineViewportStateCreateInfo vs{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO}; vs.viewportCount=1; vs.pViewports=&vp; vs.scissorCount=1; vs.pScissors=&rect;
        VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO}; rs.polygonMode=VK_POLYGON_MODE_FILL; rs.cullMode=VK_CULL_MODE_NONE; rs.frontFace=VK_FRONT_FACE_COUNTER_CLOCKWISE; rs.lineWidth=1;
        VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO}; ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
        VkPipelineColorBlendAttachmentState blend{}; blend.colorWriteMask=0xf;
        VkPipelineColorBlendStateCreateInfo bs{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO}; bs.attachmentCount=1; bs.pAttachments=&blend;
        VkGraphicsPipelineCreateInfo pc{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
        pc.stageCount=2; pc.pStages=stages; pc.pVertexInputState=&vin; pc.pInputAssemblyState=&ia; pc.pViewportState=&vs;
        pc.pRasterizationState=&rs; pc.pMultisampleState=&ms; pc.pColorBlendState=&bs; pc.layout=layout; pc.renderPass=pass;
        require(vkCreateGraphicsPipelines(device,VK_NULL_HANDLE,1,&pc,nullptr,&pipeline),"vkCreateGraphicsPipelines");
        VkCommandPoolCreateInfo cp{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO}; cp.queueFamilyIndex=family; cp.flags=VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        require(vkCreateCommandPool(device,&cp,nullptr,&pool),"vkCreateCommandPool");
        VkCommandBufferAllocateInfo ca{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO}; ca.commandPool=pool; ca.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY; ca.commandBufferCount=1;
        require(vkAllocateCommandBuffers(device,&ca,&cmd),"vkAllocateCommandBuffers");
        VkFenceCreateInfo fc{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO}; fc.flags=VK_FENCE_CREATE_SIGNALED_BIT;
        require(vkCreateFence(device,&fc,nullptr,&fence),"vkCreateFence");
        require(vkCreateSemaphore(device,&si,nullptr,&acquired),"acquire semaphore");
    }
    int frame(float angle) {
        constexpr uint64_t timeout=100000000;
        VkResult result=vkWaitForFences(device,1,&fence,VK_TRUE,timeout);
        if(result==VK_TIMEOUT) return 1;
        if(result!=VK_SUCCESS) return result;
        uint32_t index=0;
        result=vkAcquireNextImageKHR(device,swap,timeout,acquired,VK_NULL_HANDLE,&index);
        if(result==VK_TIMEOUT || result==VK_NOT_READY) return 1;
        if(result!=VK_SUCCESS && result!=VK_SUBOPTIMAL_KHR) return result;
        require(vkResetCommandBuffer(cmd,0),"reset command buffer");
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO}; begin.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        require(vkBeginCommandBuffer(cmd,&begin),"begin command buffer");
        VkClearValue clear{}; clear.color={{0.035f,0.045f,0.075f,1}};
        VkRenderPassBeginInfo ri{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO}; ri.renderPass=pass; ri.framebuffer=buffers[index]; ri.renderArea={{0,0},extent}; ri.clearValueCount=1; ri.pClearValues=&clear;
        vkCmdBeginRenderPass(cmd,&ri,VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_GRAPHICS,pipeline);
        float params[]={angle,static_cast<float>(extent.width)/extent.height};
        vkCmdPushConstants(cmd,layout,VK_SHADER_STAGE_VERTEX_BIT,0,sizeof(params),params);
        vkCmdDraw(cmd,3,1,0,0);
        vkCmdEndRenderPass(cmd);
        require(vkEndCommandBuffer(cmd),"end command buffer");
        require(vkResetFences(device,1,&fence),"reset fence");
        VkPipelineStageFlags stage=VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO}; submit.waitSemaphoreCount=1; submit.pWaitSemaphores=&acquired; submit.pWaitDstStageMask=&stage;
        submit.commandBufferCount=1; submit.pCommandBuffers=&cmd; submit.signalSemaphoreCount=1; submit.pSignalSemaphores=&rendered[index];
        require(vkQueueSubmit(queue,1,&submit,fence),"queue submit");
        VkPresentInfoKHR present{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR}; present.waitSemaphoreCount=1; present.pWaitSemaphores=&rendered[index]; present.swapchainCount=1; present.pSwapchains=&swap; present.pImageIndices=&index;
        result=vkQueuePresentKHR(queue,&present);
        return (result==VK_SUBOPTIMAL_KHR)?0:result;
    }
    std::string info() const {
        return std::string("GPU: ")+props.deviceName+"\nGPU Vulkan API: "+std::to_string(VK_VERSION_MAJOR(props.apiVersion))+"."+std::to_string(VK_VERSION_MINOR(props.apiVersion))+
        "\nSurface: "+std::to_string(extent.width)+" x "+std::to_string(extent.height)+"\nFIFO swapchain | SPIR-V pipeline";
    }
};
void fail(JNIEnv* env,const char* msg) {
    auto cls=env->FindClass("java/lang/IllegalStateException");
    if(cls) env->ThrowNew(cls,msg);
}
Renderer* get(jlong h) { return reinterpret_cast<Renderer*>(static_cast<intptr_t>(h)); }
}
extern "C" JNIEXPORT jlong JNICALL Java_org_darksiders2_android_VulkanActivity_createRenderer(JNIEnv* env,jclass,jobject surface,jobject assets) {
    try {
        auto r=std::make_unique<Renderer>();
        r->window=ANativeWindow_fromSurface(env,surface);
        auto* manager=AAssetManager_fromJava(env,assets);
        ensure(r->window && manager,"Android surface or assets unavailable");
        r->init(manager);
        return static_cast<jlong>(reinterpret_cast<intptr_t>(r.release()));
    } catch(const std::exception& e) { fail(env,e.what()); return 0; }
}
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_VulkanActivity_rendererInfo(JNIEnv* env,jclass,jlong h) {
    return env->NewStringUTF(get(h)->info().c_str());
}
extern "C" JNIEXPORT jint JNICALL Java_org_darksiders2_android_VulkanActivity_drawFrame(JNIEnv* env,jclass,jlong h,jfloat angle) {
    try { return get(h)->frame(angle); }
    catch(const std::exception& e) { fail(env,e.what()); return -1; }
}
extern "C" JNIEXPORT void JNICALL Java_org_darksiders2_android_VulkanActivity_destroyRenderer(JNIEnv*,jclass,jlong h) { delete get(h); }
