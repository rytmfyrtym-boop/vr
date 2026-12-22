package com.mrcardboard.core

import android.opengl.GLES30
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class Mesh private constructor(
    private val vboId: Int,
    private val iboId: Int,
    private val indexCount: Int
) {
    fun draw(program: Int) {
        GLES30.glUseProgram(program)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, iboId)

        val stride = 6 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)

        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    fun release() {
        val ids = intArrayOf(vboId, iboId)
        GLES30.glDeleteBuffers(2, ids, 0)
    }

    companion object {
        private fun build(vertices: FloatArray, indices: ShortArray): Mesh {
            val bufs = IntArray(2)
            GLES30.glGenBuffers(2, bufs, 0)
            val vbo = bufs[0]
            val ibo = bufs[1]

            val vb = GlUtil.createFloatBuffer(vertices)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferData(
                GLES30.GL_ARRAY_BUFFER,
                vertices.size * 4,
                vb,
                GLES30.GL_STATIC_DRAW
            )

            val ib = GlUtil.createShortBuffer(indices)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
            GLES30.glBufferData(
                GLES30.GL_ELEMENT_ARRAY_BUFFER,
                indices.size * 2,
                ib,
                GLES30.GL_STATIC_DRAW
            )

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
            return Mesh(vbo, ibo, indices.size)
        }

        fun createCube(): Mesh {
            // Unit cube centered at origin (-0.5..0.5), 24 vertices with face normals
            val v = floatArrayOf(
                // Front (+Z)
                -0.5f, -0.5f,  0.5f,  0f,  0f,  1f,
                 0.5f, -0.5f,  0.5f,  0f,  0f,  1f,
                 0.5f,  0.5f,  0.5f,  0f,  0f,  1f,
                -0.5f,  0.5f,  0.5f,  0f,  0f,  1f,
                // Back (-Z)
                 0.5f, -0.5f, -0.5f,  0f,  0f, -1f,
                -0.5f, -0.5f, -0.5f,  0f,  0f, -1f,
                -0.5f,  0.5f, -0.5f,  0f,  0f, -1f,
                 0.5f,  0.5f, -0.5f,  0f,  0f, -1f,
                // Left (-X)
                -0.5f, -0.5f, -0.5f, -1f,  0f,  0f,
                -0.5f, -0.5f,  0.5f, -1f,  0f,  0f,
                -0.5f,  0.5f,  0.5f, -1f,  0f,  0f,
                -0.5f,  0.5f, -0.5f, -1f,  0f,  0f,
                // Right (+X)
                 0.5f, -0.5f,  0.5f,  1f,  0f,  0f,
                 0.5f, -0.5f, -0.5f,  1f,  0f,  0f,
                 0.5f,  0.5f, -0.5f,  1f,  0f,  0f,
                 0.5f,  0.5f,  0.5f,  1f,  0f,  0f,
                // Top (+Y)
                -0.5f,  0.5f,  0.5f,  0f,  1f,  0f,
                 0.5f,  0.5f,  0.5f,  0f,  1f,  0f,
                 0.5f,  0.5f, -0.5f,  0f,  1f,  0f,
                -0.5f,  0.5f, -0.5f,  0f,  1f,  0f,
                // Bottom (-Y)
                -0.5f, -0.5f, -0.5f,  0f, -1f,  0f,
                 0.5f, -0.5f, -0.5f,  0f, -1f,  0f,
                 0.5f, -0.5f,  0.5f,  0f, -1f,  0f,
                -0.5f, -0.5f,  0.5f,  0f, -1f,  0f
            )
            val idx = ShortArray(36)
            for (face in 0 until 6) {
                val base = (face * 4).toShort()
                val off = face * 6
                idx[off] = base
                idx[off + 1] = (base + 1).toShort()
                idx[off + 2] = (base + 2).toShort()
                idx[off + 3] = base
                idx[off + 4] = (base + 2).toShort()
                idx[off + 5] = (base + 3).toShort()
            }
            return build(v, idx)
        }

        fun createQuad(): Mesh {
            // Unit quad on XY plane facing +Z
            val v = floatArrayOf(
                -0.5f, -0.5f, 0f, 0f, 0f, 1f,
                 0.5f, -0.5f, 0f, 0f, 0f, 1f,
                 0.5f,  0.5f, 0f, 0f, 0f, 1f,
                -0.5f,  0.5f, 0f, 0f, 0f, 1f
            )
            val idx = shortArrayOf(0, 1, 2, 0, 2, 3)
            return build(v, idx)
        }

        fun createSphere(sectors: Int = 16, stacks: Int = 12): Mesh {
            val verts = ArrayList<Float>((stacks + 1) * (sectors + 1) * 6)
            val indices = ArrayList<Short>(stacks * sectors * 6)

            for (i in 0..stacks) {
                val stackAngle = (PI / 2.0) - i * (PI / stacks)
                val xy = cos(stackAngle)
                val y = sin(stackAngle)
                for (j in 0..sectors) {
                    val sectorAngle = j * (2.0 * PI / sectors)
                    val x = (xy * cos(sectorAngle)).toFloat()
                    val z = (xy * sin(sectorAngle)).toFloat()
                    val yf = y.toFloat()
                    verts.add(x); verts.add(yf); verts.add(z)
                    verts.add(x); verts.add(yf); verts.add(z)
                }
            }

            val stride = sectors + 1
            for (i in 0 until stacks) {
                var k1 = i * stride
                var k2 = k1 + stride
                for (j in 0 until sectors) {
                    if (i != 0) {
                        indices.add(k1.toShort())
                        indices.add(k2.toShort())
                        indices.add((k1 + 1).toShort())
                    }
                    if (i != stacks - 1) {
                        indices.add((k1 + 1).toShort())
                        indices.add(k2.toShort())
                        indices.add((k2 + 1).toShort())
                    }
                    k1++
                    k2++
                }
            }
            return build(verts.toFloatArray(), indices.toShortArray())
        }
    }
}
