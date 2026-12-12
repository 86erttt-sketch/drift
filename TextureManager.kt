package com.example.shutoku

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import java.nio.ByteBuffer
import kotlin.math.min

class TextureManager {
    private val textures = ArrayList<Int>()
    var whiteTexId: Int = 0
        private set
    private var maxAnisotropy: Float = 1f

    fun init() {
        release()
        val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        if (ext.contains("GL_EXT_texture_filter_anisotropic")) {
            val buf = FloatArray(1)
            GLES30.glGetFloatv(0x84FF, buf, 0) // GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT
            maxAnisotropy = min(4f, buf[0])
        }
        whiteTexId = createSolidRgba(255, 255, 255, 255)
    }

    fun uploadEncodedImage(bytes: ByteArray): Int {
        if (bytes.isEmpty()) return whiteTexId
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPremultiplied = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return whiteTexId
        val texId = uploadBitmap(bmp)
        bmp.recycle()
        return texId
    }

    private fun uploadBitmap(bitmap: Bitmap): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        if (maxAnisotropy > 1f) {
            GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, 0x84FE, maxAnisotropy) // GL_TEXTURE_MAX_ANISOTROPY_EXT
        }
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        textures.add(id)
        return id
    }

    private fun createSolidRgba(r: Int, g: Int, b: Int, a: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        val buf = ByteBuffer.allocateDirect(4)
        buf.put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte())
        buf.position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 1, 1, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        textures.add(id)
        return id
    }

    fun release() {
        if (textures.isNotEmpty()) {
            val arr = textures.toIntArray()
            GLES30.glDeleteTextures(arr.size, arr, 0)
            textures.clear()
        }
        whiteTexId = 0
    }
}
