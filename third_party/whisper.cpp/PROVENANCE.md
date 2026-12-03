# whisper.cpp in this repository

- Upstream: https://github.com/ggml-org/whisper.cpp, tag `v1.9.6`,
  commit `96ec4d9823e9d0211944172da35f9f29134af990`. MIT licence: `LICENSE`.
- Copied as it is, files unchanged, but only what an on-device CPU build
  needs: the top-level `CMakeLists.txt`, `cmake/`, `include/`, `src/` (its
  `.cpp`/`.h` files, `CMakeLists.txt` and `aneforge/`, which the library
  always builds), and from `ggml/`: `CMakeLists.txt`, `cmake/`, `include/`,
  and in `src/` the core sources, `ggml-version.h.in` and `ggml-cpu/`.
- Left out: the GPU and accelerator backends (CUDA, Metal, Vulkan, OpenCL,
  SYCL, CANN, HIP, MUSA and the rest), Core ML, OpenVINO and Vitis AI, examples,
  tests, bindings, models and samples. The build switches all of these off.
- Built by `app/src/main/cpp/whisper/whisper.cmake` (included from
  `app/src/main/cpp/CMakeLists.txt`) into `libwhisper` and ggml (static,
  `-O2` even in a debug build, never `-ffast-math`: ggml masks with
  `-INFINITY`), linked into `libmonochrome_whisper.so` with
  `whisper/whisper_jni.cpp` and `whisper/whisper_bridge.cpp`.
- The same tree, file for file, as TrypT-Recorder's, where the lyrics tool
  came from.

To update: copy the same parts of a newer tag over these, record its tag
and commit here, and run the host test with a model
(`app/src/main/cpp/whisper/tests/`, AGENTS.md "Lyrics by AI").
