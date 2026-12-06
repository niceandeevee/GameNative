# Passed as CMAKE_PROJECT_INCLUDE by .github/workflows/build-fex.yml, so it runs after every project() call.
# FEX turns LTO on through CMAKE_INTERPROCEDURAL_OPTIMIZATION (ENABLE_LTO), which CMake maps to -flto=thin
# for clang. Full LTO optimizes the whole emulator as one module (more inlining across the JIT, frontend
# and Windows glue) at the cost of a slower, single-threaded link.
foreach(lang C CXX)
    set(CMAKE_${lang}_COMPILE_OPTIONS_IPO "-flto=full")
    set(CMAKE_${lang}_LINK_OPTIONS_IPO "-flto=full")
endforeach()

# Full LTO drops definitions whose only users it can't see, which thin LTO kept:
# - BTCpuSimulateImpl is called only from inline assembly in WOW64/Module.cpp;
# - FEX's own FlushInstructionCache (Common/WinAPI/Alloc.cpp) is called only by compiler-rt's __clear_cache,
#   which joins the link after LTO has run.
# Marking them as linker roots (-u) keeps them. Applied once the top directory's targets all exist.
function(gn_fex_lto_keep_symbols)
    if(TARGET wow64fex)
        target_link_options(wow64fex PRIVATE -Wl,-u,BTCpuSimulateImpl -Wl,-u,FlushInstructionCache)
    endif()
endfunction()

if(CMAKE_CURRENT_SOURCE_DIR STREQUAL CMAKE_SOURCE_DIR)
    get_property(_gn_fex_lto_deferred GLOBAL PROPERTY GN_FEX_LTO_DEFERRED)
    if(NOT _gn_fex_lto_deferred)
        set_property(GLOBAL PROPERTY GN_FEX_LTO_DEFERRED TRUE)
        cmake_language(DEFER DIRECTORY ${CMAKE_SOURCE_DIR} CALL gn_fex_lto_keep_symbols)
    endif()
endif()
