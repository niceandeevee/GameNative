#include "gpu_timer.hpp"

#include <algorithm>
#include <cstdio>

#include "logger.hpp"

namespace vkBasalt
{
    GpuTimer::GpuTimer(LogicalDevice* pLogicalDevice, uint32_t imageCount, std::vector<std::string> effects, std::vector<Pass> passes)
        : pLogicalDevice(pLogicalDevice), effects(std::move(effects)), passes(std::move(passes)), marks(uint32_t(this->passes.size()) + 1),
          pending(imageCount, false), sums(this->passes.size(), 0.0)
    {
        uint32_t count = 0;
        pLogicalDevice->vki.GetPhysicalDeviceQueueFamilyProperties(pLogicalDevice->physicalDevice, &count, nullptr);
        std::vector<VkQueueFamilyProperties> families(count);
        pLogicalDevice->vki.GetPhysicalDeviceQueueFamilyProperties(pLogicalDevice->physicalDevice, &count, families.data());
        const uint32_t bits = pLogicalDevice->queueFamilyIndex < count ? families[pLogicalDevice->queueFamilyIndex].timestampValidBits : 0;
        if (bits == 0 || this->passes.empty() || pLogicalDevice->vkd.CreateQueryPool == nullptr)
        {
            Logger::info("gpu timer: this GPU queue has no timestamps");
            return;
        }
        validMask = bits >= 64 ? ~0ull : (1ull << bits) - 1;

        VkPhysicalDeviceProperties properties;
        pLogicalDevice->vki.GetPhysicalDeviceProperties(pLogicalDevice->physicalDevice, &properties);
        msPerTick = properties.limits.timestampPeriod / 1e6;

        VkQueryPoolCreateInfo info = {VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO};
        info.queryType             = VK_QUERY_TYPE_TIMESTAMP;
        info.queryCount            = marks * imageCount;
        if (pLogicalDevice->vkd.CreateQueryPool(pLogicalDevice->device, &info, nullptr, &pool) != VK_SUCCESS)
            pool = VK_NULL_HANDLE;
    }

    GpuTimer::~GpuTimer()
    {
        if (pool != VK_NULL_HANDLE)
            pLogicalDevice->vkd.DestroyQueryPool(pLogicalDevice->device, pool, nullptr);
    }

    void GpuTimer::begin(VkCommandBuffer commandBuffer, uint32_t image)
    {
        recording    = image * marks;
        recordingEnd = recording + marks;
        pLogicalDevice->vkd.CmdResetQueryPool(commandBuffer, pool, recording, marks);
        mark(commandBuffer);
    }

    void GpuTimer::mark(VkCommandBuffer commandBuffer)
    {
        if (recording < recordingEnd)
            pLogicalDevice->vkd.CmdWriteTimestamp(commandBuffer, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, recording++);
    }

    bool GpuTimer::next(uint32_t image)
    {
        if (pool == VK_NULL_HANDLE || image >= pending.size() || ++presents < kInterval)
            return false;
        presents = 0;
        if (pending[image])
            collect(image);
        pending[image] = true;
        return true;
    }

    // Never waits: a frame that isn't finished yet is left out.
    void GpuTimer::collect(uint32_t image)
    {
        std::vector<uint64_t> values(size_t(marks) * 2);
        const VkResult        result = pLogicalDevice->vkd.GetQueryPoolResults(pLogicalDevice->device,
                                                                        pool,
                                                                        image * marks,
                                                                        marks,
                                                                        values.size() * sizeof(uint64_t),
                                                                        values.data(),
                                                                        2 * sizeof(uint64_t),
                                                                        VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WITH_AVAILABILITY_BIT);
        if (result != VK_SUCCESS)
            return;
        std::vector<double> times(passes.size());
        for (uint32_t i = 0; i < marks; i++)
        {
            if (values[i * 2 + 1] == 0)
                return;
            if (i == 0)
                continue;
            times[i - 1] = double((values[i * 2] - values[i * 2 - 2]) & validMask) * msPerTick;
            if (times[i - 1] > 1000.0) // the counter went back
                return;
        }
        for (size_t i = 0; i < times.size(); i++)
            sums[i] += times[i];
        if (++frames == kReport)
            report();
    }

    void GpuTimer::report()
    {
        auto line = [&](const std::string& name, double sum) {
            char text[32];
            std::snprintf(text, sizeof(text), " %.2f", sum / frames);
            return name + text;
        };
        std::vector<std::pair<double, std::string>> byEffect(effects.size()), byPass;
        double                                      total = 0;
        for (size_t i = 0; i < effects.size(); i++)
            byEffect[i].second = effects[i];
        for (size_t i = 0; i < passes.size(); i++)
        {
            total += sums[i];
            byEffect[passes[i].effect].first += sums[i];
            byPass.emplace_back(sums[i], passes[i].name);
        }
        auto slowestFirst = [](const auto& a, const auto& b) { return a.first > b.first; };
        std::stable_sort(byEffect.begin(), byEffect.end(), slowestFirst);
        std::stable_sort(byPass.begin(), byPass.end(), slowestFirst);
        std::string text = line("gpu timer: ms per frame, all effects", total) + " |";
        for (const auto& [sum, name] : byEffect)
            text += " " + line(name, sum) + ",";
        text.back() = ' ';
        text += "| slowest passes:";
        for (size_t i = 0; i < byPass.size() && i < 12; i++)
            text += " " + line(byPass[i].second, byPass[i].first) + ",";
        text.pop_back();
        Logger::info(text);
        std::fill(sums.begin(), sums.end(), 0.0);
        frames = 0;
    }
} // namespace vkBasalt
