# Passed as CMAKE_PROJECT_INCLUDE by .github/workflows/build-fex.yml, so it runs after every project() call.
# FEX turns LTO on through CMAKE_INTERPROCEDURAL_OPTIMIZATION (ENABLE_LTO), which CMake maps to -flto=thin
# for clang. Full LTO optimizes the whole emulator as one module (more inlining across the JIT, frontend
# and Windows glue) at the cost of a slower, single-threaded link.
foreach(lang C CXX)
    set(CMAKE_${lang}_COMPILE_OPTIONS_IPO "-flto=full")
    set(CMAKE_${lang}_LINK_OPTIONS_IPO "-flto=full")
endforeach()
