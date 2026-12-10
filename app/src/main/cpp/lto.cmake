# Speed over size: CPU tuning (cpu.cmake) for every build, and full LTO for release builds (NDK clang + lld): the linker optimizes across source files and static
# libraries, inlining small helpers and dropping code nothing reaches. Exported (JNI, Vulkan, hook)
# symbols keep default visibility, so they stay. Debug builds skip it to keep incremental builds fast.
if(NOT CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_compile_options($<$<COMPILE_LANGUAGE:C,CXX>:-flto=full>)
    add_link_options(-flto=full)
endif()

include(${CMAKE_CURRENT_LIST_DIR}/cpu.cmake)
