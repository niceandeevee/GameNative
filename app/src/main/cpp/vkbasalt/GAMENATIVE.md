# vkBasalt (modified for GameNative)

Upstream: https://github.com/DadSchoorse/vkBasalt at 4f97f09f (zlib license, see LICENSE;
reshade/ is ReShade's FX compiler, BSD-3-Clause, see reshade/LICENSE.md). This is an altered
version, built as its own layer (`VK_LAYER_GAMENATIVE_vkbasalt`, `libvkbasalt_gn.so`).

Changes from upstream:
- Depth capture that works with DXVK: every single-sample depth attachment is a candidate, render
  pass / dynamic rendering begins say which one the game draws to and in which layout, and draw hooks
  count the vertices drawn into each; the screen-sized one with the most geometry this frame is read
  by the effects, as ReShade's generic depth add-on does (upstream only saw images bound with
  vkBindImageMemory, which DXVK does not use, and assumed the layout). `vkGetDeviceImageMemoryRequirements`
  sees the added sampled usage too. Depth attachments the game discards (store op DONT_CARE) are
  stored instead, because a tiled GPU never writes discarded depth back to memory. Six "depth report"
  log lines (first present, then every 300) list each candidate's passes, draws, vertices and clears.
- Copy before clear (ReShade's generic depth "preserve depth buffers"): games often clear depth after
  the scene (for the HUD or the view model), leaving a cleared buffer at present. The effects read a
  private copy instead, refreshed right before a clear that ends the segment with the most geometry
  (vertices drawn since the previous clear, against last frame's biggest), or at present when the
  scene is still there. Clears on a pass's load op are copied before the pass begins; clears inside a
  pass (vkCmdClearAttachments) end the pass, copy, and begin it again loading everything (dynamic
  rendering: the same info with load ops; render passes: a load-everything twin created alongside each
  single-subpass pass); vkCmdClearDepthStencilImage is copied before. Depth candidates get transfer-src
  usage for this. Tested with a scene/clear/HUD app in every combination on lavapipe with sync validation.
- Barriers: depth is transitioned from and back to the layout the game left it in; the ReShade render
  pass dependency covers loads and the stencil; render pass clear values no longer point at a dead
  stack array.
- A ReShade effect that fails to build is skipped (the image passes through) instead of aborting.
- Uniforms without a `source` annotation no longer dereference end() (crashed on e.g. Compare.fx).
- Texture mip counts are clamped to what the size allows, and formats that cannot be blitted get no
  mip chain instead of invalid blits. ReShade 5 macros BUFFER_COLOR_BIT_DEPTH and BUFFER_COLOR_SPACE
  are defined. `VKBASALT_DUMP_SPIRV=<dir>` writes each effect's SPIR-V for checking.
- Config: `<effect>Technique` picks a technique by name; `reshadeIncludePath` and `reshadeTexturePath`
  take several ':'-separated folders; `reshadePreprocessorDefinitions` (NAME=VALUE, comma separated);
  only the first '=' of a line separates key and value.
- Device creation: shaderImageGatherExtended goes into VkPhysicalDeviceFeatures2 when the app uses it
  (and only when supported) instead of a conflicting pEnabledFeatures.
- No X11 (keyboard toggle disabled), no meson; SPIR-V for the built-in effects is pre-generated in
  generated/ from shader/ with glslangValidator; Vulkan and SPIR-V headers are vendored.
- Synchronization (checked with sync validation on a 6-effect stack): ReShade render passes get an
  outgoing dependency so the next pass can sample or blit-mip the result; entry barriers wait on
  `ALL_COMMANDS` instead of `BOTTOM_OF_PIPE`; `generateMipMaps` waits for the writing pass/blit
  and makes new levels visible to fragment shaders.
- Parser: non-square matrix type names (`float2x3`, `int4x2`, ...) are accepted (Glamarye Fast Effects uses them).
- A shader file that can't be opened is reported with the OS reason (`cannot open: <strerror>`).

Rebuild the shipped binary with `build-android.sh`.
