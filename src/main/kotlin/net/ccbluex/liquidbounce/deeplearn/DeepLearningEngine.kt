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
package net.ccbluex.liquidbounce.deeplearn

import ai.djl.engine.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.liquidbounce.config.ConfigSystem.rootFolder
import net.ccbluex.liquidbounce.utils.task.Task
import net.ccbluex.liquidbounce.utils.client.clientLogger
import net.ccbluex.liquidbounce.utils.client.env
import java.io.File
import java.util.Locale

object DeepLearningEngine {

    private val logger = clientLogger("AI")

    enum class Backend {
        NONE,
        PURE_KOTLIN,
        DJL
    }

    @Volatile
    var isInitialized = false
        private set

    @Volatile
    var activeBackend: Backend = Backend.NONE
        private set

    val usePureKotlin: Boolean
        get() = activeBackend == Backend.PURE_KOTLIN

    val isAndroidEnvironment: Boolean by lazy {
        val vendor = System.getProperty("java.vendor").orEmpty().lowercase(Locale.ENGLISH)
        val vmName = System.getProperty("java.vm.name").orEmpty().lowercase(Locale.ENGLISH)
        val runtime = System.getProperty("java.runtime.name").orEmpty().lowercase(Locale.ENGLISH)
        "android" in vendor ||
            "android" in vmName ||
            "android" in runtime ||
            System.getenv("ANDROID_ROOT") != null ||
            System.getenv("POJAV_RENDERER") != null ||
            System.getenv("POJAV_NATIVEDIR") != null ||
            System.getenv("FCL_NATIVEDIR") != null ||
            File("/system/build.prop").exists()
    }

    private val deepLearningFolder = rootFolder.resolve("deeplearning").apply {
        mkdirs()
    }

    val djlCacheFolder = deepLearningFolder.resolve("djl").apply {
        mkdirs()
    }

    // The game tests keep it outside the game directory, which they wipe before every run
    val enginesCacheFolder = (
        env("LB_DEEPLEARNING_ENGINES", "net.ccbluex.liquidbounce.deeplearning.engines")?.let(::File)
            ?: deepLearningFolder.resolve("engines")
    ).apply {
        mkdirs()
    }

    val modelsFolder = deepLearningFolder.resolve("models").apply {
        mkdirs()
    }

    init {
        System.setProperty("DJL_CACHE_DIR", djlCacheFolder.absolutePath)
        System.setProperty("ENGINE_CACHE_DIR", enginesCacheFolder.absolutePath)

        // Disable tracking of DJL
        System.setProperty("OPT_OUT_TRACKING", "true")

        // Set the default engine to PyTorch
        System.setProperty("DJL_DEFAULT_ENGINE", "PyTorch")
        // Enforce CPU pytorch flavor (CUDA often conflicts with NVIDIA CUDA and is too large for our use case)
        System.setProperty("PYTORCH_FLAVOR", "cpu")

        ModelManager
    }

    @JvmStatic
    @Volatile
    var task: Task? = null

    /**
     * Initializes the zero-dependency pure-Kotlin MLP engine.
     * Works natively on Android (PojavLauncher / Zalith / FCL) and desktop with zero native `.so` files.
     */
    fun initPureKotlin() {
        activeBackend = Backend.PURE_KOTLIN
        isInitialized = true
        this.task = null
        logger.info("Using deep learning engine PureKotlinMLP (native-free, DJL .params compatible).")
    }

    /**
     * Initializes the deep learning engine.
     *
     * On Android/Pojav or when DJL native libraries fail to load (e.g. Bionic libc mismatch),
     * automatically uses [Backend.PURE_KOTLIN].
     */
    suspend fun init(task: Task) {
        this.task = task
        isInitialized = false

        if (isAndroidEnvironment) {
            initPureKotlin()
            return
        }

        logger.info("Initializing engine...")
        val djlResult = runCatching {
            withContext(Dispatchers.IO) {
                Engine.getInstance()
            }
        }

        djlResult.onSuccess { engine ->
            activeBackend = Backend.DJL
            val name = engine.engineName
            val version = engine.version
            val deviceType = engine.defaultDevice().deviceType.uppercase(Locale.ENGLISH)
            logger.info("Using deep learning engine $name $version on $deviceType.")
        }.onFailure { error ->
            logger.warn("DJL native engine unavailable (${error.message}), falling back to PureKotlinMLP.")
            initPureKotlin()
        }
    }

    internal fun markInitialized() {
        if (activeBackend == Backend.NONE) {
            activeBackend = Backend.PURE_KOTLIN
        }
        isInitialized = true
        this.task = null
    }

    internal fun markUnavailable() {
        activeBackend = Backend.NONE
        isInitialized = false
        this.task = null
    }

}
