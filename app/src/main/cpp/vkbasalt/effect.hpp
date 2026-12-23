#ifndef EFFECT_HPP_INCLUDED
#define EFFECT_HPP_INCLUDED
#include <vector>
#include <fstream>
#include <string>
#include <iostream>
#include <vector>
#include <unordered_map>

#include "vulkan_include.hpp"
#include "gpu_timer.hpp"

namespace vkBasalt
{
    class Effect
    {
    public:
        void virtual applyEffect(uint32_t imageIndex, VkCommandBuffer commandBuffer) = 0;
        // Has passes whose result never changes: applyEffect leaves them out except in the first run.
        bool virtual hasFirstRun() const { return false; }
        // The timed parts of applyEffect, in order: it calls passDone() after each.
        std::vector<std::string> virtual passNames() const { return {""}; }
        void virtual updateEffect(){};
        void virtual useDepthImage(VkImageView depthImageView){};
        virtual ~Effect(){};

        // An effect finds its input and leaves its output in PRESENT_SRC only at the ends of the chain. Between
        // two effects the image stays SHADER_READ_ONLY and readable by fragment shaders, with no barrier of its own.
        void setPlace(bool first, bool last)
        {
            firstInChain = first;
            lastInChain  = last;
        }
        void setFirstRun(bool first) { firstRun = first; }
        void setTimer(GpuTimer* newTimer) { timer = newTimer; }

    protected:
        bool      firstInChain = true;
        bool      lastInChain  = true;
        bool      firstRun     = false;
        GpuTimer* timer        = nullptr;

        void passDone(VkCommandBuffer commandBuffer)
        {
            if (timer)
                timer->mark(commandBuffer);
        }
        VkImageLayout outputLayout() const { return lastInChain ? VK_IMAGE_LAYOUT_PRESENT_SRC_KHR : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL; }

        static VkImageMemoryBarrier colorBarrier(VkImage image, VkAccessFlags from, VkAccessFlags to, VkImageLayout oldLayout, VkImageLayout newLayout)
        {
            VkImageMemoryBarrier barrier = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
            barrier.srcAccessMask        = from;
            barrier.dstAccessMask        = to;
            barrier.oldLayout            = oldLayout;
            barrier.newLayout            = newLayout;
            barrier.srcQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barrier.dstQueueFamilyIndex  = VK_QUEUE_FAMILY_IGNORED;
            barrier.image                = image;
            barrier.subresourceRange     = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
            return barrier;
        }
    };
} // namespace vkBasalt

#endif // EFFECT_HPP_INCLUDED
