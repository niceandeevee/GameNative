# vkBasalt (DadSchoorse/vkBasalt 4f97f09f, zlib license) with GameNative's depth-capture rework.
# Built as its own layer so it never clashes with the vkBasalt in the extra_libs package.
cmake_minimum_required(VERSION 3.18)

# CPU tuning (cpu.cmake) and full LTO for release builds, like GameNative's other native libraries.
if (ANDROID)
    include(${CMAKE_CURRENT_LIST_DIR}/../lto.cmake)
endif ()

file(GLOB VKBASALT_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/*.cpp ${CMAKE_CURRENT_SOURCE_DIR}/*.c ${CMAKE_CURRENT_SOURCE_DIR}/reshade/*.cpp)

add_library(vkbasalt_gn SHARED ${VKBASALT_SOURCES})
target_compile_features(vkbasalt_gn PRIVATE cxx_std_20)
target_compile_definitions(vkbasalt_gn PRIVATE VKBASALT_X11=0)
# headers for the layer interface come first so the NDK's older vulkan headers are not picked up
target_include_directories(vkbasalt_gn BEFORE PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/include
        ${CMAKE_CURRENT_SOURCE_DIR}/generated
        ${CMAKE_CURRENT_SOURCE_DIR}/reshade
        ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(vkbasalt_gn PRIVATE -fvisibility=hidden -Wno-unused-parameter -Wno-missing-field-initializers)
if (ANDROID)
    target_link_libraries(vkbasalt_gn PRIVATE log)
    target_link_options(vkbasalt_gn PRIVATE -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL)
else ()
    target_link_libraries(vkbasalt_gn PRIVATE pthread dl)
endif ()
