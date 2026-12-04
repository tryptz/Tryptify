# MilkDrop for the desktop app: projectM with the phone's own bridge and JNI
# (app/src/main/cpp/projectm_bridge.cpp, projectm_jni.cpp), compiled as they
# are, and a stage for it to draw on: an OpenGL context with no window, read
# back by the app (stage_jni.cpp).
#
# Windows, the build that ships (Gradle's :desktop:buildVisualizerLibrary):
# desktop OpenGL 3.3 through WGL, GLEW from vcpkg, projectM as DLLs of its own
# (LGPL: a listener may put another build in their place).
#
#   vcpkg install glew:x64-windows
#   cmake -S desktop/native/visualizer -B <build> -A x64 -DJAVA_HOME=<a JDK> \
#         -DCMAKE_TOOLCHAIN_FILE=<vcpkg>/scripts/buildsystems/vcpkg.cmake -DTRYPTIFY_OUT=<folder>
#   cmake --build <build> --config Release
#
# Linux, for this repository's tests (desktop/native/visualizer/build-linux.sh):
# OpenGL ES 3 through EGL, as the phone has it, on Mesa's software renderer.
# The same bridge and the same projectM sources; only the stage differs.
cmake_minimum_required(VERSION 3.22)
project(tryptify_visualizer LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../.." ABSOLUTE)
set(APP_CPP "${REPO_ROOT}/app/src/main/cpp")
set(PROJECTM_DIR "${REPO_ROOT}/third_party/projectm")
if(NOT EXISTS "${PROJECTM_DIR}/vendor/projectm-eval/CMakeLists.txt")
    message(FATAL_ERROR "third_party/projectm is not checked out: git submodule update --init --recursive --depth 1")
endif()

if(NOT JAVA_HOME)
    set(JAVA_HOME "$ENV{JAVA_HOME}")
endif()
file(TO_CMAKE_PATH "${JAVA_HOME}" JAVA_HOME)
if(NOT EXISTS "${JAVA_HOME}/include/jni.h")
    message(FATAL_ERROR "JAVA_HOME (${JAVA_HOME}) has no include/jni.h: pass -DJAVA_HOME=<a JDK>")
endif()
if(WIN32)
    set(TRYPTIFY_JNI_INCLUDES "${JAVA_HOME}/include" "${JAVA_HOME}/include/win32")
else()
    set(TRYPTIFY_JNI_INCLUDES "${JAVA_HOME}/include" "${JAVA_HOME}/include/linux")
endif()

# projectM's version.h is written from the top-level project's version, which
# is this file's (app/src/main/cpp/CMakeLists.txt says how that was found).
# Keep in step with third_party/projectm/CMakeLists.txt; the patches below
# stop the build if it is not.
set(CMAKE_PROJECT_VERSION 4.1.6)
set(CMAKE_PROJECT_VERSION_MAJOR 4)
set(CMAKE_PROJECT_VERSION_MINOR 1)
set(CMAKE_PROJECT_VERSION_PATCH 6)

set(ENABLE_SYSTEM_PROJECTM_EVAL OFF CACHE BOOL "" FORCE)
set(ENABLE_DEBUG_POSTFIX OFF CACHE BOOL "" FORCE)
set(ENABLE_SDL_UI OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
if(WIN32)
    set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
else()
    # Linux draws with OpenGL ES 3, as the phone does. TRYPTIFY_DESKTOP_GL
    # builds it for desktop OpenGL 3.3 core instead, which is what Windows
    # draws with: projectM compiles other shaders and takes other paths there,
    # and a fault of that side can then be looked at here, on the same Mesa.
    option(TRYPTIFY_DESKTOP_GL "On Linux, draw with desktop OpenGL 3.3 core, as the Windows build does" OFF)
    if(NOT TRYPTIFY_DESKTOP_GL)
        set(ENABLE_GLES ON CACHE BOOL "" FORCE)
    endif()
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
endif()

add_subdirectory("${PROJECTM_DIR}" "${CMAKE_BINARY_DIR}/projectm")
# The phone's fixes to projectM's own sources: the same files, the same guard.
include("${APP_CPP}/projectm_patches/projectm_patches.cmake")

if(WIN32)
    set(STAGE_SOURCE stage_wgl.cpp)
else()
    set(STAGE_SOURCE stage_egl.cpp)
endif()

add_library(tryptify_visualizer SHARED
    "${APP_CPP}/projectm_bridge.cpp"
    "${APP_CPP}/projectm_jni.cpp"
    "${APP_CPP}/audio_ring_buffer.cpp"
    stage_jni.cpp
    ${STAGE_SOURCE}
)
target_include_directories(tryptify_visualizer PRIVATE
    # android/log.h for the phone's bridge, and unistd.h where Windows has none.
    "${CMAKE_CURRENT_SOURCE_DIR}/shim"
    "${APP_CPP}"
    "${PROJECTM_DIR}/src/api/include"
    "${PROJECTM_DIR}/src/playlist/api"
    "${CMAKE_BINARY_DIR}/projectm/src/api/include"
    "${CMAKE_BINARY_DIR}/projectm/src/playlist/include"
    ${TRYPTIFY_JNI_INCLUDES}
)
target_link_libraries(tryptify_visualizer PRIVATE projectM projectM_playlist)

if(WIN32)
    find_package(OpenGL REQUIRED)
    find_package(GLEW REQUIRED)
    target_include_directories(tryptify_visualizer PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/shim/windows")
    target_compile_definitions(tryptify_visualizer PRIVATE UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX _CRT_SECURE_NO_WARNINGS)
    # The name GLEW's package gives its library is not one name everywhere (projectM's own build asks the same way).
    if(TARGET GLEW::glew)
        set(TRYPTIFY_GLEW GLEW::glew)
    elseif(TARGET GLEW::GLEW)
        set(TRYPTIFY_GLEW GLEW::GLEW)
    else()
        set(TRYPTIFY_GLEW GLEW::glew_s)
    endif()
    target_link_libraries(tryptify_visualizer PRIVATE OpenGL::GL ${TRYPTIFY_GLEW} user32 gdi32)
    if(MSVC)
        target_compile_options(tryptify_visualizer PRIVATE /EHsc /utf-8)
    endif()
    set_target_properties(tryptify_visualizer PROPERTIES PREFIX "")
elseif(TRYPTIFY_DESKTOP_GL)
    find_package(OpenGL REQUIRED)
    target_compile_definitions(tryptify_visualizer PRIVATE TRYPTIFY_DESKTOP_GL)
    target_link_libraries(tryptify_visualizer PRIVATE EGL OpenGL::GL pthread)
    target_link_options(tryptify_visualizer PRIVATE -Wl,--exclude-libs,ALL)
else()
    target_link_libraries(tryptify_visualizer PRIVATE EGL GLESv2 pthread)
    # Nothing of projectM's is offered to whatever else is in the process.
    target_link_options(tryptify_visualizer PRIVATE -Wl,--exclude-libs,ALL)
endif()

# One known folder for what is built, whatever the generator calls its own.
if(TRYPTIFY_OUT)
    file(TO_CMAKE_PATH "${TRYPTIFY_OUT}" TRYPTIFY_OUT)
    set(TRYPTIFY_SHIPPED tryptify_visualizer)
    if(WIN32)
        list(APPEND TRYPTIFY_SHIPPED projectM projectM_playlist)
    endif()
    foreach(target ${TRYPTIFY_SHIPPED})
        foreach(config "" _DEBUG _RELEASE _RELWITHDEBINFO _MINSIZEREL)
            set_target_properties(${target} PROPERTIES
                RUNTIME_OUTPUT_DIRECTORY${config} "${TRYPTIFY_OUT}"
                LIBRARY_OUTPUT_DIRECTORY${config} "${TRYPTIFY_OUT}")
        endforeach()
    endforeach()
endif()
