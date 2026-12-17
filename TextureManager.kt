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
    var blackTexId: Int = 0
        private set
    var fallbackCubeTexId: Int = 0
        private set
    var maxTexSize: Int = 2048
        private set
    private var maxAnisotropy: Float = 1f

    /**
     * Сброс устаревших OpenGL-дескрипторов после потери EGL-контекста (без вызовов glDelete*).
     */
    fun resetGlHandles() {
        textures.clear()
        whiteTexId = 0
        blackTexId = 0
        fallbackCubeTexId = 0
        maxTexSize = 2048
        maxAnisotropy = 1f
    }

    fun init() {
        resetGlHandles()
        val maxSzBuf = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxSzBuf, 0)
        maxTexSize = if (maxSzBuf[0] > 0) maxSzBuf[0] else 2048

        val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        if (ext.contains("GL_EXT_texture_filter_anisotropic")) {
            val buf = FloatArray(1)
            GLES30.glGetFloatv(0x84FF, buf, 0)
            maxAnisotropy = min(8f, buf[0])
        }
        whiteTexId = createSolidRgba(255, 255, 255, 255)
        blackTexId = createSolidRgba(0, 0, 0, 255)
        fallbackCubeTexId = createSolidCubemap(18, 22, 32, 255)
    }

    fun uploadEncodedImage(bytes: ByteArray): Int {
        val tid = uploadEncodedImageOrZero(bytes, linearData = false)
        return if (tid != 0) tid else whiteTexId
    }

    /**
     * Загружает встроенную текстуру GLB в GPU.
     * При linearData = true (Normal, Metallic-Roughness, AO, ClearcoatRoughness) сохраняются
     * исходные линейные значения каналов без цветовой гамма-конверсии и premultiply.
     * Возвращает 0 при ошибке декодирования (без подмены фиктивной текстурой).
     */
    fun uploadEncodedImageOrZero(
        bytes: ByteArray,
        linearData: Boolean = false,
        sampleSize: Int = 1,
        repeatWrap: Boolean = true
    ): Int {
        if (bytes.isEmpty()) return 0
        val opts = BitmapFactory.Options().apply {
            inSampleSize = if (sampleSize > 1) sampleSize else 1
            inScaled = false
            inPremultiplied = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inDither = false
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return 0
        // Загружаем сырой GL_RGBA8 без авто-sRGB; baseColor/emissive линеаризуются в шейдере,
        // а linearData-карты (normal, metallicRoughness, occlusion) читаются в шейдере напрямую.
        val texId = uploadBitmapRaw(bmp, repeatWrap = repeatWrap, generateMipmaps = true, recycleAfter = true)
        return texId
    }

    private fun uploadBitmapRaw(
        bitmap: Bitmap,
        repeatWrap: Boolean = true,
        generateMipmaps: Boolean = true,
        recycleAfter: Boolean = false
    ): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) {
            if (recycleAfter) bitmap.recycle()
            return 0
        }
        val wrap = if (repeatWrap) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MIN_FILTER,
            if (generateMipmaps) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        if (generateMipmaps && maxAnisotropy > 1f) {
            GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, 0x84FE, maxAnisotropy)
        }
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        if (generateMipmaps) {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        if (recycleAfter) bitmap.recycle()
        textures.add(id)
        return id
    }

    fun uploadBitmap(
        bitmap: Bitmap,
        repeatWrap: Boolean = true,
        generateMipmaps: Boolean = true,
        recycleAfter: Boolean = false
    ): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) {
            if (recycleAfter) bitmap.recycle()
            return whiteTexId
        }
        val wrap = if (repeatWrap) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MIN_FILTER,
            if (generateMipmaps) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        if (generateMipmaps && maxAnisotropy > 1f) {
            GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, 0x84FE, maxAnisotropy)
        }
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        if (generateMipmaps) {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        if (recycleAfter) bitmap.recycle()
        textures.add(id)
        return id
    }

    fun uploadCubemap(
        faces: Array<Bitmap>,
        generateMipmaps: Boolean = true,
        recycleAfter: Boolean = true
    ): Int {
        if (faces.size != 6) {
            if (recycleAfter) for (f in faces) f.recycle()
            return fallbackCubeTexId
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) {
            if (recycleAfter) for (f in faces) f.recycle()
            return fallbackCubeTexId
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_CUBE_MAP,
            GLES30.GL_TEXTURE_MIN_FILTER,
            if (generateMipmaps) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        for (i in 0 until 6) {
            GLUtils.texImage2D(GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + i, 0, faces[i], 0)
            if (recycleAfter) faces[i].recycle()
        }
        if (generateMipmaps) {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_CUBE_MAP)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        textures.add(id)
        return id
    }

    /**
     * Загружает готовую цепочку предварительно отфильтрованных (GGX) mip-уровней кубической карты
     * в OpenGL ES 3.0 без sRGB box-фильтрации glGenerateMipmap и без швов между гранями.
     */
    fun uploadCubemapMipChain(
        mipLevels: List<Array<Bitmap>>,
        recycleAfter: Boolean = true
    ): Int {
        if (mipLevels.isEmpty() || mipLevels.any { it.size != 6 }) {
            if (recycleAfter) {
                for (faces in mipLevels) for (f in faces) f.recycle()
            }
            return fallbackCubeTexId
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) {
            if (recycleAfter) {
                for (faces in mipLevels) for (f in faces) f.recycle()
            }
            return fallbackCubeTexId
        }
        val maxLevel = mipLevels.size - 1
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAX_LEVEL, maxLevel)

        for (level in 0..maxLevel) {
            val faces = mipLevels[level]
            for (face in 0 until 6) {
                GLUtils.texImage2D(GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, level, faces[face], 0)
                if (recycleAfter) faces[face].recycle()
            }
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        textures.add(id)
        return id
    }

    private fun createSolidCubemap(r: Int, g: Int, b: Int, a: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) return 0
        val buf = ByteBuffer.allocateDirect(4)
        buf.put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte())
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        for (i in 0 until 6) {
            buf.position(0)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + i, 0, GLES30.GL_RGBA, 1, 1, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf
            )
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        textures.add(id)
        return id
    }

    fun deleteTexture(id: Int) {
        if (id == 0 || id == whiteTexId || id == blackTexId || id == fallbackCubeTexId) return
        GLES30.glDeleteTextures(1, intArrayOf(id), 0)
        textures.remove(id)
    }

    private fun createSolidRgba(r: Int, g: Int, b: Int, a: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) return 0
        val buf = ByteBuffer.allocateDirect(4)
        buf.put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte())
        buf.position(0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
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
        blackTexId = 0
        fallbackCubeTexId = 0
    }
}
