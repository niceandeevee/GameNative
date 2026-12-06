# Passed as CMAKE_PROJECT_INCLUDE by .github/workflows/build-fex.yml, so it runs after every project() call.
# FEX turns LTO on through CMAKE_INTERPROCEDURAL_OPTIMIZATION (ENABLE_LTO), which CMake maps to -flto=thin
# for clang. For the WOW64 build (libwow64fex.dll, which runs 32-bit games) this makes it full LTO: the whole
# emulator is optimized as one module, at the cost of a slower, single-threaded link.
#
# The ARM64EC build (libarm64ecfex.dll, 64-bit games) is built without LTO (ENABLE_LTO=False in the workflow):
# with thin or full LTO, llvm-mingw's linker loses libc++ symbols under ARM64EC's mangling (undefined
# std::__1::... "(EC symbol)" in libFEXCore.dll). This file leaves it alone either way.
if(MINGW_TRIPLE MATCHES "^arm64ec")
    return()
endif()

foreach(lang C CXX)
    set(CMAKE_${lang}_COMPILE_OPTIONS_IPO "-flto=full")
    set(CMAKE_${lang}_LINK_OPTIONS_IPO "-flto=full")
endforeach()

# Full LTO drops definitions whose only users it can't see, which thin LTO kept:
# - BTCpuSimulateImpl is called only from inline assembly in WOW64/Module.cpp;
# - FEX's own FlushInstructionCache and GetCurrentProcess (Common/WinAPI) are called only by compiler-rt's
#   __clear_cache, which joins the link after LTO has run.
# Marking them as linker roots (-u) is not enough for lld's full LTO; a reference from a regular (non-LTO) object
# is, so lto-keep-wow64.c holds one (verified with lld 19 on a reduced copy of the link). Added once the top
# directory's targets all exist.
set(GN_FEX_LTO_DIR ${CMAKE_CURRENT_LIST_DIR})
function(gn_fex_lto_keep_symbols)
    if(TARGET wow64fex)
        set(keep ${GN_FEX_LTO_DIR}/lto-keep-wow64.c)
        target_sources(wow64fex PRIVATE ${keep})
        set_source_files_properties(${keep} TARGET_DIRECTORY wow64fex PROPERTIES COMPILE_OPTIONS -fno-lto)
    endif()
endfunction()

if(CMAKE_CURRENT_SOURCE_DIR STREQUAL CMAKE_SOURCE_DIR)
    get_property(_gn_fex_lto_deferred GLOBAL PROPERTY GN_FEX_LTO_DEFERRED)
    if(NOT _gn_fex_lto_deferred)
        set_property(GLOBAL PROPERTY GN_FEX_LTO_DEFERRED TRUE)
        cmake_language(DEFER DIRECTORY ${CMAKE_SOURCE_DIR} CALL gn_fex_lto_keep_symbols)
    endif()
endif()
