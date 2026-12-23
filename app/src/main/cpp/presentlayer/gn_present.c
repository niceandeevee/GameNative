// GameNative's present layer, loaded into X11 sessions that use the Vulkan display renderer.
//
// 1. As a Vulkan layer it offers DXVK and vkd3d R8G8B8A8 surfaces in place of B8G8R8A8: SurfaceFlinger takes
//    only the RGBA layout on some devices, and the renderer can put just those buffers on screen without
//    drawing them again. Other engines keep the driver's own list (wined3d needs B8G8R8A8), and so does every
//    game when the driver is a wrapper that can't make RGBA swapchains: those end the process when asked for one.
// 2. The same games get enough swapchain images: one on screen, one waiting for the next refresh and three
//    for the frames DXVK keeps in flight, so holding a displayed image back never stalls the game.
// 3. As a preloaded library it marks those images as usable by the display hardware. The renderer takes the mark
//    as the promise of point 2: with fewer images a game would wait for the one on screen, which only leaves
//    the screen when the next one arrives.

#include <android/hardware_buffer.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>
#include <vulkan/vk_layer.h>

#define EXPORT __attribute__((visibility("default")))
#define MAX_OBJECTS 16
#define MIN_IMAGES 5u

typedef struct {
    void* key;
    VkInstance handle;
    int rgba;
    PFN_vkGetInstanceProcAddr gipa;
    PFN_vkDestroyInstance DestroyInstance;
    PFN_vkGetPhysicalDeviceSurfaceFormatsKHR SurfaceFormats;
    PFN_vkGetPhysicalDeviceSurfaceFormats2KHR SurfaceFormats2;
} Instance;

typedef struct {
    void* key;
    int rgba;
    PFN_vkGetDeviceProcAddr gdpa;
    PFN_vkDestroyDevice DestroyDevice;
    PFN_vkCreateSwapchainKHR CreateSwapchain;
} Device;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static Instance instances[MAX_OBJECTS];
static Device devices[MAX_OBJECTS];
// Set while this thread is in the driver creating a swapchain the display may show; it allocates the images there.
static __thread int creatingShown;

// Every dispatchable handle starts with its loader dispatch pointer, shared by an instance and its children.
static void* keyOf(const void* handle) { return *(void* const*)handle; }

static int findInstance(const void* handle, Instance* out) {
    int found = 0;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < MAX_OBJECTS && !found; i++)
        if (instances[i].key == keyOf(handle)) { *out = instances[i]; found = 1; }
    pthread_mutex_unlock(&lock);
    return found;
}

static int findDevice(const void* handle, Device* out) {
    int found = 0;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < MAX_OBJECTS && !found; i++)
        if (devices[i].key == keyOf(handle)) { *out = devices[i]; found = 1; }
    pthread_mutex_unlock(&lock);
    return found;
}

static int isDxTranslator(const VkApplicationInfo* app) {
    const char* engine = app ? app->pEngineName : NULL;
    return engine && (strcmp(engine, "DXVK") == 0 || strncmp(engine, "vkd3d", 5) == 0);
}

// Only the app's own wrapper build (tools/wrapper) takes RGBA swapchains, and it says so with this symbol. The loader
// has the driver open by the time an instance exists.
static int driverTakesRgba(void) {
    void* driver = dlopen("libvulkan_wrapper.so", RTLD_NOW | RTLD_NOLOAD);
    if (!driver) return 0;
    const int* takes = (const int*)dlsym(driver, "gn_wrapper_rgba_swapchain");
    const int result = takes && *takes;
    dlclose(driver);
    return result;
}

static VkFormat toRgba(VkFormat format) {
    if (format == VK_FORMAT_B8G8R8A8_UNORM) return VK_FORMAT_R8G8B8A8_UNORM;
    if (format == VK_FORMAT_B8G8R8A8_SRGB) return VK_FORMAT_R8G8B8A8_SRGB;
    return format;
}

// Rewrites the list in place; two entries that become equal are kept once.
static uint32_t rewriteFormats(VkSurfaceFormatKHR* list, uint32_t count) {
    uint32_t kept = 0;
    for (uint32_t i = 0; i < count; i++) {
        VkSurfaceFormatKHR f = list[i];
        f.format = toRgba(f.format);
        uint32_t j = 0;
        while (j < kept && (list[j].format != f.format || list[j].colorSpace != f.colorSpace)) j++;
        if (j == kept) list[kept++] = f;
    }
    return kept;
}

static VKAPI_ATTR VkResult VKAPI_CALL layerSurfaceFormats(VkPhysicalDevice device, VkSurfaceKHR surface,
                                                         uint32_t* count, VkSurfaceFormatKHR* formats) {
    Instance in;
    if (!findInstance(device, &in) || !in.SurfaceFormats) return VK_ERROR_INITIALIZATION_FAILED;
    if (!in.rgba) return in.SurfaceFormats(device, surface, count, formats);
    uint32_t n = 0;
    VkResult r = in.SurfaceFormats(device, surface, &n, NULL);
    if (r != VK_SUCCESS || n == 0) { *count = 0; return r; }
    VkSurfaceFormatKHR* list = calloc(n, sizeof(*list));
    if (!list) return VK_ERROR_OUT_OF_HOST_MEMORY;
    r = in.SurfaceFormats(device, surface, &n, list);
    if (r == VK_SUCCESS || r == VK_INCOMPLETE) {
        n = rewriteFormats(list, n);
        r = VK_SUCCESS;
        if (!formats) {
            *count = n;
        } else {
            if (*count < n) r = VK_INCOMPLETE; else *count = n;
            memcpy(formats, list, *count * sizeof(*list));
        }
    }
    free(list);
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL layerSurfaceFormats2(VkPhysicalDevice device,
                                                          const VkPhysicalDeviceSurfaceInfo2KHR* info,
                                                          uint32_t* count, VkSurfaceFormat2KHR* formats) {
    Instance in;
    if (!findInstance(device, &in) || !in.SurfaceFormats2) return VK_ERROR_INITIALIZATION_FAILED;
    if (!in.rgba) return in.SurfaceFormats2(device, info, count, formats);
    uint32_t n = 0;
    VkResult r = in.SurfaceFormats2(device, info, &n, NULL);
    if (r != VK_SUCCESS || n == 0) { *count = 0; return r; }
    VkSurfaceFormat2KHR* full = calloc(n, sizeof(*full));
    VkSurfaceFormatKHR* list = calloc(n, sizeof(*list));
    if (!full || !list) { free(full); free(list); return VK_ERROR_OUT_OF_HOST_MEMORY; }
    for (uint32_t i = 0; i < n; i++) full[i].sType = VK_STRUCTURE_TYPE_SURFACE_FORMAT_2_KHR;
    r = in.SurfaceFormats2(device, info, &n, full);
    if (r == VK_SUCCESS || r == VK_INCOMPLETE) {
        for (uint32_t i = 0; i < n; i++) list[i] = full[i].surfaceFormat;
        n = rewriteFormats(list, n);
        r = VK_SUCCESS;
        if (!formats) {
            *count = n;
        } else {
            if (*count < n) r = VK_INCOMPLETE; else *count = n;
            for (uint32_t i = 0; i < *count; i++) formats[i].surfaceFormat = list[i];
        }
    }
    free(full);
    free(list);
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL layerCreateSwapchain(VkDevice device, const VkSwapchainCreateInfoKHR* info,
                                                          const VkAllocationCallbacks* alloc, VkSwapchainKHR* out) {
    Device d;
    if (!findDevice(device, &d) || !d.CreateSwapchain) return VK_ERROR_INITIALIZATION_FAILED;
    const int rgba = info->imageFormat == VK_FORMAT_R8G8B8A8_UNORM || info->imageFormat == VK_FORMAT_R8G8B8A8_SRGB;
    if (!d.rgba || !rgba) return d.CreateSwapchain(device, info, alloc, out);
    // The driver makes as many as it is asked for; the maximum it reports is a setting ("immediate" makes it 1).
    VkSwapchainCreateInfoKHR ci = *info;
    if (ci.minImageCount < MIN_IMAGES) ci.minImageCount = MIN_IMAGES;
    creatingShown = 1;
    VkResult r = d.CreateSwapchain(device, &ci, alloc, out);
    creatingShown = 0;
    return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL layerCreateInstance(const VkInstanceCreateInfo* info,
                                                         const VkAllocationCallbacks* alloc, VkInstance* out) {
    VkLayerInstanceCreateInfo* chain = (VkLayerInstanceCreateInfo*)info->pNext;
    while (chain && !(chain->sType == VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO && chain->function == VK_LAYER_LINK_INFO))
        chain = (VkLayerInstanceCreateInfo*)chain->pNext;
    if (!chain) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkGetInstanceProcAddr gipa = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;
    PFN_vkCreateInstance create = (PFN_vkCreateInstance)gipa(VK_NULL_HANDLE, "vkCreateInstance");
    if (!create) return VK_ERROR_INITIALIZATION_FAILED;
    VkResult r = create(info, alloc, out);
    if (r != VK_SUCCESS) return r;

    Instance in = {
        .key = keyOf(*out), .handle = *out, .rgba = isDxTranslator(info->pApplicationInfo) && driverTakesRgba(), .gipa = gipa,
        .DestroyInstance = (PFN_vkDestroyInstance)gipa(*out, "vkDestroyInstance"),
        .SurfaceFormats = (PFN_vkGetPhysicalDeviceSurfaceFormatsKHR)gipa(*out, "vkGetPhysicalDeviceSurfaceFormatsKHR"),
        .SurfaceFormats2 = (PFN_vkGetPhysicalDeviceSurfaceFormats2KHR)gipa(*out, "vkGetPhysicalDeviceSurfaceFormats2KHR"),
    };
    int stored = 0;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < MAX_OBJECTS && !stored; i++)
        if (!instances[i].key) { instances[i] = in; stored = 1; }
    pthread_mutex_unlock(&lock);
    if (!stored) {
        in.DestroyInstance(*out, alloc);
        *out = VK_NULL_HANDLE;
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    return VK_SUCCESS;
}

static VKAPI_ATTR void VKAPI_CALL layerDestroyInstance(VkInstance instance, const VkAllocationCallbacks* alloc) {
    if (!instance) return;
    PFN_vkDestroyInstance destroy = NULL;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < MAX_OBJECTS; i++)
        if (instances[i].key == keyOf(instance)) {
            destroy = instances[i].DestroyInstance;
            memset(&instances[i], 0, sizeof(instances[i]));
            break;
        }
    pthread_mutex_unlock(&lock);
    if (destroy) destroy(instance, alloc);
}

static VKAPI_ATTR VkResult VKAPI_CALL layerCreateDevice(VkPhysicalDevice physical, const VkDeviceCreateInfo* info,
                                                       const VkAllocationCallbacks* alloc, VkDevice* out) {
    Instance in;
    if (!findInstance(physical, &in)) return VK_ERROR_INITIALIZATION_FAILED;
    VkLayerDeviceCreateInfo* chain = (VkLayerDeviceCreateInfo*)info->pNext;
    while (chain && !(chain->sType == VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO && chain->function == VK_LAYER_LINK_INFO))
        chain = (VkLayerDeviceCreateInfo*)chain->pNext;
    if (!chain) return VK_ERROR_INITIALIZATION_FAILED;
    PFN_vkGetInstanceProcAddr gipa = chain->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr gdpa = chain->u.pLayerInfo->pfnNextGetDeviceProcAddr;
    chain->u.pLayerInfo = chain->u.pLayerInfo->pNext;
    PFN_vkCreateDevice create = (PFN_vkCreateDevice)gipa(in.handle, "vkCreateDevice");
    if (!create) return VK_ERROR_INITIALIZATION_FAILED;
    VkResult r = create(physical, info, alloc, out);
    if (r != VK_SUCCESS) return r;

    Device d = {
        .key = keyOf(*out), .rgba = in.rgba, .gdpa = gdpa,
        .DestroyDevice = (PFN_vkDestroyDevice)gdpa(*out, "vkDestroyDevice"),
        .CreateSwapchain = (PFN_vkCreateSwapchainKHR)gdpa(*out, "vkCreateSwapchainKHR"),
    };
    int stored = 0;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < MAX_OBJECTS && !stored; i++)
        if (!devices[i].key) { devices[i] = d; stored = 1; }
    pthread_mutex_unlock(&lock);
    if (!stored) {
        d.DestroyDevice(*out, alloc);
        *out = VK_NULL_HANDLE;
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    return VK_SUCCESS;
}

static VKAPI_ATTR void VKAPI_CALL layerDestroyDevice(VkDevice device, const VkAllocationCallbacks* alloc) {
    if (!device) return;
    PFN_vkDestroyDevice destroy = NULL;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < MAX_OBJECTS; i++)
        if (devices[i].key == keyOf(device)) {
            destroy = devices[i].DestroyDevice;
            memset(&devices[i], 0, sizeof(devices[i]));
            break;
        }
    pthread_mutex_unlock(&lock);
    if (destroy) destroy(device, alloc);
}

EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL gnPresent_GetDeviceProcAddr(VkDevice device, const char* name);

#define HOOK(vk, fn) if (strcmp(name, vk) == 0) return (PFN_vkVoidFunction)(fn)

EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL gnPresent_GetInstanceProcAddr(VkInstance instance, const char* name) {
    HOOK("vkGetInstanceProcAddr", gnPresent_GetInstanceProcAddr);
    HOOK("vkGetDeviceProcAddr", gnPresent_GetDeviceProcAddr);
    HOOK("vkCreateInstance", layerCreateInstance);
    HOOK("vkDestroyInstance", layerDestroyInstance);
    HOOK("vkCreateDevice", layerCreateDevice);
    HOOK("vkDestroyDevice", layerDestroyDevice);
    Instance in;
    if (!instance || !findInstance(instance, &in)) return NULL;
    PFN_vkVoidFunction next = in.gipa(instance, name);
    if (!next) return NULL;
    HOOK("vkGetPhysicalDeviceSurfaceFormatsKHR", layerSurfaceFormats);
    HOOK("vkGetPhysicalDeviceSurfaceFormats2KHR", layerSurfaceFormats2);
    HOOK("vkCreateSwapchainKHR", layerCreateSwapchain);
    return next;
}

EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL gnPresent_GetDeviceProcAddr(VkDevice device, const char* name) {
    HOOK("vkGetDeviceProcAddr", gnPresent_GetDeviceProcAddr);
    HOOK("vkDestroyDevice", layerDestroyDevice);
    Device d;
    if (!device || !findDevice(device, &d)) return NULL;
    PFN_vkVoidFunction next = d.gdpa(device, name);
    if (!next) return NULL;
    HOOK("vkCreateSwapchainKHR", layerCreateSwapchain);
    return next;
}

// Preloaded, so the driver's swapchain allocations come through here. An image without this usage may be
// refused by the display hardware, and SurfaceFlinger would then draw it with the GPU: the copy again.
EXPORT int AHardwareBuffer_allocate(const AHardwareBuffer_Desc* desc, AHardwareBuffer** out) {
    static int (*real)(const AHardwareBuffer_Desc*, AHardwareBuffer**);
    int (*next)(const AHardwareBuffer_Desc*, AHardwareBuffer**) = __atomic_load_n(&real, __ATOMIC_ACQUIRE);
    if (!next) {
        void* lib = dlopen("libnativewindow.so", RTLD_NOW);
        if (!lib) lib = dlopen("libandroid.so", RTLD_NOW);
        if (lib) next = (int (*)(const AHardwareBuffer_Desc*, AHardwareBuffer**))dlsym(lib, "AHardwareBuffer_allocate");
        if (!next) return -38; // ENOSYS
        __atomic_store_n(&real, next, __ATOMIC_RELEASE);
    }
    if (creatingShown && desc && desc->format == AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM) {
        AHardwareBuffer_Desc shown = *desc;
        shown.usage |= AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;
        if (next(&shown, out) == 0) return 0;
    }
    return next(desc, out);
}
