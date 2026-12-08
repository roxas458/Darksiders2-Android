#include <jni.h>
#include <vulkan/vulkan.h>
#include <vector>
#include <array>
#include <string>
#include <stdexcept>
#include <cstring>
#include <cstdint>
#include "graphics_plan.h"
#include "runtime_checks.h"

namespace {
void check(VkResult r,const char* label){
    if(r!=VK_SUCCESS)throw std::runtime_error(std::string(label)+": VkResult "+std::to_string(r));
}
struct Buffer {VkBuffer handle=VK_NULL_HANDLE;VkDeviceMemory memory=VK_NULL_HANDLE;};
struct Image {VkImage handle=VK_NULL_HANDLE;VkDeviceMemory memory=VK_NULL_HANDLE;VkImageLayout layout=VK_IMAGE_LAYOUT_UNDEFINED;};
struct Probe {
    VkInstance instance=VK_NULL_HANDLE;
    VkPhysicalDevice gpu=VK_NULL_HANDLE;
    VkPhysicalDeviceProperties props{};
    VkDevice device=VK_NULL_HANDLE;
    VkQueue queue=VK_NULL_HANDLE;
    VkCommandPool pool=VK_NULL_HANDLE;
    VkCommandBuffer cmd=VK_NULL_HANDLE;
    VkFence fence=VK_NULL_HANDLE;
    Buffer upload,readback;
    Image texture,target;
    VkImageView targetView=VK_NULL_HANDLE;
    uint32_t family=0,w=4,h=4;
    VkDeviceSize bytes=64;
    ~Probe(){
        if(device){
            vkDeviceWaitIdle(device);
            if(fence)vkDestroyFence(device,fence,nullptr);
            if(pool)vkDestroyCommandPool(device,pool,nullptr);
            if(targetView)vkDestroyImageView(device,targetView,nullptr);
            for(auto* i:{&texture,&target}){
                if(i->handle)vkDestroyImage(device,i->handle,nullptr);
                if(i->memory)vkFreeMemory(device,i->memory,nullptr);
            }
            for(auto* b:{&upload,&readback}){
                if(b->handle)vkDestroyBuffer(device,b->handle,nullptr);
                if(b->memory)vkFreeMemory(device,b->memory,nullptr);
            }
            vkDestroyDevice(device,nullptr);
        }
        if(instance)vkDestroyInstance(instance,nullptr);
    }
    uint32_t type(uint32_t bits,VkMemoryPropertyFlags flags){
        VkPhysicalDeviceMemoryProperties m{};
        vkGetPhysicalDeviceMemoryProperties(gpu,&m);
        for(uint32_t i=0;i<m.memoryTypeCount;i++)
            if((bits&(1u<<i))&&(m.memoryTypes[i].propertyFlags&flags)==flags)return i;
        throw std::runtime_error("Suitable memory type unavailable");
    }
    void allocate(VkDeviceMemory& memory,VkMemoryRequirements req,VkMemoryPropertyFlags flags){
        VkMemoryAllocateInfo a{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        a.allocationSize=req.size;a.memoryTypeIndex=type(req.memoryTypeBits,flags);
        check(vkAllocateMemory(device,&a,nullptr,&memory),"allocate memory");
    }
    void makeBuffer(Buffer& b,VkBufferUsageFlags usage){
        VkBufferCreateInfo c{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        c.size=bytes;c.usage=usage;c.sharingMode=VK_SHARING_MODE_EXCLUSIVE;
        check(vkCreateBuffer(device,&c,nullptr,&b.handle),"create staging buffer");
        VkMemoryRequirements r{};vkGetBufferMemoryRequirements(device,b.handle,&r);
        allocate(b.memory,r,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        check(vkBindBufferMemory(device,b.handle,b.memory,0),"bind staging buffer");
    }
    void makeImage(Image& i,VkImageUsageFlags usage){
        VkImageCreateInfo c{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        c.imageType=VK_IMAGE_TYPE_2D;c.format=VK_FORMAT_R8G8B8A8_UNORM;c.extent={w,h,1};
        c.mipLevels=1;c.arrayLayers=1;c.samples=VK_SAMPLE_COUNT_1_BIT;c.tiling=VK_IMAGE_TILING_OPTIMAL;
        c.usage=usage;c.sharingMode=VK_SHARING_MODE_EXCLUSIVE;c.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;
        check(vkCreateImage(device,&c,nullptr,&i.handle),"create image");
        VkMemoryRequirements r{};vkGetImageMemoryRequirements(device,i.handle,&r);
        allocate(i.memory,r,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        check(vkBindImageMemory(device,i.handle,i.memory,0),"bind image");
    }
    void init(){
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};app.pApplicationName="DS2 GPU fixture";app.apiVersion=VK_API_VERSION_1_0;
        VkInstanceCreateInfo ic{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};ic.pApplicationInfo=&app;
        check(vkCreateInstance(&ic,nullptr,&instance),"create instance");
        uint32_t n=0;check(vkEnumeratePhysicalDevices(instance,&n,nullptr),"enumerate GPU");
        if(!n)throw std::runtime_error("No Vulkan GPU");
        std::vector<VkPhysicalDevice> list(n);check(vkEnumeratePhysicalDevices(instance,&n,list.data()),"enumerate GPU");
        for(auto g:list){
            VkImageFormatProperties imageProps{};
            if(vkGetPhysicalDeviceImageFormatProperties(g,VK_FORMAT_R8G8B8A8_UNORM,VK_IMAGE_TYPE_2D,VK_IMAGE_TILING_OPTIMAL,
                VK_IMAGE_USAGE_TRANSFER_SRC_BIT|VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT,0,&imageProps)!=VK_SUCCESS)continue;
            if(vkGetPhysicalDeviceImageFormatProperties(g,VK_FORMAT_R8G8B8A8_UNORM,VK_IMAGE_TYPE_2D,VK_IMAGE_TILING_OPTIMAL,
                VK_IMAGE_USAGE_TRANSFER_SRC_BIT|VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT,0,&imageProps)!=VK_SUCCESS)continue;
            uint32_t qn=0;vkGetPhysicalDeviceQueueFamilyProperties(g,&qn,nullptr);
            std::vector<VkQueueFamilyProperties> qs(qn);vkGetPhysicalDeviceQueueFamilyProperties(g,&qn,qs.data());
            for(uint32_t q=0;q<qn;q++)if(qs[q].queueCount&&(qs[q].queueFlags&VK_QUEUE_GRAPHICS_BIT)){gpu=g;family=q;break;}
            if(gpu)break;
        }
        if(!gpu)throw std::runtime_error("No compatible graphics queue or RGBA8 images");
        vkGetPhysicalDeviceProperties(gpu,&props);
        float priority=1;VkDeviceQueueCreateInfo qc{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
        qc.queueFamilyIndex=family;qc.queueCount=1;qc.pQueuePriorities=&priority;
        VkDeviceCreateInfo dc{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};dc.queueCreateInfoCount=1;dc.pQueueCreateInfos=&qc;
        check(vkCreateDevice(gpu,&dc,nullptr,&device),"create device");vkGetDeviceQueue(device,family,0,&queue);
        makeBuffer(upload,VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
        makeBuffer(readback,VK_BUFFER_USAGE_TRANSFER_DST_BIT);
        makeImage(texture,VK_IMAGE_USAGE_TRANSFER_SRC_BIT|VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT);
        makeImage(target,VK_IMAGE_USAGE_TRANSFER_SRC_BIT|VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT);
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};vi.image=target.handle;vi.viewType=VK_IMAGE_VIEW_TYPE_2D;vi.format=VK_FORMAT_R8G8B8A8_UNORM;
        vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};check(vkCreateImageView(device,&vi,nullptr,&targetView),"target view");
        VkCommandPoolCreateInfo pc{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};pc.queueFamilyIndex=family;
        check(vkCreateCommandPool(device,&pc,nullptr,&pool),"command pool");
        VkCommandBufferAllocateInfo ca{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};ca.commandPool=pool;ca.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY;ca.commandBufferCount=1;
        check(vkAllocateCommandBuffers(device,&ca,&cmd),"command buffer");
        VkFenceCreateInfo fc{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};check(vkCreateFence(device,&fc,nullptr,&fence),"fence");
    }
    void transition(Image& i,VkImageLayout next,VkAccessFlags src,VkAccessFlags dst){
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.srcAccessMask=src;b.dstAccessMask=dst;b.oldLayout=i.layout;b.newLayout=next;
        b.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;b.image=i.handle;
        b.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
        vkCmdPipelineBarrier(cmd,i.layout==VK_IMAGE_LAYOUT_UNDEFINED?VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT:VK_PIPELINE_STAGE_TRANSFER_BIT,
            VK_PIPELINE_STAGE_TRANSFER_BIT,0,0,nullptr,0,nullptr,1,&b);
        i.layout=next;
    }
    void execute(const ds2::gfx::Plan& plan){
        using ds2::gfx::Op;
        ds2::gfx::validate(plan);
        if(plan.width!=w||plan.height!=h)throw std::runtime_error("Fixture extent mismatch");
        std::array<uint8_t,64> data{};
        for(size_t i=0;i<16;i++){data[i*4]=static_cast<uint8_t>(i*11);data[i*4+1]=static_cast<uint8_t>(255-i*7);data[i*4+2]=73;data[i*4+3]=255;}
        void* mapped=nullptr;check(vkMapMemory(device,upload.memory,0,bytes,0,&mapped),"map upload");
        std::memcpy(mapped,data.data(),data.size());vkUnmapMemory(device,upload.memory);
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};begin.flags=VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        check(vkBeginCommandBuffer(cmd,&begin),"begin GPU commands");
        VkBufferImageCopy region{};region.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1};region.imageExtent={w,h,1};
        for(auto c:plan.commands){
            switch(c.op){
            case Op::UploadTexture:
                transition(texture,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,0,VK_ACCESS_TRANSFER_WRITE_BIT);
                vkCmdCopyBufferToImage(cmd,upload.handle,texture.handle,texture.layout,1,&region);
                transition(texture,VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,VK_ACCESS_TRANSFER_WRITE_BIT,VK_ACCESS_TRANSFER_READ_BIT);
                break;
            case Op::ClearTarget:{
                transition(target,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,0,VK_ACCESS_TRANSFER_WRITE_BIT);
                VkClearColorValue color{};color.float32[3]=1;
                VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
                vkCmdClearColorImage(cmd,target.handle,target.layout,&color,1,&range);
                break;}
            case Op::CopyTextureToTarget:{
                transition(target,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,VK_ACCESS_TRANSFER_WRITE_BIT,VK_ACCESS_TRANSFER_WRITE_BIT);
                VkImageCopy copy{};copy.srcSubresource=copy.dstSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1};copy.extent={w,h,1};
                vkCmdCopyImage(cmd,texture.handle,texture.layout,target.handle,target.layout,1,&copy);break;}
            case Op::ReadTarget:{
                transition(target,VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,VK_ACCESS_TRANSFER_WRITE_BIT,VK_ACCESS_TRANSFER_READ_BIT);
                vkCmdCopyImageToBuffer(cmd,target.handle,target.layout,readback.handle,1,&region);
                VkBufferMemoryBarrier b{VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER};b.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;b.dstAccessMask=VK_ACCESS_HOST_READ_BIT;
                b.srcQueueFamilyIndex=b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;b.buffer=readback.handle;b.size=bytes;
                vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,0,nullptr,1,&b,0,nullptr);
                break;}
            }
        }
        check(vkEndCommandBuffer(cmd),"end GPU commands");
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};submit.commandBufferCount=1;submit.pCommandBuffers=&cmd;
        check(vkQueueSubmit(queue,1,&submit,fence),"submit GPU commands");
        check(vkWaitForFences(device,1,&fence,VK_TRUE,5000000000ULL),"wait GPU fence");
        mapped=nullptr;check(vkMapMemory(device,readback.memory,0,bytes,0,&mapped),"map readback");
        bool matches=std::memcmp(mapped,data.data(),data.size())==0;vkUnmapMemory(device,readback.memory);
        if(!matches)throw std::runtime_error("GPU pixel readback mismatch");
    }
};
}
ds2::Check ds2::checkGraphics(){
    try{
        Probe probe;probe.init();probe.execute(ds2::gfx::fixturePlan());
        return {true,std::string("GPU RESOURCE TEST: PASS\nGPU: ")+probe.props.deviceName+
          "\nRGBA8 texture and target: PASS\nMemory allocation and binding: PASS\nUpload / clear / copy / readback: PASS\n64 bytes verified on GPU\nInternal command plan only\nNVN ABI and guest shaders: not implemented"};
    }catch(const std::exception& e){return {false,std::string("GPU resource test failed: ")+e.what()};}
}
extern "C" JNIEXPORT jstring JNICALL Java_org_darksiders2_android_ModuleActivity_runGraphicsFixture(JNIEnv* env,jclass){
    auto r=ds2::checkGraphics();return env->NewStringUTF(r.detail.c_str());
}
