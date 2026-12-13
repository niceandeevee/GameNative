#include "vulkan_include.hpp"

#include <mutex>
#include <map>
#include <vector>
#include <unordered_map>
#include <iostream>
#include <string>
#include <memory>
#include <cstring>

#include "util.hpp"
#include "keyboard_input.hpp"

#include "logical_device.hpp"
#include "logical_swapchain.hpp"

#include "image_view.hpp"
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
        for (auto* next = reinterpret_cast<const VkBaseInStructure*>(pCreateInfo->pNext); next; next = next->pNext)
        {
            if (next->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2)
                pFeatures2 = (VkPhysicalDeviceFeatures2*) next;
        }
        if (pFeatures2)
        {
            // pEnabledFeatures must stay NULL when the features come through pNext
            if (supportedFeatures.shaderImageGatherExtended)
                pFeatures2->features.shaderImageGatherExtended = VK_TRUE;
        }
        else
        {
            if (modifiedCreateInfo.pEnabledFeatures)
            {
                deviceFeatures = *(modifiedCreateInfo.pEnabledFeatures);
            }
            if (supportedFeatures.shaderImageGatherExtended)
                deviceFeatures.shaderImageGatherExtended = VK_TRUE;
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

        fillDispatchTableDevice(*pDevice, gdpa, &pLogicalDevice->vkd);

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
        if (pLogicalDevice->depthView != VK_NULL_HANDLE)
        {
            pLogicalDevice->vkd.DestroyImageView(device, pLogicalDevice->depthView, pAllocator);
        }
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

        // create 1 more set of images when we can't use the swapchain it self
        uint32_t fakeImageCount = pLogicalSwapchain->imageCount * (effectStrings.size() + !pLogicalDevice->supportsMutableFormat);

        pLogicalSwapchain->fakeImages =
            createFakeSwapchainImages(pLogicalDevice, pLogicalSwapchain->swapchainCreateInfo, fakeImageCount, pLogicalSwapchain->fakeImageMemory);
        Logger::debug("created fake swapchain images");

        VkFormat unormFormat = convertToUNORM(pLogicalSwapchain->format);
        VkFormat srgbFormat  = convertToSRGB(pLogicalSwapchain->format);

        for (uint32_t i = 0; i < effectStrings.size(); i++)
        {
            Logger::debug("current effectString " + effectStrings[i]);
            std::vector<VkImage> firstImages(pLogicalSwapchain->fakeImages.begin() + pLogicalSwapchain->imageCount * i,
                                             pLogicalSwapchain->fakeImages.begin() + pLogicalSwapchain->imageCount * (i + 1));
            Logger::debug(std::to_string(firstImages.size()) + " images in firstImages");
            std::vector<VkImage> secondImages;
            if (i == effectStrings.size() - 1)
            {
                secondImages = pLogicalDevice->supportsMutableFormat
                                   ? pLogicalSwapchain->images
                                   : std::vector<VkImage>(pLogicalSwapchain->fakeImages.end() - pLogicalSwapchain->imageCount,
                                                          pLogicalSwapchain->fakeImages.end());
                Logger::debug("using swapchain images as second images");
            }
            else
            {
                secondImages = std::vector<VkImage>(pLogicalSwapchain->fakeImages.begin() + pLogicalSwapchain->imageCount * (i + 1),
                                                    pLogicalSwapchain->fakeImages.begin() + pLogicalSwapchain->imageCount * (i + 2));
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
                std::vector<VkImage>(pLogicalSwapchain->fakeImages.end() - pLogicalSwapchain->imageCount, pLogicalSwapchain->fakeImages.end()),
                pLogicalSwapchain->images,
                pConfig.get())));
        }

        Logger::debug("effect string count: " + std::to_string(effectStrings.size()));
        Logger::debug("effect count: " + std::to_string(pLogicalSwapchain->effects.size()));

        pLogicalSwapchain->commandBuffersEffect = allocateCommandBuffer(pLogicalDevice, pLogicalSwapchain->imageCount);
        Logger::debug("allocated ComandBuffers " + std::to_string(pLogicalSwapchain->commandBuffersEffect.size()) + " for swapchain "
                      + convertToString(swapchain));

        writeCommandBuffers(pLogicalDevice,
                            pLogicalSwapchain->effects,
                            pLogicalDevice->depthImage,
                            pLogicalDevice->depthView,
                            pLogicalDevice->depthFormat,
                            pLogicalDevice->depthLayout,
                            pLogicalSwapchain->commandBuffersEffect);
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

    VKAPI_ATTR VkResult VKAPI_CALL vkBasalt_QueuePresentKHR(VkQueue queue, const VkPresentInfoKHR* pPresentInfo)
    {
        scoped_lock l(globalLock);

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
            {
                updateDepthSelection(pLogicalDevice, pFirst->imageExtent);
            }
        }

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
            submitInfo.commandBufferCount = 1;
            submitInfo.pCommandBuffers =
                presentEffect ? &(pLogicalSwapchain->commandBuffersEffect[index]) : &(pLogicalSwapchain->commandBuffersNoEffect[index]);
            submitInfo.signalSemaphoreCount = 1;
            submitInfo.pSignalSemaphores    = &(pLogicalSwapchain->semaphores[index]);

            presentSemaphores.push_back(pLogicalSwapchain->semaphores[index]);

            VkResult vr = pLogicalDevice->vkd.QueueSubmit(pLogicalDevice->queue, 1, &submitInfo, VK_NULL_HANDLE);

            if (vr != VK_SUCCESS)
            {
                return vr;
            }
        }

        VkPresentInfoKHR presentInfo   = *pPresentInfo;
        presentInfo.waitSemaphoreCount = presentSemaphores.size();
        presentInfo.pWaitSemaphores    = presentSemaphores.data();

        return pLogicalDevice->vkd.QueuePresentKHR(queue, &presentInfo);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroySwapchainKHR(VkDevice device, VkSwapchainKHR swapchain, const VkAllocationCallbacks* pAllocator)
    {
        if (!swapchain)
            return;

        scoped_lock l(globalLock);
        // we need to delete the infos of the oldswapchain

        Logger::trace("vkDestroySwapchainKHR " + convertToString(swapchain));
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

    namespace
    {
        // caller holds globalLock. Called at every pass begin; `clears` = the pass clears depth on load.
        void noteDepthUse(LogicalDevice* pLogicalDevice, VkImageView view, VkImageLayout layout, bool clears)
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
            {
                c->second.stats->clears++;
                c->second.stats->drawsSinceClear = 0;
            }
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

        // caller holds globalLock
        void rebuildEffectCommandBuffers(LogicalDevice* pLogicalDevice)
        {
            for (auto& it : swapchainMap)
            {
                LogicalSwapchain* pLogicalSwapchain = it.second.get();
                if (pLogicalSwapchain->pLogicalDevice != pLogicalDevice || pLogicalSwapchain->commandBuffersEffect.empty())
                    continue;
                pLogicalDevice->vkd.FreeCommandBuffers(pLogicalDevice->device,
                                                       pLogicalDevice->commandPool,
                                                       pLogicalSwapchain->commandBuffersEffect.size(),
                                                       pLogicalSwapchain->commandBuffersEffect.data());
                pLogicalSwapchain->commandBuffersEffect = allocateCommandBuffer(pLogicalDevice, pLogicalSwapchain->imageCount);
                writeCommandBuffers(pLogicalDevice,
                                    pLogicalSwapchain->effects,
                                    pLogicalDevice->depthImage,
                                    pLogicalDevice->depthView,
                                    pLogicalDevice->depthFormat,
                                    pLogicalDevice->depthLayout,
                                    pLogicalSwapchain->commandBuffersEffect);
            }
        }

        // caller holds globalLock. Our command buffers and descriptor sets may still be in flight, so
        // the queue is drained before they are rewritten (only when the depth image or layout changes).
        void setDepthImage(LogicalDevice* pLogicalDevice, VkImage image)
        {
            pLogicalDevice->vkd.QueueWaitIdle(pLogicalDevice->queue);
            if (pLogicalDevice->depthView != VK_NULL_HANDLE)
            {
                pLogicalDevice->vkd.DestroyImageView(pLogicalDevice->device, pLogicalDevice->depthView, nullptr);
            }
            pLogicalDevice->depthView   = VK_NULL_HANDLE;
            pLogicalDevice->depthImage  = VK_NULL_HANDLE;
            pLogicalDevice->depthFormat = VK_FORMAT_UNDEFINED;
            pLogicalDevice->depthLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            auto c                      = pLogicalDevice->depthCandidates.find(image);
            if (image != VK_NULL_HANDLE && c != pLogicalDevice->depthCandidates.end())
            {
                pLogicalDevice->depthImage  = image;
                pLogicalDevice->depthFormat = c->second.format;
                pLogicalDevice->depthLayout = c->second.layout;
                pLogicalDevice->depthView =
                    createImageViews(pLogicalDevice, c->second.format, {image}, VK_IMAGE_VIEW_TYPE_2D, VK_IMAGE_ASPECT_DEPTH_BIT)[0];
                Logger::info("depth: using " + std::to_string(c->second.extent.width) + "x" + std::to_string(c->second.extent.height)
                             + " format " + std::to_string(c->second.format) + " layout " + std::to_string(c->second.layout));
            }
            else
            {
                Logger::info("depth: none");
            }
            pLogicalDevice->pendingDepth  = VK_NULL_HANDLE;
            pLogicalDevice->pendingCount  = 0;
            pLogicalDevice->layoutPending = 0;
            rebuildEffectCommandBuffers(pLogicalDevice);
        }

        // caller holds globalLock; once per present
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
            if (pLogicalDevice->depthLogs < 6 && ++pLogicalDevice->depthLogPresents >= 300)
            {
                pLogicalDevice->depthLogPresents = 0;
                pLogicalDevice->depthLogs++;
                Logger::info("depth report " + std::to_string(pLogicalDevice->depthLogs) + " (swapchain "
                             + std::to_string(extent.width) + "x" + std::to_string(extent.height) + ")");
                for (auto& it : pLogicalDevice->depthCandidates)
                {
                    const auto& c = it.second;
                    if (!c.usesThisFrame)
                        continue;
                    Logger::info("  " + std::string(it.first == best ? "* " : "  ") + std::to_string(c.extent.width) + "x"
                                 + std::to_string(c.extent.height) + " format " + std::to_string(c.format) + " passes "
                                 + std::to_string(c.usesThisFrame) + " draws " + std::to_string(c.stats->draws.load()) + " verts "
                                 + std::to_string(c.stats->verts.load()) + " clears " + std::to_string(c.stats->clears.load())
                                 + " draws after last clear " + std::to_string(c.stats->drawsSinceClear.load())
                                 + " discards kept " + std::to_string(c.stats->storeFixed.load()) + " layout "
                                 + std::to_string(c.layout));
                }
            }

            VkImageLayout bestLayout =
                best != VK_NULL_HANDLE ? pLogicalDevice->depthCandidates[best].layout : VK_IMAGE_LAYOUT_UNDEFINED;
            for (auto& it : pLogicalDevice->depthCandidates)
            {
                it.second.usesThisFrame = 0;
                it.second.stats->verts  = 0;
                it.second.stats->draws  = 0;
                it.second.stats->clears = 0;
                it.second.stats->storeFixed = 0;
            }

            if (best == VK_NULL_HANDLE)
                return; // keep what we have: a frame without 3D (menus, loading) says nothing

            if (best != pLogicalDevice->depthImage)
            {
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
                if (pLogicalDevice->depthImage == VK_NULL_HANDLE || pLogicalDevice->pendingCount >= 30)
                {
                    setDepthImage(pLogicalDevice, best);
                }
                return;
            }

            pLogicalDevice->pendingDepth = VK_NULL_HANDLE;
            pLogicalDevice->pendingCount = 0;
            if (bestLayout != pLogicalDevice->depthLayout)
            {
                if (++pLogicalDevice->layoutPending >= 30)
                {
                    setDepthImage(pLogicalDevice, best);
                }
            }
            else
            {
                pLogicalDevice->layoutPending = 0;
            }
        }
    } // namespace

    // A single-sample 2D depth attachment the driver can sample: these get SAMPLED usage added so the
    // effects can read whichever one turns out to be the scene's depth buffer.
    static bool isDepthCandidate(LogicalDevice* pLogicalDevice, const VkImageCreateInfo* pCreateInfo)
    {
        if (!pCreateInfo || !isDepthFormat(pCreateInfo->format) || pCreateInfo->samples != VK_SAMPLE_COUNT_1_BIT
            || pCreateInfo->imageType != VK_IMAGE_TYPE_2D || pCreateInfo->arrayLayers != 1 || pCreateInfo->tiling != VK_IMAGE_TILING_OPTIMAL
            || !(pCreateInfo->usage & VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT) || (pCreateInfo->flags & VK_IMAGE_CREATE_SPARSE_BINDING_BIT))
            return false;
        VkFormatProperties props = {};
        pLogicalDevice->vki.GetPhysicalDeviceFormatProperties(pLogicalDevice->physicalDevice, pCreateInfo->format, &props);
        return (props.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT) != 0;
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
            modified.usage |= VK_IMAGE_USAGE_SAMPLED_BIT;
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
        if (!isDepthCandidate(pLogicalDevice, pCreateInfo))
        {
            return pLogicalDevice->vkd.CreateImage(device, pCreateInfo, pAllocator, pImage);
        }

        VkImageCreateInfo modifiedCreateInfo = *pCreateInfo;
        modifiedCreateInfo.usage |= VK_IMAGE_USAGE_SAMPLED_BIT;
        VkResult result = pLogicalDevice->vkd.CreateImage(device, &modifiedCreateInfo, pAllocator, pImage);
        if (result == VK_SUCCESS)
        {
            LogicalDevice::DepthCandidate c;
            c.format                                  = pCreateInfo->format;
            c.extent                                  = pCreateInfo->extent;
            pLogicalDevice->depthCandidates[*pImage] = c;
            Logger::debug("depth candidate " + std::to_string(c.extent.width) + "x" + std::to_string(c.extent.height) + " format "
                          + std::to_string(c.format));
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
            if (pLogicalDevice->depthImage == image)
            {
                setDepthImage(pLogicalDevice, VK_NULL_HANDLE); // stop reading it before it goes away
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
        return result;
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_DestroyImageView(VkDevice device, VkImageView view, const VkAllocationCallbacks* pAllocator)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(device)].get();
        pLogicalDevice->depthViewToImage.erase(view);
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
            if (ref && ref->attachment < attachments.size() && attachments[ref->attachment].storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                attachments[ref->attachment].storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        }
        VkRenderPassCreateInfo info = *pCreateInfo;
        info.pAttachments           = attachments.data();
        VkResult result             = pLogicalDevice->vkd.CreateRenderPass(device, &info, pAllocator, pRenderPass);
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
            if (ref && ref->attachment < attachments.size() && attachments[ref->attachment].storeOp == VK_ATTACHMENT_STORE_OP_DONT_CARE)
                attachments[ref->attachment].storeOp = VK_ATTACHMENT_STORE_OP_STORE; // see vkBasalt_CreateRenderPass
        }
        VkRenderPassCreateInfo2 info = *pCreateInfo;
        info.pAttachments            = attachments.data();
        VkResult result              = next(device, &info, pAllocator, pRenderPass);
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
        pLogicalDevice->vkd.DestroyRenderPass(device, renderPass, pAllocator);
    }

    // caller holds globalLock
    static void noteRenderPassBegin(LogicalDevice* pLogicalDevice, const VkRenderPassBeginInfo* pBegin)
    {
        tlsDepthStats.reset();
        tlsDevice = deviceMap[GetKey(pLogicalDevice->device)];
        if (!pBegin)
            return;
        auto rp = pLogicalDevice->renderPassDepth.find(pBegin->renderPass);
        if (rp == pLogicalDevice->renderPassDepth.end())
            return;
        uint32_t    index = rp->second.first;
        VkImageView view  = VK_NULL_HANDLE;
        // imageless framebuffers name their views at begin time
        for (auto* next = reinterpret_cast<const VkBaseInStructure*>(pBegin->pNext); next; next = next->pNext)
        {
            if (next->sType == VK_STRUCTURE_TYPE_RENDER_PASS_ATTACHMENT_BEGIN_INFO)
            {
                auto* info = reinterpret_cast<const VkRenderPassAttachmentBeginInfo*>(next);
                if (index < info->attachmentCount)
                    view = info->pAttachments[index];
            }
        }
        if (view == VK_NULL_HANDLE)
        {
            auto fb = pLogicalDevice->framebufferViews.find(pBegin->framebuffer);
            if (fb != pLogicalDevice->framebufferViews.end() && index < fb->second.size())
                view = fb->second[index];
        }
        if (view != VK_NULL_HANDLE)
            noteDepthUse(pLogicalDevice, view, rp->second.second, pLogicalDevice->renderPassDepthClear[pBegin->renderPass]);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderPass(VkCommandBuffer              commandBuffer,
                                                           const VkRenderPassBeginInfo* pRenderPassBegin,
                                                           VkSubpassContents            contents)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        noteRenderPassBegin(pLogicalDevice, pRenderPassBegin);
        pLogicalDevice->vkd.CmdBeginRenderPass(commandBuffer, pRenderPassBegin, contents);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderPass2(VkCommandBuffer              commandBuffer,
                                                            const VkRenderPassBeginInfo* pRenderPassBegin,
                                                            const VkSubpassBeginInfo*    pSubpassBeginInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        noteRenderPassBegin(pLogicalDevice, pRenderPassBegin);
        pLogicalDevice->vkd.CmdBeginRenderPass2(commandBuffer, pRenderPassBegin, pSubpassBeginInfo);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderPass2KHR(VkCommandBuffer              commandBuffer,
                                                               const VkRenderPassBeginInfo* pRenderPassBegin,
                                                               const VkSubpassBeginInfo*    pSubpassBeginInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        noteRenderPassBegin(pLogicalDevice, pRenderPassBegin);
        pLogicalDevice->vkd.CmdBeginRenderPass2KHR(commandBuffer, pRenderPassBegin, pSubpassBeginInfo);
    }

    // caller holds globalLock
    // Returns the info to pass down: a copy that keeps (stores) a candidate's depth the game would
    // discard, since a tiled GPU never writes discarded depth back to memory; else the game's own.
    static const VkRenderingInfo* noteRenderingBegin(LogicalDevice*                pLogicalDevice,
                                                     const VkRenderingInfo*        pRenderingInfo,
                                                     VkRenderingInfo&              info,
                                                     VkRenderingAttachmentInfo&    depth)
    {
        tlsDepthStats.reset();
        tlsDevice = deviceMap[GetKey(pLogicalDevice->device)];
        if (!pRenderingInfo || !pRenderingInfo->pDepthAttachment || pRenderingInfo->pDepthAttachment->imageView == VK_NULL_HANDLE)
            return pRenderingInfo;
        const VkRenderingAttachmentInfo* d = pRenderingInfo->pDepthAttachment;
        noteDepthUse(pLogicalDevice, d->imageView, d->imageLayout, d->loadOp == VK_ATTACHMENT_LOAD_OP_CLEAR);
        if (d->storeOp != VK_ATTACHMENT_STORE_OP_DONT_CARE || !candidateForView(pLogicalDevice, d->imageView))
            return pRenderingInfo;
        if (tlsDepthStats)
            tlsDepthStats->storeFixed++;
        depth                  = *d;
        depth.storeOp          = VK_ATTACHMENT_STORE_OP_STORE;
        info                   = *pRenderingInfo;
        info.pDepthAttachment  = &depth;
        return &info;
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRendering(VkCommandBuffer commandBuffer, const VkRenderingInfo* pRenderingInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        VkRenderingInfo           info;
        VkRenderingAttachmentInfo depth;
        pLogicalDevice->vkd.CmdBeginRendering(commandBuffer, noteRenderingBegin(pLogicalDevice, pRenderingInfo, info, depth));
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdBeginRenderingKHR(VkCommandBuffer commandBuffer, const VkRenderingInfo* pRenderingInfo)
    {
        scoped_lock    l(globalLock);
        LogicalDevice* pLogicalDevice = deviceMap[GetKey(commandBuffer)].get();
        VkRenderingInfo           info;
        VkRenderingAttachmentInfo depth;
        pLogicalDevice->vkd.CmdBeginRenderingKHR(commandBuffer, noteRenderingBegin(pLogicalDevice, pRenderingInfo, info, depth));
    }

    // Draw and clear hooks (depth capture only): count what is drawn into the bound depth candidate.
    // The fast path takes no lock; see tlsDepthStats.
    static LogicalDevice* deviceFor(VkCommandBuffer commandBuffer)
    {
        if (tlsDevice && GetKey(tlsDevice->device) == GetKey(commandBuffer))
            return tlsDevice.get();
        scoped_lock l(globalLock);
        return deviceMap[GetKey(commandBuffer)].get();
    }

    static inline void countDraw(uint64_t verts)
    {
        if (auto* st = tlsDepthStats.get())
        {
            st->draws++;
            st->drawsSinceClear++;
            st->verts += verts;
        }
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDraw(
        VkCommandBuffer commandBuffer, uint32_t vertexCount, uint32_t instanceCount, uint32_t firstVertex, uint32_t firstInstance)
    {
        countDraw(uint64_t(vertexCount) * instanceCount);
        deviceFor(commandBuffer)->vkd.CmdDraw(commandBuffer, vertexCount, instanceCount, firstVertex, firstInstance);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndexed(VkCommandBuffer commandBuffer,
                                                       uint32_t        indexCount,
                                                       uint32_t        instanceCount,
                                                       uint32_t        firstIndex,
                                                       int32_t         vertexOffset,
                                                       uint32_t        firstInstance)
    {
        countDraw(uint64_t(indexCount) * instanceCount);
        deviceFor(commandBuffer)->vkd.CmdDrawIndexed(commandBuffer, indexCount, instanceCount, firstIndex, vertexOffset, firstInstance);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndirect(
        VkCommandBuffer commandBuffer, VkBuffer buffer, VkDeviceSize offset, uint32_t drawCount, uint32_t stride)
    {
        countDraw(0); // the vertex count lives in GPU memory
        deviceFor(commandBuffer)->vkd.CmdDrawIndirect(commandBuffer, buffer, offset, drawCount, stride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdDrawIndexedIndirect(
        VkCommandBuffer commandBuffer, VkBuffer buffer, VkDeviceSize offset, uint32_t drawCount, uint32_t stride)
    {
        countDraw(0);
        deviceFor(commandBuffer)->vkd.CmdDrawIndexedIndirect(commandBuffer, buffer, offset, drawCount, stride);
    }

    VKAPI_ATTR void VKAPI_CALL vkBasalt_CmdClearAttachments(VkCommandBuffer          commandBuffer,
                                                            uint32_t                 attachmentCount,
                                                            const VkClearAttachment* pAttachments,
                                                            uint32_t                 rectCount,
                                                            const VkClearRect*       pRects)
    {
        if (auto* st = tlsDepthStats.get())
        {
            for (uint32_t i = 0; i < attachmentCount; i++)
            {
                if (pAttachments[i].aspectMask & VK_IMAGE_ASPECT_DEPTH_BIT)
                {
                    st->clears++;
                    st->drawsSinceClear = 0;
                    break;
                }
            }
        }
        deviceFor(commandBuffer)->vkd.CmdClearAttachments(commandBuffer, attachmentCount, pAttachments, rectCount, pRects);
    }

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
            {
                c->second.stats->clears++;
                c->second.stats->drawsSinceClear = 0;
            }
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

#define INTERCEPT_OPTIONAL(func) GETPROCADDR(func)
        INTERCEPT_CALLS
#undef INTERCEPT_OPTIONAL

        {
            vkBasalt::scoped_lock l(vkBasalt::globalLock);
            return vkBasalt::instanceDispatchMap[vkBasalt::GetKey(instance)].GetInstanceProcAddr(instance, pName);
        }
    }

} // extern "C"
