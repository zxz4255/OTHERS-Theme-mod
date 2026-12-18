/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */

package net.ccbluex.liquidbounce.ui.titlescreen

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.utils.client.logger
import net.minecraft.client.renderer.texture.DynamicTexture
import org.lwjgl.stb.STBImage
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier

/**
 * Cross-platform video background player for `WanderingEarth_Master_Edit.mp4` on the Title Screen.
 *
 * Decoding strategy (zero extra Gradle dependencies, Desktop + Android/PojavLauncher compatible):
 * 1. Optional full-resolution MP4 override via external `ffmpeg` if the user places
 *    `WanderingEarth_Master_Edit.mp4` inside `<gameDir>/LiquidBounce/titlescreen/` or `<gameDir>/config/liquidbounce/`
 *    and `ffmpeg` is available on `PATH`.
 * 2. Built-in `WEV1` frame-sequence container (`resources/liquidbounce/titlescreen/wandering_earth_bg.wev`),
 *    encoded directly from `WanderingEarth_Master_Edit.mp4` (1,000 frames, 720x312 @ 8fps, ~14.1 MB).
 *    Decoded off-thread via LWJGL `STBImage.stbi_load_from_memory` (already shipped with MC 26.3,
 *    works natively on Windows/macOS/Linux and Android ARM64 PojavLauncher) and uploaded into one
 *    reusable linear-filtered [DynamicTexture].
 * 3. Graceful instant fallback to `wandering_earth_title.fsh` GLSL shader while loading or on error.
 */
object WanderingEarthVideoBackground {

    const val ACT_COUNT = 5

    /** Exact start times (seconds) of the 5 narrative acts in `WanderingEarth_Master_Edit.mp4`. */
    @JvmField
    val ACT_START_SEC = floatArrayOf(
        0.0f,    // 01: Quantum Awakening / 550W
        10.45f,  // 02: Assembly & Global Countdown
        20.0f,   // 03: Space Elevator & Ark Station
        51.6f,   // 04: 10,000 Planetary Engines Ignition
        95.7f,   // 05: Earth Departure (2,500-Year Voyage)
    )

    private const val BUNDLED_WEV_PATH = "titlescreen/wandering_earth_bg.wev"
    private const val MP4_FILENAME = "WanderingEarth_Master_Edit.mp4"
    private const val DEFAULT_DURATION_SEC = 125.03f
    private const val MP4_OUT_W = 1280
    private const val MP4_OUT_H = 554
    private const val MP4_OUT_FPS = 24

    private class WevArchive(
        val width: Int,
        val height: Int,
        val fps: Float,
        val offsets: LongArray,
        val lengths: IntArray,
        val raw: ByteArray,
    ) {
        val frameCount: Int get() = lengths.size
        val durationSec: Float get() = if (fps > 0f) frameCount / fps else DEFAULT_DURATION_SEC
    }

    private class DecodedFrame(
        val width: Int,
        val height: Int,
        val pointer: Long,
        val byteSize: Long,
        val stbOwned: Boolean,
        val timeSec: Float,
    ) {
        fun release() {
            if (pointer != 0L) {
                if (stbOwned) {
                    STBImage.nstbi_image_free(pointer)
                } else {
                    MemoryUtil.nmemFree(pointer)
                }
            }
        }
    }

    private val running = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val seekRequestSec = AtomicLong(-1L)
    private val currentTimeBits = AtomicLong(java.lang.Float.floatToRawIntBits(0f).toLong())
    private val pendingFrame = AtomicReference<DecodedFrame?>(null)

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var ffmpegProcess: Process? = null

    @Volatile
    private var activeSourceMode: String = "shader"

    private var texture: DynamicTexture? = null
    private var textureW = 0
    private var textureH = 0
    private var hasUploadedFrame = false

    fun currentTimeSec(): Float = java.lang.Float.intBitsToFloat(currentTimeBits.get().toInt())

    fun currentActIndex(): Int {
        val t = currentTimeSec()
        for (i in ACT_START_SEC.lastIndex downTo 0) {
            if (t >= ACT_START_SEC[i] - 0.15f) {
                return i
            }
        }
        return 0
    }

    fun isUsingVideo(): Boolean = hasUploadedFrame && texture != null && activeSourceMode != "shader"

    fun sourceLabel(): String = when (activeSourceMode) {
        "mp4" -> "MASTER EDIT MP4 (FFMPEG)"
        "wev" -> "MASTER EDIT · WEV1"
        else -> "GLSL SHADER FALLBACK"
    }

    fun selectAct(actIndex: Int) {
        val clamped = actIndex.coerceIn(0, ACT_COUNT - 1)
        val targetSec = ACT_START_SEC[clamped]
        seekRequestSec.set(java.lang.Float.floatToRawIntBits(targetSec).toLong())
        currentTimeBits.set(java.lang.Float.floatToRawIntBits(targetSec).toLong())
    }

    /**
     * Ensures the background decoder is running, uploads any newly decoded frame on the render
     * thread, and returns the ready [DynamicTexture] (or `null` if fallback shader should run).
     */
    fun getOrUpdateTexture(): DynamicTexture? {
        if (!running.get() && !failed.get()) {
            startDecoder()
        }

        val frame = pendingFrame.getAndSet(null)
        if (frame != null) {
            try {
                uploadFrameOnRenderThread(frame)
            } finally {
                frame.release()
            }
        }

        return if (hasUploadedFrame) texture else null
    }

    private fun uploadFrameOnRenderThread(frame: DecodedFrame) {
        var tex = texture
        if (tex == null || textureW != frame.width || textureH != frame.height) {
            tex?.close()
            val image = NativeImage(frame.width, frame.height, false)
            tex = object : DynamicTexture(Supplier { "WanderingEarth Master Edit BG" }, image) {
                init {
                    sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
                }
            }
            texture = tex
            textureW = frame.width
            textureH = frame.height
        }

        val pixels = tex.pixels ?: return
        val maxBytes = pixels.width.toLong() * pixels.height.toLong() * 4L
        if (frame.byteSize <= maxBytes && frame.pointer != 0L) {
            MemoryUtil.memCopy(frame.pointer, pixels.pointer, frame.byteSize)
            tex.upload()
            hasUploadedFrame = true
        }
    }

    private fun startDecoder() {
        if (!running.compareAndSet(false, true)) return

        val thread = Thread({
            try {
                val mp4File = findExternalMp4()
                if (mp4File != null && runFfmpegMp4Loop(mp4File)) {
                    return@Thread
                }
                if (runBundledWevLoop()) {
                    return@Thread
                }
                activeSourceMode = "shader"
                failed.set(true)
            } catch (t: Throwable) {
                logger.warn("WanderingEarth video background stopped unexpectedly", t)
                activeSourceMode = "shader"
                failed.set(true)
            } finally {
                running.set(false)
                stopFfmpegProcess()
            }
        }, "LB-WE-VideoBg").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
        workerThread = thread
        thread.start()
    }

    private fun findExternalMp4(): File? {
        val candidates = buildList {
            add(File(ConfigSystem.rootFolder, "titlescreen/$MP4_FILENAME"))
            add(File(ConfigSystem.rootFolder, MP4_FILENAME))
            ConfigSystem.rootFolder.parentFile?.let { parent ->
                add(File(parent, "config/liquidbounce/$MP4_FILENAME"))
            }
        }
        return candidates.firstOrNull { it.isFile && it.length() > 1024L }
    }

    private fun runFfmpegMp4Loop(mp4File: File): Boolean {
        val frameBytes = MP4_OUT_W * MP4_OUT_H * 4
        var startOffsetSec = 0f

        while (running.get()) {
            val reqBits = seekRequestSec.getAndSet(-1L)
            if (reqBits >= 0L) {
                startOffsetSec = java.lang.Float.intBitsToFloat(reqBits.toInt()).coerceIn(0f, DEFAULT_DURATION_SEC - 1f)
            }

            val proc = try {
                ProcessBuilder(
                    "ffmpeg",
                    "-hide_banner", "-loglevel", "error",
                    "-ss", String.format("%.2f", startOffsetSec),
                    "-stream_loop", "-1",
                    "-i", mp4File.absolutePath,
                    "-vf", "fps=$MP4_OUT_FPS,scale=$MP4_OUT_W:$MP4_OUT_H:flags=fast_bilinear",
                    "-f", "rawvideo",
                    "-pix_fmt", "rgba",
                    "pipe:1",
                ).redirectErrorStream(false).start()
            } catch (_: Exception) {
                // ffmpeg not installed (normal on Windows/Android PojavLauncher) -> use bundled WEV1
                return false
            }

            ffmpegProcess = proc
            activeSourceMode = "mp4"
            val input = BufferedInputStream(proc.inputStream, 1 shl 20)
            val frameBuf = ByteArray(frameBytes)
            val frameIntervalNs = 1_000_000_000L / MP4_OUT_FPS
            val baseWallNs = System.nanoTime()
            var frameIdx = 0L

            try {
                while (running.get() && seekRequestSec.get() < 0L) {
                    var readTotal = 0
                    while (readTotal < frameBytes) {
                        val n = input.read(frameBuf, readTotal, frameBytes - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    if (readTotal < frameBytes) {
                        if (frameIdx == 0L) {
                            return false
                        }
                        break
                    }

                    val ptr = MemoryUtil.nmemAlloc(frameBytes.toLong())
                    if (ptr == 0L) break
                    MemoryUtil.memByteBuffer(ptr, frameBytes).put(frameBuf, 0, frameBytes)
                    val curSec = (startOffsetSec + frameIdx.toFloat() / MP4_OUT_FPS.toFloat()) % DEFAULT_DURATION_SEC
                    currentTimeBits.set(java.lang.Float.floatToRawIntBits(curSec).toLong())
                    swapPending(DecodedFrame(MP4_OUT_W, MP4_OUT_H, ptr, frameBytes.toLong(), stbOwned = false, curSec))

                    frameIdx++
                    val targetNs = baseWallNs + frameIdx * frameIntervalNs
                    val sleepNs = targetNs - System.nanoTime()
                    if (sleepNs > 1_000_000L) {
                        Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
                    }
                }
            } finally {
                stopFfmpegProcess()
            }

            // Continue seamlessly if user requested a seek
            if (seekRequestSec.get() < 0L && running.get()) {
                startOffsetSec = 0f
            }
        }
        return true
    }

    private fun runBundledWevLoop(): Boolean {
        val archive = loadBundledWev() ?: return false
        activeSourceMode = "wev"
        val frameIntervalNs = (1_000_000_000.0 / archive.fps.toDouble()).toLong().coerceAtLeast(16_000_000L)
        var frameIdx = 0
        var lastTickNs = System.nanoTime()

        while (running.get()) {
            val reqBits = seekRequestSec.getAndSet(-1L)
            if (reqBits >= 0L) {
                val targetSec = java.lang.Float.intBitsToFloat(reqBits.toInt())
                frameIdx = ((targetSec * archive.fps).toInt()).coerceIn(0, archive.frameCount - 1)
                lastTickNs = System.nanoTime()
            }

            val off = archive.offsets[frameIdx].toInt()
            val len = archive.lengths[frameIdx]
            val decoded = decodeJpegFrame(archive.raw, off, len, frameIdx / archive.fps)
            if (decoded != null) {
                currentTimeBits.set(java.lang.Float.floatToRawIntBits(decoded.timeSec).toLong())
                swapPending(decoded)
            }

            frameIdx = (frameIdx + 1) % archive.frameCount
            lastTickNs += frameIntervalNs
            val nowNs = System.nanoTime()
            val waitNs = lastTickNs - nowNs
            if (waitNs > 1_000_000L) {
                try {
                    Thread.sleep(waitNs / 1_000_000L, (waitNs % 1_000_000L).toInt())
                } catch (_: InterruptedException) {
                    return true
                }
            } else if (waitNs < -frameIntervalNs * 3L) {
                lastTickNs = nowNs
            }
        }
        return true
    }

    private fun loadBundledWev(): WevArchive? {
        return runCatching {
            val bytes = LiquidBounce.resource(BUNDLED_WEV_PATH).use { it.readBytes() }
            if (bytes.size < 20) return null
            DataInputStream(ByteArrayInputStream(bytes)).use { dis ->
                val magic = ByteArray(4)
                dis.readFully(magic)
                if (!magic.contentEquals("WEV1".toByteArray(Charsets.US_ASCII))) {
                    logger.warn("Invalid WEV1 header in $BUNDLED_WEV_PATH")
                    return null
                }
                val w = dis.readInt()
                val h = dis.readInt()
                val fps = dis.readFloat()
                val count = dis.readInt()
                if (w <= 0 || h <= 0 || fps <= 0f || count <= 0) return null

                val offsets = LongArray(count)
                val lengths = IntArray(count)
                for (i in 0 until count) {
                    offsets[i] = dis.readLong()
                    lengths[i] = dis.readInt()
                    if (offsets[i] < 0L || lengths[i] <= 0 || offsets[i] + lengths[i] > bytes.size) {
                        return null
                    }
                }
                WevArchive(w, h, fps, offsets, lengths, bytes)
            }
        }.onFailure { err ->
            logger.warn("Failed to load bundled Wandering Earth video pack ($BUNDLED_WEV_PATH)", err)
        }.getOrNull()
    }

    private fun decodeJpegFrame(raw: ByteArray, offset: Int, length: Int, timeSec: Float): DecodedFrame? {
        var encodedBuf: ByteBuffer? = null
        return try {
            encodedBuf = MemoryUtil.memAlloc(length)
            encodedBuf.put(raw, offset, length)
            encodedBuf.flip()

            MemoryStack.stackPush().use { stack ->
                val w = stack.mallocInt(1)
                val h = stack.mallocInt(1)
                val comp = stack.mallocInt(1)
                val pixels = STBImage.stbi_load_from_memory(encodedBuf, w, h, comp, 4) ?: return null
                val ptr = MemoryUtil.memAddress(pixels)
                val fw = w.get(0)
                val fh = h.get(0)
                DecodedFrame(fw, fh, ptr, fw.toLong() * fh.toLong() * 4L, stbOwned = true, timeSec)
            }
        } catch (_: Throwable) {
            null
        } finally {
            if (encodedBuf != null) {
                MemoryUtil.memFree(encodedBuf)
            }
        }
    }

    private fun swapPending(next: DecodedFrame) {
        val old = pendingFrame.getAndSet(next)
        old?.release()
    }

    private fun stopFfmpegProcess() {
        val proc = ffmpegProcess ?: return
        ffmpegProcess = null
        runCatching { proc.destroyForcibly() }
    }

    @JvmStatic
    fun pause() {
        if (!running.get()) return
        running.set(false)
        stopFfmpegProcess()
        workerThread?.interrupt()
        workerThread = null
        pendingFrame.getAndSet(null)?.release()
    }

    @JvmStatic
    fun closeResources() {
        pause()
        hasUploadedFrame = false
        texture?.close()
        texture = null
        textureW = 0
        textureH = 0
        failed.set(false)
        activeSourceMode = "shader"
    }
}
