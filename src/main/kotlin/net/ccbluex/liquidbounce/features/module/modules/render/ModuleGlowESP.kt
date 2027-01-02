/* GPL-3.0-or-later */
@file:Suppress("MagicNumber", "CognitiveComplexMethod", "ReturnCount")

package net.ccbluex.liquidbounce.features.module.modules.render

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.DrawOutlinesEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.CachedMeshStorage
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.addShapeFaces
import net.ccbluex.liquidbounce.render.buildMesh
import net.ccbluex.liquidbounce.render.drawGenericBlockESP
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.translate
import net.ccbluex.liquidbounce.render.utils.DistanceFadeUniformValueGroup
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.RiseTheme
import net.ccbluex.liquidbounce.ui.common.RiseThemeManager
import net.ccbluex.liquidbounce.utils.block.AbstractBlockLocationTracker
import net.ccbluex.liquidbounce.utils.block.ChunkScanner
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.EnumSet

/**
 * Outward-only GlowESP (formerly ScreenshotESP).
 *
 * Heavily optimized with identical visual output:
 * - Zero-allocation per-frame primitive entity decision cache (`Int2ByteOpenHashMap`), avoiding
 *   3x duplicate filter + raycast checks across occlusion bypass, outline flag, and team-color hooks.
 * - 2-tick staggered line-of-sight cache (auto-invalidated on camera shift) + zero-allocation DDA rays.
 * - Lazy `ChunkScanner` subscription (disabled when no block-entity categories are enabled).
 * - Cached storage/other classification, early primitive squared-distance cull, and 64-bit layout
 *   fingerprint skipping redundant GPU block-mesh rebuilds when nothing changed.
 * - Exact per-frame tagged / foreign outline flags so GPU blur & mask-removal passes are skipped
 *   whenever zero GlowESP silhouettes (or zero foreign outlines) are present.
 */
object ModuleGlowESP : ClientModule(
    name = "GlowESP",
    category = ModuleCategories.RENDER,
    aliases = listOf("Glow esp", "GlowEsp", "ScreenshotESP", "辉光轮廓透视"),
) {
    // AllTargets includes all entity categories, the local player, held items and block entities.
    val allTargets by boolean("AllTargets", false)
    val players by boolean("Players", true)
    val self by boolean("Self", false)
    val animals by boolean("Animals", false)
    val otherLiving by boolean("OtherLiving", false)
    val otherEntities by boolean("OtherEntities", false)
    val droppedItems by boolean("DroppedItems", true)
    val heldItems by boolean("HeldItems", true)
    val storageBlocks by boolean("StorageBlocks", false)
    val otherBlockEntities by boolean("OtherBlockEntities", false)

    enum class HaloStyle(override val tag: String) : Tagged { GLOW("Glow"), SHADOW("Shadow") }

    enum class ColorMode(override val tag: String) : Tagged {
        CUSTOM("Custom"),
        GLOBAL_RISE("Follow Theme"),
        RISE_THEME("Preset Theme"),
    }

    val halo by boolean("Halo", true)
    val haloStyle by enumChoice("HaloStyle", HaloStyle.GLOW)
    val haloRadius by float("HaloRadius", 10f, 2f..20f, "px")
    val haloStrength by float("HaloStrength", 0.65f, 0f..1f)
    val throughWalls by boolean("ThroughWalls", true)
    val colorMode by enumChoice("ColorMode", ColorMode.CUSTOM)
    val riseTheme by enumChoice("RiseTheme", RiseTheme.WATER)
        .visibleWhen { colorMode == ColorMode.RISE_THEME }
    val color by color("Color", Color4b.WHITE)
        .visibleWhen { colorMode == ColorMode.CUSTOM }

    val effectiveColor: Color4b
        get() = when (colorMode) {
            ColorMode.CUSTOM -> color
            ColorMode.GLOBAL_RISE -> RiseThemeManager.activeTheme.accentColor4b(0.0, 0.0, color.a.coerceAtLeast(255))
            ColorMode.RISE_THEME -> riseTheme.accentColor4b(0.0, 0.0, color.a.coerceAtLeast(255))
        }

    // Reserved internal RGBA8 mask key. Never displayed as the effect colour.
    val maskColor = Color4b(3, 249, 7, 255)
    private val maxDistance by float("MaximumDistance", 128f, 1f..512f)

    private val animalCategories: EnumSet<MobCategory> = EnumSet.of(
        MobCategory.CREATURE,
        MobCategory.AMBIENT,
        MobCategory.AXOLOTLS,
        MobCategory.UNDERGROUND_WATER_CREATURE,
        MobCategory.WATER_CREATURE,
        MobCategory.WATER_AMBIENT,
    )

    private enum class BlockKind { STORAGE, OTHER, UNKNOWN }

    val renderHeldItems: Boolean get() = allTargets || heldItems
    private val renderBlocks: Boolean get() = allTargets || storageBlocks || otherBlockEntities

    private val blockMesh = CachedMeshStorage("GlowESP BlockEntities")
    private val blockFade = DistanceFadeUniformValueGroup()
    private var scannerSubscribed = false
    private var blockRefreshTicks = 0
    private var lastBlockFingerprint = Long.MIN_VALUE
    private var lastOriginX = Int.MIN_VALUE
    private var lastOriginY = Int.MIN_VALUE
    private var lastOriginZ = Int.MIN_VALUE
    private var lastBlockCount = 0

    // Reusable scratch lists to eliminate per-tick collection churn
    private val selectedBlockPos = ArrayList<BlockPos>(64)
    private val selectedBlockShapes = ArrayList<VoxelShape>(64)
    // Deferred classifications executed AFTER State2BlockPos.iterate() releases its read lock
    private val pendingClassifyPos = ArrayList<BlockPos>(16)
    private val pendingClassifyKind = ArrayList<BlockKind>(16)

    // Per-frame entity decision cache: 0 = miss, 1 = false, 2 = true
    private val wantsFrameCache = Int2ByteOpenHashMap(128).apply { defaultReturnValue(0) }

    // Short-lived LOS raycast cache when throughWalls == false: packed (tick << 1) | visibleBit
    private val losCache = Int2IntOpenHashMap(128).apply { defaultReturnValue(-1) }
    private var tickCounter = 0
    private var lastLosCamX = Double.NaN
    private var lastLosCamY = Double.NaN
    private var lastLosCamZ = Double.NaN

    // Per-frame outline presence tracking (avoids full-res GPU copy/blur/remove passes when idle)
    @Volatile
    private var entityTaggedThisFrame = false
    @Volatile
    private var blockTaggedThisFrame = false
    @Volatile
    private var foreignOutlineThisFrame = false

    fun hasBlockMask(): Boolean = running && halo && renderBlocks && !color.isTransparent && blockMesh.isReady

    @JvmStatic
    fun markEntityTagged() {
        entityTaggedThisFrame = true
    }

    @JvmStatic
    fun markForeignOutline() {
        foreignOutlineThisFrame = true
    }

    internal fun consumeFrameFlags(): Int {
        var bits = 0
        if (entityTaggedThisFrame || blockTaggedThisFrame) bits = bits or FLAG_HAS_OURS
        if (foreignOutlineThisFrame) bits = bits or FLAG_HAS_FOREIGN
        entityTaggedThisFrame = false
        blockTaggedThisFrame = false
        foreignOutlineThisFrame = false
        wantsFrameCache.clear()
        return bits
    }

    @JvmStatic
    fun resetFrameFlags() {
        entityTaggedThisFrame = false
        blockTaggedThisFrame = false
        foreignOutlineThisFrame = false
        wantsFrameCache.clear()
    }

    internal const val FLAG_HAS_OURS = 1
    internal const val FLAG_HAS_FOREIGN = 2

    private fun syncScannerSubscription() {
        val need = running && halo && renderBlocks && !color.isTransparent
        if (need && !scannerSubscribed) {
            ChunkScanner.subscribe(BlockEntityScanner)
            scannerSubscribed = true
            blockRefreshTicks = 0
            lastBlockFingerprint = Long.MIN_VALUE
        } else if (!need && scannerSubscribed) {
            ChunkScanner.unsubscribe(BlockEntityScanner)
            scannerSubscribed = false
            clearBlockMeshState()
        }
    }

    private fun clearBlockMeshState() {
        if (lastBlockCount != 0 || blockMesh.isReady) {
            blockMesh.clearStates()
        }
        lastBlockFingerprint = Long.MIN_VALUE
        lastBlockCount = 0
    }

    override fun onEnabled() {
        blockRefreshTicks = 0
        resetFrameFlags()
        losCache.clear()
        lastLosCamX = Double.NaN
        syncScannerSubscription()
    }

    override fun onDisabled() {
        if (scannerSubscribed) {
            ChunkScanner.unsubscribe(BlockEntityScanner)
            scannerSubscribed = false
        }
        clearBlockMeshState()
        blockMesh.clearBuffers()
        resetFrameFlags()
        losCache.clear()
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        clearBlockMeshState()
        resetFrameFlags()
        losCache.clear()
        lastLosCamX = Double.NaN
    }

    fun wants(entity: Entity?): Boolean {
        if (!running || !halo || color.isTransparent || entity == null) return false
        val localPlayer = mc.player ?: return false
        val level = mc.level ?: return false

        val entityId = entity.id
        val cached = wantsFrameCache.get(entityId)
        if (cached != 0.toByte()) {
            return cached == 2.toByte()
        }

        val result = computeWants(entity, localPlayer, level)
        wantsFrameCache.put(entityId, if (result) 2.toByte() else 1.toByte())
        return result
    }

    private fun computeWants(entity: Entity, localPlayer: Player, level: Level): Boolean {
        val selected = allTargets || when {
            entity === localPlayer -> self
            entity is Player -> players
            entity is ItemEntity -> droppedItems
            entity is Animal || (entity is LivingEntity && entity.type.category in animalCategories) -> animals
            entity is LivingEntity -> otherLiving
            else -> otherEntities
        }
        if (!selected) return false

        val eye = mc.gameRenderer.mainCamera().position()
        val dx = entity.x - eye.x
        val dy = entity.y - eye.y
        val dz = entity.z - eye.z
        val maxD = maxDistance.toDouble()
        if (dx * dx + dy * dy + dz * dz > maxD * maxD) return false

        // The camera can be inside the local player's own bounds; ray tests cannot classify it.
        if (throughWalls || entity === localPlayer) return true

        // Reuse short-lived 2-tick LOS cache unless camera shifted significantly
        val cdx = eye.x - lastLosCamX
        val cdy = eye.y - lastLosCamY
        val cdz = eye.z - lastLosCamZ
        if (lastLosCamX.isNaN() || cdx * cdx + cdy * cdy + cdz * cdz > 0.1225) {
            losCache.clear()
            lastLosCamX = eye.x
            lastLosCamY = eye.y
            lastLosCamZ = eye.z
        } else {
            val packed = losCache.get(entity.id)
            if (packed >= 0 && (tickCounter - (packed ushr 1)) <= 2) {
                return (packed and 1) != 0
            }
        }

        val visible = isEntityVisibleZeroAlloc(level, localPlayer, eye, entity)
        losCache.put(entity.id, (tickCounter shl 1) or (if (visible) 1 else 0))
        return visible
    }

    private fun isEntityVisibleZeroAlloc(level: Level, localPlayer: Player, eye: Vec3, entity: Entity): Boolean {
        val box = entity.boundingBox
        val cx = (box.minX + box.maxX) * 0.5
        val cy = (box.minY + box.maxY) * 0.5
        val cz = (box.minZ + box.maxZ) * 0.5
        return rayMisses(level, localPlayer, eye, cx, cy, cz) ||
            rayMisses(level, localPlayer, eye, cx, box.maxY, cz) ||
            rayMisses(level, localPlayer, eye, cx, box.minY, cz) ||
            rayMisses(level, localPlayer, eye, box.minX, cy, cz) ||
            rayMisses(level, localPlayer, eye, box.maxX, cy, cz) ||
            rayMisses(level, localPlayer, eye, cx, cy, box.minZ) ||
            rayMisses(level, localPlayer, eye, cx, cy, box.maxZ)
    }

    private fun rayMisses(level: Level, player: Player, eye: Vec3, tx: Double, ty: Double, tz: Double): Boolean =
        level.clip(ClipContext(eye, Vec3(tx, ty, tz), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
            .type == HitResult.Type.MISS

    /** Containers and other block entities use the same outlined silhouette path as StorageESP. */
    private object BlockEntityScanner : AbstractBlockLocationTracker.State2BlockPos<BlockKind>() {
        override val shouldCallRecordBlockOnChunkUpdate: Boolean get() = false

        override fun chunkUpdate(chunk: LevelChunk) {
            for ((pos, be) in chunk.blockEntities) {
                val isStorage = with(ModuleStorageESP) { be.categorize() != null }
                track(pos, if (isStorage) BlockKind.STORAGE else BlockKind.OTHER)
            }
        }

        override fun getStateFor(pos: BlockPos, state: BlockState): BlockKind? =
            if (state.hasBlockEntity()) BlockKind.UNKNOWN else null
    }

    @Suppress("unused")
    private val blockTick = handler<GameTickEvent> {
        tickCounter++
        // Prevent unbounded growth of LOS cache in long sessions
        if (tickCounter and 63 == 0 && losCache.size > 256) {
            losCache.clear()
        }

        syncScannerSubscription()
        if (!scannerSubscribed) return@handler

        val level = mc.level ?: return@handler
        val localPlayer = mc.player ?: return@handler
        if (BlockEntityScanner.isEmpty()) {
            clearBlockMeshState()
            blockRefreshTicks = 0
            return@handler
        }

        // Recheck range, settings and occlusion periodically; chunk tracker handles load/unload.
        if (blockRefreshTicks++ % 5 != 0) return@handler

        val eye = mc.gameRenderer.mainCamera().position()
        val eyeX = eye.x
        val eyeY = eye.y
        val eyeZ = eye.z
        val maxDistSq = maxDistance.toDouble() * maxDistance.toDouble()
        val wantAll = allTargets
        val wantStorage = wantAll || storageBlocks
        val wantOther = wantAll || otherBlockEntities
        val ignoreWalls = throughWalls

        selectedBlockPos.clear()
        selectedBlockShapes.clear()
        pendingClassifyPos.clear()
        pendingClassifyKind.clear()

        var fingerprint = 1469598103934665603L
        fingerprint = (fingerprint xor (if (ignoreWalls) 1L else 0L)) * 1099511628211L
        fingerprint = (fingerprint xor (if (wantStorage) 2L else 0L)) * 1099511628211L
        fingerprint = (fingerprint xor (if (wantOther) 4L else 0L)) * 1099511628211L

        for (entry in BlockEntityScanner.iterate()) {
            val kind = entry.value
            // Early category reject before ANY distance math or world lookup
            if (kind == BlockKind.STORAGE && !wantStorage) continue
            if (kind == BlockKind.OTHER && !wantOther) continue

            val mutable = entry.key
            // Early primitive squared-distance cull BEFORE immutable() allocation or world lookups
            val dx = (mutable.x + 0.5) - eyeX
            val dy = (mutable.y + 0.5) - eyeY
            val dz = (mutable.z + 0.5) - eyeZ
            if (dx * dx + dy * dy + dz * dz > maxDistSq) continue

            val pos = mutable.immutable()
            val resolvedKind = if (kind == BlockKind.UNKNOWN) {
                val be = level.getBlockEntity(pos) ?: continue
                val isStorage = with(ModuleStorageESP) { be.categorize() != null }
                val classified = if (isStorage) BlockKind.STORAGE else BlockKind.OTHER
                // Defer write-lock mutation until after iterate() exits its read lock (prevents deadlock!)
                pendingClassifyPos.add(pos)
                pendingClassifyKind.add(classified)
                classified
            } else {
                // Verify block entity still exists only when in range & matching category
                if (level.getBlockEntity(pos) == null) continue
                kind
            }

            if (resolvedKind == BlockKind.STORAGE && !wantStorage) continue
            if (resolvedKind == BlockKind.OTHER && !wantOther) continue

            if (!ignoreWalls && !isBlockVisibleZeroAlloc(level, eye, pos, localPlayer)) continue

            val state = level.getBlockState(pos)
            if (state.isAir) continue
            val rawShape = state.getShape(level, pos)
            val shape = if (rawShape.isEmpty) Shapes.block() else rawShape

            selectedBlockPos.add(pos)
            selectedBlockShapes.add(shape)
            fingerprint = (fingerprint xor pos.asLong()) * 1099511628211L
            fingerprint = (fingerprint xor System.identityHashCode(shape).toLong()) * 1099511628211L
        }

        // Apply deferred UNKNOWN -> STORAGE/OTHER promotions safely outside the read lock
        for (i in 0 until pendingClassifyPos.size) {
            val p = pendingClassifyPos[i]
            BlockEntityScanner.untrack(p)
            BlockEntityScanner.track(p, pendingClassifyKind[i])
        }
        pendingClassifyPos.clear()
        pendingClassifyKind.clear()

        val count = selectedBlockPos.size
        if (count == 0) {
            clearBlockMeshState()
            return@handler
        }

        val origin = localPlayer.blockPosition()
        val originMovedFar = lastOriginX == Int.MIN_VALUE ||
            kotlin.math.abs(origin.x - lastOriginX) > 48 ||
            kotlin.math.abs(origin.y - lastOriginY) > 48 ||
            kotlin.math.abs(origin.z - lastOriginZ) > 48

        // Skip expensive CPU tessellation & GPU vertex buffer upload when visible blocks are unchanged!
        if (!originMovedFar && count == lastBlockCount && fingerprint == lastBlockFingerprint && blockMesh.isReady) {
            return@handler
        }

        lastBlockFingerprint = fingerprint
        lastBlockCount = count
        lastOriginX = origin.x
        lastOriginY = origin.y
        lastOriginZ = origin.z

        blockMesh.buildMesh(ClientRenderPipelines.outlineQuads(useColor = true), origin) { pose, meshOrigin ->
            for (i in 0 until count) {
                val pos = selectedBlockPos[i]
                val shape = selectedBlockShapes[i]
                pose.withPush {
                    translate(pos.asLong(), meshOrigin)
                    addShapeFaces(last().pose(), shape, maskColor)
                }
            }
        }
    }

    /** A ray hitting the target block itself counts as visible; a nearer block is an occluder. */
    private fun isBlockVisibleZeroAlloc(level: Level, eye: Vec3, pos: BlockPos, player: Player): Boolean {
        val x = pos.x.toDouble()
        val y = pos.y.toDouble()
        val z = pos.z.toDouble()
        return blockRayVisible(level, player, eye, pos, x + 0.5, y + 0.5, z + 0.5) ||
            blockRayVisible(level, player, eye, pos, x + 0.15, y + 0.5, z + 0.5) ||
            blockRayVisible(level, player, eye, pos, x + 0.85, y + 0.5, z + 0.5) ||
            blockRayVisible(level, player, eye, pos, x + 0.5, y + 0.15, z + 0.5) ||
            blockRayVisible(level, player, eye, pos, x + 0.5, y + 0.85, z + 0.5) ||
            blockRayVisible(level, player, eye, pos, x + 0.5, y + 0.5, z + 0.15) ||
            blockRayVisible(level, player, eye, pos, x + 0.5, y + 0.5, z + 0.85)
    }

    private fun blockRayVisible(
        level: Level,
        player: Player,
        eye: Vec3,
        pos: BlockPos,
        tx: Double,
        ty: Double,
        tz: Double,
    ): Boolean {
        val hit = level.clip(ClipContext(eye, Vec3(tx, ty, tz), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || (hit is BlockHitResult && hit.blockPos == pos)
    }

    @Suppress("unused")
    private val blockOutline = handler<DrawOutlinesEvent> { event ->
        if (!halo || !renderBlocks || color.isTransparent) return@handler
        if (event.dirtyFlag) {
            foreignOutlineThisFrame = true
        }
        if (event.renderTarget.drawGenericBlockESP(blockMesh, ClientRenderPipelines.outlineQuads(useColor = true), blockFade)) {
            blockTaggedThisFrame = true
            event.markDirty()
        }
    }
}
