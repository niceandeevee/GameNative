// Reproduces PD:TH's depth pattern for the GameNative vkBasalt layer: the scene is DRAWN into the
// depth buffer (left half z=0.25, right half z=0.75, many vertices), then the depth is cleared to
// 1.0 and a tiny HUD is drawn (few vertices), then present. With depthtest.fx (shows raw depth)
// the left/right pixels must read ~64/~191 when the layer copies depth before the clear; 255 means
// the effects saw the cleared buffer.
// mode: mid  = clear with vkCmdClearAttachments inside the same dynamic rendering pass
//       pass = second dynamic rendering pass with loadOp CLEAR (storeOp DONT_CARE)
//       rp   = same as pass with VkRenderPass objects
//       img  = vkCmdClearDepthStencilImage between two passes
//       none = no clear after the scene (copy at present)
#define VK_USE_PLATFORM_XLIB_KHR
#include <thread>
#include <unistd.h>
#include <functional>
#include <vulkan/vulkan.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>
#include "vert.h"
#include "frag.h"
#define CK(x) do { VkResult r_ = (x); if (r_ != VK_SUCCESS) { fprintf(stderr, "FAIL %s = %d (line %d)\n", #x, r_, __LINE__); exit(2); } } while (0)

static VkDevice dev; static VkPhysicalDevice pd;
static uint32_t memType(uint32_t bits, VkMemoryPropertyFlags f) {
    VkPhysicalDeviceMemoryProperties mp; vkGetPhysicalDeviceMemoryProperties(pd, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++) if ((bits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & f) == f) return i;
    exit(3);
}
struct Img { VkImage img; VkDeviceMemory mem; VkImageView view; };
static Img makeImage(VkFormat fmt, uint32_t w, uint32_t h, VkImageUsageFlags usage, VkImageAspectFlags aspect, VkSampleCountFlagBits samples = VK_SAMPLE_COUNT_1_BIT) {
    Img r{};
    VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ci.imageType = VK_IMAGE_TYPE_2D; ci.format = fmt; ci.extent = {w, h, 1}; ci.mipLevels = 1; ci.arrayLayers = 1;
    ci.samples = samples; ci.tiling = VK_IMAGE_TILING_OPTIMAL; ci.usage = usage;
    CK(vkCreateImage(dev, &ci, nullptr, &r.img));
    VkMemoryRequirements mr; vkGetImageMemoryRequirements(dev, r.img, &mr);
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO}; ai.allocationSize = mr.size; ai.memoryTypeIndex = memType(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    CK(vkAllocateMemory(dev, &ai, nullptr, &r.mem));
    VkBindImageMemoryInfo bi{VK_STRUCTURE_TYPE_BIND_IMAGE_MEMORY_INFO}; bi.image = r.img; bi.memory = r.mem;
    CK(vkBindImageMemory2(dev, 1, &bi));
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO}; vi.image = r.img; vi.viewType = VK_IMAGE_VIEW_TYPE_2D; vi.format = fmt;
    vi.subresourceRange = {aspect, 0, 1, 0, 1};
    CK(vkCreateImageView(dev, &vi, nullptr, &r.view));
    return r;
}

int main(int argc, char** argv) {
    std::string mode = argc > 1 ? argv[1] : "mid";
    std::string fmtName = argc > 2 ? argv[2] : "d24s8";
    int frames = argc > 3 ? atoi(argv[3]) : 12;
    const bool rp = mode == "rp" || mode == "rpmid" || mode == "rp2mid" || mode == "rpundef";
    const bool rp2 = mode == "rp2mid";
    const uint32_t W = 320, H = 180;
    Display* dpy = XOpenDisplay(nullptr); if (!dpy) { fprintf(stderr, "no display\n"); return 2; }
    Window win = XCreateSimpleWindow(dpy, DefaultRootWindow(dpy), 0, 0, W, H, 0, 0, 0);
    XMapWindow(dpy, win); XSync(dpy, False);

    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO}; app.apiVersion = VK_API_VERSION_1_3;
    const char* iext[] = {"VK_KHR_surface", "VK_KHR_xlib_surface"};
    VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO}; ici.pApplicationInfo = &app; ici.enabledExtensionCount = 2; ici.ppEnabledExtensionNames = iext;
    VkInstance inst; CK(vkCreateInstance(&ici, nullptr, &inst));
    uint32_t n = 1; vkEnumeratePhysicalDevices(inst, &n, &pd);

    VkFormat dfmt = fmtName == "d32" ? VK_FORMAT_D32_SFLOAT : fmtName == "d32s8" ? VK_FORMAT_D32_SFLOAT_S8_UINT : VK_FORMAT_D24_UNORM_S8_UINT;
    {
        VkFormatProperties fp; vkGetPhysicalDeviceFormatProperties(pd, dfmt, &fp);
        if (!(fp.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT)) { printf("format %s unsupported here\n", fmtName.c_str()); return 4; }
    }
    const bool stencil = dfmt != VK_FORMAT_D32_SFLOAT;
    const VkImageAspectFlags daspect = stencil ? (VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT) : VK_IMAGE_ASPECT_DEPTH_BIT;
    const VkImageLayout dlayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL; // what DXVK uses (layout 3 in the device log)

    VkXlibSurfaceCreateInfoKHR sci{VK_STRUCTURE_TYPE_XLIB_SURFACE_CREATE_INFO_KHR}; sci.dpy = dpy; sci.window = win;
    VkSurfaceKHR surf; CK(vkCreateXlibSurfaceKHR(inst, &sci, nullptr, &surf));
    float prio = 1;
    VkDeviceQueueCreateInfo qci{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO}; qci.queueCount = 1; qci.pQueuePriorities = &prio;
    VkPhysicalDeviceVulkan13Features f13{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES}; f13.dynamicRendering = VK_TRUE;
    VkPhysicalDeviceVulkan12Features f12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES}; f12.timelineSemaphore = VK_TRUE; f13.pNext = &f12;
    VkPhysicalDeviceFeatures2 f2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2}; f2.pNext = &f13;
    const bool lazy = getenv("GN_LAZY"), mt = getenv("GN_MT"), query = getenv("GN_QUERY");
    // GN_MULTI: draw through vkCmdDrawMultiEXT (DXVK 2.6+ batches draws this way).
    // GN_SEC: DXVK's tiler mode: an empty pass clears depth, then the scene is recorded in a secondary
    // command buffer and executed inside a pass begun afterwards (dynamic rendering modes only).
    const bool multi = getenv("GN_MULTI"), sec = getenv("GN_SEC");
    // GN_MSAA: 4x MSAA colour and depth, colour resolved into the window (dynamic rendering modes only),
    // as a D3D11 game with MSAA on renders through DXVK.
    const bool msaa = getenv("GN_MSAA") && !rp;
    const VkSampleCountFlagBits samples = msaa ? VK_SAMPLE_COUNT_4_BIT : VK_SAMPLE_COUNT_1_BIT;
    // GN_NOCLEAR: the game never clears the scene depth (only once, at creation, as DXVK does): every
    // frame loads it and draws over it. The scene sits at 0.5 until the last frame, which draws the
    // usual 0.25/0.75: the effects must see that frame's depth, not an older copy.
    const bool noclear = getenv("GN_NOCLEAR");
    const char* dext[] = {"VK_KHR_swapchain", "VK_EXT_multi_draw"};
    VkPhysicalDeviceMultiDrawFeaturesEXT fmd{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MULTI_DRAW_FEATURES_EXT}; fmd.multiDraw = VK_TRUE;
    VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO}; dci.pNext = &f2; dci.queueCreateInfoCount = 1; dci.pQueueCreateInfos = &qci;
    dci.enabledExtensionCount = multi ? 2 : 1; dci.ppEnabledExtensionNames = dext;
    if (multi) f12.pNext = &fmd;
    CK(vkCreateDevice(pd, &dci, nullptr, &dev));
    VkQueue q; vkGetDeviceQueue(dev, 0, 0, &q);
    auto pBeginRendering = (PFN_vkCmdBeginRendering) vkGetDeviceProcAddr(dev, "vkCmdBeginRendering");
    auto pEndRendering = (PFN_vkCmdEndRendering) vkGetDeviceProcAddr(dev, "vkCmdEndRendering");

    VkSwapchainCreateInfoKHR swci{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR}; swci.surface = surf; swci.minImageCount = 3;
    swci.imageFormat = VK_FORMAT_B8G8R8A8_UNORM; swci.imageColorSpace = VK_COLOR_SPACE_SRGB_NONLINEAR_KHR; swci.imageExtent = {W, H};
    swci.imageArrayLayers = 1; swci.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT; swci.preTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    swci.compositeAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR; swci.presentMode = VK_PRESENT_MODE_FIFO_KHR; swci.clipped = VK_TRUE;
    VkSwapchainKHR sc; CK(vkCreateSwapchainKHR(dev, &swci, nullptr, &sc));
    uint32_t ic = 0; vkGetSwapchainImagesKHR(dev, sc, &ic, nullptr); std::vector<VkImage> scImgs(ic); CK(vkGetSwapchainImagesKHR(dev, sc, &ic, scImgs.data()));
    std::vector<VkImageView> scViews(ic);
    for (uint32_t i = 0; i < ic; i++) {
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO}; vi.image = scImgs[i]; vi.viewType = VK_IMAGE_VIEW_TYPE_2D; vi.format = swci.imageFormat;
        vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}; CK(vkCreateImageView(dev, &vi, nullptr, &scViews[i]));
    }
    Img shadow = makeImage(VK_FORMAT_D32_SFLOAT, 512, 512, VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT, VK_IMAGE_ASPECT_DEPTH_BIT); // a shadow-map decoy
    Img depth = makeImage(dfmt, W, H, VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, daspect, samples);
    Img mscolor{};
    if (msaa) mscolor = makeImage(swci.imageFormat, W, H, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, VK_IMAGE_ASPECT_COLOR_BIT, samples);

    // render passes for rp mode: scene (clears color+depth) and hud (loads color, clears depth, discards it)
    VkRenderPass sceneRP = VK_NULL_HANDLE, hudRP = VK_NULL_HANDLE; std::vector<VkFramebuffer> fbs(ic);
    if (rp) {
        VkAttachmentDescription at[2]{};
        at[0].format = swci.imageFormat; at[0].samples = VK_SAMPLE_COUNT_1_BIT; at[0].loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; at[0].storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        at[0].stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE; at[0].stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
        at[0].initialLayout = VK_IMAGE_LAYOUT_UNDEFINED; at[0].finalLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        at[1] = at[0]; at[1].format = dfmt; at[1].initialLayout = VK_IMAGE_LAYOUT_UNDEFINED; at[1].finalLayout = dlayout;
        VkAttachmentReference cr{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL}, dr{1, dlayout};
        VkSubpassDescription sp{}; sp.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS; sp.colorAttachmentCount = 1; sp.pColorAttachments = &cr; sp.pDepthStencilAttachment = &dr;
        VkSubpassDependency deps[2]{};
        deps[0].srcSubpass = VK_SUBPASS_EXTERNAL; deps[0].dstSubpass = 0;
        deps[0].srcStageMask = deps[0].dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT
                                                    | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT;
        deps[0].srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;
        deps[0].dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT
                              | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;
        deps[1] = deps[0]; deps[1].srcSubpass = 0; deps[1].dstSubpass = VK_SUBPASS_EXTERNAL;
        VkRenderPassCreateInfo rci{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO}; rci.attachmentCount = 2; rci.pAttachments = at; rci.subpassCount = 1; rci.pSubpasses = &sp;
        rci.dependencyCount = 2; rci.pDependencies = deps;
        if (mode == "rpmid" || mode == "rp2mid") at[0].finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR; // one pass does it all
        if (rp2) {
            // the same pass through vkCreateRenderPass2
            VkAttachmentDescription2 a2[2]{};
            for (int i = 0; i < 2; i++) {
                a2[i].sType = VK_STRUCTURE_TYPE_ATTACHMENT_DESCRIPTION_2; a2[i].format = at[i].format; a2[i].samples = at[i].samples;
                a2[i].loadOp = at[i].loadOp; a2[i].storeOp = at[i].storeOp; a2[i].stencilLoadOp = at[i].stencilLoadOp; a2[i].stencilStoreOp = at[i].stencilStoreOp;
                a2[i].initialLayout = at[i].initialLayout; a2[i].finalLayout = at[i].finalLayout;
            }
            VkAttachmentReference2 cr2{VK_STRUCTURE_TYPE_ATTACHMENT_REFERENCE_2}, dr2{VK_STRUCTURE_TYPE_ATTACHMENT_REFERENCE_2};
            cr2.attachment = 0; cr2.layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL; cr2.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
            dr2.attachment = 1; dr2.layout = dlayout; dr2.aspectMask = daspect;
            VkSubpassDescription2 sp2{VK_STRUCTURE_TYPE_SUBPASS_DESCRIPTION_2}; sp2.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
            sp2.colorAttachmentCount = 1; sp2.pColorAttachments = &cr2; sp2.pDepthStencilAttachment = &dr2;
            VkMemoryBarrier2 mb2[2]{};
            VkSubpassDependency2 d2[2]{};
            for (int i = 0; i < 2; i++) {
                d2[i].sType = VK_STRUCTURE_TYPE_SUBPASS_DEPENDENCY_2; d2[i].srcSubpass = deps[i].srcSubpass; d2[i].dstSubpass = deps[i].dstSubpass;
                d2[i].srcStageMask = deps[i].srcStageMask; d2[i].dstStageMask = deps[i].dstStageMask; d2[i].srcAccessMask = deps[i].srcAccessMask; d2[i].dstAccessMask = deps[i].dstAccessMask;
            }
            (void) mb2;
            VkRenderPassCreateInfo2 r2{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO_2}; r2.attachmentCount = 2; r2.pAttachments = a2; r2.subpassCount = 1; r2.pSubpasses = &sp2;
            r2.dependencyCount = 2; r2.pDependencies = d2;
            CK(vkCreateRenderPass2(dev, &r2, nullptr, &sceneRP));
        } else {
            CK(vkCreateRenderPass(dev, &rci, nullptr, &sceneRP));
        }
        at[0].loadOp = VK_ATTACHMENT_LOAD_OP_LOAD; at[0].initialLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL; at[0].finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        at[1].initialLayout = mode == "rpundef" ? VK_IMAGE_LAYOUT_UNDEFINED : dlayout; at[1].storeOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
        CK(vkCreateRenderPass(dev, &rci, nullptr, &hudRP));
        for (uint32_t i = 0; i < ic; i++) {
            VkImageView v[2] = {scViews[i], depth.view};
            VkFramebufferCreateInfo fci{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO}; fci.renderPass = sceneRP; fci.attachmentCount = 2; fci.pAttachments = v; fci.width = W; fci.height = H; fci.layers = 1;
            CK(vkCreateFramebuffer(dev, &fci, nullptr, &fbs[i]));
        }
    }

    // pipeline: fullscreen triangle at push-constant depth, depth test ALWAYS with writes
    VkShaderModuleCreateInfo smi{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    VkShaderModule vs, fs;
    smi.codeSize = sizeof(tri_vert); smi.pCode = tri_vert; CK(vkCreateShaderModule(dev, &smi, nullptr, &vs));
    smi.codeSize = sizeof(tri_frag); smi.pCode = tri_frag; CK(vkCreateShaderModule(dev, &smi, nullptr, &fs));
    VkPushConstantRange pcr{VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 4};
    VkPipelineLayoutCreateInfo plci{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO}; plci.pushConstantRangeCount = 1; plci.pPushConstantRanges = &pcr;
    VkPipelineLayout pl; CK(vkCreatePipelineLayout(dev, &plci, nullptr, &pl));
    VkPipelineShaderStageCreateInfo st[2]{{VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO}, {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO}};
    st[0].stage = VK_SHADER_STAGE_VERTEX_BIT; st[0].module = vs; st[0].pName = "main";
    st[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT; st[1].module = fs; st[1].pName = "main";
    VkPipelineVertexInputStateCreateInfo vin{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO}; ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    VkPipelineViewportStateCreateInfo vps{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO}; vps.viewportCount = 1; vps.scissorCount = 1;
    VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO}; rs.cullMode = VK_CULL_MODE_NONE; rs.lineWidth = 1;
    VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO}; ms.rasterizationSamples = samples;
    VkPipelineDepthStencilStateCreateInfo ds{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO}; ds.depthTestEnable = VK_TRUE; ds.depthWriteEnable = VK_TRUE; ds.depthCompareOp = VK_COMPARE_OP_ALWAYS;
    VkPipelineColorBlendAttachmentState cba{}; cba.colorWriteMask = 0xF;
    VkPipelineColorBlendStateCreateInfo cb{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO}; cb.attachmentCount = 1; cb.pAttachments = &cba;
    VkDynamicState dyn[2] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo dsi{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO}; dsi.dynamicStateCount = 2; dsi.pDynamicStates = dyn;
    VkPipelineRenderingCreateInfo prci{VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO}; prci.colorAttachmentCount = 1; prci.pColorAttachmentFormats = &swci.imageFormat;
    prci.depthAttachmentFormat = dfmt; prci.stencilAttachmentFormat = stencil ? dfmt : VK_FORMAT_UNDEFINED;
    VkGraphicsPipelineCreateInfo gpi{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO}; gpi.pNext = rp ? nullptr : &prci; gpi.renderPass = sceneRP;
    gpi.stageCount = 2; gpi.pStages = st; gpi.pVertexInputState = &vin; gpi.pInputAssemblyState = &ia; gpi.pViewportState = &vps; gpi.pRasterizationState = &rs;
    gpi.pMultisampleState = &ms; gpi.pDepthStencilState = &ds; gpi.pColorBlendState = &cb; gpi.pDynamicState = &dsi; gpi.layout = pl;
    VkPipeline pipe; CK(vkCreateGraphicsPipelines(dev, VK_NULL_HANDLE, 1, &gpi, nullptr, &pipe));

    VkCommandPoolCreateInfo pci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO}; pci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    VkCommandPool pool; CK(vkCreateCommandPool(dev, &pci, nullptr, &pool));
    VkCommandBufferAllocateInfo cai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO}; cai.commandPool = pool; cai.commandBufferCount = 1;
    VkCommandBuffer cmd; CK(vkAllocateCommandBuffers(dev, &cai, &cmd));
    VkCommandBufferAllocateInfo sai = cai; sai.level = VK_COMMAND_BUFFER_LEVEL_SECONDARY;
    VkCommandBuffer scmd; CK(vkAllocateCommandBuffers(dev, &sai, &scmd));
    // GN_INTERLEAVE: DXVK begins its init (upload/barrier) command buffer lazily, which can happen
    // while the tiler-mode secondary of the scene pass is still being recorded
    const bool interleave = getenv("GN_INTERLEAVE");
    VkCommandBuffer icmd; CK(vkAllocateCommandBuffers(dev, &cai, &icmd));
    auto pDrawMulti = (PFN_vkCmdDrawMultiEXT) vkGetDeviceProcAddr(dev, "vkCmdDrawMultiEXT");
    VkSemaphoreCreateInfo semi{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO}; VkSemaphore acq, done; vkCreateSemaphore(dev, &semi, nullptr, &acq); vkCreateSemaphore(dev, &semi, nullptr, &done);
    VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO}; VkFence fence; vkCreateFence(dev, &fi, nullptr, &fence);

    auto barrier = [&](VkImage img, VkImageAspectFlags a, VkImageLayout o, VkImageLayout nl) {
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER}; b.image = img; b.oldLayout = o; b.newLayout = nl;
        b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT; b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
        b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED; b.subresourceRange = {a, 0, 1, 0, 1};
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0, nullptr, 1, &b);
    };
    auto drawAt = [&](float z, VkRect2D area, uint32_t instances) {
        VkViewport vp{(float) area.offset.x, (float) area.offset.y, (float) area.extent.width, (float) area.extent.height, 0, 1};
        vkCmdSetViewport(cmd, 0, 1, &vp); vkCmdSetScissor(cmd, 0, 1, &area);
        vkCmdPushConstants(cmd, pl, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 4, &z);
        if (multi) { VkMultiDrawInfoEXT md[2] = {{0, 3}, {0, 3}}; pDrawMulti(cmd, instances > 1 ? 2 : 1, md, instances > 1 ? instances / 2 : 1, 0, sizeof(VkMultiDrawInfoEXT)); }
        else vkCmdDraw(cmd, 3, instances, 0, 0);
    };
    const VkRect2D left{{0, 0}, {W / 2, H}}, right{{(int32_t) W / 2, 0}, {W / 2, H}}, hud{{4, 4}, {16, 8}};

    VkSemaphoreTypeCreateInfo stci{VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO}; stci.semaphoreType = VK_SEMAPHORE_TYPE_TIMELINE;
    VkSemaphoreCreateInfo tsci{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO}; tsci.pNext = &stci;
    VkSemaphore timeline; CK(vkCreateSemaphore(dev, &tsci, nullptr, &timeline));
    VkQueryPoolCreateInfo qpci{VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO}; qpci.queryType = VK_QUERY_TYPE_OCCLUSION; qpci.queryCount = 1;
    VkQueryPool qpool; CK(vkCreateQueryPool(dev, &qpci, nullptr, &qpool));
    for (int f = 0; f < frames; f++) {
        uint32_t idx; CK(vkAcquireNextImageKHR(dev, sc, UINT64_MAX, acq, VK_NULL_HANDLE, &idx));
        std::function<void()> record = [&]() {
        vkResetCommandBuffer(cmd, 0);
        VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO}; vkBeginCommandBuffer(cmd, &bi);
        if (query) vkCmdResetQueryPool(cmd, qpool, 0, 1);
        // shadow-map decoy: lots of passes, a few draws, wrong shape
        if (!rp) {
            barrier(shadow.img, VK_IMAGE_ASPECT_DEPTH_BIT, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
            for (int d = 0; d < 3; d++) {
                VkRenderingAttachmentInfo da{VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO}; da.imageView = shadow.view; da.imageLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
                da.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; da.storeOp = VK_ATTACHMENT_STORE_OP_STORE; da.clearValue.depthStencil = {0.9f, 0};
                VkRenderingInfo ri{VK_STRUCTURE_TYPE_RENDERING_INFO}; ri.renderArea = {{0, 0}, {512, 512}}; ri.layerCount = 1; ri.pDepthAttachment = &da;
                pBeginRendering(cmd, &ri); pEndRendering(cmd);
            }
        }
        VkClearValue cvs[2]{}; cvs[0].color = {{0, 0, 1, 1}}; cvs[1].depthStencil = {1.0f, 0};
        // ---- scene
        if (rp) {
            VkRenderPassBeginInfo rbi{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO}; rbi.renderPass = sceneRP; rbi.framebuffer = fbs[idx]; rbi.renderArea = {{0, 0}, {W, H}}; rbi.clearValueCount = 2; rbi.pClearValues = cvs;
            if (rp2) { VkSubpassBeginInfo sbi{VK_STRUCTURE_TYPE_SUBPASS_BEGIN_INFO}; sbi.contents = VK_SUBPASS_CONTENTS_INLINE; vkCmdBeginRenderPass2(cmd, &rbi, &sbi); }
            else vkCmdBeginRenderPass(cmd, &rbi, VK_SUBPASS_CONTENTS_INLINE);
        } else {
            barrier(scImgs[idx], VK_IMAGE_ASPECT_COLOR_BIT, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            barrier(depth.img, daspect, noclear && f > 0 ? dlayout : VK_IMAGE_LAYOUT_UNDEFINED, dlayout);
            if (msaa) barrier(mscolor.img, VK_IMAGE_ASPECT_COLOR_BIT, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        }
        VkRenderingAttachmentInfo cat{VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO}; cat.imageView = scViews[idx]; cat.imageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        cat.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; cat.storeOp = VK_ATTACHMENT_STORE_OP_STORE; cat.clearValue = cvs[0];
        VkRenderingAttachmentInfo dat = cat; dat.imageView = depth.view; dat.imageLayout = dlayout; dat.clearValue = cvs[1];
        if (msaa) {
            cat.imageView = mscolor.view; cat.resolveMode = VK_RESOLVE_MODE_AVERAGE_BIT;
            cat.resolveImageView = scViews[idx]; cat.resolveImageLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        }
        VkRenderingInfo ri{VK_STRUCTURE_TYPE_RENDERING_INFO}; ri.renderArea = {{0, 0}, {W, H}}; ri.layerCount = 1; ri.colorAttachmentCount = 1; ri.pColorAttachments = &cat; ri.pDepthAttachment = &dat;
        if (stencil) ri.pStencilAttachment = &dat;
        if (noclear && f > 0) dat.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
        const bool last = !noclear || f == frames - 1;
        const float zl = last ? 0.25f : 0.5f, zr = last ? 0.75f : 0.5f;
        const bool tiler = sec && !rp;
        if (tiler) {
            pBeginRendering(cmd, &ri); pEndRendering(cmd); // the clear, in a pass of its own (no draws)
            VkCommandBufferInheritanceRenderingInfo iri{VK_STRUCTURE_TYPE_COMMAND_BUFFER_INHERITANCE_RENDERING_INFO};
            iri.colorAttachmentCount = 1; iri.pColorAttachmentFormats = &swci.imageFormat; iri.depthAttachmentFormat = dfmt;
            iri.stencilAttachmentFormat = stencil ? dfmt : VK_FORMAT_UNDEFINED; iri.rasterizationSamples = samples;
            VkCommandBufferInheritanceInfo ii{VK_STRUCTURE_TYPE_COMMAND_BUFFER_INHERITANCE_INFO}; ii.pNext = &iri;
            VkCommandBufferBeginInfo sbi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO}; sbi.flags = VK_COMMAND_BUFFER_USAGE_RENDER_PASS_CONTINUE_BIT; sbi.pInheritanceInfo = &ii;
            VkCommandBuffer prim = cmd; cmd = scmd;
            vkResetCommandBuffer(scmd, 0); vkBeginCommandBuffer(scmd, &sbi);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
            drawAt(zl, left, 500);
            if (interleave) {
                VkCommandBufferBeginInfo ibi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO}; ibi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
                vkResetCommandBuffer(icmd, 0); vkBeginCommandBuffer(icmd, &ibi); vkEndCommandBuffer(icmd);
            }
            drawAt(zr, right, 500);
            vkEndCommandBuffer(scmd); cmd = prim;
            cat.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD; dat.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
            ri.flags = VK_RENDERING_CONTENTS_SECONDARY_COMMAND_BUFFERS_BIT;
            pBeginRendering(cmd, &ri);
            vkCmdExecuteCommands(cmd, 1, &scmd);
            pEndRendering(cmd);
            ri.flags = 0;
            pBeginRendering(cmd, &ri); // the rest of the frame (HUD etc.), as before
        } else if (!rp) pBeginRendering(cmd, &ri);
        if (query) vkCmdBeginQuery(cmd, qpool, 0, 0); // inside the pass, as DXVK does
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
        if (!tiler) {
            drawAt(zl, left, 500);   // the scene: lots of geometry
            drawAt(zr, right, 500);
        }
        // ---- clear the depth, then the HUD
        if (mode == "rpmid" || mode == "rp2mid") {
            VkClearAttachment ca{}; ca.aspectMask = VK_IMAGE_ASPECT_DEPTH_BIT; ca.clearValue.depthStencil = {1.0f, 0};
            VkClearRect all{{{0, 0}, {W, H}}, 0, 1};
            vkCmdClearAttachments(cmd, 1, &ca, 1, &all);
            drawAt(0.5f, hud, 1);
            if (query) vkCmdEndQuery(cmd, qpool, 0);
            if (rp2) { VkSubpassEndInfo sei{VK_STRUCTURE_TYPE_SUBPASS_END_INFO}; vkCmdEndRenderPass2(cmd, &sei); }
            else vkCmdEndRenderPass(cmd);
        } else if (mode == "mid") {
            VkClearAttachment ca{}; ca.aspectMask = VK_IMAGE_ASPECT_DEPTH_BIT; ca.clearValue.depthStencil = {1.0f, 0};
            VkClearRect all{{{0, 0}, {W, H}}, 0, 1};
            vkCmdClearAttachments(cmd, 1, &ca, 1, &all);
            drawAt(0.5f, hud, 1);
            if (query) vkCmdEndQuery(cmd, qpool, 0);
            pEndRendering(cmd);
        } else if (mode == "none") {
            if (query) vkCmdEndQuery(cmd, qpool, 0);
            pEndRendering(cmd);
        } else if (mode == "rp" || mode == "rpundef") {
            if (query) vkCmdEndQuery(cmd, qpool, 0);
            vkCmdEndRenderPass(cmd);
            VkRenderPassBeginInfo rbi{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO}; rbi.renderPass = hudRP; rbi.framebuffer = fbs[idx]; rbi.renderArea = {{0, 0}, {W, H}}; rbi.clearValueCount = 2; rbi.pClearValues = cvs;
            vkCmdBeginRenderPass(cmd, &rbi, VK_SUBPASS_CONTENTS_INLINE);
            drawAt(0.5f, hud, 1);
            vkCmdEndRenderPass(cmd);
        } else {
            if (query) vkCmdEndQuery(cmd, qpool, 0);
            pEndRendering(cmd);
            if (mode == "img") {
                barrier(depth.img, daspect, dlayout, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
                VkClearDepthStencilValue cv{1.0f, 0}; VkImageSubresourceRange r{daspect, 0, 1, 0, 1};
                vkCmdClearDepthStencilImage(cmd, depth.img, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &cv, 1, &r);
                barrier(depth.img, daspect, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, dlayout);
            }
            VkMemoryBarrier mb{VK_STRUCTURE_TYPE_MEMORY_BARRIER}; mb.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT; mb.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &mb, 0, nullptr, 0, nullptr);
            cat.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD;
            dat.loadOp = mode == "pass" ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD;
            dat.storeOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
            pBeginRendering(cmd, &ri);
            drawAt(0.5f, hud, 1);
            pEndRendering(cmd);
        }
        if (!rp) barrier(scImgs[idx], VK_IMAGE_ASPECT_COLOR_BIT, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
        vkEndCommandBuffer(cmd);
        };
        if (mt) { std::thread t(record); t.join(); } else record();
        VkPipelineStageFlags ws2[2] = {VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT};
        VkSemaphore waits[2] = {acq, timeline};
        uint64_t waitValues[2] = {0, (uint64_t) f + 1};
        VkTimelineSemaphoreSubmitInfo tssi{VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO}; tssi.waitSemaphoreValueCount = 2; tssi.pWaitSemaphoreValues = waitValues;
        VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO}; si.waitSemaphoreCount = lazy ? 2 : 1; si.pWaitSemaphores = waits; si.pWaitDstStageMask = ws2;
        if (lazy) si.pNext = &tssi;
        si.commandBufferCount = 1; si.pCommandBuffers = &cmd; si.signalSemaphoreCount = 1; si.pSignalSemaphores = &done;
        CK(vkQueueSubmit(q, 1, &si, fence));
        VkPresentInfoKHR pi{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR}; pi.waitSemaphoreCount = 1; pi.pWaitSemaphores = &done; pi.swapchainCount = 1; pi.pSwapchains = &sc; pi.pImageIndices = &idx;
        std::thread compositor;
        if (lazy) compositor = std::thread([&, f]() {
            usleep(f == 0 ? 3000000 : 50000); // the first present is where the layer first picks depth
            VkSemaphoreSignalInfo ssi{VK_STRUCTURE_TYPE_SEMAPHORE_SIGNAL_INFO}; ssi.semaphore = timeline; ssi.value = f + 1; vkSignalSemaphore(dev, &ssi); });
        CK(vkQueuePresentKHR(q, &pi));
        if (lazy) compositor.join();
        vkWaitForFences(dev, 1, &fence, VK_TRUE, UINT64_MAX); vkResetFences(dev, 1, &fence);
        vkQueueWaitIdle(q);
    }
    vkDeviceWaitIdle(dev); XSync(dpy, False);
    usleep(300000); // the swapchain's own thread may not have shown the last frame yet
    XImage* xi = XGetImage(dpy, win, 0, 0, W, H, AllPlanes, ZPixmap);
    auto px = [&](int x, int y) { unsigned long p = XGetPixel(xi, x, y); return (int) ((p >> 16) & 255); };
    int l = px(W / 4, H / 2), r = px(3 * W / 4, H / 2);
    printf("RESULT mode=%s fmt=%s left=%d right=%d %s\n", mode.c_str(), fmtName.c_str(), l, r,
           (l > 50 && l < 80 && r > 175 && r < 205) ? "SCENE-DEPTH" : (l == 255 && r == 255) ? "CLEARED" : "OTHER");
    vkDestroyImageView(dev, depth.view, nullptr); vkDestroyImage(dev, depth.img, nullptr);
    vkDestroySwapchainKHR(dev, sc, nullptr); vkDestroyDevice(dev, nullptr); vkDestroyInstance(inst, nullptr);
    return 0;
}
