// Direct display: a full-screen game's own buffer goes to SurfaceFlinger, without the compositor drawing it again.
//
// The X thread (presentWindowAHB) decides per frame, under renderMutex, and queues the newest buffer. The render
// thread owns the SurfaceControl layers and does everything else. The compositor's picture stays underneath, so
// anything it alone can show (another window, an effect, a colour change) only has to hide the game layer.
#include "VulkanRendererContext.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <dlfcn.h>
#include <poll.h>
#include <unistd.h>
#include <android/api-level.h>

#define DIRECT_LOG(...) __android_log_print(ANDROID_LOG_INFO, "Winlator_Direct", __VA_ARGS__)

static constexpr int     DIRECT_STREAK   = 10;            // eligible frames in a row before the layer is used
static constexpr int64_t DIRECT_HIDE_NS  = 35'000'000;    // time for the compositor's frame to reach the screen
static constexpr int64_t DIRECT_IDLE_NS  = 3'000'000'000; // without a compositor frame, before its images are freed
static constexpr int64_t DIRECT_STALE_NS = 1'000'000'000; // a replaced buffer is released well before this
static constexpr int8_t  TRANSPARENCY_OPAQUE = 2;

typedef void (*ReleaseFn)(void*, int);
typedef void (*CompleteFn)(void*, void*);

struct DirectApi {
    void* (*createFromWindow)(ANativeWindow*, const char*);
    void  (*release)(void*);
    void* (*txCreate)();
    void  (*txDelete)(void*);
    void  (*txApply)(void*);
    void  (*setBuffer)(void*, void*, AHardwareBuffer*, int);
    void  (*setBufferWithRelease)(void*, void*, AHardwareBuffer*, int, void*, ReleaseFn);
    void  (*setZOrder)(void*, void*, int32_t);
    void  (*setVisibility)(void*, void*, int8_t);
    void  (*setGeometry)(void*, void*, const ARect&, const ARect&, int32_t);
    void  (*setTransparency)(void*, void*, int8_t);
    void  (*setOnComplete)(void*, void*, CompleteFn);
    void  (*reparent)(void*, void*, void*);
    bool ok;
};

// Buffer releases are only reported per buffer from Android 16 on; without them the game would have to guess
// when it may draw into an image again, so older versions keep the compositor.
static const DirectApi& directApi() {
    static const DirectApi api = [] {
        DirectApi a{};
        if (android_get_device_api_level() < 36) return a;
        void* lib = dlopen("libandroid.so", RTLD_NOW);
        if (!lib) return a;
        bool ok = true;
        auto load = [&](auto& fn, const char* name) {
            fn = reinterpret_cast<std::remove_reference_t<decltype(fn)>>(dlsym(lib, name));
            ok = ok && fn != nullptr;
        };
        load(a.createFromWindow, "ASurfaceControl_createFromWindow");
        load(a.release, "ASurfaceControl_release");
        load(a.txCreate, "ASurfaceTransaction_create");
        load(a.txDelete, "ASurfaceTransaction_delete");
        load(a.txApply, "ASurfaceTransaction_apply");
        load(a.setBuffer, "ASurfaceTransaction_setBuffer");
        load(a.setBufferWithRelease, "ASurfaceTransaction_setBufferWithRelease");
        load(a.setZOrder, "ASurfaceTransaction_setZOrder");
        load(a.setVisibility, "ASurfaceTransaction_setVisibility");
        load(a.setGeometry, "ASurfaceTransaction_setGeometry");
        load(a.setTransparency, "ASurfaceTransaction_setBufferTransparency");
        load(a.setOnComplete, "ASurfaceTransaction_setOnComplete");
        load(a.reparent, "ASurfaceTransaction_reparent");
        a.ok = ok;
        return a;
    }();
    return api;
}

static int64_t nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}

static bool sameRect(const ARect& a, const ARect& b) {
    return a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom;
}

// ---- Buffers the display still holds ----

// Shared with SurfaceFlinger's callbacks, which can outlive the renderer.
class DirectTokens {
public:
    DirectTokens(JavaVM* vm, jobject renderer, jmethodID released) : vm(vm), renderer(renderer), released(released) {}
    ~DirectTokens() { if (JNIEnv* e = env()) e->DeleteGlobalRef(renderer); }

    void hold(int64_t token) {
        std::lock_guard<std::mutex> lk(m);
        held.push_back({token, nowNs()});
    }
    /** Lets the game reuse the buffer, once. */
    void release(int64_t token) {
        {
            std::lock_guard<std::mutex> lk(m);
            auto it = std::find_if(held.begin(), held.end(), [&](const Held& h) { return h.token == token; });
            if (it == held.end()) return;
            held.erase(it);
        }
        notify(token);
    }
    void notify(int64_t token) {
        JNIEnv* e = env();
        if (!e || token == 0) return;
        e->CallVoidMethod(renderer, released, (jlong)token);
        if (e->ExceptionCheck()) { e->ExceptionDescribe(); e->ExceptionClear(); }
    }
    std::vector<int64_t> all() {
        std::lock_guard<std::mutex> lk(m);
        std::vector<int64_t> tokens;
        for (const Held& h : held) tokens.push_back(h.token);
        return tokens;
    }
    size_t count() { std::lock_guard<std::mutex> lk(m); return held.size(); }
    /** Whether a buffer is still held long after a newer one replaced it. */
    bool stuck() {
        std::lock_guard<std::mutex> lk(m);
        return held.size() >= 2 && nowNs() - held[1].since > DIRECT_STALE_NS;
    }

private:
    struct Held { int64_t token, since; };
    struct Attached {
        JavaVM* vm = nullptr;
        ~Attached() { if (vm) vm->DetachCurrentThread(); }
    };
    JNIEnv* env() {
        JNIEnv* e = nullptr;
        if (vm->GetEnv(reinterpret_cast<void**>(&e), JNI_VERSION_1_6) == JNI_OK) return e;
        static thread_local Attached attached;
        if (vm->AttachCurrentThreadAsDaemon(&e, nullptr) != JNI_OK) return nullptr;
        attached.vm = vm;
        return e;
    }

    JavaVM* vm;
    jobject renderer;
    jmethodID released;
    std::mutex m;
    std::vector<Held> held;
};

struct ReleaseContext { std::shared_ptr<DirectTokens> tokens; int64_t token; };
struct HideContext { std::shared_ptr<DirectTokens> tokens; std::vector<int64_t> held; };

static void onBufferRelease(void* context, int fence) {
    std::unique_ptr<ReleaseContext> c(static_cast<ReleaseContext*>(context));
    if (fence >= 0) {
        pollfd p{fence, POLLIN, 0};
        poll(&p, 1, 500);
        close(fence);
    }
    c->tokens->release(c->token);
}

static void onHidden(void* context, void*) {
    std::unique_ptr<HideContext> c(static_cast<HideContext*>(context));
    for (int64_t token : c->held) c->tokens->release(token);
}

void VulkanRendererContext::initDirect(JavaVM* vm, jobject renderer, jmethodID released) {
    directTokens = std::make_shared<DirectTokens>(vm, renderer, released);
    if (!directApi().ok) DIRECT_LOG("off: needs Android 16");
    else if (!directMarkerSupported) DIRECT_LOG("off: the driver can't export a frame fence");
}

void VulkanRendererContext::setDirectAllowed(bool allowed) {
    directAllowed.store(allowed);
    if (!allowed) leaveDirect();
}

// ---- X thread: which path a frame takes ----

// The game's buffer may go to the display as it is only when the compositor would draw exactly that and nothing more.
bool VulkanRendererContext::directEligibleLocked(int64_t id) {
    if (!directAllowed.load() || directBroken.load() || !directTokens || !directMarkerSupported || !directApi().ok) return false;
    if (surfaceDetached.load() || framegenRequested || xrTargetActive.load()) return false;
    if (activeEffectId != 0 || activeEffectMask != 0 || filterMode != 0 || activeBrightness != 0.f
            || activeContrast != 0.f || std::fabs(activeGamma - 1.f) > 1e-3f) return false;
    const WinTex* game = nullptr;
    for (const RenderEntry& e : renderList) {
        auto it = texMap.find(e.id);
        if (it == texMap.end() || it->second.ds == VK_NULL_HANDLE) continue;
        const WinTex& w = it->second;
        if (e.x >= containerWidth || e.y >= containerHeight || e.x + w.w <= 0 || e.y + w.h <= 0) continue;
        if (e.id != id || game) return false;
        if (!w.isAHB || !w.displayable) return false;
        if (e.x > 0 || e.y > 0 || e.x + w.w < containerWidth || e.y + w.h < containerHeight) return false;
        game = &w;
        directX = e.x; directY = e.y; directW = w.w; directH = w.h;
    }
    return game != nullptr;
}

bool VulkanRendererContext::presentWindowAHB(int64_t id, AHardwareBuffer* ahb, int64_t token) {
    int64_t superseded = 0;
    bool direct = false;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        if (!setWindowAHBLocked(id, ahb)) return false;
        if (token != 0 && directEligibleLocked(id)) {
            direct = directActive.load() || ++directStreak >= DIRECT_STREAK;
        } else {
            directStreak = 0;
        }
        if (direct) {
            if (!directActive.load()) {
                directActive.store(true);
                directWindow = id;
                needsRender.store(true); // once more underneath, without the cursor
            }
            superseded = dropPendingLocked();
            AHardwareBuffer_acquire(ahb);
            directPending = {ahb, token};
            directQueued.store(true);
        } else {
            superseded = leaveDirectLocked();
            needsRender.store(true);
        }
    }
    wakeRenderThread();
    releaseDirect(superseded);
    return direct;
}

int64_t VulkanRendererContext::dropPendingLocked() {
    const int64_t token = directPending.token;
    if (directPending.ahb) AHardwareBuffer_release(directPending.ahb);
    directPending = {};
    directQueued.store(false);
    return token;
}

// Back to the compositor. The game layer stays up until the compositor's frame had time to appear.
int64_t VulkanRendererContext::leaveDirectLocked() {
    directStreak = 0;
    if (!directActive.load()) return 0;
    directActive.store(false);
    directWindow = 0;
    needsRender.store(true);
    return dropPendingLocked();
}

// A window drew something without presenting it: the compositor's business, if anyone can see it.
int64_t VulkanRendererContext::contentChangedLocked(int64_t id) {
    if (directActive.load()) {
        if (id != directWindow && directEligibleLocked(directWindow)) return 0;
        return leaveDirectLocked();
    }
    needsRender.store(true);
    return 0;
}

void VulkanRendererContext::leaveDirect() {
    int64_t superseded;
    { std::lock_guard<std::mutex> lk(renderMutex); superseded = leaveDirectLocked(); }
    wakeRenderThread();
    releaseDirect(superseded);
}

/** Lets the game have a buffer back that never reached the display; 0 is none. Not under renderMutex. */
void VulkanRendererContext::releaseDirect(int64_t token) {
    if (token != 0 && directTokens) directTokens->notify(token);
}

// ---- Render thread ----

// The game draws on its own GPU context and hands the buffer over without a fence. The compositor relied on the
// GPU running submissions in order; this keeps that rule for the display with a small command and its fence.
bool VulkanRendererContext::submitDirectMarker(int* fenceFd) {
    if (directMarkerCmd == VK_NULL_HANDLE) {
        VkCommandBufferAllocateInfo ai{}; ai.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
        ai.commandPool = cmdPool; ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY; ai.commandBufferCount = 1;
        if (vk_.AllocateCommandBuffers(device, &ai, &directMarkerCmd) != VK_SUCCESS) return false;
        VkCommandBufferBeginInfo bi{}; bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
        bi.flags = VK_COMMAND_BUFFER_USAGE_SIMULTANEOUS_USE_BIT;
        VkMemoryBarrier mb{}; mb.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER;
        mb.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT; mb.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT;
        if (vk_.BeginCommandBuffer(directMarkerCmd, &bi) != VK_SUCCESS) return false;
        vk_.CmdPipelineBarrier(directMarkerCmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
            0, 1, &mb, 0, nullptr, 0, nullptr);
        if (vk_.EndCommandBuffer(directMarkerCmd) != VK_SUCCESS) return false;
        VkExportSemaphoreCreateInfo ei{}; ei.sType = VK_STRUCTURE_TYPE_EXPORT_SEMAPHORE_CREATE_INFO;
        ei.handleTypes = VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_SYNC_FD_BIT;
        VkSemaphoreCreateInfo si{}; si.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO; si.pNext = &ei;
        if (vk_.CreateSemaphore(device, &si, nullptr, &directMarkerSem) != VK_SUCCESS) return false;
    }
    if (directMarkerSem == VK_NULL_HANDLE) return false;
    VkSubmitInfo si{}; si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.commandBufferCount = 1; si.pCommandBuffers = &directMarkerCmd;
    si.signalSemaphoreCount = 1; si.pSignalSemaphores = &directMarkerSem;
    if (vk_.QueueSubmit(graphicsQueue, 1, &si, VK_NULL_HANDLE) != VK_SUCCESS) return false;
    // Exporting a sync fd also unsignals the semaphore, so the next frame can use it again.
    VkSemaphoreGetFdInfoKHR gi{}; gi.sType = VK_STRUCTURE_TYPE_SEMAPHORE_GET_FD_INFO_KHR;
    gi.semaphore = directMarkerSem; gi.handleType = VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_SYNC_FD_BIT;
    return vk_.GetSemaphoreFdKHR(device, &gi, fenceFd) == VK_SUCCESS;
}

bool VulkanRendererContext::ensureDirectLayers() {
    if (directGameSC) return true;
    const DirectApi& api = directApi();
    if (!window) return false;
    directGameSC   = api.createFromWindow(window, "gn_direct_game");
    directCursorSC = api.createFromWindow(window, "gn_direct_cursor");
    if (!directGameSC || !directCursorSC) {
        if (directGameSC)   api.release(directGameSC);
        if (directCursorSC) api.release(directCursorSC);
        directGameSC = directCursorSC = nullptr;
        return false;
    }
    void* t = api.txCreate();
    api.setZOrder(t, directGameSC, 1);
    api.setZOrder(t, directCursorSC, 2);
    api.setVisibility(t, directGameSC, 0);
    api.setVisibility(t, directCursorSC, 0);
    // Games leave anything in the alpha channel; the compositor ignores it too.
    api.setTransparency(t, directGameSC, TRANSPARENCY_OPAQUE);
    api.txApply(t);
    api.txDelete(t);
    directSrc = directDst = directCursorDst = {};
    directCursorSerial = 0;
    directCursorShown = false;
    return true;
}

// Where the compositor would draw this rectangle, cut to the surface.
bool VulkanRendererContext::directRect(const DirectScene& s, float x, float y, float w, float h, ARect* src, ARect* dst) const {
    const float outW = (float)swapchainExt.width, outH = (float)swapchainExt.height;
    if (outW < 1.f || outH < 1.f || containerWidth <= 0 || containerHeight <= 0 || w <= 0.f || h <= 0.f) return false;
    const float left = (s.ox + x * s.sx) / (float)containerWidth * outW;
    const float top  = (s.oy + y * s.sy) / (float)containerHeight * outH;
    const float width  = w * s.sx / (float)containerWidth * outW;
    const float height = h * s.sy / (float)containerHeight * outH;
    if (width < 1.f || height < 1.f) return false;
    const float l = std::max(left, 0.f), t = std::max(top, 0.f);
    const float r = std::min(left + width, outW), b = std::min(top + height, outH);
    if (r - l < 1.f || b - t < 1.f) return false;
    *dst = {(int32_t)std::lround(l), (int32_t)std::lround(t), (int32_t)std::lround(r), (int32_t)std::lround(b)};
    *src = {(int32_t)std::lround((l - left) / width * w), (int32_t)std::lround((t - top) / height * h),
            (int32_t)std::lround((r - left) / width * w), (int32_t)std::lround((b - top) / height * h)};
    return src->right > src->left && src->bottom > src->top && dst->right > dst->left && dst->bottom > dst->top;
}

VulkanRendererContext::DirectScene VulkanRendererContext::directSceneLocked() const {
    DirectScene s{};
    s.ox = sceneOffsetX; s.oy = sceneOffsetY; s.sx = sceneScaleX; s.sy = sceneScaleY;
    s.x = directX; s.y = directY; s.w = directW; s.h = directH;
    return s;
}

// The cursor image on its own layer. The compositor blends it with straight alpha; SurfaceFlinger expects the
// colours already multiplied, in RGBA order.
bool VulkanRendererContext::stageDirectCursor(void* t, const DirectScene& s) {
    const DirectApi& api = directApi();
    AHardwareBuffer* image = nullptr;
    int w, h, x, y;
    bool visible;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        w = cursorTexW; h = cursorTexH;
        visible = cursorVisible.load() && w > 0 && h > 0 && cursorPixels.size() >= (size_t)w * h;
        x = std::max(0, pointerX.load() - cursorHotX);
        y = std::max(0, pointerY.load() - cursorHotY);
        if (visible && directCursorSerial != cursorSerial) {
            AHardwareBuffer_Desc d{};
            d.width = (uint32_t)w; d.height = (uint32_t)h; d.layers = 1;
            d.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
            d.usage = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE
                    | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;
            void* mapped = nullptr;
            if (AHardwareBuffer_allocate(&d, &image) == 0
                    && AHardwareBuffer_lock(image, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, &mapped) == 0) {
                AHardwareBuffer_describe(image, &d);
                for (int row = 0; row < h; row++) {
                    const uint32_t* in = cursorPixels.data() + (size_t)row * w;
                    uint32_t* out = static_cast<uint32_t*>(mapped) + (size_t)row * d.stride;
                    for (int col = 0; col < w; col++) {
                        const uint32_t p = in[col], a = p >> 24;
                        const uint32_t r = ((p >> 16) & 255) * a / 255, g = ((p >> 8) & 255) * a / 255, b = (p & 255) * a / 255;
                        out[col] = a << 24 | b << 16 | g << 8 | r;
                    }
                }
                AHardwareBuffer_unlock(image, nullptr);
                directCursorSerial = cursorSerial;
            } else {
                if (image) AHardwareBuffer_release(image);
                image = nullptr;
                visible = false;
            }
        }
    }
    bool changed = false;
    ARect src{}, dst{};
    if (visible) visible = directRect(s, (float)x, (float)y, (float)w, (float)h, &src, &dst);
    if (image) {
        api.setBuffer(t, directCursorSC, image, -1);
        AHardwareBuffer_release(image);
        directCursorDst = {};
        changed = true;
    }
    if (visible && !sameRect(dst, directCursorDst)) {
        api.setGeometry(t, directCursorSC, src, dst, 0);
        directCursorDst = dst;
        changed = true;
    }
    if (visible != directCursorShown) {
        api.setVisibility(t, directCursorSC, visible ? 1 : 0);
        directCursorShown = visible;
        changed = true;
    }
    return changed;
}

bool VulkanRendererContext::presentDirect() {
    DirectFrame frame;
    DirectScene scene;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        frame = directPending;
        directPending = {};
        directQueued.store(false);
        scene = directSceneLocked();
    }
    if (!frame.ahb) return true;
    const DirectApi& api = directApi();
    ARect src{}, dst{};
    int fence = -1;
    if (!directRect(scene, (float)scene.x, (float)scene.y, (float)scene.w, (float)scene.h, &src, &dst)
            || !ensureDirectLayers() || !submitDirectMarker(&fence)) {
        AHardwareBuffer_release(frame.ahb);
        directTokens->notify(frame.token);
        return false;
    }
    directTokens->hold(frame.token);
    void* t = api.txCreate();
    api.setBufferWithRelease(t, directGameSC, frame.ahb, fence, new ReleaseContext{directTokens, frame.token}, onBufferRelease);
    if (!sameRect(src, directSrc) || !sameRect(dst, directDst)) {
        api.setGeometry(t, directGameSC, src, dst, 0);
        directSrc = src; directDst = dst;
    }
    if (!directShown) api.setVisibility(t, directGameSC, 1);
    stageDirectCursor(t, scene);
    api.txApply(t);
    api.txDelete(t);
    AHardwareBuffer_release(frame.ahb);
    directHideAt = 0;
    if (!directShown) {
        directShown = true;
        if (directLogs++ < 8) DIRECT_LOG("on: %dx%d shown at %dx%d", scene.w, scene.h, dst.right - dst.left, dst.bottom - dst.top);
    }
    return true;
}

// The cursor moved or the picture was moved or scaled while the game shows the same frame.
void VulkanRendererContext::updateDirectLayers() {
    const DirectApi& api = directApi();
    DirectScene scene;
    { std::lock_guard<std::mutex> lk(renderMutex); scene = directSceneLocked(); }
    void* t = api.txCreate();
    ARect src{}, dst{};
    bool changed = false;
    if (directRect(scene, (float)scene.x, (float)scene.y, (float)scene.w, (float)scene.h, &src, &dst)
            && (!sameRect(src, directSrc) || !sameRect(dst, directDst))) {
        api.setGeometry(t, directGameSC, src, dst, 0);
        directSrc = src; directDst = dst;
        changed = true;
    }
    changed |= stageDirectCursor(t, scene);
    if (changed) api.txApply(t);
    api.txDelete(t);
}

void VulkanRendererContext::hideDirectLayers() {
    const DirectApi& api = directApi();
    void* t = api.txCreate();
    api.setVisibility(t, directGameSC, 0);
    api.setVisibility(t, directCursorSC, 0);
    // The hidden layer keeps its last buffer; the game gets it back once the layer is off the screen.
    api.setOnComplete(t, new HideContext{directTokens, directTokens->all()}, onHidden);
    api.txApply(t);
    api.txDelete(t);
    directShown = directCursorShown = false;
    directHideAt = 0;
    if (directLogs < 8) DIRECT_LOG("off: the compositor draws again");
}

/** One turn of the render loop for the direct layers. Returns true when the compositor has nothing to draw. */
bool VulkanRendererContext::stepDirect() {
    if (!directQueued.load() && !directShown) return false;
    std::shared_lock<std::shared_mutex> frameLock(frameMutex);
    if (surfaceDetached.load(std::memory_order_acquire)) return false;
    bool failed = false;
    if (directQueued.load()) failed = !presentDirect();
    else if (directActive.load() && directShown) updateDirectLayers();
    if (directActive.load() && directTokens->stuck()) {
        DIRECT_LOG("off for this session: the display kept a replaced buffer");
        failed = true;
    }
    if (failed) {
        directBroken.store(true);
        DIRECT_LOG("off for this session");
        frameLock.unlock();
        leaveDirect();
        return false;
    }
    if (directActive.load()) {
        cursorMoved.store(false);
        return directShown && !needsRender.load() && !fbResized.load();
    }
    if (directShown && directHideAt != 0 && nowNs() >= directHideAt) hideDirectLayers();
    return !needsRender.load() && !fbResized.load() && !cursorMoved.load();
}

/** After a compositor frame: the game layer may go once that frame is on screen. */
void VulkanRendererContext::afterCompositorFrame() {
    directIdleSince = 0;
    if (directShown && !directActive.load() && directHideAt == 0) directHideAt = nowNs() + DIRECT_HIDE_NS;
}

/**
 * While the display shows the game's own buffers the compositor draws nothing, but its swapchain kept five or six
 * screen-sized images. The last picture it presented stays with the display underneath.
 */
void VulkanRendererContext::releaseIdleSwapchain() {
    if (!directActive.load() || !directShown || swapchain == VK_NULL_HANDLE) {
        directIdleSince = 0;
        return;
    }
    const int64_t now = nowNs();
    if (directIdleSince == 0) directIdleSince = now;
    if (now - directIdleSince < DIRECT_IDLE_NS) return;
    directIdleSince = 0;
    // detachSurface() raises the flag, then waits for this lock before it takes the swapchain apart
    std::shared_lock<std::shared_mutex> frameLock(frameMutex);
    if (surfaceDetached.load() || fbResized.load()) return;
    for (auto& f : inFlightFences)
        if (f != VK_NULL_HANDLE) vk_.WaitForFences(device, 1, &f, VK_TRUE, UINT64_MAX);
    DIRECT_LOG("freeing the compositor's %zu images", swapchainImages.size());
    cleanupSwapchain();
    swapchainImages.clear();
    imgInFlight.clear();
    swapchainReleased = true;
}

/** The compositor draws again. The game's layer stays up until its frame is on screen. */
void VulkanRendererContext::restoreSwapchain() {
    if (!swapchainReleased) return;
    std::shared_lock<std::shared_mutex> frameLock(frameMutex);
    if (surfaceDetached.load()) return;
    swapchainReleased = false;
    if (swapchain != VK_NULL_HANDLE || fbResized.load()) return; // made already, or by renderFrame() in the new size
    try {
        createSwapchain();
        createFramebuffers();
        createCmdBufs();
        imgInFlight.assign(swapchainImages.size(), VK_NULL_HANDLE);
    } catch (...) {
        fbResized.store(true); // tried again there
    }
}

/** When the render loop has to look again without being woken, or 0. */
int64_t VulkanRendererContext::directDeadline() {
    if (!directShown) return 0;
    if (!directActive.load()) return directHideAt;
    return directTokens->count() >= 2 ? nowNs() + DIRECT_STALE_NS / 2 : 0;
}

// The surface is going away (frameMutex held exclusively, or the render thread is gone).
void VulkanRendererContext::destroyDirect() {
    int64_t superseded;
    { std::lock_guard<std::mutex> lk(renderMutex); superseded = leaveDirectLocked(); }
    if (directGameSC) {
        const DirectApi& api = directApi();
        void* t = api.txCreate();
        for (void* sc : {directGameSC, directCursorSC}) {
            api.setVisibility(t, sc, 0);
            api.reparent(t, sc, nullptr);
        }
        api.txApply(t);
        api.txDelete(t);
        api.release(directGameSC);
        api.release(directCursorSC);
        directGameSC = directCursorSC = nullptr;
    }
    directShown = directCursorShown = false;
    directHideAt = 0;
    releaseDirect(superseded);
    if (!directTokens) return;
    for (int64_t token : directTokens->all()) directTokens->release(token);
}
