# Depth copy test

`cleartest` draws a scene into a depth buffer (left half 0.25, right half 0.75), clears the depth
and draws a small HUD, the way PD:TH does, then reads the window back. Run through the layer with an
effect that shows raw depth (a ReShade pixel shader returning `tex2D(DepthBuffer, uv).x`), the left
and right pixels must read about 64 and 191 ("SCENE-DEPTH"); 255 means the effects saw the cleared
buffer.

```
glslangValidator -V --vn tri_vert tri.vert -o vert.h
glslangValidator -V --vn tri_frag tri.frag -o frag.h
g++ -O1 -o cleartest cleartest.cpp -lvulkan -lX11 -lpthread
./cleartest <mid|pass|rp|rpmid|rp2mid|rpundef|img|none> <d24s8|d32s8|d32> [frames]
```

Run with `ENABLE_GN_VKBASALT=1`, `VKBASALT_CONFIG_FILE` pointing at a config with `depthCapture = on`,
and the Khronos validation layer with synchronization validation enabled.

Environment switches:

- `GN_MT=1` records each frame on a fresh thread and presents on the main thread (like DXVK's CS
  thread).
- `GN_LAZY=1` makes each frame's GPU work also wait on a semaphore that a "compositor" thread signals
  only after present has started (3 s on the first frame). A layer that waits for the queue inside
  present stops there before logging "depth: using", as the shipped copy-before-clear layer did on
  device.
- `GN_QUERY=1` keeps an occlusion query open across the scene and the mid-pass clear. The split must
  then be skipped (CLEARED in the mid modes), and validation must stay clean.
- `GN_MULTI=1` draws through `vkCmdDrawMultiEXT`, which DXVK 2.6 and later use for batched draws.
- `GN_SEC=1` mimics DXVK's tiler mode (dynamic rendering modes). An empty pass clears the depth, then
  the scene is recorded into a secondary command buffer and executed inside a pass begun afterwards.
  A layer that counts draws only between a pass begin and its end sees none, and copies the cleared
  depth.
- `GN_INTERLEAVE=1` (with `GN_SEC=1`) begins and ends another primary command buffer in the middle of
  recording the scene secondary, as DXVK does when it starts its upload buffer lazily. The secondary
  must still be credited with both scene draws; check the frame map in a `FRAMES=303` run (the pass
  with flags 1 has draws 2, verts 3000).
- `GN_MSAA=1` renders with 4x MSAA colour and depth, the colour resolved into the window (dynamic
  rendering modes), like a D3D11 game with MSAA on. The layer must resolve sample 0 of the depth into
  its copy: SCENE-DEPTH in every mode (CLEARED with `GN_QUERY=1` in the mid modes, as above).
- `GN_NOCLEAR=1` never clears the scene depth after the first frame (each frame loads and draws over
  it); the scene moves on the last frame only. Run with `FRAMES=80`: SCENE-DEPTH means the effects got
  that frame's depth (128/128 is a stale copy).
