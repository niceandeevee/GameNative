# CPU target for GameNative's own native libraries: tuned for Snapdragon 8 Gen 3 (Cortex-X4/A720/A520).
# ARMv8.6-A gives the compiler LSE atomics, RCpc loads, dot-product, BF16/I8MM and FP16; SVE is left off because
# Android kernels on these SoCs don't expose it. Code built with this needs an ARMv8.6 CPU (Snapdragon 8 Gen 2/3
# class); set GN_CPU_FLAGS empty for a generic ARMv8.0 build.
set(GN_CPU_FLAGS "-march=armv8.6-a+fp16 -mtune=cortex-x4" CACHE STRING "CPU flags for GameNative native libraries")
if(GN_CPU_FLAGS)
    separate_arguments(_gn_cpu_flags UNIX_COMMAND "${GN_CPU_FLAGS}")
    add_compile_options("$<$<COMPILE_LANGUAGE:C,CXX>:${_gn_cpu_flags}>")
endif()
