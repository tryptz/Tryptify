# whisper.cpp (third_party/whisper.cpp, vendored, MIT; see its PROVENANCE.md),
# its CPU backend only, built as static libraries for the app's own lyrics
# transcription. Included by the app's CMakeLists.txt and by whisper/tests,
# so both build the same thing.
#
# Not -ffast-math, here or on the bridge: ggml masks attention with -INFINITY
# and its softmax relies on it, which the phone's compiler would fold away
# under that flag (see AGENTS.md, "Build and test").

set(WHISPER_DIR ${CMAKE_CURRENT_LIST_DIR}/../../../../../third_party/whisper.cpp)
if(NOT EXISTS ${WHISPER_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "third_party/whisper.cpp is missing; it is vendored, not a submodule.")
endif()

# Normal variables, not cache entries: they hold for whisper.cpp's directory
# and leave every other project in this build alone (projectM is built
# shared, and its option has put BUILD_SHARED_LIBS=ON in the cache).
# whisper.cpp's top level asks for CMake 3.5, under which option() would
# ignore a normal variable and take the cache's: CMP0077 NEW makes it listen.
set(CMAKE_POLICY_DEFAULT_CMP0077 NEW)
set(BUILD_SHARED_LIBS OFF)
set(WHISPER_BUILD_TESTS OFF)
set(WHISPER_BUILD_EXAMPLES OFF)
set(WHISPER_BUILD_SERVER OFF)
# Not tuned to the build machine's CPU: the code runs on every phone the app
# installs on. No OpenMP runtime to ship; ggml's own threads are used.
set(GGML_NATIVE OFF)
set(GGML_OPENMP OFF)
set(GGML_BACKEND_DL OFF)
set(GGML_CCACHE OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_subdirectory(${WHISPER_DIR} ${CMAKE_CURRENT_BINARY_DIR}/whisper.cpp EXCLUDE_FROM_ALL)
unset(CMAKE_POLICY_DEFAULT_CMP0077)
unset(BUILD_SHARED_LIBS)
unset(WHISPER_BUILD_TESTS)
unset(WHISPER_BUILD_EXAMPLES)
unset(WHISPER_BUILD_SERVER)
unset(GGML_NATIVE)
unset(GGML_OPENMP)
unset(GGML_BACKEND_DL)
unset(GGML_CCACHE)

# Optimised whatever the build type: at a debug build's -O0 the model would
# take many times as long as the song, and the debug APK is what gets tried.
foreach(target whisper ggml ggml-base ggml-cpu)
    if(TARGET ${target})
        target_compile_options(${target} PRIVATE -O2)
    endif()
endforeach()
