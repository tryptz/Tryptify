# The phone's C++ for iPhone (docs/ios-port.md): the files of app/src/main/cpp
# as they are, against jni/include/jni.h, with the phone's flags for each
# library (app/src/main/cpp/CMakeLists.txt). ios/native/build.sh runs it.
#
# On the phone each library is a .so of its own, so what one has inside (its
# inline functions, its copy of a header built with -ffast-math) never meets
# another's. An iPhone app is one binary. So here each library is first linked
# by itself into one object (ld -r) that shows nothing but its table of JNI
# functions, and those objects are what the app links.
#
# On Linux the same libraries are built as .so files, for tests/run.sh.
cmake_minimum_required(VERSION 3.24)
project(tryptify_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../.." ABSOLUTE)
set(APP_CPP "${REPO_ROOT}/app/src/main/cpp")
set(THIRD_PARTY "${REPO_ROOT}/third_party")
set(IPHONE FALSE)
if(CMAKE_SYSTEM_NAME STREQUAL "iOS")
    set(IPHONE TRUE)
    enable_language(OBJCXX)
    # Apple's C still makes "common" symbols of globals without a value, and
    # those stay visible through the ld -r below (ggml has four).
    add_compile_options($<$<COMPILE_LANGUAGE:C>:-fno-common>)
endif()

option(TRYPTIFY_VISUALIZER "MilkDrop (projectM over OpenGLES.framework)" ${IPHONE})
option(TRYPTIFY_WHISPER "Lyrics by AI (whisper.cpp)" ON)

find_package(Python3 REQUIRED COMPONENTS Interpreter)
set(GENERATE "${CMAKE_CURRENT_SOURCE_DIR}/generate_jni.py")
set(GENERATED "${CMAKE_CURRENT_BINARY_DIR}/generated")
set(OUT "${CMAKE_CURRENT_BINARY_DIR}/out")
file(MAKE_DIRECTORY "${GENERATED}" "${OUT}")

include_directories("${CMAKE_CURRENT_SOURCE_DIR}/jni/include")

set_property(GLOBAL PROPERTY TRYPTIFY_LIBRARIES "")

# tryptify_library(<name> SOURCES <files> [LINK <static libraries>]): the
# library <name>, its trampolines, and on an iPhone its one object in
# out/<name>.o. Flags and folders are set on the target tryptify_<name>.
function(tryptify_library name)
    cmake_parse_arguments(ARG "" "" "SOURCES;LINK" ${ARGN})
    set(table "${GENERATED}/${name}_jni.cpp")
    add_custom_command(OUTPUT "${table}"
        COMMAND Python3::Interpreter "${GENERATE}" table ${name} "${table}" ${ARG_SOURCES}
        DEPENDS "${GENERATE}" ${ARG_SOURCES}
        VERBATIM)
    set(target tryptify_${name})
    if(IPHONE)
        add_library(${target} STATIC ${ARG_SOURCES} "${table}" "${CMAKE_CURRENT_SOURCE_DIR}/jni/log.cpp")
        target_link_libraries(${target} PRIVATE ${ARG_LINK})
        set(archives "")
        set(targets "")
        foreach(library ${ARG_LINK})
            # A target's archive; a system library (z) is the app's to link.
            if(TARGET ${library})
                list(APPEND archives "$<TARGET_FILE:${library}>")
                list(APPEND targets ${library})
            endif()
        endforeach()
        set(object "${OUT}/${name}.o")
        add_custom_command(OUTPUT "${object}"
            COMMAND "${CMAKE_CXX_COMPILER}" -r -nostdlib -arch ${CMAKE_OSX_ARCHITECTURES} -isysroot "${CMAKE_OSX_SYSROOT}"
                    ${TRYPTIFY_MIN_FLAG} -Wl,-exported_symbol,_tryptify_jni_table_${name}
                    -Wl,-force_load,$<TARGET_FILE:${target}> ${archives} -o "${object}"
            DEPENDS ${target} ${targets}
            COMMAND_EXPAND_LISTS VERBATIM)
        add_custom_target(${name}_object ALL DEPENDS "${object}")
    else()
        add_library(${target} SHARED ${ARG_SOURCES} "${table}" "${CMAKE_CURRENT_SOURCE_DIR}/jni/log.cpp")
        target_link_libraries(${target} PRIVATE ${ARG_LINK})
        file(WRITE "${GENERATED}/${name}.map" "{ global: tryptify_jni_table_${name}; local: *; };\n")
        target_link_options(${target} PRIVATE "-Wl,--version-script,${GENERATED}/${name}.map" -Wl,--no-undefined)
    endif()
    set_property(GLOBAL APPEND PROPERTY TRYPTIFY_LIBRARIES ${name})
endfunction()

# ── DSP ──────────────────────────────────────────────────────────────────
tryptify_library(dsp SOURCES
    "${APP_CPP}/dsp/dsp_engine.cpp"
    "${APP_CPP}/dsp/dsp_jni.cpp"
    "${APP_CPP}/dsp/oxford/oxford_jni.cpp"
    "${APP_CPP}/dsp/scope/wave_scope.cpp"
    "${APP_CPP}/dsp/scope/spectrum_waterfall_jni.cpp"
    "${APP_CPP}/dsp/meter/loudness_jni.cpp"
    "${APP_CPP}/dsp/meter/dynamic_range_jni.cpp"
    "${APP_CPP}/dsp/replaygain/replay_gain_jni.cpp"
    "${APP_CPP}/dsp/headphone_room_jni.cpp")
target_include_directories(tryptify_dsp PRIVATE
    "${APP_CPP}/dsp" "${APP_CPP}/dsp/util" "${APP_CPP}/dsp/snapins" "${APP_CPP}/dsp/oxford")
target_compile_options(tryptify_dsp PRIVATE -O3 -ffast-math -fno-exceptions -fno-rtti)
if(IPHONE)
    target_compile_options(tryptify_dsp PRIVATE -include "${CMAKE_CURRENT_SOURCE_DIR}/shim/apple_names.h")
endif()

# ── Trypt Mania ──────────────────────────────────────────────────────────
# Not -ffast-math: see the phone's CMakeLists.txt.
tryptify_library(glyph SOURCES
    "${APP_CPP}/glyph/glyph_timing.cpp" "${APP_CPP}/glyph/glyph_engine.cpp" "${APP_CPP}/glyph/glyph_jni.cpp")
target_include_directories(tryptify_glyph PRIVATE "${APP_CPP}/glyph")
target_compile_options(tryptify_glyph PRIVATE -O3 -fno-exceptions -fno-rtti)

# ── Motion blur ──────────────────────────────────────────────────────────
tryptify_library(motion SOURCES "${APP_CPP}/motion/motion_blur.cpp" "${APP_CPP}/motion/motion_jni.cpp")
target_include_directories(tryptify_motion PRIVATE "${APP_CPP}/motion")
target_compile_options(tryptify_motion PRIVATE -O2 -fno-exceptions -fno-rtti)

# ── RAR import ───────────────────────────────────────────────────────────
include("${APP_CPP}/archive/libarchive_rar.cmake")
if(IPHONE)
    # The phone's two configurations are Android's and Linux's: Darwin's is ours.
    set_target_properties(archive_rar PROPERTIES COMPILE_DEFINITIONS "PLATFORM_CONFIG_H=\"iphone_archive.h\"")
    target_include_directories(archive_rar PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/shim/archive")
endif()
tryptify_library(archive SOURCES "${APP_CPP}/archive/rar_reader.cpp" "${APP_CPP}/archive/rar_jni.cpp" LINK archive_rar z)
target_compile_options(tryptify_archive PRIVATE -O2 -fno-exceptions -fno-rtti)

# ── Tags ─────────────────────────────────────────────────────────────────
include("${APP_CPP}/tags/taglib.cmake")
tryptify_library(tags SOURCES "${APP_CPP}/tags/tag_reader.cpp" "${APP_CPP}/tags/tags_jni.cpp" LINK tag z)
target_include_directories(tryptify_tags PRIVATE "${APP_CPP}/tags" ${TAGLIB_INCLUDE_DIRS})
target_compile_options(tryptify_tags PRIVATE -O2 -fvisibility=hidden)

# ── Atmos, with libmysofa ────────────────────────────────────────────────
set(MYSOFA_DIR "${THIRD_PARTY}/libmysofa")
file(GLOB MYSOFA_SRC "${MYSOFA_DIR}/hrtf/*.c" "${MYSOFA_DIR}/hdf/*.c" "${MYSOFA_DIR}/resampler/speex_resampler.c")
add_library(mysofa STATIC ${MYSOFA_SRC})
target_include_directories(mysofa PUBLIC "${MYSOFA_DIR}/hrtf" "${MYSOFA_DIR}/hdf" "${MYSOFA_DIR}/resampler")
target_compile_definitions(mysofa PRIVATE OUTSIDE_SPEEX RANDOM_PREFIX=mysofa)
target_compile_options(mysofa PRIVATE -O2 -w)
add_library(atmos_core STATIC "${APP_CPP}/atmos/atmos.cpp")
target_include_directories(atmos_core PRIVATE "${APP_CPP}/atmos")
target_compile_options(atmos_core PRIVATE -O3 -fno-exceptions -fno-rtti)
tryptify_library(atmos SOURCES
    "${APP_CPP}/atmos/atmos_jni.cpp" "${APP_CPP}/atmos/placer_jni.cpp"
    "${APP_CPP}/atmos/render/sofa_loader.cpp" "${APP_CPP}/atmos/render/room_sofa.cpp"
    LINK atmos_core mysofa z)
target_include_directories(tryptify_atmos PRIVATE "${APP_CPP}/atmos" "${MYSOFA_DIR}/hrtf")
target_compile_options(tryptify_atmos PRIVATE -O3 -ffast-math)
if(NOT IPHONE)
    target_link_libraries(tryptify_atmos PRIVATE m)
endif()

# ── Pitch ────────────────────────────────────────────────────────────────
tryptify_library(stretch SOURCES "${APP_CPP}/stretch/stretch_jni.cpp")
target_include_directories(tryptify_stretch PRIVATE "${THIRD_PARTY}/signalsmith-stretch")
target_compile_options(tryptify_stretch PRIVATE -O3 -fno-exceptions -fno-rtti)

# ── Lyrics by AI ─────────────────────────────────────────────────────────
# The CPU backend, as on the phone, with Apple's Accelerate for its matrices.
if(TRYPTIFY_WHISPER)
    set(GGML_METAL OFF)
    set(GGML_BLAS OFF)
    set(GGML_ACCELERATE ON)
    include("${APP_CPP}/whisper/whisper.cmake")
    tryptify_library(whisper SOURCES "${APP_CPP}/whisper/whisper_jni.cpp" "${APP_CPP}/whisper/whisper_bridge.cpp"
        LINK whisper ggml ggml-cpu ggml-base)
    target_compile_options(tryptify_whisper PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
endif()

# ── MilkDrop ─────────────────────────────────────────────────────────────
if(TRYPTIFY_VISUALIZER)
    if(NOT IPHONE)
        message(FATAL_ERROR "The visualizer's stage is OpenGLES.framework's: an iPhone build only")
    endif()
    # As the phone's CMakeLists.txt: version.h is written from the top-level
    # project's version, which is not projectM's. Keep in step with it.
    set(CMAKE_PROJECT_VERSION 4.1.8)
    set(CMAKE_PROJECT_VERSION_MAJOR 4)
    set(CMAKE_PROJECT_VERSION_MINOR 1)
    set(CMAKE_PROJECT_VERSION_PATCH 8)
    set(ENABLE_SYSTEM_PROJECTM_EVAL OFF CACHE BOOL "" FORCE)
    set(ENABLE_SYSTEM_GLM OFF CACHE BOOL "" FORCE)
    set(ENABLE_DEBUG_POSTFIX OFF CACHE BOOL "" FORCE)
    set(ENABLE_SDL_UI OFF CACHE BOOL "" FORCE)
    set(ENABLE_INSTALL OFF CACHE BOOL "" FORCE)
    set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    # ENABLE_GLES refuses any system but Linux and Android, so it stays off and
    # what it would have set is set here: the ES shaders and code (USE_GLES),
    # and shim/cmake's OpenGL.
    set(ENABLE_GLES OFF CACHE BOOL "" FORCE)
    set(USE_GLES ON)
    list(PREPEND CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/shim/cmake")
    add_subdirectory("${THIRD_PARTY}/projectm" "${CMAKE_BINARY_DIR}/projectm" EXCLUDE_FROM_ALL)
    include("${APP_CPP}/projectm_patches/projectm_patches.cmake")

    tryptify_library(visualizer SOURCES
        "${APP_CPP}/projectm_bridge.cpp" "${APP_CPP}/projectm_jni.cpp" "${APP_CPP}/audio_ring_buffer.cpp"
        "${CMAKE_CURRENT_SOURCE_DIR}/visualizer/stage_jni.cpp" "${CMAKE_CURRENT_SOURCE_DIR}/visualizer/stage_eagl.mm"
        LINK projectM_playlist projectM)
    target_include_directories(tryptify_visualizer PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/visualizer"
        "${CMAKE_CURRENT_SOURCE_DIR}/shim/gl"
        "${APP_CPP}"
        "${THIRD_PARTY}/projectm/src/api/include"
        "${THIRD_PARTY}/projectm/src/playlist/api"
        "${CMAKE_BINARY_DIR}/projectm/src/api/include"
        "${CMAKE_BINARY_DIR}/projectm/src/playlist/include")
    target_compile_definitions(tryptify_visualizer PRIVATE GLES_SILENCE_DEPRECATION)
    target_compile_options(tryptify_visualizer PRIVATE $<$<COMPILE_LANGUAGE:OBJCXX>:-fobjc-arc>)
endif()

# ── The audio output and the decoders ────────────────────────────────────
# Everything in audio/ but its tests: .c, .cpp, .m and .mm (Objective-C with
# ARC). What it needs beyond that (folders, flags, other libraries) goes in
# audio/audio.cmake, which sees the target tryptify_audio, and the frameworks
# the app must link for it in ${OUT}/link.txt, which it writes.
if(IPHONE)
    file(GLOB_RECURSE AUDIO_SOURCES CONFIGURE_DEPENDS
        "${CMAKE_CURRENT_SOURCE_DIR}/audio/*.c" "${CMAKE_CURRENT_SOURCE_DIR}/audio/*.cpp"
        "${CMAKE_CURRENT_SOURCE_DIR}/audio/*.m" "${CMAKE_CURRENT_SOURCE_DIR}/audio/*.mm")
    list(FILTER AUDIO_SOURCES EXCLUDE REGEX "/tests/")
    if(AUDIO_SOURCES)
        enable_language(OBJC)
        tryptify_library(audio SOURCES ${AUDIO_SOURCES})
        target_include_directories(tryptify_audio PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/audio" "${APP_CPP}")
        target_compile_options(tryptify_audio PRIVATE -O2 $<$<COMPILE_LANGUAGE:OBJC,OBJCXX>:-fobjc-arc>)
    endif()
    include("${CMAKE_CURRENT_SOURCE_DIR}/audio/audio.cmake" OPTIONAL)
endif()

# ── Finding a function ───────────────────────────────────────────────────
get_property(LIBRARIES GLOBAL PROPERTY TRYPTIFY_LIBRARIES)
add_custom_command(OUTPUT "${GENERATED}/jni_find.cpp"
    COMMAND Python3::Interpreter "${GENERATE}" find "${GENERATED}/jni_find.cpp" ${LIBRARIES}
    DEPENDS "${GENERATE}" VERBATIM)
if(IPHONE)
    add_library(tryptify_find STATIC "${GENERATED}/jni_find.cpp")
    # One archive for the app to link: find, and each library's one object.
    set(objects "")
    foreach(name ${LIBRARIES})
        list(APPEND objects "${OUT}/${name}.o")
    endforeach()
    set(archive "${OUT}/libtryptify_native.a")
    add_custom_command(OUTPUT "${archive}"
        COMMAND xcrun libtool -static -o "${archive}" $<TARGET_FILE:tryptify_find> ${objects}
        DEPENDS tryptify_find ${objects} VERBATIM)
    add_custom_target(tryptify_native ALL DEPENDS "${archive}")
else()
    add_library(tryptify_find SHARED "${GENERATED}/jni_find.cpp")
    foreach(name ${LIBRARIES})
        target_link_libraries(tryptify_find PUBLIC tryptify_${name})
    endforeach()
    add_executable(jni_test tests/jni_test.cpp)
    target_link_libraries(jni_test PRIVATE tryptify_find)
endif()
