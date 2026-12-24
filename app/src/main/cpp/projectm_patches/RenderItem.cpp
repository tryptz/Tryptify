// Modified copy of projectM 4.1.8's
// src/libprojectM/Renderer/RenderItem.cpp (LGPL-2.1), compiled in place of
// the original by projectm_patches.cmake.
//
//  - The destructor also deletes the index buffer bound in the item's vertex
//    array (2026-12-24). FinalComposite makes one (16 KB) for every preset
//    loaded and never deleted it. Done here because its class has no
//    destructor, and a patch swaps source files, not headers.
//
// Everything else is byte-for-byte upstream.

#include "RenderItem.hpp"

namespace libprojectM {
namespace Renderer {

void RenderItem::Init()
{
    glGenVertexArrays(1, &m_vaoID);
    glGenBuffers(1, &m_vboID);

    glBindVertexArray(m_vaoID);
    glBindBuffer(GL_ARRAY_BUFFER, m_vboID);

    InitVertexAttrib();

    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

RenderItem::~RenderItem()
{
    // An index buffer belongs to the vertex array it was bound in, and
    // FinalComposite, the one item with one, does not delete it.
    if (m_vaoID != 0)
    {
        GLint elementBuffer{0};
        glBindVertexArray(m_vaoID);
        glGetIntegerv(GL_ELEMENT_ARRAY_BUFFER_BINDING, &elementBuffer);
        glBindVertexArray(0);
        if (elementBuffer != 0)
        {
            const auto name = static_cast<GLuint>(elementBuffer);
            glDeleteBuffers(1, &name);
        }
    }

    glDeleteBuffers(1, &m_vboID);
    glDeleteVertexArrays(1, &m_vaoID);
}

} // namespace Renderer
} // namespace libprojectM
