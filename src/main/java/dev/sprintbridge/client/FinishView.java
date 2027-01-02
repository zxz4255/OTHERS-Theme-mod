package dev.sprintbridge.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.core.BlockPos;

/** Read only the live player's world and use the same input path as a Classic. */
final class FinishView implements ClutchFinish.View {
    private final Minecraft mc;
    FinishView(Minecraft client) { mc=client; }

    public boolean solid(int x,int y,int z) {
        BlockPos p=new BlockPos(x,y,z);
        return mc.level.getBlockState(p).isCollisionShapeFullBlock(mc.level,p);
    }
    public ClutchFinish.Face anchorFace(int x,int y,int z) {
        BlockPos pos=new BlockPos(x,y,z);
        var state=mc.level.getBlockState(pos);
        if (state.isAir()) return ClutchFinish.Face.NONE;
        if (state.isCollisionShapeFullBlock(mc.level,pos)) return ClutchFinish.Face.FULL;
        if (state.getBlock() instanceof net.minecraft.world.level.block.SlabBlock)
            return state.getValue(net.minecraft.world.level.block.SlabBlock.TYPE)==net.minecraft.world.level.block.state.properties.SlabType.TOP
                    ? ClutchFinish.Face.TOP : ClutchFinish.Face.BOTTOM;
        if (state.getBlock() instanceof net.minecraft.world.level.block.StairBlock)
            return state.getValue(net.minecraft.world.level.block.StairBlock.HALF)==net.minecraft.world.level.block.state.properties.Half.TOP
                    ? ClutchFinish.Face.TOP : ClutchFinish.Face.BOTTOM;
        // Non-cubes such as farmland can still expose a full-width band.
        // Ignore narrow posts and thin edges that the planned ray could miss.
        for (var box : state.getShape(mc.level,pos).toAabbs()) {
            if (box.minX>0 || box.minZ>0 || box.maxX<1 || box.maxZ<1) continue;
            if (box.minY<=0 && box.maxY>=.5) return ClutchFinish.Face.BOTTOM;
            if (box.minY<=.5 && box.maxY>=1) return ClutchFinish.Face.TOP;
        }
        return ClutchFinish.Face.NONE;
    }
    public boolean clear(int x,int y,int z) {
        BlockPos p=new BlockPos(x,y,z);
        var state=mc.level.getBlockState(p);
        return state.isAir() || state.getBlock() instanceof net.minecraft.world.level.block.BasePressurePlateBlock;
    }
    public boolean canBuild() {
        var stack=mc.player.getMainHandItem();
        return !mc.player.isUsingItem() && !stack.isEmpty() && stack.getItem() instanceof BlockItem item
                && item.getBlock().defaultBlockState().isCollisionShapeFullBlock(mc.level,mc.player.blockPosition())
                && mc.gui.overlay()==null && !mc.options.keyUse.isUnbound();
    }
    public int available() { return mc.player.isCreative() ? 64 : mc.player.getMainHandItem().getCount(); }
    public boolean use(int x,int y,int z,int dx,int dz) {
        if (mc.options.keyUse.isDown() || !mc.level.getBlockState(new BlockPos(x+dx,y,z+dz)).isAir()) return false;
        ((net.ccbluex.liquidbounce.injection.mixins.minecraft.client.MinecraftAccessor) mc).callPick(1.0f);
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK
                || !new BlockPos(x,y,z).equals(hit.getBlockPos())
                || hit.getDirection().getStepX()!=dx || hit.getDirection().getStepZ()!=dz) return false;
        var context=new BlockPlaceContext(mc.player,InteractionHand.MAIN_HAND,mc.player.getMainHandItem(),hit);
        if (!context.canPlace() || !(mc.player.getMainHandItem().getItem() instanceof BlockItem item)) return false;
        context=item.updatePlacementContext(context);
        return context!=null && context.getClickedPos().equals(new BlockPos(x+dx,y,z+dz))
                && ((net.ccbluex.liquidbounce.injection.mixins.minecraft.item.MixinBlockItemAccessor)item).sprintbridge$placementState(context)!=null
                && UseClick.press(mc);
    }
    public void look(float yaw,float pitch) {
        mc.player.turn((yaw-mc.player.getYRot())/.15,(pitch-mc.player.getXRot())/.15);
    }
}
