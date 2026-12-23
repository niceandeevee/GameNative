package com.winlator.renderer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Surface;

import app.gamenative.R;
import com.winlator.widget.FrameRating;
import com.winlator.widget.XServerRendererView;
import com.winlator.widget.XServerView;
import com.winlator.xserver.Bitmask;
import com.winlator.xserver.Cursor;
import com.winlator.xserver.Drawable;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.Window;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.WindowAttributes;
import com.winlator.xserver.WindowManager;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;

import java.util.ArrayList;

public class VulkanRenderer implements WindowManager.OnWindowModificationListener,
                                       Pointer.OnPointerMotionListener,
                                       XServerRenderer {

    static { System.loadLibrary("vulkan_renderer"); }
    public static final int EFFECT_NONE = 0;
    public static final int EFFECT_FSR = 1;
    public static final int EFFECT_DLS = 2;
    public static final int EFFECT_CRT = 3;
    public static final int EFFECT_HDR = 4;
    public static final int EFFECT_NATURAL = 5;
    public static final int SCALE_FIT = 0;
    public static final int SCALE_STRETCH = 1;
    public static final int SCALE_FILL = 2;
    public static final int EFFECT_MASK_TOON = 1;
    public static final int EFFECT_MASK_FXAA = 1 << 1;
    public static final int EFFECT_MASK_VIVID = 1 << 2;
    public static final int EFFECT_MASK_CRT = 1 << 3;
    public static final int EFFECT_MASK_NTSC = 1 << 4;

    public final XServerView xServerView;
    private final XServer xServer;
    private long nativeHandle = 0;
    private final Object lock = new Object();

    public final ViewTransformation viewTransformation = new ViewTransformation();
    private ScreenInfo effectiveScreen;
    private boolean fullscreen = false;
    private float magnifierZoom = 1.0f;
    private boolean screenOffsetYRelativeToCursor = false;
    public int surfaceWidth;
    public int surfaceHeight;
    private String[] unviewableWMClasses = null;
    private String forceFullscreenWMClass = null;
    private boolean cursorVisible = false;
    private String driverPath = null;
    private int outputScalingMode = SCALE_FIT;
    private java.util.concurrent.ExecutorService initExecutor = null;
    private volatile boolean initComplete = false;
    private String driverLibraryName = null;
    private String nativeLibDir = null;
    private Drawable rootCursorDrawable;
    private Cursor lastCursor = null;
    private volatile boolean flatPresentationEnabled = true;
    private final java.util.concurrent.atomic.AtomicLong sourceFrames = new java.util.concurrent.atomic.AtomicLong();
    private volatile boolean frameGenArmed = false;

    public void setFlatPresentationEnabled(boolean enabled) {
        if (flatPresentationEnabled == enabled) return;
        flatPresentationEnabled = enabled;
        if (!enabled) {
            scenePending.set(false);
        } else {
            refreshDesktopTransform();
            onPointerMove(xServer.pointer.getX(), xServer.pointer.getY());
            queueSceneUpdate();
            xServerView.requestRender();
        }
    }

    private volatile ArrayList<RenderableWindow> renderableWindows = new ArrayList<>();
    private static final java.util.concurrent.atomic.AtomicLong ID_GEN =
        new java.util.concurrent.atomic.AtomicLong(1);
    private final java.util.concurrent.atomic.AtomicBoolean scenePending =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    // Direct display: what to do once the display is finished with a buffer, by the token native reports.
    private final java.util.concurrent.ConcurrentHashMap<Long, Runnable> directReleases =
        new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong directToken = new java.util.concurrent.atomic.AtomicLong();
    private boolean directDisplayAllowed = true;

    public VulkanRenderer(XServerView xServerView, XServer xServer) {
        this.xServerView = xServerView;
        this.xServer = xServer;
        rootCursorDrawable = createRootCursorDrawable();
        xServer.windowManager.addOnWindowModificationListener(this);
        effectiveScreen = xServer.getEffectiveScreenInfo();
        xServer.pointer.addOnPointerMotionListener(this);
    }

    private Drawable createRootCursorDrawable() {
        try {
            Context context = xServerView.getContext();
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            Bitmap bitmap = BitmapFactory.decodeResource(context.getResources(), R.drawable.cursor, options);
            return Drawable.fromBitmap(bitmap);
        } catch (Exception e) { return null; }
    }

    private native long nativeInit(Surface surface, int screenWidth, int screenHeight, String driverPath, String libraryName, String nativeLibDir, boolean frameGenArmed);
    private native void nativeResize(long handle, int width, int height);
    private native void nativeDestroy(long handle);
    private native void nativeUpdateWindowContent(long handle, long id, java.nio.ByteBuffer pixels,
        short width, short height, short stride, int x, int y);
    private native void nativeUpdateWindowContentAHB(long handle, long id, long ahbPtr,
        short width, short height, int x, int y);
    private native void nativeSetTransform(long handle, float ox, float oy, float sx, float sy);
    private native void nativeSetPointerPos(long handle, short x, short y);
    private native void nativeSetCursorVisible(long handle, boolean visible);
    private native void nativeUpdateCursorImage(long handle, java.nio.ByteBuffer pixels,
        short width, short height, short hotX, short hotY);
    private native void nativeSetRenderList(long handle, long[] ids, int[] xs, int[] ys, int count);
    private native void nativeRemoveWindow(long handle, long id);

    private native boolean nativePresentWindowAHB(long handle, long id, long ahbPtr, long token);
    private native void nativeSetDirectAllowed(long handle, boolean allowed);
    private native void nativeDetachSurface(long handle);
    private native boolean nativeReattachSurface(long handle, android.view.Surface surface);
    private native void nativeSetVerboseLog(long handle, boolean v);
    private native void nativeDumpRendererInfo(long handle);
    private native void nativeSetFilterMode(long handle, int mode);
    private native void nativeSetSwapRB(long handle, boolean enabled);
    private native void nativeSetPresentMode(long handle, int mode);
    private native void nativeSetEffect(long handle, int effectId, float sharpness,
        int effectMask, float brightness, float contrast, float gamma);

    private native void nativeSetFrameGenerationEnabled(long handle, boolean enabled);
    private native boolean nativeIsFrameGenerationSupported(long handle);
    private native void nativeSetFrameGenerationShaders(long handle, String cachePath);
    private native void nativeSetSourceFrameCount(long handle, long count);
    private native void nativeSetFrameGenerationRefreshRate(long handle, float hz);
    private native void nativeSetFrameGenerationMode(long handle, int multiplier, int targetRate, int flowScalePct);
    private native long nativeGetPresentedFrameCount(long handle);

    private boolean frameGenEnabled = false;
    private int frameGenMultiplier = 2;
    private int frameGenTargetRate = 0;
    private int frameGenFlowScalePct = 70;
    private float frameGenRefreshRate = 60.0f;
    private String frameGenShadersCachePath = null;

    private static volatile boolean gpuImageChecked = false;

    // The id lives on the drawable: did() runs per frame on the X thread and the event thread,
    // and the WeakHashMap it used was not safe to share between them.
    private static long did(Drawable d) {
        long id = d.rendererId;
        if (id != 0) return id;
        synchronized (d.renderIdLock) {
            if (d.rendererId == 0) d.rendererId = ID_GEN.getAndIncrement();
            return d.rendererId;
        }
    }

    public void queueSceneUpdate() {
        if (!flatPresentationEnabled) return;
        if (scenePending.compareAndSet(false, true)) {
            xServerView.queueEvent(() -> {
                scenePending.set(false);
                updateScene();
            });
        }
    }

    public void onSurfaceCreated(Surface surface) {
        if (!gpuImageChecked) { GPUImage.checkIsSupported(); gpuImageChecked = true; }
        if (initExecutor != null) {
            initExecutor.shutdownNow();
            try { initExecutor.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        initExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
        initExecutor.execute(() -> {
            synchronized (lock) {
                if (nativeHandle != 0) {
                    boolean ok = nativeReattachSurface(nativeHandle, surface);
                    if (!ok) {
                        nativeDestroy(nativeHandle);
                        nativeHandle = 0;
                    } else {
                        applyFrameGenerationSettingsLocked();
                        initComplete = true;
                        xServerView.queueEvent(this::updateScene);
                        return;
                    }
                }
                nativeHandle = nativeInit(surface, xServer.screenInfo.width, xServer.screenInfo.height, driverPath, driverLibraryName, nativeLibDir, frameGenArmed);
                if (nativeHandle != 0) {
                    nativeSetPresentMode(nativeHandle, pendingPresentMode);
                    nativeSetFilterMode(nativeHandle, pendingFilterMode);
                    nativeSetSwapRB(nativeHandle, pendingSwapRB);
                    nativeSetEffect(nativeHandle, pendingEffectId, pendingSharpness,
                        pendingEffectMask, pendingBrightness, pendingContrast, pendingGamma);
                    applyFrameGenerationSettingsLocked();
                    updateTransform();
                    nativeSetCursorVisible(nativeHandle, cursorVisible);
                    nativeSetDirectAllowed(nativeHandle, directDisplayAllowed);
                }
            }
            synchronized (lock) {
                if (nativeHandle != 0) {
                    nativeSetVerboseLog(nativeHandle, true);
                    nativeDumpRendererInfo(nativeHandle);
                }
            }
            initComplete = true;
            xServerView.queueEvent(this::updateScene);
        });
    }

    public void onSurfaceChanged(int width, int height) {
        surfaceWidth = width; surfaceHeight = height;
        viewTransformation.update(width, height, xServer.screenInfo.width, xServer.screenInfo.height);
        synchronized (lock) {
            if (nativeHandle != 0) {
                nativeResize(nativeHandle, width, height);
                updateTransform();
            }
        }
    }

    public void onSurfaceDestroyed() {
        initComplete = false;
        if (initExecutor != null) {
            initExecutor.shutdownNow();
            try { initExecutor.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            initExecutor = null;
        }
        synchronized (lock) {
            if (nativeHandle != 0) {
                nativeDetachSurface(nativeHandle);
            }
        }
    }

    private void updateTransform() {
        if (nativeHandle == 0 || surfaceWidth <= 0 || surfaceHeight <= 0) return;
        ScreenInfo inner = effectiveScreen;
        float fx = (float) xServer.screenInfo.width / inner.width;
        float fy = (float) xServer.screenInfo.height / inner.height;
        if (fullscreen || outputScalingMode == SCALE_STRETCH) {
            nativeSetTransform(nativeHandle, 0, 0, fx, fy);
        } else if (outputScalingMode == SCALE_FILL) {
            float scale = Math.max(
                (float) surfaceWidth / (float) inner.width,
                (float) surfaceHeight / (float) inner.height
            );
            float sceneScaleX = (inner.width * scale) / surfaceWidth;
            float sceneScaleY = (inner.height * scale) / surfaceHeight;
            float sceneOffsetX = (inner.width - inner.width * sceneScaleX) * 0.5f;
            float sceneOffsetY = (inner.height - inner.height * sceneScaleY) * 0.5f;
            nativeSetTransform(nativeHandle, sceneOffsetX * fx, sceneOffsetY * fy, sceneScaleX * fx, sceneScaleY * fy);
        } else {
            viewTransformation.update(surfaceWidth, surfaceHeight, inner.width, inner.height);
            float py = 0;
            if (screenOffsetYRelativeToCursor) {
                short halfH = (short)(inner.height / 2);
                py = Math.max(0, Math.min(xServer.pointer.getY() - halfH / 2.0f, halfH));
            }
            nativeSetTransform(nativeHandle,
                viewTransformation.sceneOffsetX * fx,
                (viewTransformation.sceneOffsetY - py) * fy,
                viewTransformation.sceneScaleX * fx,
                viewTransformation.sceneScaleY * fy);
        }
    }

    private boolean isRootChild(Window window) {
        return window != null && window.getParent() == xServer.windowManager.rootWindow;
    }

    private void refreshDesktopTransform() {
        ScreenInfo inner = xServer.getEffectiveScreenInfo();
        synchronized (lock) {
            effectiveScreen = inner;
            updateTransform();
        }
    }

    public void updateScene() {
        if (!flatPresentationEnabled) return;
        ArrayList<RenderableWindow> newList = new ArrayList<>();
        try (XLock xl = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER)) {
            collectWindows(newList, xServer.windowManager.rootWindow,
                xServer.windowManager.rootWindow.getX(),
                xServer.windowManager.rootWindow.getY());
        }
        synchronized (lock) {
            renderableWindows = newList;
            pushRenderList(newList);
        }
    }

    private void collectWindows(ArrayList<RenderableWindow> list, Window window, int x, int y) {
        if (!window.attributes.isMapped()) return;
        if (window != xServer.windowManager.rootWindow) {
            boolean viewable = true;
            if (unviewableWMClasses != null) {
                String wc = window.getClassName();
                for (String cls : unviewableWMClasses) {
                    if (wc.contains(cls)) {
                        if (window.attributes.isEnabled()) window.disableAllDescendants();
                        viewable = false; break;
                    }
                }
            }
            // A window that was just mapped can have no content yet; it has nothing to draw, and a
            // null drawable in the list crashed pushRenderList's fullscreen and windowed paths.
            Drawable content = window.getContent();
            if (viewable && content != null) list.add(new RenderableWindow(content, x, y));
        }
        for (Window child : window.getChildren())
            collectWindows(list, child, child.getX() + x, child.getY() + y);
    }

    private void pushRenderList(ArrayList<RenderableWindow> list) {
        if (nativeHandle == 0) return;
        int screenW = xServer.screenInfo.width, screenH = xServer.screenInfo.height;

        int start = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            RenderableWindow rw = list.get(i);
            if (rw.content != null && rw.content.width >= screenW && rw.content.height >= screenH) {
                start = i; break;
            }
        }

        if (fullscreen) {
            int n = list.size() - start;
            if (n <= 0) { nativeSetRenderList(nativeHandle, new long[0], new int[0], new int[0], 0); return; }
            long[] ids = new long[n]; int[] xs = new int[n]; int[] ys = new int[n];
            for (int i = 0; i < n; i++) {
                RenderableWindow rw = list.get(start + i);
                ids[i] = did(rw.content); xs[i] = rw.rootX; ys[i] = rw.rootY;
            }
            nativeSetRenderList(nativeHandle, ids, xs, ys, n);
            return;
        }

        int n = list.size() - start;
        long[] ids = new long[n]; int[] xs = new int[n]; int[] ys = new int[n];
        for (int i = 0; i < n; i++) {
            RenderableWindow rw = list.get(start + i);
            ids[i] = did(rw.content); xs[i] = rw.rootX; ys[i] = rw.rootY;
        }
        nativeSetRenderList(nativeHandle, ids, xs, ys, n);
    }

    private void sendCursorToNative(Cursor cursor) {
        if (nativeHandle == 0) return;
        Drawable cd; short hotX = 0, hotY = 0;
        boolean effVis = cursorVisible;
        if (cursor != null) {
            if (!cursor.isVisible()) effVis = false;
            cd = cursor.cursorImage; hotX = (short)cursor.hotSpotX; hotY = (short)cursor.hotSpotY;
        } else { cd = rootCursorDrawable; }
        nativeSetCursorVisible(nativeHandle, effVis);
        if (effVis && cd != null && cd.getBuffer() != null) {
            synchronized (cd.renderLock) {
                nativeUpdateCursorImage(nativeHandle, cd.getBuffer(), cd.width, cd.height, hotX, hotY);
            }
        }
    }

    /**
     * Shows a presented pixmap. Returns true when its buffer went to the display as it is: the game must not draw
     * into it again until {@code onReleased} runs (once, on any thread). Otherwise {@code onReleased} never runs.
     */
    public boolean onUpdateWindowContentDirect(Window window, Drawable pixmap, short xOff, short yOff, Runnable onReleased) {
        if (!flatPresentationEnabled) return false;
        if (hudRef != null) hudRef.update();
        if (nativeHandle == 0 || pixmap == null) return false;
        Drawable targetDrawable = window.getContent();
        if (targetDrawable == null) return false;
        long targetId = did(targetDrawable);
        int rx = window.getRootX() + xOff;
        int ry = window.getRootY() + yOff;
        synchronized (pixmap.renderLock) {
            Texture texture = pixmap.getTexture();
            if (texture instanceof GPUImage) {
                GPUImage g = (GPUImage) texture;
                long ahbPtr = g.getHardwareBufferPtr();
                if (ahbPtr != 0) {
                    if (frameGenArmed) setSourceFrameCount(sourceFrames.incrementAndGet());
                    long token = directToken.incrementAndGet();
                    directReleases.put(token, onReleased);
                    if (nativePresentWindowAHB(nativeHandle, targetId, ahbPtr, token)) return true;
                    directReleases.remove(token);
                    return false;
                }
                java.nio.ByteBuffer vd = g.getVirtualData();
                if (vd != null) {
                    short s = g.getStride() > 0 ? g.getStride() : pixmap.width;
                    if (frameGenArmed) setSourceFrameCount(sourceFrames.incrementAndGet());
                    nativeUpdateWindowContent(nativeHandle, targetId, vd,
                        pixmap.width, pixmap.height, s, rx, ry);
                    return false;
                }
            }
            java.nio.ByteBuffer buf = pixmap.getBuffer();
            if (buf == null) return false;
            short stride = (short)(buf.capacity() / (pixmap.height * 4));
            if (frameGenArmed) setSourceFrameCount(sourceFrames.incrementAndGet());
            nativeUpdateWindowContent(nativeHandle, targetId, buf,
                pixmap.width, pixmap.height, stride, rx, ry);
        }
        return false;
    }

    /** Called by the native renderer when the display no longer uses a buffer it was given. */
    @androidx.annotation.Keep
    private void onDirectBufferReleased(long token) {
        Runnable release = directReleases.remove(token);
        if (release != null) release.run();
    }

    /** Whether a full-screen game's buffer may go to the display without the compositor drawing it again. */
    public void setDirectDisplayAllowed(boolean allowed) {
        synchronized (lock) {
            directDisplayAllowed = allowed;
            if (nativeHandle != 0) nativeSetDirectAllowed(nativeHandle, allowed);
        }
    }


    @Override
    public void onUpdateWindowContent(Window window) {
        if (!flatPresentationEnabled) return;
        if (hudRef != null) hudRef.update();
        final long handle;
        synchronized (lock) { handle = nativeHandle; }
        if (handle == 0) return;

        Drawable drawable = window.getContent();
        if (drawable == null || !window.attributes.isMapped()) return;
        if (unviewableWMClasses != null) {
            String wc = window.getClassName();
            for (String cls : unviewableWMClasses) if (wc.contains(cls)) return;
        }
        int rx = window.getRootX();
        int ry = window.getRootY();
        long drawableId = did(drawable);

        synchronized (drawable.renderLock) {
            if (drawable.getTexture() instanceof GPUImage) {
                GPUImage g = (GPUImage) drawable.getTexture();
                long ahbPtr = g.getHardwareBufferPtr();
                if (ahbPtr != 0) {
                    if (frameGenArmed) setSourceFrameCount(sourceFrames.incrementAndGet());
                    nativeUpdateWindowContentAHB(handle, drawableId, ahbPtr,
                        drawable.width, drawable.height, rx, ry);
                    return;
                }
                java.nio.ByteBuffer vd = g.getVirtualData();
                if (vd != null) {
                    short s = g.getStride() > 0 ? g.getStride() : drawable.width;
                    if (frameGenArmed) setSourceFrameCount(sourceFrames.incrementAndGet());
                    nativeUpdateWindowContent(handle, drawableId, vd,
                        drawable.width, drawable.height, s, rx, ry);
                    return;
                }
            }
            java.nio.ByteBuffer buf = drawable.getBuffer();
            if (buf == null) return;
            short stride = (short)(buf.capacity() / (drawable.height * 4));
            if (frameGenArmed) setSourceFrameCount(sourceFrames.incrementAndGet());
            nativeUpdateWindowContent(handle, drawableId, buf,
                drawable.width, drawable.height, stride, rx, ry);
        }
    }

    @Override
    public void onPointerMove(short x, short y) {
        if (!flatPresentationEnabled) return;
        synchronized (lock) {
            if (nativeHandle == 0) return;
            nativeSetPointerPos(nativeHandle, x, y);
            Window pw = xServer.inputDeviceManager.getPointWindow();
            Cursor cursor = pw != null ? pw.attributes.getCursor() : null;
            if (cursor != lastCursor) { lastCursor = cursor; sendCursorToNative(cursor); }
            if (screenOffsetYRelativeToCursor) updateTransform();
        }
    }

    @Override
    public void onDestroyWindow(Window window) {
        // A window can be unmapped or destroyed before it ever had content (seen at shutdown);
        // then there is nothing to remove, only the scene to refresh.
        Drawable content = window.getContent();
        final long id = content != null ? did(content) : 0;
        xServerView.queueEvent(() -> {
            synchronized (lock) { if (id != 0 && nativeHandle != 0) nativeRemoveWindow(nativeHandle, id); }
            queueSceneUpdate();
        });
    }

    @Override public void onMapWindow(Window window) {
        if (isRootChild(window)) refreshDesktopTransform();
        if (flatPresentationEnabled) queueSceneUpdate();
    }

    @Override
    public void onUnmapWindow(Window window) {
        if (isRootChild(window)) refreshDesktopTransform();
        // A window can be unmapped or destroyed before it ever had content (seen at shutdown);
        // then there is nothing to remove, only the scene to refresh.
        Drawable content = window.getContent();
        final long id = content != null ? did(content) : 0;
        xServerView.queueEvent(() -> {
            synchronized (lock) { if (id != 0 && nativeHandle != 0) nativeRemoveWindow(nativeHandle, id); }
            queueSceneUpdate();
        });
    }

    @Override public void onChangeWindowZOrder(Window window) {
        if (flatPresentationEnabled) queueSceneUpdate();
    }

    @Override
    public void onUpdateWindowGeometry(Window window, boolean resized) {
        if (resized && isRootChild(window)) refreshDesktopTransform();
        if (flatPresentationEnabled) queueSceneUpdate();
    }

    @Override
    public void onUpdateWindowAttributes(Window window, Bitmask mask) {
        if (!flatPresentationEnabled) return;
        if (mask.isSet(WindowAttributes.FLAG_CURSOR)) {
            synchronized (lock) {
                Window pw = xServer.inputDeviceManager.getPointWindow();
                if (pw == window) { lastCursor = window.attributes.getCursor(); sendCursorToNative(lastCursor); }
            }
        }
    }

    public void setCursorVisible(boolean visible) {
        cursorVisible = visible;
        synchronized (lock) {
            if (nativeHandle != 0) { nativeSetCursorVisible(nativeHandle, visible); if (visible) sendCursorToNative(lastCursor); }
        }
    }

    public boolean isCursorVisible() { return cursorVisible; }

    /**
     * Updates only the visible cursor position in the renderer.
     * This is useful for relative mouse mode where movement is forwarded to Wine
     * without necessarily changing the XServer pointer state.
     */
    public void updateVisualCursorPosition(int x, int y) {
        synchronized (lock) {
            if (nativeHandle == 0) return;
            nativeSetPointerPos(nativeHandle, (short) x, (short) y);
        }
    }

    public void setDriverInfo(String driverPath, String libraryName, String nativeLibDir) {
        this.driverPath = driverPath;
        this.driverLibraryName = libraryName;
        this.nativeLibDir = nativeLibDir;
        android.util.Log.d("Winlator_Renderer",
            "setDriverInfo: path=" + driverPath + " lib=" + libraryName);
    }

    public void setVerboseLog(boolean v) {
        synchronized (lock) { if (nativeHandle != 0) nativeSetVerboseLog(nativeHandle, v); }
    }

    public void dumpRendererInfo() {
        synchronized (lock) { if (nativeHandle != 0) nativeDumpRendererInfo(nativeHandle); }
    }

    public void setFilterMode(int mode) {
        pendingFilterMode = mode;
        synchronized (lock) { if (nativeHandle != 0) nativeSetFilterMode(nativeHandle, mode); }
    }

    public void setSwapRB(boolean enabled) {
        pendingSwapRB = enabled;
        synchronized (lock) { if (nativeHandle != 0) nativeSetSwapRB(nativeHandle, enabled); }
    }

    public void setEffect(int effectId, float sharpness) {
        setEffect(effectId, sharpness, SCALE_FIT);
    }

    public void setEffect(int effectId, float sharpness, boolean preserveAspectFit) {
        setEffect(effectId, sharpness, preserveAspectFit ? SCALE_FIT : SCALE_STRETCH);
    }

    public void setEffect(int effectId, float sharpness, int scalingMode) {
        setEffect(effectId, sharpness, scalingMode, 0, 0.0f, 0.0f, 1.0f);
    }

    public void setEffect(int effectId, float sharpness, int scalingMode,
                          int effectMask, float brightness, float contrast, float gamma) {
        pendingEffectId = Math.max(EFFECT_NONE, Math.min(EFFECT_NATURAL, effectId));
        pendingSharpness = Math.max(0.0f, Math.min(1.0f, sharpness));
        pendingEffectMask = Math.max(0, effectMask);
        pendingBrightness = Math.max(-1.0f, Math.min(1.0f, brightness));
        pendingContrast = Math.max(-1.0f, Math.min(1.0f, contrast));
        pendingGamma = Math.max(0.1f, Math.min(4.0f, gamma));
        outputScalingMode = Math.max(SCALE_FIT, Math.min(SCALE_FILL, scalingMode));
        synchronized (lock) {
            if (nativeHandle != 0) {
                nativeSetEffect(nativeHandle, pendingEffectId, pendingSharpness,
                    pendingEffectMask, pendingBrightness, pendingContrast, pendingGamma);
                updateTransform();
            }
        }
    }

    private void applyFrameGenerationSettingsLocked() {
        if (nativeHandle == 0) return;
        if (frameGenShadersCachePath != null) {
            nativeSetFrameGenerationShaders(nativeHandle, frameGenShadersCachePath);
        }
        nativeSetFrameGenerationMode(nativeHandle, frameGenMultiplier, frameGenTargetRate, frameGenFlowScalePct);
        nativeSetFrameGenerationRefreshRate(nativeHandle, frameGenRefreshRate);
        nativeSetFrameGenerationEnabled(nativeHandle, frameGenEnabled);
    }

    public void setFrameGenerationEnabled(boolean enabled) {
        synchronized (lock) {
            this.frameGenEnabled = enabled;
            if (nativeHandle != 0) {
                nativeSetFrameGenerationEnabled(nativeHandle, enabled);
            }
        }
    }

    public boolean isFrameGenerationSupported() {
        synchronized (lock) {
            if (nativeHandle != 0) {
                return nativeIsFrameGenerationSupported(nativeHandle);
            }
            return false;
        }
    }

    public void setFrameGenerationShaders(String cachePath) {
        synchronized (lock) {
            this.frameGenShadersCachePath = cachePath;
            if (nativeHandle != 0) {
                nativeSetFrameGenerationShaders(nativeHandle, cachePath);
            }
        }
    }

    public void setFrameGenerationMode(int multiplier, int targetRate, int flowScalePct) {
        synchronized (lock) {
            this.frameGenMultiplier = multiplier;
            this.frameGenTargetRate = targetRate;
            this.frameGenFlowScalePct = flowScalePct;
            if (nativeHandle != 0) {
                nativeSetFrameGenerationMode(nativeHandle, multiplier, targetRate, flowScalePct);
            }
        }
    }

    public void setFrameGenerationRefreshRate(float hz) {
        synchronized (lock) {
            this.frameGenRefreshRate = hz;
            if (nativeHandle != 0) {
                nativeSetFrameGenerationRefreshRate(nativeHandle, hz);
            }
        }
    }

    public void setFrameGenerationArmed(boolean armed) {
        frameGenArmed = armed;
    }

    public void setSourceFrameCount(long count) {
        synchronized (lock) {
            if (nativeHandle != 0) {
                nativeSetSourceFrameCount(nativeHandle, count);
            }
        }
    }

    public long getPresentedFrameCount() {
        synchronized (lock) {
            if (nativeHandle != 0) {
                return nativeGetPresentedFrameCount(nativeHandle);
            }
            return 0;
        }
    }

    public int getEffectId() { return pendingEffectId; }
    public float getSharpness() { return pendingSharpness; }

    public void setVkPresentMode(int mode) {
        pendingPresentMode = mode;
        synchronized (lock) { if (nativeHandle != 0) nativeSetPresentMode(nativeHandle, mode); }
    }

    private FrameRating hudRef = null;

    @Override
    public void setFrameRating(FrameRating fr) {
        hudRef = fr;
    }

    @Override
    public String getForceFullscreenWMClass() { return forceFullscreenWMClass; }

    @Override
    public void setForceFullscreenWMClass(String wmClass) { this.forceFullscreenWMClass = wmClass; }

    @Override
    public void setOnFrameRenderedListener(Runnable r) { /* no-op: Vulkan compositor does not expose per-frame callbacks */ }

    @Override
    public XServerRendererView getRendererView() { return xServerView; }

    @Override
    public boolean isFullscreen() { return fullscreen; }
    public void toggleFullscreen() { fullscreen = !fullscreen; synchronized (lock) { updateTransform(); } xServerView.queueEvent(this::updateScene); }
    public void setScreenOffsetYRelativeToCursor(boolean b) { screenOffsetYRelativeToCursor = b; synchronized (lock) { updateTransform(); } }
    public boolean isScreenOffsetYRelativeToCursor() { return screenOffsetYRelativeToCursor; }
    public void setMagnifierZoom(float zoom) { magnifierZoom = zoom; }
    public float getMagnifierZoom() { return magnifierZoom; }
    public void setUnviewableWMClasses(String... classes) { this.unviewableWMClasses = classes; }
    private int     pendingPresentMode    = 1; // mailbox
    private int     pendingFilterMode     = 0;
    private boolean pendingSwapRB         = false;
    private int     pendingEffectId       = EFFECT_NONE;
    private float   pendingSharpness      = 1.0f;
    private int     pendingEffectMask     = 0;
    private float   pendingBrightness     = 0.0f;
    private float   pendingContrast       = 0.0f;
    private float   pendingGamma          = 1.0f;
    private static class RenderableWindow {
        public final Drawable content; public int rootX, rootY;
        public RenderableWindow(Drawable c, int x, int y) { content=c; rootX=x; rootY=y; }
    }
}
