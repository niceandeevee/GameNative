# Depth copy-before-clear test

`cleartest` draws a scene into a depth buffer (left half 0.25, right half 0.75), clears the depth
and draws a small HUD, the way PD:TH does, then reads the window back. Run through the layer with an
effect that shows raw depth (a ReShade pixel shader returning `tex2D(DepthBuffer, uv).x`), the left
and right pixels must read about 64 and 191 ("SCENE-DEPTH"); 255 means the effects saw the cleared
buffer.

```
glslangValidator -V --vn tri_vert tri.vert -o vert.h
glslangValidator -V --vn tri_frag tri.frag -o frag.h
g++ -O1 -o cleartest cleartest.cpp -lvulkan -lX11
./cleartest <mid|pass|rp|rpmid|rp2mid|rpundef|img|none> <d24s8|d32s8|d32> [frames]
```

Run with `ENABLE_GN_VKBASALT=1`, `VKBASALT_CONFIG_FILE` pointing at a config with `depthCapture = on`,
and the Khronos validation layer with synchronization validation enabled.
