#include "effect_transfer.hpp"

namespace vkBasalt
{
    TransferEffect::TransferEffect(LogicalDevice*       pLogicalDevice,
                                   VkFormat             format,
                                   VkExtent2D           imageExtent,
                                   std::vector<VkImage> inputImages,
                                   std::vector<VkImage> outputImages,
                                   Config*              pConfig)
    {
        this->pLogicalDevice = pLogicalDevice;
        this->format         = format;
        this->imageExtent    = imageExtent;
        this->inputImages    = inputImages;
        this->outputImages   = outputImages;
        this->pConfig        = pConfig;
    }

    void TransferEffect::applyEffect(uint32_t imageIndex, VkCommandBuffer commandBuffer)
    {
        VkImageCopy imageCopy               = {};
        imageCopy.srcSubresource.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
        imageCopy.srcSubresource.layerCount = 1;
        imageCopy.dstSubresource            = imageCopy.srcSubresource;
        imageCopy.extent                    = {imageExtent.width, imageExtent.height, 1};

        const VkImage input = inputImages[imageIndex], output = outputImages[imageIndex];
        // the game or the effect before wrote the input; a few frames ago the output was drawn, copied or sampled
        const VkImageMemoryBarrier before[] = {
            colorBarrier(input,
                         VK_ACCESS_MEMORY_WRITE_BIT,
                         VK_ACCESS_TRANSFER_READ_BIT,
                         firstInChain ? VK_IMAGE_LAYOUT_PRESENT_SRC_KHR : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                         VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL),
            colorBarrier(output,
                         VK_ACCESS_MEMORY_WRITE_BIT,
                         VK_ACCESS_TRANSFER_WRITE_BIT,
                         VK_IMAGE_LAYOUT_UNDEFINED,
                         VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL),
        };
        pLogicalDevice->vkd.CmdPipelineBarrier(
            commandBuffer, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr, 2, before);

        pLogicalDevice->vkd.CmdCopyImage(
            commandBuffer, input, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, output, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &imageCopy);
        passDone(commandBuffer);

        const VkImageMemoryBarrier after[] = {
            colorBarrier(output,
                         VK_ACCESS_TRANSFER_WRITE_BIT,
                         lastInChain ? 0 : VK_ACCESS_SHADER_READ_BIT,
                         VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                         outputLayout()),
            colorBarrier(input, 0, 0, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR),
        };
        pLogicalDevice->vkd.CmdPipelineBarrier(commandBuffer,
                                               VK_PIPELINE_STAGE_TRANSFER_BIT,
                                               VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                                               0, 0, nullptr, 0, nullptr, firstInChain ? 2 : 1, after);
    }

    TransferEffect::~TransferEffect()
    {
    }

} // namespace vkBasalt
