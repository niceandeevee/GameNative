#include "vulkan_include.hpp"

#include <mutex>
#include <map>
#include <vector>
#include <unordered_map>
#include <iostream>
#include <string>
#include <memory>
#include <cstring>
#include <algorithm>

#include "util.hpp"
#include "keyboard_input.hpp"

#include "logical_device.hpp"
#include "logical_swapchain.hpp"

#include "image_view.hpp"
#include "image.hpp"
#include "sampler.hpp"
#include "framebuffer.hpp"
#include "descriptor_set.hpp"
#include "shader.hpp"
#include "graphics_pipeline.hpp"
#include "command_buffer.hpp"
#include "buffer.hpp"
#include "config.hpp"
#include "fake_swapchain.hpp"
#include "renderpass.hpp"
#include "format.hpp"
#include "logger.hpp"

#include "effect.hpp"
#include "effect_fxaa.hpp"
#include "effect_cas.hpp"
#include "effect_dls.hpp"
#include "effect_smaa.hpp"
#include "effect_deband.hpp"
#include "effect_lut.hpp"
#include "effect_reshade.hpp"
#include "effect_transfer.hpp"

#define VKBASALT_NAME "VK_LAYER_GAMENATIVE_vkbasalt"

#if defined(__GNUC__) && __GNUC__ >= 4
#define VK_BASALT_EXPORT __attribute__((visibility("default")))
#else
#error "Unsupported platform!"
#endif

namespace vkBasalt
{
    std::shared_ptr<Config> pConfig = nullptr;

    Logger Logger::s_instance;

    // layer book-keeping information, to store dispatch tables by key
    std::unordered_map<void*, InstanceDispatch>                           instanceDispatchMap;
    std::unordered_map<void*, VkInstance>                                 instanceMap;
    std::unordered_map<void*, uint32_t>                                   instanceVersionMap;
    std::unordered_map<void*, std::shared_ptr<LogicalDevice>>             deviceMap;
    std::unordered_map<VkSwapchainKHR, std::shared_ptr<LogicalSwapchain>> swapchainMap;

    std::mutex globalLock;

    // bumped by vkDestroyDevice; threads compare it before trusting their cached device
    static std::atomic<uint32_t> deviceGeneration{0};
#ifdef _GCC_
    using scoped_lock __attribute__((unused)) = std::lock_guard<std::mutex>;
#else
    using scoped_lock = std::lock_guard<std::mutex>;
#endif

    template<typename DispatchableType>
    void* GetKey(DispatchableType inst)
    {
        return *(void**) inst;
    }

    VkResult VKAPI_CALL vkBasalt_CreateInstance(const VkInstanceCreateInfo*  pCreateInfo,
                                                const VkAllocationCallbacks* pAllocator,
                                                VkInstance*                  pInstance)
    {
        VkLayerInstanceCreateInfo* layerCreateInfo = (VkLayerInstanceCreateInfo*) pCreateInfo->pNext;

        // step through the chain of pNext until we get to the link info
        while (layerCreateInfo
               && (layerCreateInfo->sType != VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO || layerCreateInfo->function != VK_LAYER_LINK_INFO))
        {
            layerCreateInfo = (VkLayerInstanceCreateInfo*) layerCreateInfo->pNext;
        }

        Logger::trace("vkCreateInstance");

        if (layerCreateInfo == nullptr)
        {
            // No loader instance create info
            return VK_ERROR_INITIALIZATION_FAILED;
        }

        PFN_vkGetInstanceProcAddr gpa = layerCreateInfo->u.pLayerInfo->pfnNextGetInstanceProcAddr;
        // move chain on for next layer
        layerCreateInfo->u.pLayerInfo = layerCreateInfo->u.pLayerInfo->pNext;

        PFN_vkCreateInstance createFunc = (PFN_vkCreateInstance) gpa(VK_NULL_HANDLE, "vkCreateInstance");

        VkInstanceCreateInfo modifiedCreateInfo = *pCreateInfo;
        VkApplicationInfo    appInfo;
        if (modifiedCreateInfo.pApplicationInfo)
        {
            appInfo = *(modifiedCreateInfo.pApplicationInfo);
            if (appInfo.apiVersion < VK_API_VERSION_1_1)
            {
                appInfo.apiVersion = VK_API_VERSION_1_1;
            }
        }
        else
        {
            appInfo.sType              = VK_STRUCTURE_TYPE_APPLICATION_INFO;
            appInfo.pNext              = nullptr;
            appInfo.pApplicationName   = nullptr;
            appInfo.applicationVersion = 0;
            appInfo.pEngineName        = nullptr;
            appInfo.engineVersion      = 0;
            appInfo.apiVersion         = VK_API_VERSION_1_1;
        }

        modifiedCreateInfo.pApplicationInfo = &appInfo;
        VkResult ret                        = createFunc(&modifiedCreateInfo, pAllocator, pInstance);

        // fetch our own dispatch table for the functions we need, into the next layer
        InstanceDispatch dispatchTable;
        fillDispatchTableInstance(*pInstance, gpa, &dispatchTable);

        // store the table by key
        {
            scoped_lock l(globalLock);
            instanceDispatchMap[GetKey(*pInstance)] = dispatchTable;
            instanceMap[GetKey(*pInstance)]         = *pInstance;
            instanceVersionMap[GetKey(*pInstance)]  = modifiedCreateInfo.pApplicationInfo->apiVersion;
        }

        return ret;
    }

    void VKAPI_CALL vkBasalt_DestroyInstance(VkInstance instance, const VkAllocationCallbacks* pAllocator)
    {
        if (!instance)
            return;

        scoped_lock l(globalLock);

        Logger::trace("vkDestroyInstance");

        InstanceDispatch dispatchTable = instanceDispatchMap[GetKey(instance)];

        dispatchTable.DestroyInstance(instance, pAllocator);

        instanceDispatchMap.erase(GetKey(instance));
        instanceMap.erase(GetKey(instance));
        instanceVersionMap.erase(GetKey(instance));
    }

    VkResult VKAPI_CALL vkBasalt_CreateDevice(VkPhysicalDevice             physicalDevice,
                                              const VkDeviceCreateInfo*    pCreateInfo,
                                              const VkAllocationCallbacks* pAllocator,
                                              VkDevice*                    pDevice)
    {
        scoped_lock l(globalLock);
        Logger::trace("vkCreateDevice");
        VkLayerDeviceCreateInfo* layerCreateInfo = (VkLayerDeviceCreateInfo*) pCreateInfo->pNext;

        // step through the chain of pNext until we get to the link info
        while (layerCreateInfo
               && (layerCreateInfo->sType != VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO || layerCreateInfo->function != VK_LAYER_LINK_INFO))
        {
            layerCreateInfo = (VkLayerDeviceCreateInfo*) layerCreateInfo->pNext;
        }

        if (layerCreateInfo == nullptr)
        {
            // No loader instance create info
            return VK_ERROR_INITIALIZATION_FAILED;
        }

        PFN_vkGetInstanceProcAddr gipa = layerCreateInfo->u.pLayerInfo->pfnNextGetInstanceProcAddr;
        PFN_vkGetDeviceProcAddr   gdpa = layerCreateInfo->u.pLayerInfo->pfnNextGetDeviceProcAddr;
        // move chain on for next layer
        layerCreateInfo->u.pLayerInfo = layerCreateInfo->u.pLayerInfo->pNext;

        PFN_vkCreateDevice createFunc = (PFN_vkCreateDevice) gipa(VK_NULL_HANDLE, "vkCreateDevice");

        // check and activate extentions
        uint32_t extensionCount = 0;

        instanceDispatchMap[GetKey(physicalDevice)].EnumerateDeviceExtensionProperties(physicalDevice, nullptr, &extensionCount, nullptr);
        std::vector<VkExtensionProperties> extensionProperties(extensionCount);
        instanceDispatchMap[GetKey(physicalDevice)].EnumerateDeviceExtensionProperties(
            physicalDevice, nullptr, &extensionCount, extensionProperties.data());

        bool supportsMutableFormat = false;
        for (VkExtensionProperties properties : extensionProperties)
        {
            if (properties.extensionName == std::string("VK_KHR_swapchain_mutable_format"))
            {
                Logger::debug("device supports VK_KHR_swapchain_mutable_format");
                supportsMutableFormat = true;
                break;
            }
        }

        VkPhysicalDeviceProperties deviceProps;
        instanceDispatchMap[GetKey(physicalDevice)].GetPhysicalDeviceProperties(physicalDevice, &deviceProps);

        VkDeviceCreateInfo       modifiedCreateInfo = *pCreateInfo;
        std::vector<const char*> enabledExtensionNames;
        if (modifiedCreateInfo.enabledExtensionCount)
        {
            enabledExtensionNames = std::vector<const char*>(modifiedCreateInfo.ppEnabledExtensionNames,
                                                             modifiedCreateInfo.ppEnabledExtensionNames + modifiedCreateInfo.enabledExtensionCount);
        }

        if (supportsMutableFormat)
        {
            Logger::debug("activating mutable_format");
            addUniqueCString(enabledExtensionNames, "VK_KHR_swapchain_mutable_format");
        }
        if (deviceProps.apiVersion < VK_API_VERSION_1_2 || instanceVersionMap[GetKey(physicalDevice)] < VK_API_VERSION_1_2)
        {
            addUniqueCString(enabledExtensionNames, "VK_KHR_image_format_list");
        }
        modifiedCreateInfo.ppEnabledExtensionNames = enabledExtensionNames.data();
        modifiedCreateInfo.enabledExtensionCount   = enabledExtensionNames.size();

        // Active needed Features
        VkPhysicalDeviceFeatures supportedFeatures = {};
        instanceDispatchMap[GetKey(physicalDevice)].GetPhysicalDeviceFeatures(physicalDevice, &supportedFeatures);
        VkPhysicalDeviceFeatures deviceFeatures = {};
        VkPhysicalDeviceFeatures2* pFeatures2   = nullptr;
        bool                       dynamicRendering = false;
        for (auto* next = reinterpret_cast<const VkBaseInStructure*>(pCreateInfo->pNext); next; next = next->pNext)
        {
            if (next->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2)
                pFeatures2 = (VkPhysicalDeviceFeatures2*) next;
            else if (next->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES)
                dynamicRendering = dynamicRendering || reinterpret_cast<const VkPhysicalDeviceVulkan13Features*>(next)->dynamicRendering;
            else if (next->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES)
                dynamicRendering = dynamicRendering || reinterpret_cast<const VkPhysicalDeviceDynamicRenderingFeatures*>(next)->dynamicRendering;
        }
        if (pFeatures2)
        {
            // pEnabledFeatures must stay NULL when the features come through pNext
            if (supportedFeatures.shaderImageGatherExtended)
                pFeatures2->features.shaderImageGatherExtended = VK_TRUE;
            if (supportedFeatures.independentBlend)
                pFeatures2->features.independentBlend = VK_TRUE;
        }
        else
        {
            if (modifiedCreateInfo.pEnabledFeatures)
            {
                deviceFeatures = *(modifiedCreateInfo.pEnabledFeatures);
            }
            if (supportedFeatures.shaderImageGatherExtended)
                deviceFeatures.shaderImageGatherExtended = VK_TRUE;
            if (supportedFeatures.independentBlend)
                deviceFeatures.independentBlend = VK_TRUE;
            modifiedCreateInfo.pEnabledFeatures = &deviceFeatures;
        }

        VkResult ret = createFunc(physicalDevice, &modifiedCreateInfo, pAllocator, pDevice);

        if (ret != VK_SUCCESS)
            return ret;

        std::shared_ptr<LogicalDevice> pLogicalDevice(new LogicalDevice());
        pLogicalDevice->vki                   = instanceDispatchMap[GetKey(physicalDevice)];
        pLogicalDevice->device                = *pDevice;
        pLogicalDevice->physicalDevice        = physicalDevice;
        pLogicalDevice->instance              = instanceMap[GetKey(physicalDevice)];
        pLogicalDevice->queue                 = VK_NULL_HANDLE;
        pLogicalDevice->queueFamilyIndex      = 0;
        pLogicalDevice->commandPool           = VK_NULL_HANDLE;
        pLogicalDevice->supportsMutableFormat = supportsMutableFormat;
        pLogicalDevice->independentBlend      = supportedFeatures.independentBlend;

        fillDispatchTableDevice(*pDevice, gdpa, &pLogicalDevice->vkd);

        // Multisampled scene depth (a game with MSAA on) is read by resolving sample 0 into the backup
        // in a dynamic rendering pass of our own. Depth resolve is core in Vulkan 1.2 and a dependency
        // of VK_KHR_dynamic_rendering, so enabled dynamic rendering is all it takes.
        if (dynamicRendering)
        {
            pLogicalDevice->beginRendering = pLogicalDevice->vkd.CmdBeginRendering ? pLogicalDevice->vkd.CmdBeginRendering
                                                                                   : pLogicalDevice->vkd.CmdBeginRenderingKHR;
            pLogicalDevice->endRendering   = pLogicalDevice->vkd.CmdEndRendering ? pLogicalDevice->vkd.CmdEndRendering
                                                                                 : pLogicalDevice->vkd.CmdEndRenderingKHR;
            if (!pLogicalDevice->beginRendering || !pLogicalDevice->endRendering)
                pLogicalDevice->beginRendering = nullptr, pLogicalDevice->endRendering = nullptr;
        }

        uint32_t count;

        pLogicalDevice->vki.GetPhysicalDeviceQueueFamilyProperties(pLogicalDevice->physicalDevice, &count, nullptr);

        std::vector<VkQueueFamilyProperties> queueProperties(count);

        pLogicalDevice->vki.GetPhysicalDeviceQueueFamilyProperties(pLogicalDevice->physicalDevice, &count, queueProperties.data());
        for (uint32_t i = 0; i < pCreateInfo->queueCreateInfoCount; i++)
        {
            auto& queueInfo = pCreateInfo->pQueueCreateInfos[i];
            if ((queueProperties[queueInfo.queueFamilyIndex].queueFlags & VK_QUEUE_GRAPHICS_BIT))
            {
                pLogicalDevice->vkd.GetDeviceQueue(pLogicalDevice->device, queueInfo.queueFamilyIndex, 0, &pLogicalDevice->queue);

                VkCommandPoolCreateInfo commandPoolCreateInfo;
                commandPoolCreateInfo.sType            = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
                commandPoolCreateInfo.pNext            = nullptr;
                commandPoolCreateInfo.flags            = 0;
                commandPoolCreateInfo.queueFamilyIndex = queueInfo.queueFamilyIndex;

                Logger::debug("Found graphics capable queue");
                pLogicalDevice->vkd.CreateCommandPool(pLogicalDevice->device, &commandPoolCreateInfo, nullptr, &pLogicalDevice->commandPool);
                pLogicalDevice->queueFamilyIndex = queueInfo.queueFamilyIndex;

                initializeDispatchTable(pLogicalDevice->queue, pLogicalDevice->device);

                break;
            }
        }

        if (!pLogicalDevice->queue)
            Logger::err("Did not find a graphics queue!");

        deviceMap[GetKey(*pDevice)] = pLogicalDevice;

        return VK_SUCCESS;
    }

    void VKAPI_CALL vkBasalt_DestroyDevice(VkDevice device, const VkAllocationCallbacks* pAllocator)
    {
        if (!device)
            return;

        scoped_lock l(globalLock);

        Logger::trace("vkDestroyDevice");

        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        deviceGeneration++; // other threads' cached device pointers are stale from here on
        // the game has made the device idle; our fences and the twins go with it
        for (VkFence fence : pLogicalDevice->presentFences)
        {
            if (fence != VK_NULL_HANDLE)
                pLogicalDevice->vkd.DestroyFence(device, fence, nullptr);
        }
        for (auto& it : pLogicalDevice->renderPassLoadTwin)
            pLogicalDevice->vkd.DestroyRenderPass(device, it.second, nullptr);
        pLogicalDevice->renderPassLoadTwin.clear();
        for (auto& it : pLogicalDevice->depthBackups)
        {
            pLogicalDevice->vkd.DestroyImageView(device, it.second.view, nullptr);
            pLogicalDevice->vkd.DestroyImageView(device, it.second.resolveSrc, nullptr);
            pLogicalDevice->vkd.DestroyImageView(device, it.second.resolveDst, nullptr);
            pLogicalDevice->vkd.DestroyImage(device, it.second.image, nullptr);
            pLogicalDevice->vkd.FreeMemory(device, it.second.memory, nullptr);
        }
        pLogicalDevice->depthBackups.clear();
        if (pLogicalDevice->commandPool != VK_NULL_HANDLE)
        {
            Logger::debug("DestroyCommandPool");
            pLogicalDevice->vkd.DestroyCommandPool(device, pLogicalDevice->commandPool, pAllocator);
        }

        pLogicalDevice->vkd.DestroyDevice(device, pAllocator);

        deviceMap.erase(GetKey(device));
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateSwapchainKHR(VkDevice                        device,
                                                               const VkSwapchainCreateInfoKHR* pCreateInfo,
                                                               const VkAllocationCallbacks*    pAllocator,
                                                               VkSwapchainKHR*                 pSwapchain)
    {
        scoped_lock l(globalLock);

        Logger::trace("vkCreateSwapchainKHR");

        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();

        VkSwapchainCreateInfoKHR modifiedCreateInfo = *pCreateInfo;

        VkFormat format = modifiedCreateInfo.imageFormat;

        VkFormat srgbFormat  = isSRGB(format) ? format : convertToSRGB(format);
        VkFormat unormFormat = isSRGB(format) ? convertToUNORM(format) : format;
        Logger::debug(std::to_string(srgbFormat) + " " + std::to_string(unormFormat));

        VkFormat formats[] = {unormFormat, srgbFormat};

        VkImageFormatListCreateInfoKHR imageFormatListCreateInfo;
        if (pLogicalDevice->supportsMutableFormat)
        {
            modifiedCreateInfo.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                                            | VK_IMAGE_USAGE_SAMPLED_BIT; // we want to use the swapchain images as output of the graphics pipeline
            modifiedCreateInfo.flags |= VK_SWAPCHAIN_CREATE_MUTABLE_FORMAT_BIT_KHR;
            // TODO what if the application already uses multiple formats for the swapchain?

            imageFormatListCreateInfo.sType           = VK_STRUCTURE_TYPE_IMAGE_FORMAT_LIST_CREATE_INFO_KHR;
            imageFormatListCreateInfo.pNext           = modifiedCreateInfo.pNext;
            imageFormatListCreateInfo.viewFormatCount = (srgbFormat == unormFormat) ? 1 : 2;
            imageFormatListCreateInfo.pViewFormats    = formats;

            modifiedCreateInfo.pNext = &imageFormatListCreateInfo;
        }

        modifiedCreateInfo.imageUsage |= VK_IMAGE_USAGE_TRANSFER_DST_BIT;

        Logger::debug("format " + std::to_string(modifiedCreateInfo.imageFormat));
        std::shared_ptr<LogicalSwapchain> pLogicalSwapchain(new LogicalSwapchain());
        pLogicalSwapchain->pLogicalDevice      = pLogicalDevice;
        pLogicalSwapchain->swapchainCreateInfo = *pCreateInfo;
        pLogicalSwapchain->imageExtent         = modifiedCreateInfo.imageExtent;
        pLogicalSwapchain->format              = modifiedCreateInfo.imageFormat;
        pLogicalSwapchain->imageCount          = 0;

        VkResult result = pLogicalDevice->vkd.CreateSwapchainKHR(device, &modifiedCreateInfo, pAllocator, pSwapchain);

        swapchainMap[*pSwapchain] = pLogicalSwapchain;

        return result;
    }

    // caller holds globalLock, and none of these command buffers is on the GPU
    static void recordEffects(LogicalSwapchain* pLogicalSwapchain)
    {
        LogicalDevice* pLogicalDevice = pLogicalSwapchain->pLogicalDevice;
        for (auto& effect : pLogicalSwapchain->effects)
            effect->useDepthImage(pLogicalDevice->depthView);
        for (GpuTimer* timer : {(GpuTimer*) nullptr, pLogicalSwapchain->timer.get()})
        {
            const auto& buffers = timer ? pLogicalSwapchain->commandBuffersTimed : pLogicalSwapchain->commandBuffersEffect;
            writeCommandBuffers(pLogicalDevice,
                                pLogicalSwapchain->effects,
                                pLogicalDevice->depthReadImage,
                                pLogicalDevice->depthView,
                                pLogicalDevice->depthFormat,
                                pLogicalDevice->depthLayout,
                                buffers,
                                timer);
            if (pLogicalSwapchain->commandBuffersTimed.empty())
                break;
        }
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_GetSwapchainImagesKHR(VkDevice       device,
                                                                  VkSwapchainKHR swapchain,
                                                                  uint32_t*      pCount,
                                                                  VkImage*       pSwapchainImages)
    {
        scoped_lock l(globalLock);
        Logger::trace("vkGetSwapchainImagesKHR " + std::to_string(*pCount));

        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();

        if (pSwapchainImages == nullptr)
        {
            return pLogicalDevice->vkd.GetSwapchainImagesKHR(device, swapchain, pCount, pSwapchainImages);
        }

        LogicalSwapchain* pLogicalSwapchain = swapchainMap[swapchain].get();

        // If the images got already requested once, return them again instead of creating new images
        if (pLogicalSwapchain->fakeImages.size())
        {
            *pCount = std::min<uint32_t>(*pCount, pLogicalSwapchain->imageCount);
            std::memcpy(pSwapchainImages, pLogicalSwapchain->fakeImages.data(), sizeof(VkImage) * (*pCount));
            return *pCount < pLogicalSwapchain->imageCount ? VK_INCOMPLETE : VK_SUCCESS;
        }

        pLogicalDevice->vkd.GetSwapchainImagesKHR(device, swapchain, &pLogicalSwapchain->imageCount, nullptr);
        pLogicalSwapchain->images.resize(pLogicalSwapchain->imageCount);
        pLogicalDevice->vkd.GetSwapchainImagesKHR(device, swapchain, &pLogicalSwapchain->imageCount, pLogicalSwapchain->images.data());

        std::vector<std::string> effectStrings = pConfig->getOption<std::vector<std::string>>("effects", {"cas"});

        // The game draws into the first set, one image per swapchain image. Between two effects one image is enough
        // for all of them: every write waits for what read it before, in this frame and in the last one. An effect
        // reads one while it writes the next, so two take turns however many effects there are.
        // One more is needed when we can't write to the swapchain itself.
        const uint32_t betweenEffects = effectStrings.size() - 1 + !pLogicalDevice->supportsMutableFormat;
        const uint32_t fakeImageCount = pLogicalSwapchain->imageCount + std::min(betweenEffects, 2u);

        pLogicalSwapchain->fakeImages =
            createFakeSwapchainImages(pLogicalDevice, pLogicalSwapchain->swapchainCreateInfo, fakeImageCount, pLogicalSwapchain->fakeImageMemory);
        Logger::debug("created fake swapchain images");

        // the images before effect i
        auto imagesBefore = [&](uint32_t i) {
            const auto first = pLogicalSwapchain->fakeImages.begin();
            return i == 0 ? std::vector<VkImage>(first, first + pLogicalSwapchain->imageCount)
                          : std::vector<VkImage>(pLogicalSwapchain->imageCount, first[pLogicalSwapchain->imageCount + (i - 1) % 2]);
        };

        VkFormat unormFormat = convertToUNORM(pLogicalSwapchain->format);
        VkFormat srgbFormat  = convertToSRGB(pLogicalSwapchain->format);

        for (uint32_t i = 0; i < effectStrings.size(); i++)
        {
            Logger::debug("current effectString " + effectStrings[i]);
            std::vector<VkImage> firstImages = imagesBefore(i);
            Logger::debug(std::to_string(firstImages.size()) + " images in firstImages");
            std::vector<VkImage> secondImages;
            if (i == effectStrings.size() - 1)
            {
                secondImages = pLogicalDevice->supportsMutableFormat ? pLogicalSwapchain->images : imagesBefore(i + 1);
                Logger::debug("using swapchain images as second images");
            }
            else
            {
                secondImages = imagesBefore(i + 1);
                Logger::debug("not using swapchain images as second images");
            }
            Logger::debug(std::to_string(secondImages.size()) + " images in secondImages");
            if (effectStrings[i] == std::string("fxaa"))
            {
                pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(
                    new FxaaEffect(pLogicalDevice, srgbFormat, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                Logger::debug("created FxaaEffect");
            }
            else if (effectStrings[i] == std::string("cas"))
            {
                pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(
                    new CasEffect(pLogicalDevice, unormFormat, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                Logger::debug("created CasEffect");
            }
            else if (effectStrings[i] == std::string("deband"))
            {
                pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(
                    new DebandEffect(pLogicalDevice, unormFormat, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                Logger::debug("created DebandEffect");
            }
            else if (effectStrings[i] == std::string("smaa"))
            {
                pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(
                    new SmaaEffect(pLogicalDevice, unormFormat, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                Logger::debug("created SmaaEffect");
            }
            else if (effectStrings[i] == std::string("lut"))
            {
                pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(
                    new LutEffect(pLogicalDevice, unormFormat, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                Logger::debug("created LutEffect");
            }
            else if (effectStrings[i] == std::string("dls"))
            {
                pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(
                    new DlsEffect(pLogicalDevice, unormFormat, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                Logger::debug("created DlsEffect");
            }
            else
            {
                // a shader that fails to build must not take the game down: pass the image through instead
                try
                {
                    pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(new ReshadeEffect(pLogicalDevice,
                                                                                                   pLogicalSwapchain->format,
                                                                                                   pLogicalSwapchain->imageExtent,
                                                                                                   firstImages,
                                                                                                   secondImages,
                                                                                                   pConfig.get(),
                                                                                                   effectStrings[i])));
                    Logger::debug("created ReshadeEffect");
                }
                catch (const std::exception& e)
                {
                    Logger::err("effect " + effectStrings[i] + " skipped: " + e.what());
                    pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(new TransferEffect(
                        pLogicalDevice, pLogicalSwapchain->format, pLogicalSwapchain->imageExtent, firstImages, secondImages, pConfig.get())));
                }
            }
        }

        if (!pLogicalDevice->supportsMutableFormat)
        {
            pLogicalSwapchain->effects.push_back(std::shared_ptr<Effect>(new TransferEffect(
                pLogicalDevice,
                pLogicalSwapchain->format,
                pLogicalSwapchain->imageExtent,
                imagesBefore(effectStrings.size()),
                pLogicalSwapchain->images,
                pConfig.get())));
        }

        Logger::debug("effect string count: " + std::to_string(effectStrings.size()));
        Logger::debug("effect count: " + std::to_string(pLogicalSwapchain->effects.size()));

        pLogicalSwapchain->commandBuffersEffect = allocateCommandBuffer(pLogicalDevice, pLogicalSwapchain->imageCount);
        Logger::debug("allocated ComandBuffers " + std::to_string(pLogicalSwapchain->commandBuffersEffect.size()) + " for swapchain "
                      + convertToString(swapchain));

        if (pConfig->getOption<std::string>("gpuTimer", "on") != "off")
        {
            std::vector<std::string>    names = effectStrings;
            std::vector<GpuTimer::Pass> passes;
            for (uint32_t i = 0; i < pLogicalSwapchain->effects.size(); i++)
            {
                if (i >= names.size())
                    names.push_back("copy");
                for (const std::string& pass : pLogicalSwapchain->effects[i]->passNames())
                    passes.push_back({i, pass.empty() ? names[i] : names[i] + ":" + pass});
            }
            pLogicalSwapchain->timer.reset(new GpuTimer(pLogicalDevice, pLogicalSwapchain->imageCount, names, passes));
            if (pLogicalSwapchain->timer->usable())
                pLogicalSwapchain->commandBuffersTimed = allocateCommandBuffer(pLogicalDevice, pLogicalSwapchain->imageCount);
        }
        recordEffects(pLogicalSwapchain);
        Logger::debug("wrote CommandBuffers");

        pLogicalSwapchain->semaphores = createSemaphores(pLogicalDevice, pLogicalSwapchain->imageCount);
        Logger::debug("created semaphores");
        for (unsigned int i = 0; i < pLogicalSwapchain->imageCount; i++)
        {
            Logger::debug(std::to_string(i) + " written commandbuffer " + convertToString(pLogicalSwapchain->commandBuffersEffect[i]));
        }
        Logger::trace("vkGetSwapchainImagesKHR");

        pLogicalSwapchain->defaultTransfer = std::shared_ptr<Effect>(new TransferEffect(
            pLogicalDevice,
            pLogicalSwapchain->format,
            pLogicalSwapchain->imageExtent,
            std::vector<VkImage>(pLogicalSwapchain->fakeImages.begin(), pLogicalSwapchain->fakeImages.begin() + pLogicalSwapchain->imageCount),
            pLogicalSwapchain->images,
            pConfig.get()));

        pLogicalSwapchain->commandBuffersNoEffect = allocateCommandBuffer(pLogicalDevice, pLogicalSwapchain->imageCount);

        writeCommandBuffers(pLogicalDevice,
                            {pLogicalSwapchain->defaultTransfer},
                            VK_NULL_HANDLE,
                            VK_NULL_HANDLE,
                            VK_FORMAT_UNDEFINED,
                            VK_IMAGE_LAYOUT_UNDEFINED,
                            pLogicalSwapchain->commandBuffersNoEffect);

        for (unsigned int i = 0; i < pLogicalSwapchain->imageCount; i++)
        {
            Logger::debug(std::to_string(i) + " written commandbuffer " + convertToString(pLogicalSwapchain->commandBuffersNoEffect[i]));
        }

        *pCount = std::min<uint32_t>(*pCount, pLogicalSwapchain->imageCount);
        std::memcpy(pSwapchainImages, pLogicalSwapchain->fakeImages.data(), sizeof(VkImage) * (*pCount));
        return *pCount < pLogicalSwapchain->imageCount ? VK_INCOMPLETE : VK_SUCCESS;
    }

    namespace
    {
        void updateDepthSelection(LogicalDevice* pLogicalDevice, VkExtent2D extent);
    }


    // caller holds globalLock. Makes ring slot `slot` ready for a new submit: waits for and resets
    // its fence if it is still out. Any of our earlier present submits depends only on presents
    // already made, so waiting for one never waits on the compositor.
    static bool readyPresentFence(LogicalDevice* pLogicalDevice, int slot)
    {
        VkFence& fence = pLogicalDevice->presentFences[slot];
        if (fence == VK_NULL_HANDLE)
        {
            VkFenceCreateInfo info = {VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
            if (pLogicalDevice->vkd.CreateFence(pLogicalDevice->device, &info, nullptr, &fence) != VK_SUCCESS)
                fence = VK_NULL_HANDLE;
            return fence != VK_NULL_HANDLE;
        }
        if (pLogicalDevice->presentFenceUsed[slot])
        {
            pLogicalDevice->vkd.WaitForFences(pLogicalDevice->device, 1, &fence, VK_TRUE, UINT64_MAX);
            pLogicalDevice->vkd.ResetFences(pLogicalDevice->device, 1, &fence);
            pLogicalDevice->presentFenceUsed[slot] = false;
            if (pLogicalDevice->lastPresentFence == slot)
                pLogicalDevice->lastPresentFence = -1;
        }
        return true;
    }

    // caller holds globalLock. The ring slot whose fence this present's submit carries (normally a
    // submit four presents old is waited for), or -1 when no fence could be created at all.
    static int nextPresentFence(LogicalDevice* pLogicalDevice)
    {
        int slot                         = int(pLogicalDevice->presentFenceNext);
        pLogicalDevice->presentFenceNext = (pLogicalDevice->presentFenceNext + 1) % 4;
        if (readyPresentFence(pLogicalDevice, slot))
            return slot;
        // could not create this slot's fence: reuse another that exists
        for (int other = 0; other < 4; other++)
        {
            if (pLogicalDevice->presentFences[other] != VK_NULL_HANDLE && readyPresentFence(pLogicalDevice, other))
                return other;
        }
        return -1;
    }

    // caller holds globalLock. Whether everything we submitted at present has finished, waiting up
    // to `timeout` ns for it. Only our own submits are waited on, never the queue: the game's
    // newest work can depend on the compositor handing back an image, which needs the present.
    // After a submit that went out unfenced (no fence could ever be made) nothing is known: false,
    // so the depth pick never happens and no backup exists to be freed early.
    static bool ourSubmitsDone(LogicalDevice* pLogicalDevice, uint64_t timeout)
    {
        if (pLogicalDevice->unfencedSubmit)
            return false;
        int slot = pLogicalDevice->lastPresentFence;
        if (slot < 0 || !pLogicalDevice->presentFenceUsed[slot])
            return true;
        return pLogicalDevice->vkd.WaitForFences(pLogicalDevice->device, 1, &pLogicalDevice->presentFences[slot], VK_TRUE, timeout)
               == VK_SUCCESS;
    }

    // caller holds globalLock. The first frame's effects, with the passes whose result never changes; null
    // when no effect has any.
    static VkCommandBuffer recordFirstRun(LogicalSwapchain* pLogicalSwapchain, uint32_t image)
    {
        const auto& effects = pLogicalSwapchain->effects;
        if (std::none_of(effects.begin(), effects.end(), [](const auto& effect) { return effect->hasFirstRun(); }))
            return VK_NULL_HANDLE;
        LogicalDevice* pLogicalDevice = pLogicalSwapchain->pLogicalDevice;
        auto&          buffers        = pLogicalSwapchain->commandBufferOnce;
        if (!buffers.empty()) // its submit failed
            pLogicalDevice->vkd.FreeCommandBuffers(pLogicalDevice->device, pLogicalDevice->commandPool, 1, buffers.data());
        buffers = allocateCommandBuffer(pLogicalDevice, 1);
        writeCommandBuffers(pLogicalDevice,
                            effects,
                            pLogicalDevice->depthReadImage,
                            pLogicalDevice->depthView,
                            pLogicalDevice->depthFormat,
                            pLogicalDevice->depthLayout,
                            buffers,
                            nullptr,
                            int(image));
        return buffers[0];
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_QueuePresentKHR(VkQueue queue, const VkPresentInfoKHR* pPresentInfo)
    {
        std::unique_lock<std::mutex> l(globalLock);

        static uint32_t keySymbol = convertToKeySym(pConfig->getOption<std::string>("toggleKey", "Home"));

        static bool pressed       = false;
        static bool presentEffect = pConfig->getOption<bool>("enableOnLaunch", true);

        if (isKeyPressed(keySymbol))
        {
            if (!pressed)
            {
                presentEffect = !presentEffect;
                pressed       = true;
            }
        }
        else
        {
            pressed = false;
        }

        LogicalDevice* pLogicalDevice = deviceMap[GetKey(queue)].get();

        std::vector<VkSemaphore> presentSemaphores;
        presentSemaphores.reserve(pPresentInfo->swapchainCount);

        // effects may start with a transfer or compute; wait on the game's semaphores before anything
        std::vector<VkPipelineStageFlags> waitStages(pPresentInfo->waitSemaphoreCount, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);

        if (pPresentInfo->swapchainCount)
        {
            LogicalSwapchain* pFirst = swapchainMap[pPresentInfo->pSwapchains[0]].get();
            if (pFirst && !pFirst->commandBuffersEffect.empty())
                updateDepthSelection(pLogicalDevice, pFirst->imageExtent);
        }
        // Our submit and the driver's present (made below without globalLock) use the queue; a
        // present on another thread must not submit in between.
        std::unique_lock<std::mutex> queueLock(pLogicalDevice->queueLock);

        // a backup made just now starts with this submit (before the effects read it)
        std::vector<VkCommandBuffer> inits;
        inits.swap(pLogicalDevice->pendingInits);

        for (unsigned int i = 0; i < (*pPresentInfo).swapchainCount; i++)
        {
            uint32_t          index             = (*pPresentInfo).pImageIndices[i];
            VkSwapchainKHR    swapchain         = (*pPresentInfo).pSwapchains[i];
            LogicalSwapchain* pLogicalSwapchain = swapchainMap[swapchain].get();

            for (auto& effect : pLogicalSwapchain->effects)
            {
                effect->updateEffect();
            }

            VkSubmitInfo submitInfo;
            submitInfo.sType              = VK_STRUCTURE_TYPE_SUBMIT_INFO;
            submitInfo.pNext              = nullptr;
            submitInfo.waitSemaphoreCount = i == 0 ? pPresentInfo->waitSemaphoreCount : 0;
            submitInfo.pWaitSemaphores    = i == 0 ? pPresentInfo->pWaitSemaphores : nullptr;
            submitInfo.pWaitDstStageMask  = i == 0 ? waitStages.data() : nullptr;
            std::vector<VkCommandBuffer> commandBuffers;
            if (i == 0)
                commandBuffers = inits;
            VkCommandBuffer commandBuffer = pLogicalSwapchain->commandBuffersNoEffect[index];
            if (presentEffect)
            {
                // recorded here, after the depth choice above, which rewrites the descriptor sets it uses
                commandBuffer = pLogicalSwapchain->firstRunDone ? VK_NULL_HANDLE : recordFirstRun(pLogicalSwapchain, index);
                if (commandBuffer == VK_NULL_HANDLE)
                    commandBuffer = !pLogicalSwapchain->commandBuffersTimed.empty() && pLogicalSwapchain->timer->next(index)
                                        ? pLogicalSwapchain->commandBuffersTimed[index]
                                        : pLogicalSwapchain->commandBuffersEffect[index];
            }
            commandBuffers.push_back(commandBuffer);
            submitInfo.commandBufferCount   = (uint32_t) commandBuffers.size();
            submitInfo.pCommandBuffers      = commandBuffers.data();
            submitInfo.signalSemaphoreCount = 1;
            submitInfo.pSignalSemaphores    = &(pLogicalSwapchain->semaphores[index]);

            presentSemaphores.push_back(pLogicalSwapchain->semaphores[index]);

            // the last submit carries a fence: once it signals, everything we submitted before is done
            int      slot  = i + 1 == pPresentInfo->swapchainCount ? nextPresentFence(pLogicalDevice) : -1;
            VkFence  fence = slot >= 0 ? pLogicalDevice->presentFences[slot] : VK_NULL_HANDLE;
            VkResult vr    = pLogicalDevice->vkd.QueueSubmit(pLogicalDevice->queue, 1, &submitInfo, fence);
            if (vr != VK_SUCCESS)
            {
                if (i == 0) // not submitted: the backups' inits go with the next present
                    pLogicalDevice->pendingInits.insert(pLogicalDevice->pendingInits.begin(), inits.begin(), inits.end());
                return vr;
            }
            pLogicalSwapchain->firstRunDone |= presentEffect;
            if (slot >= 0)
            {
                pLogicalDevice->presentFenceUsed[slot] = true;
                pLogicalDevice->lastPresentFence       = slot;
                pLogicalDevice->unfencedSubmit         = false; // this fence covers every earlier submit
            }
            else if (i + 1 == pPresentInfo->swapchainCount)
            {
                pLogicalDevice->unfencedSubmit = true;
            }
        }

        VkPresentInfoKHR presentInfo   = *pPresentInfo;
        presentInfo.waitSemaphoreCount = presentSemaphores.size();
        presentInfo.pWaitSemaphores    = presentSemaphores.data();

        // The present can block (FIFO, a compositor) and must not hold up the game's recording
        // threads, which take the lock in our render pass hooks.
        auto present = pLogicalDevice->vkd.QueuePresentKHR;
        l.unlock();
        return present(queue, &presentInfo);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroySwapchainKHR(VkDevice device, VkSwapchainKHR swapchain, const VkAllocationCallbacks* pAllocator)
    {
        if (!swapchain)
            return;

        scoped_lock l(globalLock);
        // we need to delete the infos of the oldswapchain

        Logger::trace("vkDestroySwapchainKHR " + convertToString(swapchain));
        // our effects on its images may still run; waiting for our own submits is safe here
        ourSubmitsDone(deviceMap[GetKey(device)].get(), UINT64_MAX);
        swapchainMap[swapchain]->destroy();
        swapchainMap.erase(swapchain);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();

        pLogicalDevice->vkd.DestroySwapchainKHR(device, swapchain, pAllocator);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // GameNative depth capture (depthCapture = on)
    //
    // Upstream used the first depth image ever created and made its view in vkBindImageMemory, which
    // DXVK never calls (it binds with vkBindImageMemory2), and assumed the attachment layout. Here every
    // single-sample 2D depth image is a candidate, render pass / dynamic rendering begins count which
    // one the game actually draws to (and in which layout), and at present the most used one at the
    // swapchain's size is handed to the effects.

    namespace
    {
        bool depthCaptureEnabled()
        {
            return pConfig->getOption<std::string>("depthCapture", "off") == "on";
        }

    } // namespace

    // The depth candidate bound by the render pass this thread is recording, so the draw hooks can
    // count into it without the global lock (DXVK records each command buffer on one thread, and a
    // draw is always inside a pass that set this). The device is cached for the same reason.
    static thread_local std::shared_ptr<LogicalDevice::DepthStats> tlsDepthStats;
    static thread_local std::shared_ptr<LogicalDevice>             tlsDevice;

    static thread_local uint32_t tlsDeviceGeneration = 0; // deviceGeneration when tlsDevice was cached

    // The pass on the selected (scene) depth this thread is recording. When it ends after drawing
    // the scene, the depth is copied into the backup right there (the image holds the scene and is
    // outside any pass). A clear of the depth in the middle of it is handled by ending the pass,
    // copying, and beginning it again loading what it had drawn.
    struct RecordingPass
    {
        bool            open       = false; // a pass on the selected depth, begun in `cmd`
        VkCommandBuffer cmd        = VK_NULL_HANDLE;
        VkImage         depthImage = VK_NULL_HANDLE;
        VkImageLayout   depthAfter = VK_IMAGE_LAYOUT_UNDEFINED; // its layout once the pass has ended
        bool            copyAtEnd  = false; // not for a pass that is suspended to be resumed later
        bool            splittable = false; // the mid-pass split below is possible
        uint32_t        draws      = 0;     // draws recorded in this pass instance
        bool            legacy     = false; // a VkRenderPass instance, not dynamic rendering
        bool            khr        = false; // begun with vkCmdBeginRenderingKHR
        // dynamic rendering: what to begin again with
        VkRenderingInfo                        info = {};
        std::vector<VkRenderingAttachmentInfo> colors;
        VkRenderingAttachmentInfo              depth   = {};
        VkRenderingAttachmentInfo              stencil = {};
        // legacy pass: restarted as its load-everything twin on the same framebuffer
        VkRenderPass             twin        = VK_NULL_HANDLE;
        VkFramebuffer            framebuffer = VK_NULL_HANDLE;
        VkRect2D                 renderArea  = {};
        bool                     imageless   = false;
        std::vector<VkImageView> views;
    };
    // Queries, transform feedback and conditional rendering open per command buffer on this thread:
    // a pass can't be split while one is active (begun inside a pass, each must end in that pass
    // instance; transform feedback forbids ending the pass at all).
    static thread_local std::unordered_map<VkCommandBuffer, uint32_t> tlsUnsplittable;

    // On tiling GPUs DXVK records a pass's draws into a secondary command buffer first, and only then
    // begins the pass in the primary and executes the secondary in it (so it can choose load and
    // store ops at the end). Those draws happen before the pass begin says which depth they go to:
    // they are counted per secondary, split at depth clears, and added to the pass's depth candidate
    // when the primary executes the secondary.
    struct SecondaryDraws
    {
        struct Segment
        {
            uint64_t verts  = 0;
            uint32_t draws  = 0;
            uint64_t weight = 0; // as segVerts counts (an indirect draw counts 1)
        };
        std::vector<Segment> segs = std::vector<Segment>(1); // a new one after each depth clear
    };
    // Secondaries being recorded on this thread, each counted on its own. DXVK begins other command
    // buffers while one is open (its upload/barrier buffer, lazily, when a texture streams in mid-pass);
    // tracking only the latest one dropped the open secondary there, and the rest of its draws were
    // counted for whatever pass this thread had begun last (Black Ops II: the scene's draws).
    static thread_local std::vector<std::pair<VkCommandBuffer, SecondaryDraws>> tlsOpenSecondaries;
    // The command buffer whose pass begin set tlsDepthStats / tlsPassRec: only its draws count there.
    static thread_local VkCommandBuffer tlsStatsCmd = VK_NULL_HANDLE;

    static inline SecondaryDraws* openSecondary(VkCommandBuffer commandBuffer)
    {
        for (auto& e : tlsOpenSecondaries)
            if (e.first == commandBuffer)
                return &e.second;
        return nullptr;
    }
    static std::unordered_map<VkCommandBuffer, SecondaryDraws> secondaryDraws; // recorded ones (globalLock)
    static std::atomic<bool> secondaryDrawsPending{false}; // any render-pass-continue secondary seen yet

    // caller holds globalLock. Recording of `commandBuffer` ended: its counts wait for vkCmdExecuteCommands.
    static void finishSecondary(VkCommandBuffer commandBuffer)
    {
        for (auto it = tlsOpenSecondaries.begin(); it != tlsOpenSecondaries.end(); ++it)
        {
            if (it->first == commandBuffer)
            {
                secondaryDraws[commandBuffer] = std::move(it->second);
                tlsOpenSecondaries.erase(it);
                return;
            }
        }
    }
    static thread_local RecordingPass tlsPass;

    // Depth reports: six at start-up, 300 presents apart (menus, intro), then one a minute and one
    // after every change of depth, so a match that starts minutes later is still covered.
    static constexpr uint32_t kDepthStartReports = 6;
    static constexpr uint32_t kDepthMaxReports   = 20;
    static inline uint32_t    depthReportInterval(const LogicalDevice* d)
    {
        return d->depthLogs < kDepthStartReports ? 300 : 3600;
    }

    // Frame map: for the frame before each depth report, every pass begun and what it drew, so the
    // log shows which depth buffer (if any) the game's scene geometry actually goes to. Fixed storage
    // with atomic counters: the draw hooks count without the lock and nothing is ever freed.
    struct PassRec
    {
        std::atomic<uint32_t> draws{0};
        std::atomic<uint64_t> verts{0};
        char                  desc[112] = {};
    };
    static constexpr uint32_t        kPassMapMax = 512;
    static PassRec                   passMap[kPassMapMax];
    static std::atomic<uint32_t>     passMapCount{0};
    static std::atomic<bool>         passMapOn{false};
    static thread_local PassRec*     tlsPassRec = nullptr;

    namespace
    {
        // caller holds globalLock. `view` is the pass's depth attachment (null for none).
        void notePassMap(LogicalDevice* pLogicalDevice, const char* kind, VkExtent2D area, uint32_t colors, VkImageView view, bool clears, uint32_t flags)
        {
            tlsPassRec = nullptr;
            if (!passMapOn.load(std::memory_order_relaxed))
                return;
            uint32_t i = passMapCount.fetch_add(1);
            if (i >= kPassMapMax)
                return;
            PassRec& r = passMap[i];
            r.draws    = 0;
            r.verts    = 0;
            char depth[64];
            if (view == VK_NULL_HANDLE)
                snprintf(depth, sizeof(depth), "none");
            else if (auto v = pLogicalDevice->depthViewToImage.find(view); v != pLogicalDevice->depthViewToImage.end())
            {
                auto c = pLogicalDevice->depthCandidates.find(v->second);
                if (c != pLogicalDevice->depthCandidates.end())
                    snprintf(depth, sizeof(depth), "%ux%u fmt %d%s%s", c->second.extent.width, c->second.extent.height, int(c->second.format),
                             v->second == pLogicalDevice->depthImage ? " SELECTED" : "", clears ? " clear" : "");
                else
                    snprintf(depth, sizeof(depth), "gone");
            }
            else if (auto o = pLogicalDevice->otherDepthViews.find(view); o != pLogicalDevice->otherDepthViews.end())
                snprintf(depth, sizeof(depth), "untracked fmt %d", int(o->second));
            else
                snprintf(depth, sizeof(depth), "unknown view");
            snprintf(r.desc, sizeof(r.desc), "%s %ux%u colors %u flags %u depth %s", kind, area.width, area.height, colors, flags, depth);
            tlsPassRec = &r;
        }
    } // namespace

    namespace
    {
        VkImageAspectFlags depthStencilAspects(VkFormat format)
        {
            return isStencilFormat(format) ? VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT : VK_IMAGE_ASPECT_DEPTH_BIT;
        }

        // A clear of a candidate is about to happen (or has been accounted): close the current
        // segment of draws.
        void noteClear(LogicalDevice::DepthStats* st, float depth = -1.0f)
        {
            // The value a scene clears its depth to is its far plane: 1.0 for standard depth, 0.0 for
            // reversed depth (the RESHADE_DEPTH_INPUT_IS_REVERSED the effects need).
            if (depth == 0.0f)
                st->clearsTo0++;
            else if (depth == 1.0f)
                st->clearsTo1++;
            uint64_t seg = st->segVerts.exchange(0);
            uint64_t max = st->maxSegThis.load();
            while (seg > max && !st->maxSegThis.compare_exchange_weak(max, seg))
            {
            }
            st->clears++;
            st->drawsSinceClear = 0;
            st->copiedAt        = 0;
            st->frameBase       = 0;
        }

        // Is the segment drawn since the last clear the scene? As ReShade picks the clear to copy
        // before: the one ending the segment with the most geometry (last frame's best, with slack
        // for the frame-to-frame variation).
        // At present, a buffer nothing was counted drawing into (filled by clears or copies only) is
        // taken as it stands, as before this copy existed.
        bool sceneSegment(const LogicalDevice::DepthStats* st, bool atPresent = false)
        {
            uint64_t seg  = st->segVerts.load();
            uint64_t best = std::max(st->maxSegLast.load(), st->maxSegThis.load());
            if (atPresent && seg == 0 && best == 0)
                return true;
            return seg > 0 && seg * 2 >= best;
        }

        // caller holds globalLock. Called at every pass begin; `clears` = the pass clears depth on load.
        void noteDepthUse(LogicalDevice* pLogicalDevice, VkImageView view, VkImageLayout layout, bool clears, float clearDepth)
        {
            tlsDepthStats.reset();
            auto v = pLogicalDevice->depthViewToImage.find(view);
            if (v == pLogicalDevice->depthViewToImage.end())
                return;
            auto c = pLogicalDevice->depthCandidates.find(v->second);
            if (c == pLogicalDevice->depthCandidates.end())
                return;
            c->second.usesThisFrame++;
            c->second.layout = layout;
            if (clears)
                noteClear(c->second.stats.get(), clearDepth);
            tlsDepthStats = c->second.stats;
        }

        // caller holds globalLock
        LogicalDevice::DepthCandidate* candidateForView(LogicalDevice* pLogicalDevice, VkImageView view)
        {
            auto v = pLogicalDevice->depthViewToImage.find(view);
            if (v == pLogicalDevice->depthViewToImage.end())
                return nullptr;
            auto c = pLogicalDevice->depthCandidates.find(v->second);
            return c == pLogicalDevice->depthCandidates.end() ? nullptr : &c->second;
        }

        // caller holds globalLock. The private copy of `image`, made on first use (cleared to far).
        LogicalDevice::DepthBackup* backupFor(LogicalDevice* pLogicalDevice, VkImage image)
        {
            auto b = pLogicalDevice->depthBackups.find(image);
            if (b != pLogicalDevice->depthBackups.end())
                return &b->second;
            auto c = pLogicalDevice->depthCandidates.find(image);
            if (c == pLogicalDevice->depthCandidates.end())
                return nullptr;
            const VkFormat   format = c->second.format;
            const VkExtent3D extent = c->second.extent;
            const bool       msaa   = c->second.samples != VK_SAMPLE_COUNT_1_BIT;

            LogicalDevice::DepthBackup backup;
            backup.image = createImages(pLogicalDevice,
                                        1,
                                        extent,
                                        format,
                                        VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT
                                            | (msaa ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : 0),
                                        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
                                        backup.memory,
                                        1)[0];
            backup.view  = createImageViews(pLogicalDevice, format, {backup.image}, VK_IMAGE_VIEW_TYPE_2D, VK_IMAGE_ASPECT_DEPTH_BIT)[0];
            if (msaa)
            {
                // attachment views name every aspect of the format
                backup.resolveSrc = createImageViews(pLogicalDevice, format, {image}, VK_IMAGE_VIEW_TYPE_2D, depthStencilAspects(format))[0];
                backup.resolveDst = createImageViews(pLogicalDevice, format, {backup.image}, VK_IMAGE_VIEW_TYPE_2D, depthStencilAspects(format))[0];
            }

            VkCommandBuffer          cmd   = allocateCommandBuffer(pLogicalDevice, 1)[0];
            VkCommandBufferBeginInfo begin = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
            begin.flags                    = 0;
            pLogicalDevice->vkd.BeginCommandBuffer(cmd, &begin);
            VkImageMemoryBarrier barrier = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
            barrier.srcAccessMask        = 0;
            barrier.dstAccessMask        = VK_ACCESS_TRANSFER_WRITE_BIT;
            barrier.oldLayout            = VK_IMAGE_LAYOUT_UNDEFINED;
            barrier.newLayout            = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            barrier.srcQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barrier.dstQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barrier.image                = backup.image;
            barrier.subresourceRange     = {depthStencilAspects(format), 0, 1, 0, 1};
            pLogicalDevice->vkd.CmdPipelineBarrier(
                cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
            VkClearDepthStencilValue far   = {1.0f, 0};
            VkImageSubresourceRange  range = {depthStencilAspects(format), 0, 1, 0, 1};
            pLogicalDevice->vkd.CmdClearDepthStencilImage(cmd, backup.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &far, 1, &range);
            pLogicalDevice->vkd.EndCommandBuffer(cmd);
            // Not submitted here: it goes first in this present's submit (nothing is waited on), which
            // is ahead of every game command buffer that can copy into the backup, since those copies
            // are only recorded once the backup exists, after this present releases the lock.
            backup.init = cmd;
            pLogicalDevice->pendingInits.push_back(cmd);

            Logger::info("depth: keeping a copy of the scene depth (" + std::to_string(extent.width) + "x"
                         + std::to_string(extent.height) + (msaa ? ", sample 0 of " + std::to_string(c->second.samples) + "x MSAA" : std::string())
                         + ") from before the game clears it");
            return &(pLogicalDevice->depthBackups[image] = backup);
        }

        void destroyBackup(LogicalDevice* pLogicalDevice, LogicalDevice::DepthBackup& backup)
        {
            auto& inits = pLogicalDevice->pendingInits;
            inits.erase(std::remove(inits.begin(), inits.end(), backup.init), inits.end());
            if (backup.init != VK_NULL_HANDLE)
                pLogicalDevice->vkd.FreeCommandBuffers(pLogicalDevice->device, pLogicalDevice->commandPool, 1, &backup.init);
            pLogicalDevice->vkd.DestroyImageView(pLogicalDevice->device, backup.view, nullptr);
            pLogicalDevice->vkd.DestroyImageView(pLogicalDevice->device, backup.resolveSrc, nullptr);
            pLogicalDevice->vkd.DestroyImageView(pLogicalDevice->device, backup.resolveDst, nullptr);
            pLogicalDevice->vkd.DestroyImage(pLogicalDevice->device, backup.image, nullptr);
            pLogicalDevice->vkd.FreeMemory(pLogicalDevice->device, backup.memory, nullptr);
        }

        // The copy for a multisampled depth (the game runs MSAA): a copy can't change the sample count,
        // so an empty dynamic rendering pass of our own loads the game's depth and resolves sample 0
        // into the backup (depth resolve, Vulkan 1.2). Sample 0 is a depth the game really drew, which
        // is what ReShade reads from such a buffer too; averaging depths would invent new ones at edges.
        void recordBackupResolve(LogicalDevice*                       pLogicalDevice,
                                 VkCommandBuffer                      cmd,
                                 VkImage                              image,
                                 VkImageLayout                        layout,
                                 const LogicalDevice::DepthCandidate& c,
                                 const LogicalDevice::DepthBackup&    backup,
                                 bool                                 depthOnly,
                                 VkImageAspectFlags                   aspects)
        {
            const VkImageAspectFlags all       = depthStencilAspects(c.format);
            const bool               stencil   = !depthOnly && (all & VK_IMAGE_ASPECT_STENCIL_BIT);
            const VkImageLayout      attLayout = depthOnly ? VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL : VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
            const VkAccessFlags      attAccess = VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT
                                            | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT; // resolves write as color attachments do

            VkImageMemoryBarrier barriers[2] = {{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER}, {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER}};
            barriers[0].srcAccessMask        = VK_ACCESS_MEMORY_WRITE_BIT;
            // the resolve reads the source as a colour attachment read
            barriers[0].dstAccessMask        = VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_READ_BIT;
            barriers[0].oldLayout            = layout;
            barriers[0].newLayout            = attLayout;
            barriers[0].srcQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barriers[0].dstQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barriers[0].image                = image;
            barriers[0].subresourceRange     = {aspects, 0, 1, 0, 1};
            barriers[1]                      = barriers[0];
            barriers[1].srcAccessMask        = VK_ACCESS_SHADER_READ_BIT | attAccess; // effects, last resolve
            barriers[1].dstAccessMask        = attAccess;
            barriers[1].oldLayout            = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            barriers[1].newLayout            = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
            barriers[1].image                = backup.image;
            barriers[1].subresourceRange     = {all, 0, 1, 0, 1};
            pLogicalDevice->vkd.CmdPipelineBarrier(
                cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 2, barriers);

            VkRenderingAttachmentInfo depth = {VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO};
            depth.imageView                 = backup.resolveSrc;
            depth.imageLayout               = attLayout;
            depth.resolveMode               = VK_RESOLVE_MODE_SAMPLE_ZERO_BIT; // always supported for depth and stencil
            depth.resolveImageView          = backup.resolveDst;
            depth.resolveImageLayout        = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
            depth.loadOp                    = VK_ATTACHMENT_LOAD_OP_LOAD;
            depth.storeOp                   = VK_ATTACHMENT_STORE_OP_STORE;
            VkRenderingInfo info            = {VK_STRUCTURE_TYPE_RENDERING_INFO};
            info.renderArea                 = {{0, 0}, {c.extent.width, c.extent.height}};
            info.layerCount                 = 1;
            info.pDepthAttachment           = &depth;
            // with stencil in the same layout it is named too (and resolved the same way: the depth and
            // stencil modes must match unless the device allows them to differ)
            info.pStencilAttachment         = stencil ? &depth : nullptr;
            pLogicalDevice->beginRendering(cmd, &info);
            pLogicalDevice->endRendering(cmd);

            barriers[0].srcAccessMask = attAccess | VK_ACCESS_COLOR_ATTACHMENT_READ_BIT;
            barriers[0].dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
            barriers[0].oldLayout     = attLayout;
            barriers[0].newLayout     = layout;
            barriers[1].srcAccessMask = attAccess;
            barriers[1].dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT;
            barriers[1].oldLayout     = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
            barriers[1].newLayout     = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            pLogicalDevice->vkd.CmdPipelineBarrier(
                cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 2, barriers);
        }

        // Record a copy of the depth of `image` (in `layout`, outside any render pass) into its
        // backup, leaving `image` in `layout`. Everything else the game wrote before is made
        // available too, so a render pass split around this stays ordered.
        void recordBackupCopy(LogicalDevice* pLogicalDevice, VkCommandBuffer cmd, VkImage image, VkImageLayout layout)
        {
            auto c = pLogicalDevice->depthCandidates.find(image);
            auto b = pLogicalDevice->depthBackups.find(image);
            if (c == pLogicalDevice->depthCandidates.end() || b == pLogicalDevice->depthBackups.end())
                return;
            // a depth-only layout (separate depth/stencil layouts) covers just the depth aspect
            const bool depthOnly = layout == VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL || layout == VK_IMAGE_LAYOUT_DEPTH_READ_ONLY_OPTIMAL;
            const VkImageAspectFlags aspects = depthOnly ? VkImageAspectFlags(VK_IMAGE_ASPECT_DEPTH_BIT) : depthStencilAspects(c->second.format);
            if (c->second.samples != VK_SAMPLE_COUNT_1_BIT)
            {
                recordBackupResolve(pLogicalDevice, cmd, image, layout, c->second, b->second, depthOnly, aspects);
                return;
            }

            VkMemoryBarrier memory = {VK_STRUCTURE_TYPE_MEMORY_BARRIER};
            memory.srcAccessMask   = VK_ACCESS_MEMORY_WRITE_BIT;
            memory.dstAccessMask   = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;

            VkImageMemoryBarrier barriers[2] = {{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER}, {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER}};
            barriers[0].srcAccessMask        = VK_ACCESS_MEMORY_WRITE_BIT;
            barriers[0].dstAccessMask        = VK_ACCESS_TRANSFER_READ_BIT;
            barriers[0].oldLayout            = layout;
            barriers[0].newLayout            = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
            barriers[0].srcQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barriers[0].dstQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barriers[0].image                = image;
            barriers[0].subresourceRange     = {aspects, 0, 1, 0, 1};
            barriers[1]                      = barriers[0];
            barriers[1].subresourceRange     = {depthStencilAspects(c->second.format), 0, 1, 0, 1};
            barriers[1].srcAccessMask        = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT; // effects, last copy
            barriers[1].dstAccessMask        = VK_ACCESS_TRANSFER_WRITE_BIT;
            barriers[1].oldLayout            = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            barriers[1].newLayout            = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            barriers[1].image                = b->second.image;
            pLogicalDevice->vkd.CmdPipelineBarrier(cmd,
                                                   VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                                                   VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                                                   0,
                                                   1,
                                                   &memory,
                                                   0,
                                                   nullptr,
                                                   2,
                                                   barriers);

            VkImageCopy region    = {};
            region.srcSubresource = {VK_IMAGE_ASPECT_DEPTH_BIT, 0, 0, 1};
            region.dstSubresource = {VK_IMAGE_ASPECT_DEPTH_BIT, 0, 0, 1};
            region.extent         = c->second.extent;
            pLogicalDevice->vkd.CmdCopyImage(
                cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, b->second.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);

            barriers[0].srcAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
            barriers[0].dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
            barriers[0].oldLayout     = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
            barriers[0].newLayout     = layout;
            barriers[1].srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
            barriers[1].dstAccessMask = VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT;
            pLogicalDevice->vkd.CmdPipelineBarrier(
                cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 2, barriers);
        }

        // caller holds globalLock
        void rebuildEffectCommandBuffers(LogicalDevice* pLogicalDevice)
        {
            for (auto& it : swapchainMap)
            {
                LogicalSwapchain* pLogicalSwapchain = it.second.get();
                if (pLogicalSwapchain->pLogicalDevice != pLogicalDevice || pLogicalSwapchain->commandBuffersEffect.empty())
                    continue;
                for (auto* buffers : {&pLogicalSwapchain->commandBuffersEffect, &pLogicalSwapchain->commandBuffersTimed})
                {
                    if (buffers->empty())
                        continue;
                    pLogicalDevice->vkd.FreeCommandBuffers(
                        pLogicalDevice->device, pLogicalDevice->commandPool, buffers->size(), buffers->data());
                    *buffers = allocateCommandBuffer(pLogicalDevice, pLogicalSwapchain->imageCount);
                }
                recordEffects(pLogicalSwapchain);
            }
        }

        // caller holds globalLock, and our present-time submits have finished (ourSubmitsDone): the
        // effects' command buffers and descriptor sets are rewritten. The effects read the backup.
        void setDepthImage(LogicalDevice* pLogicalDevice, VkImage image)
        {
            pLogicalDevice->depthImage     = VK_NULL_HANDLE;
            pLogicalDevice->depthReadImage = VK_NULL_HANDLE;
            pLogicalDevice->depthView      = VK_NULL_HANDLE;
            pLogicalDevice->depthFormat    = VK_FORMAT_UNDEFINED;
            pLogicalDevice->depthLayout    = VK_IMAGE_LAYOUT_UNDEFINED;
            auto c                         = pLogicalDevice->depthCandidates.find(image);
            if (image != VK_NULL_HANDLE && c != pLogicalDevice->depthCandidates.end())
            {
                Logger::info("depth: using " + std::to_string(c->second.extent.width) + "x" + std::to_string(c->second.extent.height)
                             + " format " + std::to_string(c->second.format) + " layout " + std::to_string(c->second.layout));
                // after the start-up reports, a change of depth gets a report (with frame map) two frames later
                if (pLogicalDevice->depthLogs >= kDepthStartReports && pLogicalDevice->depthLogs < kDepthMaxReports)
                    pLogicalDevice->depthLogPresents = std::max(pLogicalDevice->depthLogPresents, depthReportInterval(pLogicalDevice) - 2);
                if (auto* backup = backupFor(pLogicalDevice, image))
                {
                    pLogicalDevice->depthImage     = image;
                    pLogicalDevice->depthReadImage = backup->image;
                    pLogicalDevice->depthView      = backup->view;
                    pLogicalDevice->depthFormat    = c->second.format;
                    pLogicalDevice->depthLayout    = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
                }
            }
            else
            {
                Logger::info("depth: none");
            }
            pLogicalDevice->pendingDepth = VK_NULL_HANDLE;
            pLogicalDevice->pendingCount = 0;
            rebuildEffectCommandBuffers(pLogicalDevice);
        }

        // caller holds globalLock; once per present.
        void updateDepthSelection(LogicalDevice* pLogicalDevice, VkExtent2D extent)
        {
            if (!depthCaptureEnabled() || extent.width == 0 || extent.height == 0)
                return;

            // Like ReShade's generic depth add-on: of the screen-shaped depth buffers drawn to this
            // frame, the scene's is the one with the most geometry drawn into it. Render pass counts
            // alone can't tell it from a buffer that is only cleared or used for the UI.
            const double wantedAspect = double(extent.width) / double(extent.height);
            VkImage      best         = VK_NULL_HANDLE;
            bool         bestExact    = false;
            uint64_t     bestVerts    = 0;
            uint32_t     bestDraws    = 0;
            uint64_t     bestArea     = 0;
            uint32_t     bestUses     = 0;
            for (auto& it : pLogicalDevice->depthCandidates)
            {
                const auto& c = it.second;
                if (!c.usesThisFrame || c.layout == VK_IMAGE_LAYOUT_UNDEFINED)
                    continue;
                bool     exact  = c.extent.width == extent.width && c.extent.height == extent.height;
                double   aspect = double(c.extent.width) / double(c.extent.height);
                uint64_t area   = uint64_t(c.extent.width) * c.extent.height;
                uint64_t verts  = c.stats->verts.load();
                uint32_t draws  = c.stats->draws.load();
                // a scene depth buffer has the screen's shape; shadow maps and the like do not
                if (!exact && std::abs(aspect - wantedAspect) > 0.05 * wantedAspect)
                    continue;
                bool better;
                if (exact != bestExact)
                    better = exact;
                else if (verts != bestVerts)
                    better = verts > bestVerts;
                else if (draws != bestDraws)
                    better = draws > bestDraws;
                else if (area != bestArea)
                    better = area > bestArea;
                else
                    better = c.usesThisFrame > bestUses;
                if (better || best == VK_NULL_HANDLE)
                {
                    best      = it.first;
                    bestExact = exact;
                    bestVerts = verts;
                    bestDraws = draws;
                    bestArea  = area;
                    bestUses  = c.usesThisFrame;
                }
            }

            // A few reports of what each candidate saw, so a wrong pick can be diagnosed from the log.
            if (pLogicalDevice->depthLogs < kDepthMaxReports && ++pLogicalDevice->depthLogPresents >= depthReportInterval(pLogicalDevice))
            {
                pLogicalDevice->depthLogPresents = 0;
                pLogicalDevice->depthLogs++;
                Logger::info("depth report " + std::to_string(pLogicalDevice->depthLogs) + " (swapchain "
                             + std::to_string(extent.width) + "x" + std::to_string(extent.height) + ")");
                if (passMapOn.exchange(false))
                {
                    // passes begun since the last present (the frame map armed there), with what each drew
                    uint32_t n = passMapCount.load();
                    Logger::info("  frame map: " + std::to_string(n) + " passes");
                    for (uint32_t i = 0; i < std::min(n, kPassMapMax); i++)
                        Logger::info("    " + std::to_string(i) + ": " + passMap[i].desc + " draws " + std::to_string(passMap[i].draws.load())
                                     + " verts " + std::to_string(passMap[i].verts.load()));
                }
                for (auto& it : pLogicalDevice->depthCandidates)
                {
                    const auto& c = it.second;
                    if (!c.usesThisFrame)
                        continue;
                    Logger::info("  " + std::string(it.first == best ? "* " : "  ") + std::to_string(c.extent.width) + "x"
                                 + std::to_string(c.extent.height) + " format " + std::to_string(c.format) + " samples "
                                 + std::to_string(c.samples) + " clears to 0/1 " + std::to_string(c.stats->clearsTo0.load()) + "/"
                                 + std::to_string(c.stats->clearsTo1.load()) + " passes "
                                 + std::to_string(c.usesThisFrame) + " draws " + std::to_string(c.stats->draws.load()) + " verts "
                                 + std::to_string(c.stats->verts.load()) + " clears " + std::to_string(c.stats->clears.load())
                                 + " draws after last clear " + std::to_string(c.stats->drawsSinceClear.load())
                                 + " discards kept " + std::to_string(c.stats->storeFixed.load()) + " depth copies "
                                 + std::to_string(c.stats->backups.load()) + " scene clears not copied "
                                 + std::to_string(c.stats->missedClears.load()) + " biggest segment "
                                 + std::to_string(std::max(c.stats->maxSegThis.load(), c.stats->segVerts.load())) + " layout "
                                 + std::to_string(c.layout));
                }
            }

            // arm the frame map for the frame that ends at the next report
            if (pLogicalDevice->depthLogs < kDepthMaxReports && pLogicalDevice->depthLogPresents == depthReportInterval(pLogicalDevice) - 1)
            {
                passMapCount = 0;
                passMapOn    = true;
            }

            for (auto& it : pLogicalDevice->depthCandidates)
            {
                it.second.usesThisFrame = 0;
                it.second.stats->verts  = 0;
                it.second.stats->draws  = 0;
                it.second.stats->clears = 0;
                it.second.stats->storeFixed = 0;
                it.second.stats->backups    = 0;
                it.second.stats->missedClears = 0;
                // The next frame's segments are measured against this frame's biggest. The open segment
                // is not cut here: the game may already be recording the next frame on another thread.
                it.second.stats->maxSegLast = std::max(it.second.stats->maxSegThis.exchange(0), it.second.stats->segVerts.load());
                it.second.stats->frameBase  = it.second.stats->segVerts.load(); // copies are counted per frame from here
            }

            if (best == VK_NULL_HANDLE || best == pLogicalDevice->depthImage)
            {
                // keep what we have: a frame without 3D (menus, loading) says nothing
                if (best != VK_NULL_HANDLE)
                {
                    pLogicalDevice->pendingDepth = VK_NULL_HANDLE;
                    pLogicalDevice->pendingCount = 0;
                }
                return;
            }

            if (best == pLogicalDevice->pendingDepth)
            {
                pLogicalDevice->pendingCount++;
            }
            else
            {
                pLogicalDevice->pendingDepth = best;
                pLogicalDevice->pendingCount = 1;
            }
            // the first pick is immediate; a switch has to win for 30 presents in a row
            if (pLogicalDevice->depthImage != VK_NULL_HANDLE && pLogicalDevice->pendingCount < 30)
                return;
            // Our last present's effects may still be reading the old descriptor sets. Wait briefly
            // for them; if they are slow, try again at the next present instead of stalling it.
            if (!ourSubmitsDone(pLogicalDevice, 50ull * 1000 * 1000))
            {
                if (!pLogicalDevice->switchDeferredLogged)
                    Logger::info("depth: switch deferred, our last present is still on the GPU");
                pLogicalDevice->switchDeferredLogged = true;
                return;
            }
            setDepthImage(pLogicalDevice, best);
        }
    } // namespace

    // Why a depth attachment can't be the effects' depth, or null when it can. A 2D depth attachment
    // the driver can sample is a candidate. Single-sample ones get SAMPLED usage added so the effects
    // can read whichever one turns out to be the scene's depth buffer; a multisampled one (the game's
    // MSAA) is resolved into the effects' copy instead, which needs no change to the game's image.
    static const char* depthCandidateRefusal(LogicalDevice* pLogicalDevice, const VkImageCreateInfo* pCreateInfo)
    {
        if (pCreateInfo->samples != VK_SAMPLE_COUNT_1_BIT && !pLogicalDevice->beginRendering)
            return "multisampled, and the device has no dynamic rendering to resolve it";
        if (pCreateInfo->imageType != VK_IMAGE_TYPE_2D || pCreateInfo->arrayLayers != 1)
            return "not a single 2D layer";
        if (pCreateInfo->tiling != VK_IMAGE_TILING_OPTIMAL || (pCreateInfo->flags & VK_IMAGE_CREATE_SPARSE_BINDING_BIT))
            return "linear or sparse";
        VkFormatProperties props = {};
        pLogicalDevice->vki.GetPhysicalDeviceFormatProperties(pLogicalDevice->physicalDevice, pCreateInfo->format, &props);
        if (!(props.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT))
            return "format can't be sampled";
        return nullptr;
    }

    static bool isDepthAttachment(const VkImageCreateInfo* pCreateInfo)
    {
        return pCreateInfo && isDepthFormat(pCreateInfo->format) && (pCreateInfo->usage & VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT);
    }

    static bool isDepthCandidate(LogicalDevice* pLogicalDevice, const VkImageCreateInfo* pCreateInfo)
    {
        return isDepthAttachment(pCreateInfo) && !depthCandidateRefusal(pLogicalDevice, pCreateInfo);
    }

    // The usage a candidate gets added: read by the effects and copied before clears. A multisampled
    // one is only rendered to (resolved), as the game already does.
    static VkImageUsageFlags addedDepthUsage(const VkImageCreateInfo* pCreateInfo)
    {
        return pCreateInfo->samples == VK_SAMPLE_COUNT_1_BIT ? VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT : 0;
    }

    // Memory sized from a create info (DXVK does this) must match the image vkCreateImage really makes.
    static void getDeviceImageMemoryRequirements(PFN_vkGetDeviceImageMemoryRequirements next,
                                                 LogicalDevice*                         pLogicalDevice,
                                                 VkDevice                               device,
                                                 const VkDeviceImageMemoryRequirements* pInfo,
                                                 VkMemoryRequirements2*                 pMemoryRequirements)
    {
        if (pInfo && isDepthCandidate(pLogicalDevice, pInfo->pCreateInfo))
        {
            VkImageCreateInfo modified = *pInfo->pCreateInfo;
            modified.usage |= addedDepthUsage(pInfo->pCreateInfo);
            VkDeviceImageMemoryRequirements info = *pInfo;
            info.pCreateInfo                     = &modified;
            next(device, &info, pMemoryRequirements);
            return;
        }
        next(device, pInfo, pMemoryRequirements);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_GetDeviceImageMemoryRequirements(VkDevice                               device,
                                                                         const VkDeviceImageMemoryRequirements* pInfo,
                                                                         VkMemoryRequirements2*                 pMemoryRequirements)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        getDeviceImageMemoryRequirements(pLogicalDevice->vkd.GetDeviceImageMemoryRequirements, pLogicalDevice, device, pInfo, pMemoryRequirements);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_GetDeviceImageMemoryRequirementsKHR(VkDevice                               device,
                                                                            const VkDeviceImageMemoryRequirements* pInfo,
                                                                            VkMemoryRequirements2*                 pMemoryRequirements)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        getDeviceImageMemoryRequirements(pLogicalDevice->vkd.GetDeviceImageMemoryRequirementsKHR, pLogicalDevice, device, pInfo, pMemoryRequirements);
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateImage(VkDevice                     device,
                                                        const VkImageCreateInfo*     pCreateInfo,
                                                        const VkAllocationCallbacks* pAllocator,
                                                        VkImage*                     pImage)
    {
        scoped_lock l(globalLock);

        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        if (!isDepthAttachment(pCreateInfo))
        {
            return pLogicalDevice->vkd.CreateImage(device, pCreateInfo, pAllocator, pImage);
        }
        if (const char* why = depthCandidateRefusal(pLogicalDevice, pCreateInfo))
        {
            // the scene's depth may be one of these: say so, so a wrong pick can be explained
            if (pLogicalDevice->refusedDepthLogs < 8)
            {
                pLogicalDevice->refusedDepthLogs++;
                Logger::info("depth: not readable " + std::to_string(pCreateInfo->extent.width) + "x" + std::to_string(pCreateInfo->extent.height)
                             + " format " + std::to_string(pCreateInfo->format) + " samples " + std::to_string(pCreateInfo->samples) + ": " + why);
            }
            return pLogicalDevice->vkd.CreateImage(device, pCreateInfo, pAllocator, pImage);
        }

        VkImageCreateInfo modifiedCreateInfo = *pCreateInfo;
        modifiedCreateInfo.usage |= addedDepthUsage(pCreateInfo);
        VkResult result = pLogicalDevice->vkd.CreateImage(device, &modifiedCreateInfo, pAllocator, pImage);
        if (result == VK_SUCCESS)
        {
            LogicalDevice::DepthCandidate c;
            c.format                                  = pCreateInfo->format;
            c.extent                                  = pCreateInfo->extent;
            c.samples                                 = pCreateInfo->samples;
            pLogicalDevice->depthCandidates[*pImage] = c;
            Logger::debug("depth candidate " + std::to_string(c.extent.width) + "x" + std::to_string(c.extent.height) + " format "
                          + std::to_string(c.format) + " samples " + std::to_string(c.samples));
        }
        return result;
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroyImage(VkDevice device, VkImage image, const VkAllocationCallbacks* pAllocator)
    {
        if (!image)
            return;

        scoped_lock l(globalLock);

        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        if (pLogicalDevice->depthCandidates.erase(image))
        {
            for (auto it = pLogicalDevice->depthViewToImage.begin(); it != pLogicalDevice->depthViewToImage.end();)
            {
                it = it->second == image ? pLogicalDevice->depthViewToImage.erase(it) : std::next(it);
            }
            if (pLogicalDevice->pendingDepth == image)
            {
                pLogicalDevice->pendingDepth = VK_NULL_HANDLE;
                pLogicalDevice->pendingCount = 0;
            }
            auto backup = pLogicalDevice->depthBackups.find(image);
            if (backup != pLogicalDevice->depthBackups.end())
            {
                // Our effects (and the backup's init) may still be reading it. Waiting for our own last
                // present's submit is safe here: it depends on nothing that is still to come.
                ourSubmitsDone(pLogicalDevice, UINT64_MAX);
                if (pLogicalDevice->depthImage == image)
                    setDepthImage(pLogicalDevice, VK_NULL_HANDLE); // stop reading it before it goes away
                // the game's command buffers that copy into it go with the image (the game has
                // finished with them before destroying it)
                destroyBackup(pLogicalDevice, backup->second);
                pLogicalDevice->depthBackups.erase(backup);
            }
        }

        pLogicalDevice->vkd.DestroyImage(pLogicalDevice->device, image, pAllocator);
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateImageView(VkDevice                     device,
                                                            const VkImageViewCreateInfo* pCreateInfo,
                                                            const VkAllocationCallbacks* pAllocator,
                                                            VkImageView*                 pView)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        VkResult       result         = pLogicalDevice->vkd.CreateImageView(device, pCreateInfo, pAllocator, pView);
        if (result == VK_SUCCESS && pLogicalDevice->depthCandidates.count(pCreateInfo->image))
        {
            pLogicalDevice->depthViewToImage[*pView] = pCreateInfo->image;
        }
        else if (result == VK_SUCCESS && isDepthFormat(pCreateInfo->format))
        {
            pLogicalDevice->otherDepthViews[*pView] = pCreateInfo->format;
        }
        return result;
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroyImageView(VkDevice device, VkImageView view, const VkAllocationCallbacks* pAllocator)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        pLogicalDevice->depthViewToImage.erase(view);
        pLogicalDevice->otherDepthViews.erase(view);
        pLogicalDevice->vkd.DestroyImageView(device, view, pAllocator);
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateFramebuffer(VkDevice                       device,
                                                              const VkFramebufferCreateInfo* pCreateInfo,
                                                              const VkAllocationCallbacks*   pAllocator,
                                                              VkFramebuffer*                 pFramebuffer)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        VkResult       result         = pLogicalDevice->vkd.CreateFramebuffer(device, pCreateInfo, pAllocator, pFramebuffer);
        if (result == VK_SUCCESS && !(pCreateInfo->flags & VK_FRAMEBUFFER_CREATE_IMAGELESS_BIT) && pCreateInfo->pAttachments)
        {
            std::vector<VkImageView> views(pCreateInfo->pAttachments, pCreateInfo->pAttachments + pCreateInfo->attachmentCount);
            pLogicalDevice->framebufferViews[*pFramebuffer] = views;
        }
        return result;
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroyFramebuffer(VkDevice device, VkFramebuffer framebuffer, const VkAllocationCallbacks* pAllocator)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        pLogicalDevice->framebufferViews.erase(framebuffer);
        pLogicalDevice->vkd.DestroyFramebuffer(device, framebuffer, pAllocator);
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateRenderPass(VkDevice                      device,
                                                             const VkRenderPassCreateInfo* pCreateInfo,
                                                             const VkAllocationCallbacks*  pAllocator,
                                                             VkRenderPass*                 pRenderPass)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        // A depth attachment the game discards at the end of the pass is never written back on a tiled
        // GPU (Adreno), so the effects would read stale or cleared depth: keep it.
        std::vector<VkAttachmentDescription> attachments(pCreateInfo->pAttachments, pCreateInfo->pAttachments + pCreateInfo->attachmentCount);
        for (uint32_t i = 0; i < pCreateInfo->subpassCount; i++)
        {
            const VkAttachmentReference* ref = pCreateInfo->pSubpasses[i].pDepthStencilAttachment;
            if (ref && ref->attachment < attachments.size())
            {
                // stencil too, so a pass split around a copy keeps it (see the twin below)
                if (attachments[ref->attachment].storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    attachments[ref->attachment].storeOp = VK_ATTACHMENT_STORE_OP_STORE;
                if (attachments[ref->attachment].stencilStoreOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    attachments[ref->attachment].stencilStoreOp = VK_ATTACHMENT_STORE_OP_STORE;
            }
        }
        VkRenderPassCreateInfo info = *pCreateInfo;
        info.pAttachments           = attachments.data();
        VkResult result             = pLogicalDevice->vkd.CreateRenderPass(device, &info, pAllocator, pRenderPass);
        // the load-everything twin a clear of the scene depth inside this pass is split with
        if (result == VK_SUCCESS && pCreateInfo->pNext == nullptr && pCreateInfo->subpassCount == 1
            && pCreateInfo->pSubpasses[0].pDepthStencilAttachment
            && pCreateInfo->pSubpasses[0].pDepthStencilAttachment->attachment != VK_ATTACHMENT_UNUSED)
        {
            std::vector<VkAttachmentDescription> loads = attachments;
            // the first half of a split pass must keep everything it drew for the twin to load
            bool stored = true;
            for (auto& a : loads)
            {
                stored = stored && a.storeOp == VK_ATTACHMENT_STORE_OP_STORE
                         && (!isStencilFormat(a.format) || a.stencilStoreOp == VK_ATTACHMENT_STORE_OP_STORE);
                a.loadOp        = VK_ATTACHMENT_LOAD_OP_LOAD;
                a.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
                a.initialLayout = a.finalLayout;
            }
            VkRenderPassCreateInfo twinInfo = info;
            twinInfo.pAttachments           = loads.data();
            VkRenderPass twin;
            if (stored && pLogicalDevice->vkd.CreateRenderPass(device, &twinInfo, nullptr, &twin) == VK_SUCCESS)
                pLogicalDevice->renderPassLoadTwin[*pRenderPass] = twin;
        }
        if (result == VK_SUCCESS)
        {
            for (uint32_t i = 0; i < pCreateInfo->subpassCount; i++)
            {
                const VkAttachmentReference* ref = pCreateInfo->pSubpasses[i].pDepthStencilAttachment;
                if (ref && ref->attachment != VK_ATTACHMENT_UNUSED && ref->attachment < pCreateInfo->attachmentCount)
                {
                    pLogicalDevice->renderPassDepth[*pRenderPass] = {ref->attachment, pCreateInfo->pAttachments[ref->attachment].finalLayout};
                    pLogicalDevice->renderPassDepthClear[*pRenderPass] =
                        pCreateInfo->pAttachments[ref->attachment].loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR;
                    pLogicalDevice->renderPassDepthInitial[*pRenderPass] = pCreateInfo->pAttachments[ref->attachment].initialLayout;
                    break;
                }
            }
        }
        return result;
    }

    static VkResult createRenderPass2(PFN_vkCreateRenderPass2        next,
                                      VkDevice                       device,
                                      const VkRenderPassCreateInfo2* pCreateInfo,
                                      const VkAllocationCallbacks*   pAllocator,
                                      VkRenderPass*                  pRenderPass,
                                      LogicalDevice*                 pLogicalDevice)
    {
        std::vector<VkAttachmentDescription2> attachments(pCreateInfo->pAttachments, pCreateInfo->pAttachments + pCreateInfo->attachmentCount);
        for (uint32_t i = 0; i < pCreateInfo->subpassCount; i++)
        {
            const VkAttachmentReference2* ref = pCreateInfo->pSubpasses[i].pDepthStencilAttachment;
            if (ref && ref->attachment < attachments.size())
            {
                // see vkBasalt_CreateRenderPass
                if (attachments[ref->attachment].storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    attachments[ref->attachment].storeOp = VK_ATTACHMENT_STORE_OP_STORE;
                if (attachments[ref->attachment].stencilStoreOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    attachments[ref->attachment].stencilStoreOp = VK_ATTACHMENT_STORE_OP_STORE;
            }
        }
        VkRenderPassCreateInfo2 info = *pCreateInfo;
        info.pAttachments            = attachments.data();
        VkResult result              = next(device, &info, pAllocator, pRenderPass);
        // the load-everything twin a clear of the scene depth inside this pass is split with
        if (result == VK_SUCCESS && pCreateInfo->pNext == nullptr && pCreateInfo->subpassCount == 1
            && pCreateInfo->pSubpasses[0].pNext == nullptr && pCreateInfo->pSubpasses[0].pDepthStencilAttachment
            && pCreateInfo->pSubpasses[0].pDepthStencilAttachment->attachment != VK_ATTACHMENT_UNUSED)
        {
            std::vector<VkAttachmentDescription2> loads = attachments;
            // a separate stencil layout (VkAttachmentDescriptionStencilLayout) would need the same
            // change; such passes are left without a twin
            bool plain = true;
            for (auto& a : loads)
            {
                plain = plain && a.pNext == nullptr && a.storeOp == VK_ATTACHMENT_STORE_OP_STORE
                        && (!isStencilFormat(a.format) || a.stencilStoreOp == VK_ATTACHMENT_STORE_OP_STORE);
                a.loadOp        = VK_ATTACHMENT_LOAD_OP_LOAD;
                a.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
                a.initialLayout = a.finalLayout;
            }
            VkRenderPassCreateInfo2 twinInfo = info;
            twinInfo.pAttachments            = loads.data();
            VkRenderPass twin;
            if (plain && next(device, &twinInfo, nullptr, &twin) == VK_SUCCESS)
                pLogicalDevice->renderPassLoadTwin[*pRenderPass] = twin;
        }
        if (result == VK_SUCCESS)
        {
            for (uint32_t i = 0; i < pCreateInfo->subpassCount; i++)
            {
                const VkAttachmentReference2* ref = pCreateInfo->pSubpasses[i].pDepthStencilAttachment;
                if (ref && ref->attachment != VK_ATTACHMENT_UNUSED && ref->attachment < pCreateInfo->attachmentCount)
                {
                    pLogicalDevice->renderPassDepth[*pRenderPass] = {ref->attachment, pCreateInfo->pAttachments[ref->attachment].finalLayout};
                    pLogicalDevice->renderPassDepthClear[*pRenderPass] =
                        pCreateInfo->pAttachments[ref->attachment].loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR;
                    pLogicalDevice->renderPassDepthInitial[*pRenderPass] = pCreateInfo->pAttachments[ref->attachment].initialLayout;
                    break;
                }
            }
        }
        return result;
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateRenderPass2(VkDevice                       device,
                                                              const VkRenderPassCreateInfo2* pCreateInfo,
                                                              const VkAllocationCallbacks*   pAllocator,
                                                              VkRenderPass*                  pRenderPass)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        return createRenderPass2(pLogicalDevice->vkd.CreateRenderPass2, device, pCreateInfo, pAllocator, pRenderPass, pLogicalDevice);
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_CreateRenderPass2KHR(VkDevice                       device,
                                                                 const VkRenderPassCreateInfo2* pCreateInfo,
                                                                 const VkAllocationCallbacks*   pAllocator,
                                                                 VkRenderPass*                  pRenderPass)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        return createRenderPass2(pLogicalDevice->vkd.CreateRenderPass2KHR, device, pCreateInfo, pAllocator, pRenderPass, pLogicalDevice);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroyRenderPass(VkDevice device, VkRenderPass renderPass, const VkAllocationCallbacks* pAllocator)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        pLogicalDevice->renderPassDepth.erase(renderPass);
        pLogicalDevice->renderPassDepthClear.erase(renderPass);
        pLogicalDevice->renderPassDepthInitial.erase(renderPass);
        auto twin = pLogicalDevice->renderPassLoadTwin.find(renderPass);
        if (twin != pLogicalDevice->renderPassLoadTwin.end())
        {
            pLogicalDevice->vkd.DestroyRenderPass(device, twin->second, nullptr);
            pLogicalDevice->renderPassLoadTwin.erase(twin);
        }
        pLogicalDevice->vkd.DestroyRenderPass(device, renderPass, pAllocator);
    }

    // caller holds globalLock
    static void noteRenderPassBegin(LogicalDevice*               pLogicalDevice,
                                    VkCommandBuffer              commandBuffer,
                                    const VkRenderPassBeginInfo* pBegin,
                                    VkSubpassContents            contents)
    {
        tlsPass.open = false;
        tlsDepthStats.reset();
        tlsStatsCmd         = commandBuffer;
        tlsDevice           = deviceMap[GetKey(pLogicalDevice->device)];
        tlsDeviceGeneration = deviceGeneration.load();
        tlsPassRec = nullptr;
        if (!pBegin)
            return;
        auto rp = pLogicalDevice->renderPassDepth.find(pBegin->renderPass);
        if (rp == pLogicalDevice->renderPassDepth.end())
        {
            if (passMapOn.load(std::memory_order_relaxed))
            {
                auto fb = pLogicalDevice->framebufferViews.find(pBegin->framebuffer);
                notePassMap(pLogicalDevice, "RP", pBegin->renderArea.extent,
                            fb != pLogicalDevice->framebufferViews.end() ? uint32_t(fb->second.size()) : 0, VK_NULL_HANDLE, false, contents);
            }
            return;
        }
        uint32_t    index = rp->second.first;
        VkImageView view  = VK_NULL_HANDLE;
        // imageless framebuffers name their views at begin time
        const VkRenderPassAttachmentBeginInfo* imageless   = nullptr;
        bool                                   otherChains = false;
        for (auto* next = reinterpret_cast<const VkBaseInStructure*>(pBegin->pNext); next; next = next->pNext)
        {
            if (next->sType == VK_STRUCTURE_TYPE_RENDER_PASS_ATTACHMENT_BEGIN_INFO)
            {
                imageless = reinterpret_cast<const VkRenderPassAttachmentBeginInfo*>(next);
                if (index < imageless->attachmentCount)
                    view = imageless->pAttachments[index];
            }
            else
            {
                otherChains = true;
            }
        }
        if (view == VK_NULL_HANDLE)
        {
            auto fb = pLogicalDevice->framebufferViews.find(pBegin->framebuffer);
            if (fb != pLogicalDevice->framebufferViews.end() && index < fb->second.size())
                view = fb->second[index];
        }
        if (passMapOn.load(std::memory_order_relaxed))
        {
            auto     fb    = pLogicalDevice->framebufferViews.find(pBegin->framebuffer);
            uint32_t total = imageless ? imageless->attachmentCount
                                       : (fb != pLogicalDevice->framebufferViews.end() ? uint32_t(fb->second.size()) : 0);
            notePassMap(pLogicalDevice, "RP", pBegin->renderArea.extent, total ? total - 1 : 0, view,
                        pLogicalDevice->renderPassDepthClear[pBegin->renderPass], contents);
        }
        if (view == VK_NULL_HANDLE)
            return;
        noteDepthUse(pLogicalDevice,
                     view,
                     rp->second.second,
                     pLogicalDevice->renderPassDepthClear[pBegin->renderPass],
                     index < pBegin->clearValueCount && pBegin->pClearValues ? pBegin->pClearValues[index].depthStencil.depth : -1.0f);

        auto v = pLogicalDevice->depthViewToImage.find(view);
        if (v == pLogicalDevice->depthViewToImage.end() || v->second != pLogicalDevice->depthImage
            || !pLogicalDevice->depthBackups.count(v->second))
            return;
        tlsPass.open       = true;
        tlsPass.cmd        = commandBuffer;
        tlsPass.depthImage = v->second;
        tlsPass.depthAfter = rp->second.second; // the attachment's final layout
        tlsPass.copyAtEnd  = true;
        tlsPass.draws      = 0;
        tlsPass.legacy     = true;
        // Splittable: single-subpass passes with a twin (only made when every attachment is stored),
        // recorded inline, without extension structs we can't replay.
        auto twin          = pLogicalDevice->renderPassLoadTwin.find(pBegin->renderPass);
        tlsPass.splittable = twin != pLogicalDevice->renderPassLoadTwin.end() && contents == VK_SUBPASS_CONTENTS_INLINE && !otherChains;
        if (tlsPass.splittable)
        {
            tlsPass.twin        = twin->second;
            tlsPass.framebuffer = pBegin->framebuffer;
            tlsPass.renderArea  = pBegin->renderArea;
            tlsPass.imageless   = imageless != nullptr;
            if (imageless)
                tlsPass.views.assign(imageless->pAttachments, imageless->pAttachments + imageless->attachmentCount);
            else
                tlsPass.views.clear();
        }
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderPass(VkCommandBuffer              commandBuffer,
                                                           const VkRenderPassBeginInfo* pRenderPassBegin,
                                                           VkSubpassContents            contents)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        noteRenderPassBegin(pLogicalDevice, commandBuffer, pRenderPassBegin, contents);
        pLogicalDevice->vkd.CmdBeginRenderPass(commandBuffer, pRenderPassBegin, contents);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderPass2(VkCommandBuffer              commandBuffer,
                                                            const VkRenderPassBeginInfo* pRenderPassBegin,
                                                            const VkSubpassBeginInfo*    pSubpassBeginInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        noteRenderPassBegin(pLogicalDevice, commandBuffer, pRenderPassBegin, pSubpassBeginInfo ? pSubpassBeginInfo->contents : VK_SUBPASS_CONTENTS_INLINE);
        pLogicalDevice->vkd.CmdBeginRenderPass2(commandBuffer, pRenderPassBegin, pSubpassBeginInfo);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderPass2KHR(VkCommandBuffer              commandBuffer,
                                                               const VkRenderPassBeginInfo* pRenderPassBegin,
                                                               const VkSubpassBeginInfo*    pSubpassBeginInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        noteRenderPassBegin(pLogicalDevice, commandBuffer, pRenderPassBegin, pSubpassBeginInfo ? pSubpassBeginInfo->contents : VK_SUBPASS_CONTENTS_INLINE);
        pLogicalDevice->vkd.CmdBeginRenderPass2KHR(commandBuffer, pRenderPassBegin, pSubpassBeginInfo);
    }

    // caller holds globalLock
    // Returns the info to pass down: the game's own, or (in tlsPass, alive until the next begin on
    // this thread) a copy that stores what the game would discard: a candidate's depth, since a
    // tiled GPU never writes discarded depth back to memory, and for a pass that may be split,
    // every attachment, so the second half can load what the first half drew.
    static const VkRenderingInfo* noteRenderingBegin(LogicalDevice*         pLogicalDevice,
                                                     VkCommandBuffer        commandBuffer,
                                                     bool                   khr,
                                                     const VkRenderingInfo* pRenderingInfo)
    {
        tlsPass.open = false;
        tlsDepthStats.reset();
        tlsStatsCmd         = commandBuffer;
        tlsDevice           = deviceMap[GetKey(pLogicalDevice->device)];
        tlsDeviceGeneration = deviceGeneration.load();
        tlsPassRec          = nullptr;
        if (pRenderingInfo && passMapOn.load(std::memory_order_relaxed))
        {
            const VkRenderingAttachmentInfo* d = pRenderingInfo->pDepthAttachment;
            notePassMap(pLogicalDevice, "DR", pRenderingInfo->renderArea.extent, pRenderingInfo->colorAttachmentCount,
                        d ? d->imageView : VK_NULL_HANDLE, d && d->loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR, pRenderingInfo->flags);
        }
        if (!pRenderingInfo || !pRenderingInfo->pDepthAttachment || pRenderingInfo->pDepthAttachment->imageView == VK_NULL_HANDLE)
            return pRenderingInfo;
        const VkRenderingAttachmentInfo* d = pRenderingInfo->pDepthAttachment;
        noteDepthUse(pLogicalDevice, d->imageView, d->imageLayout, d->loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR, d->clearValue.depthStencil.depth);
        if (!candidateForView(pLogicalDevice, d->imageView))
            return pRenderingInfo;

        auto       v        = pLogicalDevice->depthViewToImage.find(d->imageView);
        const bool selected = v->second == pLogicalDevice->depthImage && pLogicalDevice->depthBackups.count(v->second);
        const bool shared   = pRenderingInfo->pStencilAttachment == d;
        // attachment extension structs live in the game's memory and could not be replayed later
        bool chains = d->pNext != nullptr || (pRenderingInfo->pStencilAttachment && pRenderingInfo->pStencilAttachment->pNext);
        for (uint32_t i = 0; i < pRenderingInfo->colorAttachmentCount; i++)
            chains = chains || pRenderingInfo->pColorAttachments[i].pNext != nullptr;
        // only plain passes are split: no extension structs, suspend/resume or secondary contents.
        // Resolves (a game with MSAA on) are fine: the first half resolves what it drew so far, and
        // the second half, which loads every attachment back, resolves the whole area again at the
        // pass's real end, so the result is the game's own.
        const bool splittable = selected && pRenderingInfo->pNext == nullptr && pRenderingInfo->flags == 0 && !chains;

        tlsPass.info  = *pRenderingInfo;
        tlsPass.depth = *d;
        // (STORE_OP_NONE is left alone: DXVK uses it for passes that don't write the attachment,
        // whose contents then stay as they were)
        if (tlsPass.depth.storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
        {
            if (tlsDepthStats)
                tlsDepthStats->storeFixed++;
            tlsPass.depth.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        }
        tlsPass.info.pDepthAttachment = &tlsPass.depth;
        if (pRenderingInfo->pStencilAttachment)
        {
            tlsPass.stencil = *pRenderingInfo->pStencilAttachment;
            if (splittable && tlsPass.stencil.imageView != VK_NULL_HANDLE && tlsPass.stencil.storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                tlsPass.stencil.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
            tlsPass.info.pStencilAttachment = shared ? &tlsPass.depth : &tlsPass.stencil;
        }
        tlsPass.colors.assign(pRenderingInfo->pColorAttachments, pRenderingInfo->pColorAttachments + pRenderingInfo->colorAttachmentCount);
        if (splittable)
        {
            for (auto& c : tlsPass.colors)
            {
                if (c.imageView != VK_NULL_HANDLE && c.storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    c.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
            }
        }
        tlsPass.info.pColorAttachments = tlsPass.colors.data();

        if (selected)
        {
            tlsPass.open       = true;
            tlsPass.cmd        = commandBuffer;
            tlsPass.depthImage = v->second;
            tlsPass.depthAfter = d->imageLayout;
            tlsPass.copyAtEnd  = !(pRenderingInfo->flags & VK_RENDERING_SUSPENDING_BIT);
            tlsPass.splittable = splittable;
            tlsPass.draws      = 0;
            tlsPass.legacy     = false;
            tlsPass.khr        = khr;
        }
        return &tlsPass.info;
    }

    // caller holds globalLock. The scene depth is in tlsPass.depthImage and outside any pass: copy it.
    static void copyScene(LogicalDevice* pLogicalDevice, VkCommandBuffer commandBuffer, VkImageLayout layout)
    {
        recordBackupCopy(pLogicalDevice, commandBuffer, tlsPass.depthImage, layout);
        auto c = pLogicalDevice->depthCandidates.find(tlsPass.depthImage);
        if (c != pLogicalDevice->depthCandidates.end())
            c->second.stats->backups++;
    }

    // Is the pass this thread is recording in `commandBuffer` still on the selected depth, with the
    // scene drawn into it? (caller holds globalLock) `atEnd`: a buffer no draw was ever counted into
    // (filled by clears, or by draws through calls we don't count) is taken as it stands.
    static bool sceneInOpenPass(LogicalDevice* pLogicalDevice, VkCommandBuffer commandBuffer, bool atEnd)
    {
        if (!tlsPass.open || tlsPass.cmd != commandBuffer || tlsPass.depthImage != pLogicalDevice->depthImage
            || !pLogicalDevice->depthBackups.count(tlsPass.depthImage))
            return false;
        auto c = pLogicalDevice->depthCandidates.find(tlsPass.depthImage);
        if (c == pLogicalDevice->depthCandidates.end())
            return false;
        if (tlsPass.draws > 0)
            return sceneSegment(c->second.stats.get());
        return atEnd && sceneSegment(c->second.stats.get(), true);
    }

    // caller holds globalLock. Inside the open pass, before a clear of the scene depth: end the pass,
    // copy the depth, begin it again loading everything drawn so far.
    static bool splitPassForCopy(LogicalDevice* pLogicalDevice, VkCommandBuffer commandBuffer)
    {
        if (!tlsPass.splittable)
            return false;
        auto q = tlsUnsplittable.find(commandBuffer);
        if (q != tlsUnsplittable.end() && q->second > 0)
            return false;
        if (tlsPass.legacy)
        {
            pLogicalDevice->vkd.CmdEndRenderPass(commandBuffer);
            copyScene(pLogicalDevice, commandBuffer, tlsPass.depthAfter);
            VkRenderPassAttachmentBeginInfo attachments = {VK_STRUCTURE_TYPE_RENDER_PASS_ATTACHMENT_BEGIN_INFO};
            attachments.attachmentCount                 = (uint32_t) tlsPass.views.size();
            attachments.pAttachments                    = tlsPass.views.data();
            VkRenderPassBeginInfo begin                 = {VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
            begin.pNext                                 = tlsPass.imageless ? &attachments : nullptr;
            begin.renderPass                            = tlsPass.twin;
            begin.framebuffer                           = tlsPass.framebuffer;
            begin.renderArea                            = tlsPass.renderArea;
            pLogicalDevice->vkd.CmdBeginRenderPass(commandBuffer, &begin, VK_SUBPASS_CONTENTS_INLINE);
            return true;
        }
        auto end = tlsPass.khr ? pLogicalDevice->vkd.CmdEndRenderingKHR : pLogicalDevice->vkd.CmdEndRendering;
        auto beg = tlsPass.khr ? pLogicalDevice->vkd.CmdBeginRenderingKHR : pLogicalDevice->vkd.CmdBeginRendering;
        if (!end || !beg)
            return false;
        end(commandBuffer);
        copyScene(pLogicalDevice, commandBuffer, tlsPass.depthAfter);
        // every attachment was stored (see noteRenderingBegin); load it all back
        for (auto& c : tlsPass.colors)
            c.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
        tlsPass.depth.loadOp   = VK_ATTACHMENT_LOAD_OP_LOAD;
        tlsPass.stencil.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
        beg(commandBuffer, &tlsPass.info);
        return true;
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRendering(VkCommandBuffer commandBuffer, const VkRenderingInfo* pRenderingInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        pLogicalDevice->vkd.CmdBeginRendering(commandBuffer, noteRenderingBegin(pLogicalDevice, commandBuffer, false, pRenderingInfo));
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderingKHR(VkCommandBuffer commandBuffer, const VkRenderingInfo* pRenderingInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        pLogicalDevice->vkd.CmdBeginRenderingKHR(commandBuffer, noteRenderingBegin(pLogicalDevice, commandBuffer, true, pRenderingInfo));
    }

    // Draw and clear hooks (depth capture only): count what is drawn into the bound depth candidate.
    // The fast path takes no lock; see tlsDepthStats.
    static LogicalDevice* deviceFor(VkCommandBuffer commandBuffer)
    {
        if (tlsDevice && tlsDeviceGeneration == deviceGeneration.load() && GetKey(tlsDevice->device) == GetKey(commandBuffer))
            return tlsDevice.get();
        scoped_lock l(globalLock);
        return deviceMap[GetKey(commandBuffer)].get();
    }

    // The pass ends: if it drew the scene into the selected depth, copy it now (after the end, where
    // the image holds the scene in the pass's final layout).
    static void endPass(LogicalDevice* pLogicalDevice, VkCommandBuffer commandBuffer)
    {
        if (tlsPass.open && tlsPass.cmd == commandBuffer)
        {
            if (tlsPass.copyAtEnd)
            {
                scoped_lock l(globalLock);
                if (sceneInOpenPass(pLogicalDevice, commandBuffer, true))
                {
                    // A segment drawn over several passes is copied after the first of this frame that
                    // makes it the scene, then again only once this frame's part of it has grown by a
                    // quarter: a few copies per frame at most, the last covering nearly all of it.
                    // Counted from the frame's start: a game that never clears its depth (Black Ops II)
                    // has one segment for the whole run, and measured from its start the copies got
                    // rarer and rarer, leaving the effects seconds-old depth while the view moved.
                    auto*    st     = pLogicalDevice->depthCandidates[tlsPass.depthImage].stats.get();
                    uint64_t seg    = st->segVerts.load();
                    uint64_t copied = st->copiedAt.load();
                    uint64_t base   = std::min(st->frameBase.load(), seg);
                    if (copied == 0 || copied <= base || seg - base >= (copied - base) + (copied - base) / 4)
                    {
                        copyScene(pLogicalDevice, commandBuffer, tlsPass.depthAfter);
                        st->copiedAt = seg ? seg : 1;
                    }
                }
            }
            tlsPass.open = false;
        }
        tlsDepthStats.reset();
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndRendering(VkCommandBuffer commandBuffer)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        pLogicalDevice->vkd.CmdEndRendering(commandBuffer);
        endPass(pLogicalDevice, commandBuffer);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndRenderingKHR(VkCommandBuffer commandBuffer)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        pLogicalDevice->vkd.CmdEndRenderingKHR(commandBuffer);
        endPass(pLogicalDevice, commandBuffer);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndRenderPass(VkCommandBuffer commandBuffer)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        pLogicalDevice->vkd.CmdEndRenderPass(commandBuffer);
        endPass(pLogicalDevice, commandBuffer);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndRenderPass2(VkCommandBuffer commandBuffer, const VkSubpassEndInfo* pSubpassEndInfo)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        pLogicalDevice->vkd.CmdEndRenderPass2(commandBuffer, pSubpassEndInfo);
        endPass(pLogicalDevice, commandBuffer);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndRenderPass2KHR(VkCommandBuffer commandBuffer, const VkSubpassEndInfo* pSubpassEndInfo)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        pLogicalDevice->vkd.CmdEndRenderPass2KHR(commandBuffer, pSubpassEndInfo);
        endPass(pLogicalDevice, commandBuffer);
    }

    static void queryBegun(VkCommandBuffer commandBuffer)
    {
        tlsUnsplittable[commandBuffer]++;
    }

    static void queryEnded(VkCommandBuffer commandBuffer)
    {
        auto q = tlsUnsplittable.find(commandBuffer);
        if (q != tlsUnsplittable.end() && --q->second == 0)
            tlsUnsplittable.erase(q);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginQuery(VkCommandBuffer commandBuffer, VkQueryPool queryPool, uint32_t query, VkQueryControlFlags flags)
    {
        queryBegun(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdBeginQuery(commandBuffer, queryPool, query, flags);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndQuery(VkCommandBuffer commandBuffer, VkQueryPool queryPool, uint32_t query)
    {
        queryEnded(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdEndQuery(commandBuffer, queryPool, query);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginQueryIndexedEXT(
        VkCommandBuffer commandBuffer, VkQueryPool queryPool, uint32_t query, VkQueryControlFlags flags, uint32_t index)
    {
        queryBegun(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdBeginQueryIndexedEXT(commandBuffer, queryPool, query, flags, index);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndQueryIndexedEXT(VkCommandBuffer commandBuffer, VkQueryPool queryPool, uint32_t query, uint32_t index)
    {
        queryEnded(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdEndQueryIndexedEXT(commandBuffer, queryPool, query, index);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginTransformFeedbackEXT(VkCommandBuffer     commandBuffer,
                                                                     uint32_t            firstCounterBuffer,
                                                                     uint32_t            counterBufferCount,
                                                                     const VkBuffer*     pCounterBuffers,
                                                                     const VkDeviceSize* pCounterBufferOffsets)
    {
        queryBegun(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdBeginTransformFeedbackEXT(commandBuffer, firstCounterBuffer, counterBufferCount, pCounterBuffers, pCounterBufferOffsets);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndTransformFeedbackEXT(VkCommandBuffer     commandBuffer,
                                                                   uint32_t            firstCounterBuffer,
                                                                   uint32_t            counterBufferCount,
                                                                   const VkBuffer*     pCounterBuffers,
                                                                   const VkDeviceSize* pCounterBufferOffsets)
    {
        queryEnded(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdEndTransformFeedbackEXT(commandBuffer, firstCounterBuffer, counterBufferCount, pCounterBuffers, pCounterBufferOffsets);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginConditionalRenderingEXT(VkCommandBuffer                            commandBuffer,
                                                                        const VkConditionalRenderingBeginInfoEXT* pBegin)
    {
        queryBegun(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdBeginConditionalRenderingEXT(commandBuffer, pBegin);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdEndConditionalRenderingEXT(VkCommandBuffer commandBuffer)
    {
        queryEnded(commandBuffer);
        deviceFor(commandBuffer)->vkd.CmdEndConditionalRenderingEXT(commandBuffer);
    }

    // A command buffer being reset (directly or by beginning it again) has no open queries left.
    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_BeginCommandBuffer(VkCommandBuffer commandBuffer, const VkCommandBufferBeginInfo* pBeginInfo)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        tlsUnsplittable.erase(commandBuffer);
        if (tlsPass.cmd == commandBuffer)
            tlsPass.open = false;
        const bool continues = pBeginInfo && (pBeginInfo->flags & VK_COMMAND_BUFFER_USAGE_RENDER_PASS_CONTINUE_BIT);
        if (continues || !tlsOpenSecondaries.empty() || secondaryDrawsPending.load())
        {
            scoped_lock l(globalLock);
            // being recorded again (begin resets it); secondaries open for other buffers stay open
            secondaryDraws.erase(commandBuffer);
            for (auto it = tlsOpenSecondaries.begin(); it != tlsOpenSecondaries.end(); ++it)
            {
                if (it->first == commandBuffer)
                {
                    tlsOpenSecondaries.erase(it);
                    break;
                }
            }
            if (continues)
            {
                // ones never ended (their pool was reset) are dropped rather than kept forever
                if (tlsOpenSecondaries.size() >= 64)
                    tlsOpenSecondaries.erase(tlsOpenSecondaries.begin());
                tlsOpenSecondaries.emplace_back(commandBuffer, SecondaryDraws());
                secondaryDrawsPending = true;
            }
        }
        return pLogicalDevice->vkd.BeginCommandBuffer(commandBuffer, pBeginInfo);
    }

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_EndCommandBuffer(VkCommandBuffer commandBuffer)
    {
        if (openSecondary(commandBuffer))
        {
            scoped_lock l(globalLock);
            finishSecondary(commandBuffer);
        }
        return deviceFor(commandBuffer)->vkd.EndCommandBuffer(commandBuffer);
    }

    // The primary runs recorded secondaries inside the pass: their draws (and depth clears) count
    // for the pass's depth candidate now.
    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdExecuteCommands(VkCommandBuffer        commandBuffer,
                                                           uint32_t               commandBufferCount,
                                                           const VkCommandBuffer* pCommandBuffers)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        if (auto* r = commandBuffer == tlsStatsCmd ? tlsPassRec : nullptr)
        {
            scoped_lock l(globalLock);
            for (uint32_t i = 0; i < commandBufferCount; i++)
            {
                auto it = secondaryDraws.find(pCommandBuffers[i]);
                if (it == secondaryDraws.end())
                    continue;
                for (const auto& seg : it->second.segs)
                {
                    r->draws.fetch_add(seg.draws, std::memory_order_relaxed);
                    r->verts.fetch_add(seg.verts, std::memory_order_relaxed);
                }
            }
        }
        if (auto* st = commandBuffer == tlsStatsCmd ? tlsDepthStats.get() : nullptr)
        {
            scoped_lock l(globalLock);
            const bool ours = tlsPass.open && tlsPass.cmd == commandBuffer;
            for (uint32_t i = 0; i < commandBufferCount; i++)
            {
                auto it = secondaryDraws.find(pCommandBuffers[i]);
                if (it == secondaryDraws.end())
                    continue;
                const auto& segs = it->second.segs;
                for (size_t j = 0; j < segs.size(); j++)
                {
                    st->draws += segs[j].draws;
                    st->drawsSinceClear += segs[j].draws;
                    st->verts += segs[j].verts;
                    st->segVerts += segs[j].weight;
                    if (ours)
                        tlsPass.draws += segs[j].draws;
                    if (j + 1 < segs.size())
                    {
                        // a depth clear inside the secondary: no pass to split there
                        if (ours && tlsPass.draws > 0 && sceneInOpenPass(pLogicalDevice, commandBuffer, false))
                            st->missedClears++;
                        noteClear(st);
                        if (ours)
                            tlsPass.draws = 0;
                    }
                }
            }
        }
        pLogicalDevice->vkd.CmdExecuteCommands(commandBuffer, commandBufferCount, pCommandBuffers);
    }

    static inline void countDraw(VkCommandBuffer commandBuffer, uint64_t verts, uint32_t draws = 1)
    {
        if (draws == 0)
            return;
        if (auto* sd = openSecondary(commandBuffer))
        {
            auto& seg = sd->segs.back();
            seg.draws += draws;
            seg.verts += verts;
            seg.weight += verts ? verts : draws;
            return;
        }
        if (commandBuffer != tlsStatsCmd)
            return;
        if (auto* r = tlsPassRec)
        {
            r->draws.fetch_add(draws, std::memory_order_relaxed);
            r->verts.fetch_add(verts, std::memory_order_relaxed);
        }
        if (auto* st = tlsDepthStats.get())
        {
            st->draws += draws;
            st->drawsSinceClear += draws;
            st->verts += verts;
            st->segVerts += verts ? verts : draws; // an indirect draw's count is in GPU memory; it still counts
            if (tlsPass.open)
                tlsPass.draws += draws;
        }
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDraw(
        VkCommandBuffer commandBuffer, uint32_t vertexCount, uint32_t instanceCount, uint32_t firstVertex, uint32_t firstInstance)
    {
        countDraw(commandBuffer, uint64_t(vertexCount) * instanceCount);
        deviceFor(commandBuffer)->vkd.CmdDraw(commandBuffer, vertexCount, instanceCount, firstVertex, firstInstance);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndexed(VkCommandBuffer commandBuffer,
                                                       uint32_t        indexCount,
                                                       uint32_t        instanceCount,
                                                       uint32_t        firstIndex,
                                                       int32_t         vertexOffset,
                                                       uint32_t        firstInstance)
    {
        countDraw(commandBuffer, uint64_t(indexCount) * instanceCount);
        deviceFor(commandBuffer)->vkd.CmdDrawIndexed(commandBuffer, indexCount, instanceCount, firstIndex, vertexOffset, firstInstance);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndirect(
        VkCommandBuffer commandBuffer, VkBuffer buffer, VkDeviceSize offset, uint32_t drawCount, uint32_t stride)
    {
        countDraw(commandBuffer, 0); // the vertex count lives in GPU memory
        deviceFor(commandBuffer)->vkd.CmdDrawIndirect(commandBuffer, buffer, offset, drawCount, stride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndexedIndirect(
        VkCommandBuffer commandBuffer, VkBuffer buffer, VkDeviceSize offset, uint32_t drawCount, uint32_t stride)
    {
        countDraw(commandBuffer, 0);
        deviceFor(commandBuffer)->vkd.CmdDrawIndexedIndirect(commandBuffer, buffer, offset, drawCount, stride);
    }

    // DXVK 2.6 batches consecutive draws into these (VK_EXT_multi_draw) when the driver has them,
    // as Turnip does: most of a D3D9 game's geometry comes through here.
    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawMultiEXT(VkCommandBuffer           commandBuffer,
                                                        uint32_t                  drawCount,
                                                        const VkMultiDrawInfoEXT* pVertexInfo,
                                                        uint32_t                  instanceCount,
                                                        uint32_t                  firstInstance,
                                                        uint32_t                  stride)
    {
        if ((tlsDepthStats || openSecondary(commandBuffer)) && pVertexInfo)
        {
            uint64_t verts = 0;
            auto*    p     = reinterpret_cast<const uint8_t*>(pVertexInfo);
            for (uint32_t i = 0; i < drawCount; i++)
                verts += reinterpret_cast<const VkMultiDrawInfoEXT*>(p + size_t(i) * stride)->vertexCount;
            countDraw(commandBuffer, verts * instanceCount, drawCount);
        }
        deviceFor(commandBuffer)->vkd.CmdDrawMultiEXT(commandBuffer, drawCount, pVertexInfo, instanceCount, firstInstance, stride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawMultiIndexedEXT(VkCommandBuffer                  commandBuffer,
                                                               uint32_t                         drawCount,
                                                               const VkMultiDrawIndexedInfoEXT* pIndexInfo,
                                                               uint32_t                         instanceCount,
                                                               uint32_t                         firstInstance,
                                                               uint32_t                         stride,
                                                               const int32_t*                   pVertexOffset)
    {
        if ((tlsDepthStats || openSecondary(commandBuffer)) && pIndexInfo)
        {
            uint64_t verts = 0;
            auto*    p     = reinterpret_cast<const uint8_t*>(pIndexInfo);
            for (uint32_t i = 0; i < drawCount; i++)
                verts += reinterpret_cast<const VkMultiDrawIndexedInfoEXT*>(p + size_t(i) * stride)->indexCount;
            countDraw(commandBuffer, verts * instanceCount, drawCount);
        }
        deviceFor(commandBuffer)->vkd.CmdDrawMultiIndexedEXT(commandBuffer, drawCount, pIndexInfo, instanceCount, firstInstance, stride, pVertexOffset);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndirectByteCountEXT(VkCommandBuffer commandBuffer,
                                                                    uint32_t        instanceCount,
                                                                    uint32_t        firstInstance,
                                                                    VkBuffer        counterBuffer,
                                                                    VkDeviceSize    counterBufferOffset,
                                                                    uint32_t        counterOffset,
                                                                    uint32_t        vertexStride)
    {
        countDraw(commandBuffer, 0);
        deviceFor(commandBuffer)->vkd.CmdDrawIndirectByteCountEXT(
            commandBuffer, instanceCount, firstInstance, counterBuffer, counterBufferOffset, counterOffset, vertexStride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndirectCount(VkCommandBuffer commandBuffer,
                                                             VkBuffer        buffer,
                                                             VkDeviceSize    offset,
                                                             VkBuffer        countBuffer,
                                                             VkDeviceSize    countBufferOffset,
                                                             uint32_t        maxDrawCount,
                                                             uint32_t        stride)
    {
        countDraw(commandBuffer, 0);
        deviceFor(commandBuffer)->vkd.CmdDrawIndirectCount(commandBuffer, buffer, offset, countBuffer, countBufferOffset, maxDrawCount, stride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndexedIndirectCount(VkCommandBuffer commandBuffer,
                                                                    VkBuffer        buffer,
                                                                    VkDeviceSize    offset,
                                                                    VkBuffer        countBuffer,
                                                                    VkDeviceSize    countBufferOffset,
                                                                    uint32_t        maxDrawCount,
                                                                    uint32_t        stride)
    {
        countDraw(commandBuffer, 0);
        deviceFor(commandBuffer)->vkd.CmdDrawIndexedIndirectCount(commandBuffer, buffer, offset, countBuffer, countBufferOffset, maxDrawCount, stride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdClearAttachments(VkCommandBuffer          commandBuffer,
                                                            uint32_t                 attachmentCount,
                                                            const VkClearAttachment* pAttachments,
                                                            uint32_t                 rectCount,
                                                            const VkClearRect*       pRects)
    {
        LogicalDevice* pLogicalDevice = deviceFor(commandBuffer);
        if (auto* sd = openSecondary(commandBuffer))
        {
            for (uint32_t i = 0; i < attachmentCount; i++)
            {
                if (pAttachments[i].aspectMask & VK_IMAGE_ASPECT_DEPTH_BIT)
                {
                    sd->segs.emplace_back();
                    break;
                }
            }
        }
        else if (auto* st = commandBuffer == tlsStatsCmd ? tlsDepthStats.get() : nullptr)
        {
            bool  depthCleared = false;
            float clearDepth   = -1.0f;
            for (uint32_t i = 0; i < attachmentCount; i++)
            {
                if (pAttachments[i].aspectMask & VK_IMAGE_ASPECT_DEPTH_BIT)
                {
                    depthCleared = true;
                    clearDepth   = pAttachments[i].clearValue.depthStencil.depth;
                }
            }
            if (depthCleared)
            {
                if (tlsPass.open && tlsPass.cmd == commandBuffer && tlsPass.draws > 0)
                {
                    scoped_lock l(globalLock);
                    if (sceneInOpenPass(pLogicalDevice, commandBuffer, false))
                    {
                        if (splitPassForCopy(pLogicalDevice, commandBuffer))
                            tlsPass.draws = 0; // a new pass instance
                        else
                            st->missedClears++;
                    }
                }
                noteClear(st, clearDepth);
            }
        }
        pLogicalDevice->vkd.CmdClearAttachments(commandBuffer, attachmentCount, pAttachments, rectCount, pRects);
    }

    // Outside a pass; the copy after the scene's pass has already been made by then.
    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdClearDepthStencilImage(VkCommandBuffer                 commandBuffer,
                                                                  VkImage                         image,
                                                                  VkImageLayout                   imageLayout,
                                                                  const VkClearDepthStencilValue* pDepthStencil,
                                                                  uint32_t                        rangeCount,
                                                                  const VkImageSubresourceRange*  pRanges)
    {
        LogicalDevice* pLogicalDevice;
        {
            scoped_lock l(globalLock);
            pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
            auto c         = pLogicalDevice->depthCandidates.find(image);
            if (c != pLogicalDevice->depthCandidates.end())
                noteClear(c->second.stats.get(), pDepthStencil ? pDepthStencil->depth : -1.0f);
        }
        pLogicalDevice->vkd.CmdClearDepthStencilImage(commandBuffer, image, imageLayout, pDepthStencil, rangeCount, pRanges);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Enumeration function

    VkResult VKAPI_CALL vkBasalt_EnumerateInstanceLayerProperties(uint32_t* pPropertyCount, VkLayerProperties* pProperties)
    {
        if (pPropertyCount)
            *pPropertyCount = 1;

        if (pProperties)
        {
            std::strcpy(pProperties->layerName, VKBASALT_NAME);
            std::strcpy(pProperties->description, "a post processing layer");
            pProperties->implementationVersion = 1;
            pProperties->specVersion           = VK_MAKE_VERSION(1, 2, 0);
        }

        return VK_SUCCESS;
    }

    VkResult VKAPI_CALL vkBasalt_EnumerateDeviceLayerProperties(VkPhysicalDevice   physicalDevice,
                                                                uint32_t*          pPropertyCount,
                                                                VkLayerProperties* pProperties)
    {
        return vkBasalt_EnumerateInstanceLayerProperties(pPropertyCount, pProperties);
    }

    VkResult VKAPI_CALL vkBasalt_EnumerateInstanceExtensionProperties(const char*            pLayerName,
                                                                      uint32_t*              pPropertyCount,
                                                                      VkExtensionProperties* pProperties)
    {
        if (pLayerName == NULL || std::strcmp(pLayerName, VKBASALT_NAME))
        {
            return VK_ERROR_LAYER_NOT_PRESENT;
        }

        // don't expose any extensions
        if (pPropertyCount)
        {
            *pPropertyCount = 0;
        }
        return VK_SUCCESS;
    }

    VkResult VKAPI_CALL vkBasalt_EnumerateDeviceExtensionProperties(VkPhysicalDevice       physicalDevice,
                                                                    const char*            pLayerName,
                                                                    uint32_t*              pPropertyCount,
                                                                    VkExtensionProperties* pProperties)
    {
        // pass through any queries that aren't to us
        if (pLayerName == NULL || std::strcmp(pLayerName, VKBASALT_NAME))
        {
            if (physicalDevice == VK_NULL_HANDLE)
            {
                return VK_SUCCESS;
            }

            scoped_lock l(globalLock);
            return instanceDispatchMap[GetKey(physicalDevice)].EnumerateDeviceExtensionProperties(
                physicalDevice, pLayerName, pPropertyCount, pProperties);
        }

        // don't expose any extensions
        if (pPropertyCount)
        {
            *pPropertyCount = 0;
        }
        return VK_SUCCESS;
    }
} // namespace vkBasalt

extern "C"
{ // these are the entry points for the layer, so they need to be c-linkeable

    VK_BASALT_EXPORT PFN_vkVoidFunction VKAPI_CALL vkBasalt_GetDeviceProcAddr(VkDevice device, const char* pName);
    VK_BASALT_EXPORT PFN_vkVoidFunction VKAPI_CALL vkBasalt_GetInstanceProcAddr(VkInstance instance, const char* pName);

#define GETPROCADDR(func) \
    if (!std::strcmp(pName, "vk" #func)) \
        return (PFN_vkVoidFunction) &vkBasalt::vkBasalt_##func;
    /*
    Return our funktions for the funktions we want to intercept
    the macro takes the name and returns our vkBasalt_##func, if the name is equal
    */

    // vkGetDeviceProcAddr needs to behave like vkGetInstanceProcAddr thanks to some games
#define INTERCEPT_CALLS \
    /* instance chain functions we intercept */ \
    if (!std::strcmp(pName, "vkGetInstanceProcAddr")) \
        return (PFN_vkVoidFunction) &vkBasalt_GetInstanceProcAddr; \
    GETPROCADDR(EnumerateInstanceLayerProperties); \
    GETPROCADDR(EnumerateInstanceExtensionProperties); \
    GETPROCADDR(CreateInstance); \
    GETPROCADDR(DestroyInstance); \
\
    /* device chain functions we intercept*/ \
    if (!std::strcmp(pName, "vkGetDeviceProcAddr")) \
        return (PFN_vkVoidFunction) &vkBasalt_GetDeviceProcAddr; \
    GETPROCADDR(EnumerateDeviceLayerProperties); \
    GETPROCADDR(EnumerateDeviceExtensionProperties); \
    GETPROCADDR(CreateDevice); \
    GETPROCADDR(DestroyDevice); \
    GETPROCADDR(CreateSwapchainKHR); \
    GETPROCADDR(GetSwapchainImagesKHR); \
    GETPROCADDR(QueuePresentKHR); \
    GETPROCADDR(DestroySwapchainKHR); \
\
    if (vkBasalt::pConfig->getOption<std::string>("depthCapture", "off") == "on") \
    { \
        GETPROCADDR(CreateImage); \
        GETPROCADDR(DestroyImage); \
        GETPROCADDR(CreateImageView); \
        GETPROCADDR(DestroyImageView); \
        GETPROCADDR(CreateFramebuffer); \
        GETPROCADDR(DestroyFramebuffer); \
        GETPROCADDR(CreateRenderPass); \
        GETPROCADDR(DestroyRenderPass); \
        GETPROCADDR(CmdBeginRenderPass); \
        GETPROCADDR(CmdDraw); \
        GETPROCADDR(CmdDrawIndexed); \
        GETPROCADDR(CmdDrawIndirect); \
        GETPROCADDR(CmdDrawIndexedIndirect); \
        GETPROCADDR(CmdClearAttachments); \
        GETPROCADDR(CmdClearDepthStencilImage); \
        GETPROCADDR(CmdEndRenderPass); \
        GETPROCADDR(CmdBeginQuery); \
        GETPROCADDR(CmdEndQuery); \
        GETPROCADDR(BeginCommandBuffer); \
        GETPROCADDR(EndCommandBuffer); \
        GETPROCADDR(CmdExecuteCommands); \
        INTERCEPT_OPTIONAL(CmdEndRenderPass2); \
        INTERCEPT_OPTIONAL(CmdEndRenderPass2KHR); \
        INTERCEPT_OPTIONAL(CmdEndRendering); \
        INTERCEPT_OPTIONAL(CmdEndRenderingKHR); \
        INTERCEPT_OPTIONAL(CmdBeginQueryIndexedEXT); \
        INTERCEPT_OPTIONAL(CmdDrawIndirectCount); \
        INTERCEPT_OPTIONAL(CmdDrawMultiEXT); \
        INTERCEPT_OPTIONAL(CmdDrawMultiIndexedEXT); \
        INTERCEPT_OPTIONAL(CmdDrawIndirectByteCountEXT); \
        INTERCEPT_OPTIONAL(CmdBeginTransformFeedbackEXT); \
        INTERCEPT_OPTIONAL(CmdEndTransformFeedbackEXT); \
        INTERCEPT_OPTIONAL(CmdBeginConditionalRenderingEXT); \
        INTERCEPT_OPTIONAL(CmdEndConditionalRenderingEXT); \
        INTERCEPT_OPTIONAL(CmdDrawIndexedIndirectCount); \
        INTERCEPT_OPTIONAL(CmdEndQueryIndexedEXT); \
        INTERCEPT_OPTIONAL(CreateRenderPass2); \
        INTERCEPT_OPTIONAL(CreateRenderPass2KHR); \
        INTERCEPT_OPTIONAL(CmdBeginRenderPass2); \
        INTERCEPT_OPTIONAL(CmdBeginRenderPass2KHR); \
        INTERCEPT_OPTIONAL(CmdBeginRendering); \
        INTERCEPT_OPTIONAL(CmdBeginRenderingKHR); \
        INTERCEPT_OPTIONAL(GetDeviceImageMemoryRequirements); \
        INTERCEPT_OPTIONAL(GetDeviceImageMemoryRequirementsKHR); \
    }

    VK_BASALT_EXPORT PFN_vkVoidFunction VKAPI_CALL vkBasalt_GetDeviceProcAddr(VkDevice device, const char* pName)
    {
        if (vkBasalt::pConfig == nullptr)
        {
            vkBasalt::pConfig = std::shared_ptr<vkBasalt::Config>(new vkBasalt::Config());
        }

#define INTERCEPT_OPTIONAL(func) \
    if (!std::strcmp(pName, "vk" #func)) \
    { \
        vkBasalt::scoped_lock l(vkBasalt::globalLock); \
        auto it = vkBasalt::deviceMap.find(vkBasalt::GetKey(device)); \
        if (it == vkBasalt::deviceMap.end() || !it->second->vkd.func) \
            return nullptr; \
        return (PFN_vkVoidFunction) &vkBasalt::vkBasalt_##func; \
    }
        INTERCEPT_CALLS
#undef INTERCEPT_OPTIONAL

        {
            vkBasalt::scoped_lock l(vkBasalt::globalLock);
            return vkBasalt::deviceMap[vkBasalt::GetKey(device)]->vkd.GetDeviceProcAddr(device, pName);
        }
    }

    VK_BASALT_EXPORT PFN_vkVoidFunction VKAPI_CALL vkBasalt_GetInstanceProcAddr(VkInstance instance, const char* pName)
    {
        if (vkBasalt::pConfig == nullptr)
        {
            vkBasalt::pConfig = std::shared_ptr<vkBasalt::Config>(new vkBasalt::Config());
        }

        // an optional device function is hooked only when the layers below provide it
#define INTERCEPT_OPTIONAL(func) \
    if (!std::strcmp(pName, "vk" #func)) \
    { \
        if (instance == VK_NULL_HANDLE) \
            return nullptr; \
        vkBasalt::scoped_lock l(vkBasalt::globalLock); \
        auto it = vkBasalt::instanceDispatchMap.find(vkBasalt::GetKey(instance)); \
        if (it == vkBasalt::instanceDispatchMap.end() || !it->second.GetInstanceProcAddr(instance, pName)) \
            return nullptr; \
        return (PFN_vkVoidFunction) &vkBasalt::vkBasalt_##func; \
    }
        INTERCEPT_CALLS
#undef INTERCEPT_OPTIONAL

        {
            vkBasalt::scoped_lock l(vkBasalt::globalLock);
            return vkBasalt::instanceDispatchMap[vkBasalt::GetKey(instance)].GetInstanceProcAddr(instance, pName);
        }
    }

} // extern "C"
