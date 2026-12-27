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
  log lines (first present, then every 300 up to six, then every 3600 and two frames after each change of depth, 20 at most) list each candidate's passes, draws, vertices and clears.
  Each report after the first also has a "frame map": every render pass begun in the frame before it
  (kind, area, colour count, begin flags, depth attachment: candidate with size and format, untracked
  depth view, or none) with the draws and vertices recorded in it, secondaries included. It shows
  where a game's scene geometry goes when the selected depth gets too few draws.
- Copy of the scene depth (ReShade's generic depth "copy depth before clear"): games often clear depth
  after the scene (for the HUD or the view model), leaving a cleared buffer at present. The effects
  always read a private copy, refreshed right after a pass on the selected depth ends having drawn the
  scene segment (vertices drawn since the previous clear, against last frame's biggest segment).
  Copying after the pass, not before the next one, matters: DXVK discards (UNDEFINED transition) before
  a clearing pass, and records image clears in a command buffer that runs earlier. A clear inside a
  pass (vkCmdClearAttachments) ends the pass, copies, and begins it again loading everything: dynamic
  rendering stores every attachment of such a pass for this; render passes use a load-everything twin,
  made only when every attachment is stored (depth and stencil store ops are kept for this). No split
  while a query is open in the command buffer (a query begun in a pass must end in it); those clears
  show up as "scene clears not copied" in the depth report. Depth candidates get transfer-src usage.
- Draw counting covers every draw DXVK 2.6/3.x records: vkCmdDrawMulti(Indexed)EXT (its batched
  draws), indirect, indirect-count and byte-count draws, and draws recorded in secondary command
  buffers. On tiling GPUs DXVK records a pass's draws into a secondary first and begins the pass
  afterwards; they are counted per secondary and credited to the pass's depth when the primary
  executes it. Each open secondary is tracked on its own: DXVK begins other command buffers
  while one is being recorded (its upload buffer, lazily, as textures stream in), and tracking only
  the latest dropped the open one, so Black Ops II's scene draws went uncounted and the depth choice
  flipped between its two screen-sized buffers. Draws count only for the command buffer whose pass
  begin set the depth they are credited to. Missing these made every scene pass look empty on Adreno ("draws 0"), so the copy was
  taken after an empty pass. STORE_OP_NONE (DXVK: attachment not written) is no longer forced to STORE.
- Never block present on the queue: the layer only waits on fences of its own present-time submits
  (a ring of four), and the copy's first transition is submitted at the front of the next present batch.
  vkQueueWaitIdle inside present deadlocked under gamescope's WSI: the game's newest frame waited on an
  image the compositor gives back only after that present. The lock is released before the driver's
  present. Tested on lavapipe with sync validation: every scene/clear/HUD combination, recording on
  another thread, a compositor that releases images late, and open occlusion queries.
- Barriers: depth is transitioned from and back to the layout the game left it in; the ReShade render
  pass dependency covers loads and the stencil; render pass clear values no longer point at a dead
  stack array.
- The copy is refreshed every frame even when the game never clears its depth (Black Ops II): the
  "grown by a quarter" rule for repeat copies is measured from the frame's start, not from the last
  clear. Measured from the last clear, a never-cleared buffer's copies came seconds apart and the
  depth effects drew from an old view while the camera moved.
- Multisampled depth (a game with MSAA on, e.g. Black Ops II): MSAA depth attachments are candidates
  too, without any change to the game's image. Each copy is an empty dynamic rendering pass of the
  layer's own that loads the game's depth and resolves sample 0 into the backup (depth resolve, core in
  Vulkan 1.2; needs dynamic rendering enabled on the device, which DXVK 2.x always does). Before this the
  scene depth of an MSAA game was never a candidate and the effects read whichever single-sample buffer
  the game drew a few things into, which put AO and haze on the sky. A pass with resolve attachments can
  now be split around a mid-pass clear (the second half resolves the whole area again at the real end).
  Depth attachments that can't be read are logged ("depth: not readable ... : <why>"), and the depth
  report gives each candidate's sample count and how often it was cleared to 0.0 and to 1.0 (a scene
  cleared to 0.0 uses reversed depth: RESHADE_DEPTH_INPUT_IS_REVERSED=1).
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

- Less GPU work for the same picture, for any effect:
  - `pass_analysis` reads each technique's SPIR-V with the configured values filled in. A pass that writes
    the picture back unchanged or discards every pixel is left out; one whose result never changes (no
    inputs, uniforms or blending, or only textures from files) is drawn in the first frame only. The log
    names them ("left out", "runs once").
  - Likewise for textures: one that no remaining pass reads is not drawn into and gets no memory (and a pass that draws only
    such textures is left out), and mip levels are made only for textures some shader reads below the top
    level ("no smaller copies made of"). DH_UBER_RT with reflections off needs 2 of its 8 mip chains.
  - Between two effects the image stays in SHADER_READ_ONLY with no barrier of its own (`Effect::setPlace`);
    only the ends of the chain are handed over in PRESENT_SRC.
  - The stencil image exists only for techniques that use a stencil, and the render pass dependencies name
    only what a pass has (stencil, mips). SMAA's last pass and the simple effects no longer clear first.
- GPU timer (`gpuTimer = off` turns it off): one present in 16 uses a second set of command buffers with
  timestamps, and every 40 of those the log gets "gpu timer: ms per frame" by effect and for the slowest
  passes. Results are never waited for.

Rebuild the shipped binary with `build-android.sh`.
