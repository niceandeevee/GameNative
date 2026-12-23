#ifndef GPU_TIMER_HPP_INCLUDED
#define GPU_TIMER_HPP_INCLUDED
#include <cstdint>
#include <string>
#include <vector>

#include "vulkan_include.hpp"
#include "logical_device.hpp"

namespace vkBasalt
{
    // How long the GPU spends in each effect, and in each pass of it. The timestamps are in a second set of
    // command buffers that only one present in kInterval uses, so the other frames don't pay for them.
    class GpuTimer
    {
    public:
        static constexpr uint32_t kInterval = 16; // presents per timed one
        static constexpr uint32_t kReport   = 40; // timed frames per report

        struct Pass
        {
            uint32_t    effect;
            std::string name;
        };

        GpuTimer(LogicalDevice* pLogicalDevice, uint32_t imageCount, std::vector<std::string> effects, std::vector<Pass> passes);
        ~GpuTimer();
        GpuTimer(const GpuTimer&)            = delete;
        GpuTimer& operator=(const GpuTimer&) = delete;

        bool usable() const { return pool != VK_NULL_HANDLE; }
        void begin(VkCommandBuffer commandBuffer, uint32_t image); // while recording: before the first effect
        void mark(VkCommandBuffer commandBuffer);                  // while recording: after each pass

        // At a present that gives `image` back; true when this one should use the timed command buffer.
        bool next(uint32_t image);

    private:
        LogicalDevice*           pLogicalDevice;
        VkQueryPool              pool = VK_NULL_HANDLE;
        std::vector<std::string> effects;
        std::vector<Pass>        passes;
        uint32_t                 marks; // per image: one before the effects, then one after each pass
        uint64_t                 validMask = 0;
        double                   msPerTick = 0;
        uint32_t                 recording = 0; // the query the next mark writes
        uint32_t                 recordingEnd = 0;
        std::vector<bool>        pending;       // by image: submitted, not read yet
        std::vector<double>      sums;          // ms by pass
        uint32_t                 frames   = 0;
        uint32_t                 presents = 0;

        void collect(uint32_t image);
        void report();
    };
} // namespace vkBasalt

#endif // GPU_TIMER_HPP_INCLUDED
