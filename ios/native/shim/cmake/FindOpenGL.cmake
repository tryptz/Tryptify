# projectM looks for OpenGL (its own CMakeLists refuses to configure OpenGL ES
# anywhere but Linux and Android). On iPhone it is OpenGLES.framework, behind
# shim/gl's headers.
if(NOT TARGET OpenGL::GL)
    add_library(tryptify_gles INTERFACE)
    target_include_directories(tryptify_gles INTERFACE "${CMAKE_CURRENT_LIST_DIR}/../gl")
    target_compile_definitions(tryptify_gles INTERFACE GLES_SILENCE_DEPRECATION)
    add_library(OpenGL::GL ALIAS tryptify_gles)
endif()
set(OpenGL_FOUND TRUE)
