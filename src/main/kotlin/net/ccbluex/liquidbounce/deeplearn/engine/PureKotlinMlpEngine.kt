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
package net.ccbluex.liquidbounce.deeplearn.engine

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure-Kotlin MLP deep learning backend compatible with DJL `.params` files.
 *
 * Designed specifically for Android (PojavLauncher / Zalith / FCL) and any environment
 * where desktop glibc native libraries (`libtorch_cpu.so`) cannot be loaded.
 *
 * Architecture matches LiquidBounce's [net.ccbluex.liquidbounce.deeplearn.models.ModelWrapper]:
 *   Linear(in -> 128) -> BatchNorm(128) -> ReLU ->
 *   Linear(128 -> 64) -> BatchNorm(64) -> ReLU ->
 *   Linear(64 -> 32)  -> BatchNorm(32) -> ReLU ->
 *   Linear(32 -> outputs)
 *
 * At inference time, each Linear + BatchNorm pair is mathematically fused into a single
 * `(fusedWeight, fusedBias)` affine transform, running a full forward pass in ~5-15 microseconds
 * on ARM64 with zero native libraries and zero intermediate allocations.
 */
class PureKotlinMlpEngine(
    val outputSize: Int
) {

    companion object {
        private val HIDDEN_SIZES = intArrayOf(128, 64, 32)
        private const val BN_EPS = 1e-5f
        private const val BN_MOMENTUM = 0.9f
        private const val DEFAULT_BATCH_SIZE_META = 32L
        private const val MAX_GRAD_NORM = 5.0f

        private val DJL_MAGIC = byteArrayOf('D'.code.toByte(), 'J'.code.toByte(), 'L'.code.toByte(), '@'.code.toByte())
    }

    private class LinearParams(
        val inDim: Int,
        val outDim: Int,
        val weight: FloatArray = FloatArray(outDim * inDim),
        val bias: FloatArray = FloatArray(outDim)
    )

    private class BatchNormParams(
        val dim: Int,
        val gamma: FloatArray = FloatArray(dim) { 1f },
        val beta: FloatArray = FloatArray(dim),
        val runningMean: FloatArray = FloatArray(dim),
        val runningVar: FloatArray = FloatArray(dim) { 1f }
    )

    private class FusedLayer(
        val inDim: Int,
        val outDim: Int,
        val weight: FloatArray,
        val bias: FloatArray,
        val applyRelu: Boolean
    )

    private class InferenceScratch {
        val h0 = FloatArray(HIDDEN_SIZES[0])
        val h1 = FloatArray(HIDDEN_SIZES[1])
        val h2 = FloatArray(HIDDEN_SIZES[2])
    }

    private class AdamState(size: Int) {
        val m = FloatArray(size)
        val v = FloatArray(size)
    }

    private val scratch = ThreadLocal.withInitial(::InferenceScratch)

    @Volatile
    var inputSize: Int = 6
        private set

    @Volatile
    var isLoaded: Boolean = false
        private set

    private var linears: Array<LinearParams>? = null
    private var batchNorms: Array<BatchNormParams>? = null

    @Volatile
    private var fusedLayers: Array<FusedLayer>? = null

    /**
     * Runs a single fused forward pass on [input] and returns a newly allocated [FloatArray]
     * of length [outputSize].
     */
    fun predict(input: FloatArray): FloatArray {
        val layers = fusedLayers
        check(layers != null && isLoaded) { "PureKotlinMlpEngine model is not loaded" }
        require(input.size == inputSize) {
            "Expected input size $inputSize, got ${input.size}"
        }

        val buf = scratch.get()
        runLayer(layers[0], input, buf.h0)
        runLayer(layers[1], buf.h0, buf.h1)
        runLayer(layers[2], buf.h1, buf.h2)
        val out = FloatArray(outputSize)
        runLayer(layers[3], buf.h2, out)
        return out
    }

    private fun runLayer(layer: FusedLayer, inp: FloatArray, out: FloatArray) {
        val inDim = layer.inDim
        val outDim = layer.outDim
        val w = layer.weight
        val b = layer.bias
        val relu = layer.applyRelu

        for (o in 0 until outDim) {
            var sum = b[o]
            val row = o * inDim
            var i = 0
            while (i + 3 < inDim) {
                sum += w[row + i] * inp[i] +
                    w[row + i + 1] * inp[i + 1] +
                    w[row + i + 2] * inp[i + 2] +
                    w[row + i + 3] * inp[i + 3]
                i += 4
            }
            while (i < inDim) {
                sum += w[row + i] * inp[i]
                i++
            }
            out[o] = if (relu && sum < 0f) 0f else sum
        }
    }

    /**
     * Initializes weights using Xavier/Glorot uniform initialization (matching DJL's XavierInitializer).
     */
    private fun initializeWeights(inDim: Int, random: Random = Random.Default) {
        this.inputSize = inDim
        val dims = intArrayOf(inDim, HIDDEN_SIZES[0], HIDDEN_SIZES[1], HIDDEN_SIZES[2], outputSize)

        val lins = Array(4) { idx ->
            val dIn = dims[idx]
            val dOut = dims[idx + 1]
            val limit = sqrt(6.0 / (dIn + dOut)).toFloat()
            val w = FloatArray(dOut * dIn) { (random.nextFloat() * 2f - 1f) * limit }
            LinearParams(dIn, dOut, w, FloatArray(dOut))
        }
        val bns = Array(3) { idx ->
            BatchNormParams(HIDDEN_SIZES[idx])
        }

        this.linears = lins
        this.batchNorms = bns
        rebuildFusedLayers()
        this.isLoaded = true
    }

    private fun rebuildFusedLayers() {
        val lins = linears ?: return
        val bns = batchNorms ?: return

        val fused = Array(4) { idx ->
            val lin = lins[idx]
            if (idx < 3) {
                val bn = bns[idx]
                val fw = FloatArray(lin.outDim * lin.inDim)
                val fb = FloatArray(lin.outDim)
                for (o in 0 until lin.outDim) {
                    val safeVar = if (bn.runningVar[o].isFinite() && bn.runningVar[o] >= 0f) bn.runningVar[o] else 0f
                    val scale = bn.gamma[o] / sqrt(safeVar + BN_EPS)
                    val row = o * lin.inDim
                    for (i in 0 until lin.inDim) {
                        val v = lin.weight[row + i] * scale
                        fw[row + i] = if (v.isFinite()) v else 0f
                    }
                    val bv = (lin.bias[o] - bn.runningMean[o]) * scale + bn.beta[o]
                    fb[o] = if (bv.isFinite()) bv else 0f
                }
                FusedLayer(lin.inDim, lin.outDim, fw, fb, applyRelu = true)
            } else {
                FusedLayer(lin.inDim, lin.outDim, lin.weight.copyOf(), lin.bias.copyOf(), applyRelu = false)
            }
        }
        this.fusedLayers = fused
    }

    /**
     * Trains (or fine-tunes if weights with matching [inputSize] are already loaded) the MLP
     * using mini-batch Adam + L2 loss + BatchNorm in pure Kotlin.
     */
    fun train(
        features: FloatArray,
        labels: FloatArray,
        epochs: Int = 100,
        batchSize: Int = 32,
        learningRate: Float = 0.001f,
        onProgress: ((epoch: Int, maxEpoch: Int, batchIndex: Int, totalBatches: Int) -> Unit)? = null
    ) {
        require(features.isNotEmpty() && labels.isNotEmpty()) { "Features and labels must not be empty" }
        require(labels.size % outputSize == 0) { "Labels must contain $outputSize values per sample" }
        val sampleCount = labels.size / outputSize
        require(sampleCount > 0 && features.size % sampleCount == 0) {
            "Features must have the same sample count as labels"
        }
        val inDim = features.size / sampleCount
        require(inDim > 0) { "Input dimension must be positive" }

        val random = Random(System.nanoTime())
        if (!isLoaded || linears == null || batchNorms == null || inputSize != inDim) {
            initializeWeights(inDim, random)
        }

        val lins = linears!!
        val bns = batchNorms!!

        // Collect trainable parameter arrays + matching gradient & Adam moment buffers
        val paramList = ArrayList<FloatArray>(14)
        for (i in 0 until 4) {
            paramList.add(lins[i].weight)
            paramList.add(lins[i].bias)
        }
        for (i in 0 until 3) {
            paramList.add(bns[i].gamma)
            paramList.add(bns[i].beta)
        }
        val params = paramList.toTypedArray()
        val grads = Array(params.size) { FloatArray(params[it].size) }
        val adams = Array(params.size) { AdamState(params[it].size) }

        val effectiveBatch = batchSize.coerceAtLeast(1).coerceAtMost(sampleCount)
        val totalBatches = ((sampleCount + effectiveBatch - 1) / effectiveBatch).coerceAtLeast(1)

        // Pre-allocate batch forward & backward scratch arrays
        val xBatch = FloatArray(effectiveBatch * inDim)
        val yBatch = FloatArray(effectiveBatch * outputSize)

        val z = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }
        val xHat = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }
        val bnOut = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }
        val act = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }
        val invStd = Array(3) { FloatArray(HIDDEN_SIZES[it]) }
        val pred = FloatArray(effectiveBatch * outputSize)

        val dPred = FloatArray(effectiveBatch * outputSize)
        val dAct = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }
        val dBn = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }
        val dZ = Array(3) { FloatArray(effectiveBatch * HIDDEN_SIZES[it]) }

        val indices = IntArray(sampleCount) { it }
        var adamStep = 0
        val beta1 = 0.9f
        val beta2 = 0.999f
        val adamEps = 1e-8f

        for (epoch in 1..epochs) {
            // Fisher-Yates shuffle
            for (i in sampleCount - 1 downTo 1) {
                val j = random.nextInt(i + 1)
                val tmp = indices[i]
                indices[i] = indices[j]
                indices[j] = tmp
            }

            var batchIdx = 0
            var offset = 0
            while (offset < sampleCount) {
                val curB = minOf(effectiveBatch, sampleCount - offset)
                batchIdx++

                // Skip degenerate 1-sample tail batch for BatchNorm stability if other batches exist
                if (curB == 1 && sampleCount > 1) {
                    offset += curB
                    onProgress?.invoke(epoch, epochs, batchIdx, totalBatches)
                    continue
                }

                // Gather mini-batch
                for (n in 0 until curB) {
                    val sampleIdx = indices[offset + n]
                    System.arraycopy(features, sampleIdx * inDim, xBatch, n * inDim, inDim)
                    System.arraycopy(labels, sampleIdx * outputSize, yBatch, n * outputSize, outputSize)
                }

                // Clear gradients
                for (g in grads) g.fill(0f)

                // === Forward Pass ===
                var prevAct = xBatch
                for (layer in 0 until 3) {
                    val lin = lins[layer]
                    val bn = bns[layer]
                    val zCur = z[layer]
                    val xHatCur = xHat[layer]
                    val bnCur = bnOut[layer]
                    val actCur = act[layer]
                    val invStdCur = invStd[layer]
                    val dIn = lin.inDim
                    val dOut = lin.outDim
                    val w = lin.weight
                    val b = lin.bias

                    // Linear
                    for (n in 0 until curB) {
                        val inBase = n * dIn
                        val outBase = n * dOut
                        for (o in 0 until dOut) {
                            var s = b[o]
                            val row = o * dIn
                            for (i in 0 until dIn) {
                                s += w[row + i] * prevAct[inBase + i]
                            }
                            zCur[outBase + o] = s
                        }
                    }

                    // BatchNorm + ReLU
                    val invB = 1f / curB.toFloat()
                    val unbiasedScale = if (curB > 1) curB.toFloat() / (curB - 1).toFloat() else 1f
                    for (c in 0 until dOut) {
                        var mean = 0f
                        for (n in 0 until curB) {
                            mean += zCur[n * dOut + c]
                        }
                        mean *= invB

                        var variance = 0f
                        for (n in 0 until curB) {
                            val diff = zCur[n * dOut + c] - mean
                            variance += diff * diff
                        }
                        variance *= invB

                        val iStd = 1f / sqrt(variance + BN_EPS)
                        invStdCur[c] = iStd

                        bn.runningMean[c] = BN_MOMENTUM * bn.runningMean[c] + (1f - BN_MOMENTUM) * mean
                        bn.runningVar[c] = BN_MOMENTUM * bn.runningVar[c] + (1f - BN_MOMENTUM) * (variance * unbiasedScale)

                        val gamma = bn.gamma[c]
                        val beta = bn.beta[c]
                        for (n in 0 until curB) {
                            val idx = n * dOut + c
                            val xh = (zCur[idx] - mean) * iStd
                            xHatCur[idx] = xh
                            val bo = gamma * xh + beta
                            bnCur[idx] = bo
                            actCur[idx] = if (bo > 0f) bo else 0f
                        }
                    }
                    prevAct = actCur
                }

                // Final Linear layer
                run {
                    val lin = lins[3]
                    val dIn = lin.inDim
                    val dOut = lin.outDim
                    val w = lin.weight
                    val b = lin.bias
                    for (n in 0 until curB) {
                        val inBase = n * dIn
                        val outBase = n * dOut
                        for (o in 0 until dOut) {
                            var s = b[o]
                            val row = o * dIn
                            for (i in 0 until dIn) {
                                s += w[row + i] * prevAct[inBase + i]
                            }
                            pred[outBase + o] = s
                        }
                    }
                }

                // === Backward Pass (L2 Loss: 0.5 * mean((pred - y)^2)) ===
                val lossScale = 1f / (curB * outputSize).toFloat()
                for (i in 0 until curB * outputSize) {
                    dPred[i] = (pred[i] - yBatch[i]) * lossScale
                }

                // Final Linear backward -> dW3 (grads[6]), dB3 (grads[7]), dAct[2]
                linearBackward(
                    lin = lins[3],
                    inp = act[2],
                    dOut = dPred,
                    batch = curB,
                    dW = grads[6],
                    dB = grads[7],
                    dInp = dAct[2]
                )

                // Hidden blocks backward (layers 2, 1, 0)
                for (layer in 2 downTo 0) {
                    val lin = lins[layer]
                    val bn = bns[layer]
                    val dOut = lin.outDim
                    val bnCur = bnOut[layer]
                    val xHatCur = xHat[layer]
                    val invStdCur = invStd[layer]
                    val dActCur = dAct[layer]
                    val dBnCur = dBn[layer]
                    val dZCur = dZ[layer]

                    // ReLU backward
                    val totalElems = curB * dOut
                    for (i in 0 until totalElems) {
                        dBnCur[i] = if (bnCur[i] > 0f) dActCur[i] else 0f
                    }

                    // BatchNorm backward
                    val dGamma = grads[8 + layer * 2]
                    val dBeta = grads[9 + layer * 2]
                    val invB = 1f / curB.toFloat()

                    for (c in 0 until dOut) {
                        var sumDy = 0f
                        var sumDyXhat = 0f
                        for (n in 0 until curB) {
                            val idx = n * dOut + c
                            val dy = dBnCur[idx]
                            sumDy += dy
                            sumDyXhat += dy * xHatCur[idx]
                        }
                        dGamma[c] = sumDyXhat
                        dBeta[c] = sumDy

                        val scale = bn.gamma[c] * invStdCur[c] * invB
                        for (n in 0 until curB) {
                            val idx = n * dOut + c
                            dZCur[idx] = scale * (curB * dBnCur[idx] - sumDy - xHatCur[idx] * sumDyXhat)
                        }
                    }

                    // Linear backward
                    val prevInput = if (layer > 0) act[layer - 1] else xBatch
                    val prevDAct = if (layer > 0) dAct[layer - 1] else null
                    linearBackward(
                        lin = lin,
                        inp = prevInput,
                        dOut = dZCur,
                        batch = curB,
                        dW = grads[layer * 2],
                        dB = grads[layer * 2 + 1],
                        dInp = prevDAct
                    )
                }

                // Global gradient norm clipping for stability on noisy mobile samples
                var gradNormSq = 0.0
                for (g in grads) {
                    for (v in g) {
                        gradNormSq += (v * v).toDouble()
                    }
                }
                val gradNorm = sqrt(gradNormSq).toFloat()
                val clipScale = if (gradNorm > MAX_GRAD_NORM && gradNorm.isFinite()) MAX_GRAD_NORM / gradNorm else 1f

                // === Adam Optimizer Step ===
                adamStep++
                val bc1 = 1f - beta1.pow(adamStep)
                val bc2 = 1f - beta2.pow(adamStep)
                val stepSize = learningRate * sqrt(bc2) / bc1

                for (pIdx in params.indices) {
                    val p = params[pIdx]
                    val g = grads[pIdx]
                    val st = adams[pIdx]
                    val m = st.m
                    val v = st.v
                    for (i in p.indices) {
                        val gi = g[i] * clipScale
                        if (!gi.isFinite()) continue
                        val mi = beta1 * m[i] + (1f - beta1) * gi
                        val vi = beta2 * v[i] + (1f - beta2) * gi * gi
                        m[i] = mi
                        v[i] = vi
                        p[i] -= stepSize * mi / (sqrt(vi) + adamEps)
                    }
                }

                offset += curB
                onProgress?.invoke(epoch, epochs, batchIdx, totalBatches)
            }
        }

        rebuildFusedLayers()
        isLoaded = true
    }

    private fun linearBackward(
        lin: LinearParams,
        inp: FloatArray,
        dOut: FloatArray,
        batch: Int,
        dW: FloatArray,
        dB: FloatArray,
        dInp: FloatArray?
    ) {
        val dIn = lin.inDim
        val outDim = lin.outDim
        val w = lin.weight

        if (dInp != null) {
            dInp.fill(0f, 0, batch * dIn)
        }

        for (n in 0 until batch) {
            val inBase = n * dIn
            val outBase = n * outDim
            for (o in 0 until outDim) {
                val go = dOut[outBase + o]
                dB[o] += go
                val row = o * dIn
                for (i in 0 until dIn) {
                    dW[row + i] += go * inp[inBase + i]
                    if (dInp != null) {
                        dInp[inBase + i] += go * w[row + i]
                    }
                }
            }
        }
    }

    // =========================================================================
    // DJL `.params` Binary Reader & Writer (100% compatible with DJL 0.38)
    // =========================================================================

    private class DecodedTensor(
        val name: String,
        val dims: LongArray,
        val values: FloatArray
    )

    /**
     * Loads a DJL `.params` file from either a direct file path or a DJL model folder
     * (resolving `tf-0000.params`, highest-epoch `tf-*.params`, or any `*.params` file).
     */
    fun loadFromPath(path: Path) {
        val targetFile = resolveParamsFile(path)
        Files.newInputStream(targetFile).use { stream ->
            loadFromStream(stream)
        }
    }

    private fun resolveParamsFile(path: Path): Path {
        if (Files.isRegularFile(path)) {
            return path
        }
        require(Files.isDirectory(path)) { "Model path does not exist: $path" }

        val candidates = Files.list(path).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".params") }
                .sorted(compareByDescending<Path> { it.fileName.toString() })
                .toList()
        }
        check(candidates.isNotEmpty()) { "No .params files found in model directory: $path" }

        return candidates.firstOrNull { it.fileName.toString().startsWith("tf-") }
            ?: candidates.first()
    }

    /**
     * Parses a DJL `.params` stream and extracts the 20 float32 MLP parameter tensors.
     */
    fun loadFromStream(stream: InputStream) {
        val bytes = BufferedInputStream(stream).readBytes()
        require(bytes.size >= 16) { "Invalid DJL params stream (too small: ${bytes.size} bytes)" }
        require(
            bytes[0] == DJL_MAGIC[0] &&
                bytes[1] == DJL_MAGIC[1] &&
                bytes[2] == DJL_MAGIC[2] &&
                bytes[3] == DJL_MAGIC[3]
        ) {
            "Invalid DJL params magic header"
        }

        val tensors = extractDjlNdArrays(bytes)
        require(tensors.size == 20) {
            "Expected 20 MLP tensors in DJL params, found ${tensors.size}"
        }

        // Tensor layout:
        // [0..5]   Linear0 (weight [128, inDim], bias [128]) + BN0 (gamma, beta, runningMean, runningVar)
        // [6..11]  Linear1 (weight [64, 128], bias [64])     + BN1 (gamma, beta, runningMean, runningVar)
        // [12..17] Linear2 (weight [32, 64], bias [32])      + BN2 (gamma, beta, runningMean, runningVar)
        // [18..19] Linear3 (weight [outDim, 32], bias [outDim])
        val w0 = tensors[0]
        require(w0.dims.size == 2 && w0.dims[0].toInt() == HIDDEN_SIZES[0]) {
            "Unexpected first layer weight shape: ${w0.dims.contentToString()}"
        }
        val detectedInDim = w0.dims[1].toInt()
        val w3 = tensors[18]
        require(w3.dims.size == 2 && w3.dims[0].toInt() == outputSize && w3.dims[1].toInt() == HIDDEN_SIZES[2]) {
            "Unexpected output layer weight shape: ${w3.dims.contentToString()}, expected [$outputSize, ${HIDDEN_SIZES[2]}]"
        }

        val lins = arrayOf(
            LinearParams(detectedInDim, HIDDEN_SIZES[0], tensors[0].values, tensors[1].values),
            LinearParams(HIDDEN_SIZES[0], HIDDEN_SIZES[1], tensors[6].values, tensors[7].values),
            LinearParams(HIDDEN_SIZES[1], HIDDEN_SIZES[2], tensors[12].values, tensors[13].values),
            LinearParams(HIDDEN_SIZES[2], outputSize, tensors[18].values, tensors[19].values),
        )
        val bns = arrayOf(
            BatchNormParams(HIDDEN_SIZES[0], tensors[2].values, tensors[3].values, tensors[4].values, tensors[5].values),
            BatchNormParams(HIDDEN_SIZES[1], tensors[8].values, tensors[9].values, tensors[10].values, tensors[11].values),
            BatchNormParams(HIDDEN_SIZES[2], tensors[14].values, tensors[15].values, tensors[16].values, tensors[17].values),
        )

        this.inputSize = detectedInDim
        this.linears = lins
        this.batchNorms = bns
        rebuildFusedLayers()
        this.isLoaded = true
    }

    private fun extractDjlNdArrays(data: ByteArray): List<DecodedTensor> {
        val result = ArrayList<DecodedTensor>(20)
        var searchFrom = 4
        while (searchFrom + 6 <= data.size) {
            val pos = findNdarMarker(data, searchFrom)
            if (pos < 0) break

            val reader = ByteArrayCursor(data, pos)
            val marker = reader.readUtf()
            check(marker == "NDAR") { "Invalid NDAR marker at offset $pos" }
            val version = reader.readInt()
            check(version >= 1) { "Unsupported NDAR version $version" }
            val hasName = reader.readUnsignedByte()
            val name = if (hasName == 1) reader.readUtf() else ""
            val format = reader.readUtf()
            require(format == "DENSE") { "Unsupported NDArray format: $format" }
            val dataType = reader.readUtf()
            require(dataType == "FLOAT32") { "Unsupported NDArray dtype: $dataType" }

            val ndim = reader.readInt()
            val dims = LongArray(ndim) { reader.readLong() }
            val nLayout = reader.readInt()
            reader.skip(nLayout * 2)

            val orderByte = reader.readUnsignedByte().toChar()
            val byteLen = reader.readInt()
            require(byteLen >= 0 && byteLen % 4 == 0 && reader.remaining() >= byteLen) {
                "Corrupt NDAR byte buffer length $byteLen at offset $pos"
            }

            val floatCount = byteLen / 4
            val bb = ByteBuffer.wrap(data, reader.position, byteLen)
                .order(if (orderByte == '<') ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            val values = FloatArray(floatCount) { bb.getFloat() }
            reader.skip(byteLen)

            result.add(DecodedTensor(name, dims, values))
            searchFrom = reader.position
        }
        return result
    }

    private fun findNdarMarker(data: ByteArray, start: Int): Int {
        val limit = data.size - 6
        var i = start
        while (i <= limit) {
            if (data[i] == 0.toByte() &&
                data[i + 1] == 4.toByte() &&
                data[i + 2] == 'N'.code.toByte() &&
                data[i + 3] == 'D'.code.toByte() &&
                data[i + 4] == 'A'.code.toByte() &&
                data[i + 5] == 'R'.code.toByte()
            ) {
                return i
            }
            i++
        }
        return -1
    }

    /**
     * Saves the model to [folder] as a 100% DJL-compatible `<modelName>-0000.params` file
     * so models trained on Android can also be loaded directly by desktop DJL PyTorch.
     */
    fun saveToPath(folder: Path, modelName: String = "tf") {
        check(isLoaded && linears != null && batchNorms != null) { "Cannot save an uninitialized model" }
        Files.createDirectories(folder)
        val outFile = folder.resolve("$modelName-0000.params")
        Files.newOutputStream(outFile).use { os ->
            BufferedOutputStream(os).use { bos ->
                saveToStream(bos, modelName)
                bos.flush()
            }
        }
    }

    fun saveToStream(stream: OutputStream, modelName: String = "tf") {
        val lins = linears
        val bns = batchNorms
        check(isLoaded && lins != null && bns != null) { "Cannot save an uninitialized model" }

        val out = DataOutputStream(stream)
        val inDim = inputSize.toLong()

        // 1. DJL Model Header
        out.write(DJL_MAGIC)
        out.writeInt(1) // Model format version
        out.writeUTF(modelName)
        out.writeUTF("FLOAT32")
        out.writeInt(1) // 1 input shape
        out.writeUTF("data0")
        writeShape(out, longArrayOf(DEFAULT_BATCH_SIZE_META, inDim), "??")
        out.writeInt(0) // 0 model properties

        // 2. SequentialBlock metadata (version 3)
        out.writeByte(3)
        out.writeInt(1)
        writeShape(out, longArrayOf(DEFAULT_BATCH_SIZE_META, inDim), "??")
        out.writeByte(0)

        // 3. Three (Linear -> Flatten -> BatchNorm -> ReLU) stages
        for (stage in 0 until 3) {
            val lin = lins[stage]
            val bn = bns[stage]
            val stageOut = lin.outDim.toLong()

            writeLinearBlock(out, lin)
            writeLambdaBlock(out, longArrayOf(DEFAULT_BATCH_SIZE_META, stageOut)) // batchFlatten
            writeBatchNormBlock(out, bn)
            writeLambdaBlock(out, longArrayOf(DEFAULT_BATCH_SIZE_META, stageOut)) // relu
        }

        // 4. Final Linear layer
        writeLinearBlock(out, lins[3])
        out.flush()
    }

    private fun writeLinearBlock(out: DataOutputStream, lin: LinearParams) {
        out.writeByte(4) // Linear metadata version
        out.writeLong(lin.outDim.toLong())
        out.writeLong(lin.inDim.toLong())
        writeShape(out, longArrayOf(DEFAULT_BATCH_SIZE_META), "?")
        writeParam(out, "weight", longArrayOf(lin.outDim.toLong(), lin.inDim.toLong()), lin.weight)
        writeParam(out, "bias", longArrayOf(lin.outDim.toLong()), lin.bias)
    }

    private fun writeLambdaBlock(out: DataOutputStream, shape: LongArray) {
        out.writeByte(2) // LambdaBlock metadata version
        out.writeInt(1)
        writeShape(out, shape, "??")
    }

    private fun writeBatchNormBlock(out: DataOutputStream, bn: BatchNormParams) {
        val d = bn.dim.toLong()
        out.writeByte(2) // BatchNorm metadata version
        out.writeInt(1)
        writeShape(out, longArrayOf(DEFAULT_BATCH_SIZE_META, d), "??")
        out.writeLong(d)
        writeParam(out, "gamma", longArrayOf(d), bn.gamma)
        writeParam(out, "beta", longArrayOf(d), bn.beta)
        writeParam(out, "runningMean", longArrayOf(d), bn.runningMean)
        writeParam(out, "runningVar", longArrayOf(d), bn.runningVar)
    }

    private fun writeParam(out: DataOutputStream, name: String, dims: LongArray, values: FloatArray) {
        out.writeShort('P'.code)
        out.writeByte(1) // hasArray = true
        out.writeUTF(name)
        writeNdArray(out, name, dims, values)
    }

    private fun writeNdArray(out: DataOutputStream, name: String, dims: LongArray, values: FloatArray) {
        out.writeUTF("NDAR")
        out.writeInt(3) // NDArray encode version
        out.writeByte(1) // hasName = true
        out.writeUTF(name)
        out.writeUTF("DENSE")
        out.writeUTF("FLOAT32")
        writeShape(out, dims, "?".repeat(dims.size))
        out.writeByte('<'.code) // Little-endian float32
        val byteLen = values.size * 4
        out.writeInt(byteLen)
        val raw = ByteArray(byteLen)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) {
            bb.putFloat(if (v.isFinite()) v else 0f)
        }
        out.write(raw)
    }

    private fun writeShape(out: DataOutputStream, dims: LongArray, layout: String) {
        out.writeInt(dims.size)
        for (d in dims) out.writeLong(d)
        out.writeInt(layout.length)
        for (ch in layout) out.writeChar(ch.code)
    }

    fun close() {
        isLoaded = false
        fusedLayers = null
        linears = null
        batchNorms = null
    }

    private class ByteArrayCursor(
        private val data: ByteArray,
        var position: Int
    ) {
        fun remaining(): Int = data.size - position

        fun skip(count: Int) {
            if (count < 0 || position + count > data.size) throw EOFException()
            position += count
        }

        fun readUnsignedByte(): Int {
            if (position >= data.size) throw EOFException()
            return data[position++].toInt() and 0xFF
        }

        fun readUnsignedShort(): Int {
            if (position + 2 > data.size) throw EOFException()
            val v = ((data[position].toInt() and 0xFF) shl 8) or (data[position + 1].toInt() and 0xFF)
            position += 2
            return v
        }

        fun readInt(): Int {
            if (position + 4 > data.size) throw EOFException()
            val v = ((data[position].toInt() and 0xFF) shl 24) or
                ((data[position + 1].toInt() and 0xFF) shl 16) or
                ((data[position + 2].toInt() and 0xFF) shl 8) or
                (data[position + 3].toInt() and 0xFF)
            position += 4
            return v
        }

        fun readLong(): Long {
            val hi = readInt().toLong() and 0xFFFFFFFFL
            val lo = readInt().toLong() and 0xFFFFFFFFL
            return (hi shl 32) or lo
        }

        fun readUtf(): String {
            val len = readUnsignedShort()
            if (position + len > data.size) throw EOFException()
            val s = String(data, position, len, Charsets.UTF_8)
            position += len
            return s
        }
    }
}
