// Modified copy of projectM 4.1.8's
// src/libprojectM/Renderer/TransitionShaderManager.cpp (LGPL-2.1), compiled in
// place of the original by projectm_patches.cmake.
//
//  - A transition between presets reads its place on the picture from the quad
//    it draws, not from gl_FragCoord (2026-12-29). With only the middle of the
//    canvas on screen (ProjectM.cpp here) the two differ, and the picture
//    jumped sideways for as long as presets blended.
//  - Its shaders compute in highp: a coordinate past 2048, which the canvas now
//    reaches both ways, is two pixels out in half floats.
//
// Everything else is byte-for-byte upstream.

#include "TransitionShaderManager.hpp"

#include "BuiltInTransitionsResources.hpp"

#include <iostream>

namespace libprojectM {
namespace Renderer {

namespace {

// Where on the picture a pixel is, from the quad and not from gl_FragCoord,
// which counts from the surface's corner. highp: a varying of the picture's
// size in half floats is a pixel or two out past 1024.
constexpr char kTransitionVertexShader[] = R"(
layout(location = 0) in vec2 iPosition;
out highp vec2 _prjm_uv;

void main() {
    _prjm_uv = iPosition * 0.5 + 0.5;
    gl_Position = vec4(iPosition, 0.0, 1.0);
}
)";

constexpr char kTransitionMainShader[] = R"(
in highp vec2 _prjm_uv;

void main() {
    vec4 _user_out_color = vec4(1.0, 1.0, 1.0, 1.0);

    mainImage(_user_out_color, _prjm_uv * iResolution.xy);

    _prjm_transition_out = vec4(_user_out_color.xyz, 1.0);
}
)";

} // namespace

TransitionShaderManager::TransitionShaderManager()
    : m_transitionShaders({CompileTransitionShader(kTransitionShaderBuiltInCircleGlsl330),
                           CompileTransitionShader(kTransitionShaderBuiltInPlasmaGlsl330),
                           CompileTransitionShader(kTransitionShaderBuiltInSimpleBlendGlsl330),
                           CompileTransitionShader(kTransitionShaderBuiltInSweepGlsl330),
                           CompileTransitionShader(kTransitionShaderBuiltInWarpGlsl330),
                           CompileTransitionShader(kTransitionShaderBuiltInZoomBlurGlsl330)})
    , m_mersenneTwister(m_randomDevice())
{
}

auto TransitionShaderManager::RandomTransition() -> std::shared_ptr<Shader>
{
    if (m_transitionShaders.empty())
    {
        return {};
    }

    return m_transitionShaders.at(m_mersenneTwister() % m_transitionShaders.size());
}

auto TransitionShaderManager::CompileTransitionShader(const std::string& shaderBodyCode) -> std::shared_ptr<Shader>
{
#ifdef USE_GLES
    // GLES also requires a precision specifier for variables and 3D samplers
    constexpr char versionHeader[] = "#version 300 es\n\nprecision highp float;\nprecision mediump sampler3D;\n";
#else
    constexpr char versionHeader[] = "#version 330\n\n";
#endif

    std::string fragmentShaderSource(static_cast<const char*>(versionHeader));
    fragmentShaderSource.append(kTransitionShaderHeaderGlsl330);
    fragmentShaderSource.append("\n");
    fragmentShaderSource.append(shaderBodyCode);
    fragmentShaderSource.append("\n");
    fragmentShaderSource.append(kTransitionMainShader);

    try
    {
        auto transitionShader = std::make_shared<Shader>();
        transitionShader->CompileProgram(std::string(versionHeader) + kTransitionVertexShader, fragmentShaderSource);
        return transitionShader;
    }
    catch (const ShaderException&)
    {
        // ToDo: Log proper shader compile error once logging API is in place
        return {};
    }
}

} // namespace Renderer
} // namespace libprojectM
