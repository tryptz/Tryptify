# Host build of the preset crash scanner: projectM exactly as the app builds it
# (GLES, the vendored projectM-eval, the fixes in projectm_patches/), under
# AddressSanitizer, linked into a harness that loads and renders presets on a
# headless EGL context. See README.md.
cmake_minimum_required(VERSION 3.22)
project(preset_crash_scan C CXX)

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../.." ABSOLUTE)

set(ENABLE_GLES ON CACHE BOOL "" FORCE)
set(ENABLE_SYSTEM_PROJECTM_EVAL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(ENABLE_DEBUG_POSTFIX OFF CACHE BOOL "" FORCE)

# ASan on everything, projectM included: a preset that corrupts memory without
# happening to crash a desktop can still crash a phone, and ASan turns every
# such write into a report.
option(PCS_ASAN "Build with AddressSanitizer; off to measure memory with leak" ON)
if(PCS_ASAN)
    add_compile_options(-fsanitize=address -fno-omit-frame-pointer)
    add_link_options(-fsanitize=address)
endif()

# projectM reads its version off the top project, as in the app's CMakeLists.txt;
# without it a second configure leaves it blank and its wrapper does not compile.
set(CMAKE_PROJECT_VERSION 4.1.8)
set(CMAKE_PROJECT_VERSION_MAJOR 4)
set(CMAKE_PROJECT_VERSION_MINOR 1)
set(CMAKE_PROJECT_VERSION_PATCH 8)
add_subdirectory(${REPO_ROOT}/third_party/projectm ${CMAKE_BINARY_DIR}/projectm)
include(${REPO_ROOT}/app/src/main/cpp/projectm_patches/projectm_patches.cmake)

add_executable(harness harness.cpp)
target_include_directories(harness PRIVATE
    ${REPO_ROOT}/third_party/projectm/src/api/include
    ${CMAKE_BINARY_DIR}/projectm/src/api/include)
target_link_libraries(harness projectM EGL GLESv2 pthread)

add_executable(leak leak.cpp)
target_include_directories(leak PRIVATE
    ${REPO_ROOT}/third_party/projectm/src/api/include
    ${CMAKE_BINARY_DIR}/projectm/src/api/include)
target_link_libraries(leak projectM EGL GLESv2 pthread dl)

add_executable(upright upright.cpp)
target_include_directories(upright PRIVATE
    ${REPO_ROOT}/third_party/projectm/src/api/include
    ${CMAKE_BINARY_DIR}/projectm/src/api/include)
target_link_libraries(upright projectM EGL GLESv2 pthread)

add_executable(scope_test scope_test.cpp)
target_include_directories(scope_test PRIVATE ${REPO_ROOT}/app/src/main/cpp)

# What MilkDrop hears, against projectM's own analysis; no GL.
set(PM_AUDIO ${REPO_ROOT}/third_party/projectm/src/libprojectM/Audio)
add_executable(music_feed_test ${REPO_ROOT}/app/src/main/cpp/tests/music_feed_test.cpp
    ${REPO_ROOT}/app/src/main/cpp/projectm_patches/PCM.cpp
    ${PM_AUDIO}/MilkdropFFT.cpp ${PM_AUDIO}/Loudness.cpp ${PM_AUDIO}/WaveformAligner.cpp)
target_include_directories(music_feed_test PRIVATE ${REPO_ROOT}/app/src/main/cpp ${PM_AUDIO}
    ${REPO_ROOT}/third_party/projectm/src/api/include ${CMAKE_BINARY_DIR}/projectm/src/api/include)
target_compile_definitions(music_feed_test PRIVATE PROJECTM_STATIC_DEFINE)
target_compile_options(music_feed_test PRIVATE -ffast-math)

add_executable(same same.cpp)
target_include_directories(same PRIVATE
    ${REPO_ROOT}/third_party/projectm/src/api/include
    ${CMAKE_BINARY_DIR}/projectm/src/api/include)
target_link_libraries(same projectM EGL GLESv2 pthread)
