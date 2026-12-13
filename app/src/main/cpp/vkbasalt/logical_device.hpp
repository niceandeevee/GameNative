#ifndef LOGICAL_DEVICE_HPP_INCLUDED
#define LOGICAL_DEVICE_HPP_INCLUDED
#include <vector>
#include <unordered_map>
#include <utility>
#include <atomic>
#include <memory>
#include <fstream>
#include <string>
#include <iostream>
#include <vector>

#include "vulkan_include.hpp"
#include "vkdispatch.hpp"

namespace vkBasalt
{
    struct LogicalDevice
    {
        DeviceDispatch           vkd;
        InstanceDispatch         vki;
        VkDevice                 device;
        VkPhysicalDevice         physicalDevice;
        VkInstance               instance;
        VkQueue                  queue;
        uint32_t                 queueFamilyIndex;
        VkCommandPool            commandPool;
        bool                     supportsMutableFormat;

        // GameNative depth capture: every single-sample 2D depth image the game creates is a candidate;
        // the one it renders to most at the swapchain's size (through vkCmdBeginRenderPass* or
        // vkCmdBeginRendering*) is handed to the effects, in the layout the game rendered it in.
        // Counted while the game records (draw hooks run without the global lock, hence atomics).
        struct DepthStats
        {
            std::atomic<uint64_t> verts{0};           // vertices/indices drawn with it bound, this frame
            std::atomic<uint32_t> draws{0};           // draw calls with it bound, this frame
            std::atomic<uint32_t> clears{0};          // clears of it this frame (load op or clear command)
            std::atomic<uint32_t> drawsSinceClear{0}; // draws after its most recent clear
            std::atomic<uint32_t> storeFixed{0};      // passes whose discarded depth we made it keep
            std::atomic<uint64_t> segVerts{0};        // vertices drawn since its most recent clear
            std::atomic<uint64_t> maxSegThis{0};      // most vertices between two clears, this frame
            std::atomic<uint64_t> maxSegLast{0};      // the same for the previous frame
            std::atomic<uint32_t> backups{0};         // copies made before a clear, this frame
            std::atomic<uint32_t> missedClears{0};    // clears we could not copy before, this frame
        };
        // ReShade's "copy depth before clear": a private copy of the scene depth, refreshed right
        // before the game clears it after drawing the scene (or at present when nothing did), which
        // is what the effects read. Kept in TRANSFER_DST_OPTIMAL between uses.
        struct DepthBackup
        {
            VkImage        image  = VK_NULL_HANDLE;
            VkDeviceMemory memory = VK_NULL_HANDLE;
            VkImageView    view   = VK_NULL_HANDLE;
        };
        std::unordered_map<VkImage, DepthBackup> depthBackups; // by the game image they copy
        VkCommandBuffer depthPresentCopy = VK_NULL_HANDLE;   // copies the selected image at present
        struct DepthCandidate
        {
            VkFormat      format        = VK_FORMAT_UNDEFINED;
            VkExtent3D    extent        = {};
            VkImageLayout layout        = VK_IMAGE_LAYOUT_UNDEFINED;
            uint32_t      usesThisFrame = 0;
            std::shared_ptr<DepthStats> stats = std::make_shared<DepthStats>();
        };
        std::unordered_map<VkImage, DepthCandidate>                depthCandidates;
        std::unordered_map<VkImageView, VkImage>                   depthViewToImage;
        std::unordered_map<VkFramebuffer, std::vector<VkImageView>> framebufferViews;
        // render pass -> (depth attachment index, final layout of that attachment)
        std::unordered_map<VkRenderPass, std::pair<uint32_t, VkImageLayout>> renderPassDepth;
        // render passes whose depth attachment is cleared on load
        std::unordered_map<VkRenderPass, bool> renderPassDepthClear;
        // render pass -> layout its depth attachment is in when the pass begins
        std::unordered_map<VkRenderPass, VkImageLayout> renderPassDepthInitial;
        // render pass -> a compatible twin that loads every attachment, for splitting it around a copy
        std::unordered_map<VkRenderPass, VkRenderPass> renderPassLoadTwin;
        uint32_t depthLogPresents = 299; // presents since the last candidate report (the first present reports)
        uint32_t depthLogs        = 0; // candidate reports written so far

        VkImage       depthImage    = VK_NULL_HANDLE; // the one the effects read now
        VkImageView   depthView     = VK_NULL_HANDLE; // our view of it
        VkFormat      depthFormat   = VK_FORMAT_UNDEFINED;
        VkImageLayout depthLayout   = VK_IMAGE_LAYOUT_UNDEFINED;
        VkImage       pendingDepth  = VK_NULL_HANDLE; // a better candidate, switched to once it stays best
        uint32_t      pendingCount  = 0;
        uint32_t      layoutPending = 0;
    };
} // namespace vkBasalt

#endif // LOGICAL_DEVICE_HPP_INCLUDED
