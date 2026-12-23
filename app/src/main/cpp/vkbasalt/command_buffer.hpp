#ifndef COMMAND_BUFFER_HPP_INCLUDED
#define COMMAND_BUFFER_HPP_INCLUDED
#include <vector>
#include <fstream>
#include <string>
#include <iostream>
#include <vector>
#include <memory>

#include "vulkan_include.hpp"

#include "logical_device.hpp"

#include "effect.hpp"
namespace vkBasalt
{

    std::vector<VkCommandBuffer> allocateCommandBuffer(LogicalDevice* pLogicalDevice, uint32_t count);

    // Records the effects for each swapchain image. The effects' useDepthImage() comes first: it rewrites the
    // descriptor sets, which would invalidate anything recorded before. firstRunImage: record one command buffer,
    // for that image, with the passes that run only once.
    void writeCommandBuffers(LogicalDevice*                                 pLogicalDevice,
                             std::vector<std::shared_ptr<vkBasalt::Effect>> effects,
                             VkImage                                        depthImage,
                             VkImageView                                    depthImageView,
                             VkFormat                                       depthFormat,
                             VkImageLayout                                  depthLayout,
                             std::vector<VkCommandBuffer>                   commandBuffers,
                             GpuTimer*                                      timer         = nullptr,
                             int                                            firstRunImage = -1);

    std::vector<VkSemaphore> createSemaphores(LogicalDevice* pLogicalDevice, uint32_t count);
} // namespace vkBasalt

#endif // COMMAND_BUFFER_HPP_INCLUDED
