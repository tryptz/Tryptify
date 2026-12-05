# Host test of the lyrics transcription bridge: the same whisper.cpp and the
# same whisper_bridge.cpp the app builds, on the desktop. It transcribes a real
# recording when WHISPER_TEST_MODEL and WHISPER_TEST_WAV name a model and a
# 16 kHz mono WAV, and passes with a note otherwise:
#
#   cmake -S app/src/main/cpp/whisper/tests -B build/whisper-tests
#   cmake --build build/whisper-tests
#   WHISPER_TEST_MODEL=ggml-tiny-q5_1.bin WHISPER_TEST_WAV=jfk.wav \
#       ctest --test-dir build/whisper-tests --output-on-failure
#
# jfk.wav is whisper.cpp's own sample (samples/jfk.wav upstream). With Base
# add WHISPER_TEST_HEADS=4, the model's alignment-heads code.
cmake_minimum_required(VERSION 3.22)
project(whisper_bridge_tests LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

include(${CMAKE_CURRENT_SOURCE_DIR}/../whisper.cmake)

enable_testing()
add_executable(whisper_bridge_test whisper_bridge_test.cpp ../whisper_bridge.cpp)
target_include_directories(whisper_bridge_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/..)
# Its checks are asserts: kept in a release build.
target_compile_options(whisper_bridge_test PRIVATE -UNDEBUG)
target_link_libraries(whisper_bridge_test PRIVATE whisper)
add_test(NAME whisper_bridge COMMAND whisper_bridge_test)
