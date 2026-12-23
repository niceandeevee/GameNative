#ifndef LOGICAL_DEVICE_HPP_INCLUDED
#define LOGICAL_DEVICE_HPP_INCLUDED
#include <vector>
#include <unordered_map>
#include <utility>
#include <atomic>
#include <mutex>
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
        bool                     independentBlend = false; // colour write masks may differ between the targets of a pass
        // Multisampled depth can be read: depth resolve (Vulkan 1.2) inside our own dynamic rendering
        // pass, so the device must have dynamic rendering enabled. Null when it can't.
        PFN_vkCmdBeginRendering  beginRendering = nullptr;
        PFN_vkCmdEndRendering    endRendering   = nullptr;
        uint32_t                 refusedDepthLogs = 0; // depth attachments reported as not readable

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
            std::atomic<uint64_t> copiedAt{0};        // segVerts when the segment was last copied (0: not yet)
            std::atomic<uint64_t> frameBase{0};       // segVerts at the last present (0 after a clear)
            std::atomic<uint32_t> clearsTo0{0};       // clears to depth 0.0 (reversed depth's far), ever
            std::atomic<uint32_t> clearsTo1{0};       // clears to depth 1.0 (standard depth's far), ever
        };
        // ReShade's "copy depth before clear": a private copy of the scene depth, refreshed after the
        // passes that draw the scene (and before a clear inside such a pass), which is what the
        // effects read. Kept in TRANSFER_DST_OPTIMAL between uses.
        struct DepthBackup
        {
            VkImage        image  = VK_NULL_HANDLE;
            VkDeviceMemory memory = VK_NULL_HANDLE;
            VkImageView    view   = VK_NULL_HANDLE;
            VkCommandBuffer init  = VK_NULL_HANDLE; // its first transition, submitted with the next present
            // multisampled depth: sample 0 is resolved into the backup through these (both aspects)
            VkImageView    resolveSrc = VK_NULL_HANDLE; // of the game's image
            VkImageView    resolveDst = VK_NULL_HANDLE; // of the backup
        };
        std::unordered_map<VkImage, DepthBackup> depthBackups; // by the game image they copy
        std::vector<VkCommandBuffer> pendingInits;          // backup inits for the next present's submit
        // Fences on our own present-time submits. Our command buffers and descriptor sets are only
        // rewritten once the last of these has signaled; the queue itself is never waited on, since
        // the game's newest work can be waiting on an image the compositor gives back only after
        // the present we would be blocking.
        VkFence  presentFences[4]    = {};
        bool     presentFenceUsed[4] = {};
        uint32_t presentFenceNext    = 0;
        int      lastPresentFence    = -1;
        bool     unfencedSubmit      = false; // a present submit went out without a fence (none could be made)
        std::mutex queueLock; // our submit + the driver's present, which runs without globalLock
        struct DepthCandidate
        {
            VkFormat      format        = VK_FORMAT_UNDEFINED;
            VkExtent3D    extent        = {};
            VkImageLayout layout        = VK_IMAGE_LAYOUT_UNDEFINED;
            uint32_t      usesThisFrame = 0;
            VkSampleCountFlagBits samples = VK_SAMPLE_COUNT_1_BIT;
            std::shared_ptr<DepthStats> stats = std::make_shared<DepthStats>();
        };
        std::unordered_map<VkImage, DepthCandidate>                depthCandidates;
        std::unordered_map<VkImageView, VkImage>                   depthViewToImage;
        std::unordered_map<VkImageView, VkFormat>                  otherDepthViews; // depth-format views of non-candidates (frame map)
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

        VkImage       depthImage     = VK_NULL_HANDLE; // the game's scene depth, copied into its backup
        VkImage       depthReadImage = VK_NULL_HANDLE; // what the effects read: that backup
        VkImageView   depthView      = VK_NULL_HANDLE; // the backup's view (owned by the backup)
        VkFormat      depthFormat    = VK_FORMAT_UNDEFINED;
        VkImageLayout depthLayout    = VK_IMAGE_LAYOUT_UNDEFINED; // the backup's layout between uses
        VkImage       pendingDepth   = VK_NULL_HANDLE; // a better candidate, switched to once it stays best
        uint32_t      pendingCount   = 0;
        bool          switchDeferredLogged = false;
    };
} // namespace vkBasalt

#endif // LOGICAL_DEVICE_HPP_INCLUDED
