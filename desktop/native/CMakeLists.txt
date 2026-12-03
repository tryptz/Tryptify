# The Windows app's own native code. Built on Windows, for x64, by Gradle
# (:desktop:buildTouchLibrary, which packaging, `run` and the tests depend
# on there) with the machine's Visual C++:
#
#   cmake -S desktop/native -B desktop/build/native/cmake -A x64 -DJAVA_HOME=<a JDK>
#   cmake --build desktop/build/native/cmake --config Release
#
# On Linux, native/check-mingw.sh compiles it with a Windows cross-compiler:
# a compile check, not the build that ships.
#
# The app's DSP, Atmos and the other libraries shared with the phone are
# added here as they are ported; see docs/windows-port.md.
cmake_minimum_required(VERSION 3.20)
project(tryptify_desktop_native LANGUAGES CXX)

if(NOT WIN32)
    message(FATAL_ERROR "desktop/native builds on Windows (or with a Windows cross-compiler) only")
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# The C runtime goes inside each DLL: nothing to install on the listener's
# PC, and no question of which vcruntime the bundled Java brought.
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")

if(NOT JAVA_HOME)
    set(JAVA_HOME "$ENV{JAVA_HOME}")
endif()
file(TO_CMAKE_PATH "${JAVA_HOME}" JAVA_HOME)
if(NOT EXISTS "${JAVA_HOME}/include/jni.h")
    message(FATAL_ERROR "JAVA_HOME (${JAVA_HOME}) has no include/jni.h: pass -DJAVA_HOME=<a JDK>")
endif()
set(TRYPTIFY_JNI_INCLUDES "${JAVA_HOME}/include" "${JAVA_HOME}/include/win32")

add_library(tryptify_touch SHARED touch/tryptify_touch.cpp)
target_include_directories(tryptify_touch PRIVATE ${TRYPTIFY_JNI_INCLUDES})
target_compile_definitions(tryptify_touch PRIVATE
    UNICODE _UNICODE WIN32_LEAN_AND_MEAN NOMINMAX
    _WIN32_WINNT=0x0A00 WINVER=0x0A00)
target_link_libraries(tryptify_touch PRIVATE user32 ole32)
if(MSVC)
    target_compile_options(tryptify_touch PRIVATE /W4 /permissive- /EHsc /utf-8)
    # The touch keyboard is a WinRT call.
    target_link_libraries(tryptify_touch PRIVATE runtimeobject)
else()
    target_compile_options(tryptify_touch PRIVATE -Wall -Wextra)
    # No libstdc++ or libgcc DLL beside it.
    target_link_options(tryptify_touch PRIVATE -static)
endif()
set_target_properties(tryptify_touch PROPERTIES PREFIX "")

# One known folder for the DLLs, whatever the generator calls its own
# (Visual Studio's has a folder a configuration).
if(TRYPTIFY_OUT)
    file(TO_CMAKE_PATH "${TRYPTIFY_OUT}" TRYPTIFY_OUT)
    foreach(config "" _DEBUG _RELEASE _RELWITHDEBINFO _MINSIZEREL)
        set_target_properties(tryptify_touch PROPERTIES RUNTIME_OUTPUT_DIRECTORY${config} "${TRYPTIFY_OUT}")
    endforeach()
endif()
