package dev.sprintbridge.client;

import net.ccbluex.liquidbounce.injection.mixins.minecraft.item.MixinBlockItemAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.ClipContext;
import java.util.List;

/** First 4BF attachment, selected from exposed surfaces of the launch block. */
record OpeningLedge(BlockPos ledge, Direction outward) {
    private static final double[] WIDTHS = {0.5, 0.25, 0.75, 0.125, 0.875, 0.02, 0.98};
    private static final double[] HEIGHTS = {0.5, 0.25, 0.75, 0.05, 0.95, 0.01, 0.99};
    private static final double[] APPROACH_DISTANCES = {2.25, 2.75, 1.75};
    record Angles(float yaw, float pitch) {}

    float approachYaw(LocalPlayer player, float laneYaw) {
        Vec3 pos = player.position();
        Vec3 side = Entity.calculateViewVector(0, laneYaw + 90);
        double offset = pos.subtract(Vec3.atCenterOf(ledge)).dot(side);
        // The first sprint jump starts while the view is still turning onto the lane.
        // Its sideways impulse and the existing velocity carry into the approach.
        double initialStrafe = Entity.calculateViewVector(0, player.getYRot()).dot(side);
        double drift = offset + 1.75 * initialStrafe + 4 * player.getDeltaMovement().dot(side);
        double inward = Mth.clamp(drift, -0.18, 0.18) - drift;
        double runway = Vec3.atCenterOf(ledge).subtract(pos).dot(outward.getUnitVec3()) + 0.5;
        // Keep most of the second jump's sprint impulse along the row.
        float correction = (float)Math.toDegrees(Math.atan2(inward, Math.max(2, runway)));
        return laneYaw + Mth.clamp(correction, -5, 5);
    }

    static boolean partial(net.minecraft.world.level.Level world, LocalPlayer player, BlockPos pos) {
        return !Block.isShapeFullBlock(world.getBlockState(pos).getShape(world, pos, CollisionContext.of(player)));
    }

    private static final double CARPET_HEIGHT = 1.0 / 16;

    private static boolean carpet(ClientLevel world, BlockPos pos) {
        return world.getBlockState(pos).is(net.minecraft.tags.BlockTags.WOOL_CARPETS);
    }

    // Carpet changes the feet height, but the bridge attaches to the side of its support.
    static BlockPos launchBase(ClientLevel world, BlockPos footing) {
        return carpet(world, footing) ? footing.below() : footing;
    }

    // Check the visible runway before claiming the player's keys. A longer runway is
    // checked again at takeoff, when its actual supporting block is known.
    static OpeningLedge upcoming(ClientLevel world, LocalPlayer player, float approachYaw) {
        var footing = player.mainSupportingBlockPos.orElseGet(player::getOnPos);
        Surface last = new Surface(launchBase(world, footing), player.getY());
        Vec3 direction = Entity.calculateViewVector(0, approachYaw);
        Vec3 origin = player.position();
        if (Math.abs(direction.x) < 1e-5) {
            origin = new Vec3(Math.max(footing.getX() + .001, Math.min(footing.getX() + .999, origin.x)), origin.y, origin.z);
        } else if (Math.abs(direction.z) < 1e-5) {
            origin = new Vec3(origin.x, origin.y, Math.max(footing.getZ() + .001, Math.min(footing.getZ() + .999, origin.z)));
        }
        for (double distance = 0.25; distance <= 10.0; distance += 0.25) {
            Vec3 sample = origin.add(direction.scale(distance));
            Surface next = supportAt(world, player, sample, last, 1.001);
            if (next == null) return along(last.block(), player, direction);
            last = next;
        }
        return null;
    }

    record Surface(BlockPos block, double height) {}

    record LandingSight(int ticks, float pitch) {}

    /** Use the first setup jump whose touchdown carries into the next takeoff. */
    boolean shouldJumpNow(ClientLevel world, LocalPlayer player, float approachYaw) {
        Vec3 normal = outward.getUnitVec3();
        double edge = Vec3.atCenterOf(ledge).dot(normal) + .5;
        if (edge - player.position().dot(normal) < 1) return true;
        AABB bounds = player.getBoundingBox();
        Vec3 forward = Entity.calculateViewVector(0, approachYaw);
        Vec3 launch = Entity.calculateViewVector(0, player.getYRot());
        var floor = world.getBlockState(player.getBlockPosBelowThatAffectsMyMovement()).getBlock();
        float friction = floor.getFriction();
        double speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double groundInput = .98 * speed * .21600002 / (friction * friction * friction);
        double rise = player.getAttributeValue(Attributes.JUMP_STRENGTH)
                * floor.getJumpFactor() + player.getJumpBoostPower();
        boolean lowerSlab = bottomSlab(world, ledge) && player.getY() > ledge.getY() + .99;
        // A one-carpet height change still uses the flat run-up. The descending
        // solver assumes in-air braking that is only enabled for a real drop.
        double ledgeTop = ledge.getY() + (lowerSlab ? .5 : 1) + (carpet(world, ledge.above()) ? CARPET_HEIGHT : 0);
        boolean levelRunway = !partial(world, player, ledge) && Math.abs(player.getY() - ledgeTop) <= CARPET_HEIGHT + .001;
        Vec3 cross = new Vec3(normal.z, 0, -normal.x);
        double lane = player.position().subtract(Vec3.atCenterOf(ledge)).dot(cross);
        // At an outside corner, keep walking forward while the view aligns with the runway.
        // Jumping into the side edge here leaves too little forward speed on the next landing.
        if (levelRunway && edge - player.position().dot(normal) > 2
                && Math.abs(lane) > .26 && lane * launch.dot(cross) > .025) return false;
        // A slab above a descending runway gives the setup jump more time in the air.
        // Aim the setup at the final full block using its actual top.
        boolean lowerFullBlock = !partial(world, player, ledge) && player.getY() > ledgeTop + CARPET_HEIGHT + .001;
        if ((lowerSlab || levelRunway || lowerFullBlock) && player.isSprinting()) {
            if (edge - player.position().dot(normal) > 5) return false;
            int steps = poweredStepsToJump(player, approachYaw, rise, groundInput, friction, lowerSlab, ledgeTop);
            if (steps >= 0) return steps == 0;
        }
        Vec3 velocity = player.getDeltaMovement().multiply(1, 0, 1)
                .add(launch.scale((player.isSprinting() ? .2 : 0) + groundInput)).add(0, rise, 0);
        double airInput = player.isSprinting() ? .02548 : .0196;
        double gravity = player.getGravity();
        for (int tick = 0; tick < 40; tick++) {
            Vec3 step = Entity.collideBoundingBox(player, velocity, bounds, world, List.of());
            bounds = bounds.move(step);
            double overhang = bounds.getCenter().dot(normal) - edge;
            if (velocity.y < 0 && step.y > velocity.y + 1e-7) {
                double target = launchOverhang(world, player, bounds.minY);
                return overhang >= target;
            }
            if (overhang > player.getBbWidth() || bounds.minY < ledge.getY() - 1) return true;
            double drag = tick == 0 ? friction * .91 : .91;
            velocity = new Vec3(step.x * drag, ((step.y == velocity.y ? velocity.y : 0) - gravity) * .98,
                    step.z * drag).add(forward.scale(airInput));
        }
        return true;
    }

    // Fit the setup jump to the runway. A high edge target favors a fast touchdown
    // on the last tile so the following flat can use its natural sprint impulse.
    private int poweredStepsToJump(LocalPlayer player, float yaw, double rise, double acceleration,
                                   double friction, boolean lowerSlab, double floor) {
        Vec3 forward = Entity.calculateViewVector(0, yaw);
        Vec3 along = outward.getUnitVec3(), cross = new Vec3(-along.z, 0, along.x);
        Vec3 poweredStep = forward.scale(acceleration);
        double drag = friction * .91, gravity = player.getGravity();
        int flight = 0;
        double y = player.getY();
        do {
            y += rise;
            rise = (rise - gravity) * .98;
            flight++;
        } while (flight < 40 && y > floor);
        double retention = Math.pow(.91, flight - 1);
        double carry = (1 - retention) / (1 - .91);
        double airTravel = .02548 * ((flight - 1) - .91 * carry) / (1 - .91);
        // Includes the sprint impulse and ground acceleration on the takeoff tick.
        Vec3 jumpInput = Entity.calculateViewVector(0, player.getYRot()).scale(.2 + acceleration);
        Vec3 origin = player.position().subtract(Vec3.atCenterOf(ledge));
        double flatTarget = SprintBridge.flatLandingTarget();
        boolean edgeStart = !lowerSlab && flatTarget > .465;
        boolean descending = player.getY() > floor + CARPET_HEIGHT + .001;
        double best = Double.POSITIVE_INFINITY;
        int bestSteps = -1;
        Vec3 position = origin, velocity = player.getDeltaMovement();
        double halfWidth = player.getBbWidth() * .5;
        for (int steps = 0; steps <= 8; steps++) {
            Vec3 launch = velocity.add(jumpInput);
            Vec3 landing = position.add(launch.scale(1 + drag * carry)).add(forward.scale(airTravel));
            double touchdown = landing.dot(along) - .5;
            double touchdownSpeed = launch.dot(along) * drag * retention + .02548 * .91 * carry * forward.dot(along);
            double beforeTouchdown = touchdown - touchdownSpeed / .91;
            double side = Math.abs(landing.dot(cross));
            if (edgeStart && descending && side <= .55 && touchdown >= -.08 && beforeTouchdown < halfWidth + 1.1) {
                // A stride that overshoots under continuous W can still reach the
                // requested flat if the setup jump sheds some speed early enough.
                double firstEdge = position.add(launch).dot(along) - .5;
                double firstSpeed = launch.dot(along) * drag;
                SetupInputs plan = new SetupInputs(flight - 1, firstEdge, firstSpeed, flatTarget, halfWidth - .005);
                plan.solve();
                double cost = plan.best + .12 * side + .002 * steps;
                if (cost < best) {
                    best = cost;
                    bestSteps = steps;
                }
            } else if (!(edgeStart && descending) && touchdown >= (lowerSlab ? .435 : -.08) && beforeTouchdown < halfWidth - .006 && side <= .60) {
                double goal = edgeStart ? flatTarget - 6.4 * (touchdownSpeed - .258) : (lowerSlab ? .55 : .465);
                double cost = Math.abs(touchdown - goal) + .12 * side + .002 * steps;
                if (cost < best) {
                    best = cost;
                    bestSteps = steps;
                }
            }
            Vec3 step = velocity.add(poweredStep);
            position = position.add(step);
            velocity = step.scale(drag);
        }
        return bestSteps;
    }

    // On a descending setup, select inputs for the landing on block four.
    // An early backward input on a short runway leaves time to sprint again.
    int descendingInput(LocalPlayer player, double target) {
        Vec3 along = outward.getUnitVec3();
        double height = player.getY(), gravity = player.getGravity();
        Vec3 velocity = player.getDeltaMovement();
        double rise = velocity.y, speed = velocity.dot(along);
        double edge = player.position().subtract(Vec3.atCenterOf(ledge)).dot(along) - .5;
        int ticks = 0;
        do {
            height += rise;
            rise = (rise - gravity) * .98;
            ticks++;
        } while (ticks < 40 && height > ledge.getY() + 1);
        if (ticks < 2) return 1;
        double support = player.getBbWidth() * .5 - .005;
        double requested = Double.isFinite(target) ? Math.max(.465, target) : .465;
        SetupInputs plan = new SetupInputs(ticks, edge, speed, requested, support);
        plan.solve();
        return plan.firstInput;
    }

    private static final class SetupInputs {
        final int ticks;
        final double edge, speed, target, support;
        double best = Double.POSITIVE_INFINITY;
        int firstInput = 1;

        SetupInputs(int ticks, double edge, double speed, double target, double support) {
            this.ticks = ticks;
            this.edge = edge;
            this.speed = speed;
            this.target = target;
            this.support = support;
        }

        void solve() {
            for (int back = 0; back <= Math.min(6, ticks - 2); back++) {
                consider(back, -1, 0, -1, 0);
                // After the initial brake, leave the last input powered. Two separated
                // key changes can reach a landing between adjacent whole-tick choices.
                for (int first = back; first < ticks - 1; first++) {
                    for (int firstKey = -1; firstKey <= 0; firstKey++) {
                        consider(back, first, firstKey, -1, 0);
                        for (int second = first + 1; second < ticks - 1; second++) {
                            consider(back, first, firstKey, second, -1);
                            consider(back, first, firstKey, second, 0);
                        }
                    }
                }
            }
        }

        void consider(int brakeTicks, int first, int firstKey, int second, int secondKey) {
            double position = edge, velocity = speed;
            for (int tick = 0; tick < ticks; tick++) {
                int key = 1;
                if (tick < brakeTicks) key = -1;
                else if (tick == first) key = firstKey;
                else if (tick == second) key = secondKey;
                double acceleration = key > 0 ? .02548 : .0196;
                velocity += key * acceleration;
                position += velocity;
                velocity *= .91;
            }
            double cost = setupCost(position, velocity, target, support);
            if (cost < best) {
                best = cost;
                firstInput = brakeTicks > 0 ? -1 : first == 0 ? firstKey : 1;
            }
        }
    }

    private static double setupCost(double edge, double speed, double target, double support) {
        double previous = edge - speed / .91;
        // Propagate the launch velocity through ground drag and eleven airborne
        // moves. A low exit speed shortens the next jump even from the same spot.
        double flatEdge = edge + 4.92 * (speed - .259);
        return Math.abs(flatEdge - target) + 36 * Math.max(0, previous - support)
                + 1.8 * Math.max(0, .259 - speed);
    }

    boolean readyOnLanding(ClientLevel world, LocalPlayer player, BlockPos footing) {
        if (!footing.equals(ledge)) return false;
        double overhang = player.position().subtract(Vec3.atCenterOf(ledge)).dot(outward.getUnitVec3()) - .5;
        return overhang >= launchOverhang(world, player, player.getY());
    }

    private double launchOverhang(ClientLevel world, LocalPlayer player, double feetY) {
        if (partial(world, player, ledge) && feetY < ledge.getY() + .99) return .435;
        return -.08;
    }

    static boolean bottomSlab(net.minecraft.world.level.Level world, BlockPos pos) {
        var state = world.getBlockState(pos);
        return state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM;
    }

    /** Project the airborne footprint through the actual collision shapes, including overhead blocks. */
    static LandingSight landingSight(ClientLevel world, LocalPlayer player, float heading, double ahead, double runwayY) {
        AABB bounds = player.getBoundingBox();
        Vec3 velocity = player.getDeltaMovement();
        Vec3 forward = Entity.calculateViewVector(0, heading);
        Vec3 input = forward.scale(player.isSprinting() ? .02548 : .0196);
        double gravity = player.getGravity();
        int levelCrossing = 0;
        Vec3 crossing = player.position();
        for (int ticks = 1; ticks <= 40; ticks++) {
            Vec3 travel = velocity.add(input);
            Vec3 step = Entity.collideBoundingBox(player, travel, bounds, world, List.of());
            bounds = bounds.move(step);
            Vec3 center = bounds.getCenter();
            Vec3 feet = new Vec3(center.x, bounds.minY, center.z);
            if (travel.y < 0 && step.y > travel.y + 1e-7)
                return sightAt(world, player, forward, feet, ahead, ticks);
            if (levelCrossing == 0 && travel.y < 0 && feet.y <= runwayY) {
                levelCrossing = ticks;
                crossing = new Vec3(feet.x, runwayY, feet.z);
            }
            velocity = new Vec3(step.x * .91, ((step.y == travel.y ? step.y : 0) - gravity) * .98, step.z * .91);
        }
        // The row the opener will build does not exist in the world yet.
        return sightAt(world, player, forward, crossing, ahead, levelCrossing > 0 ? levelCrossing : 40);
    }

    private static LandingSight sightAt(ClientLevel world, LocalPlayer player, Vec3 forward, Vec3 feet, double ahead, int ticks) {
        var footing = new Surface(BlockPos.containing(feet.x, feet.y - .001, feet.z), feet.y);
        Vec3 sight = feet.add(forward.scale(ahead));
        Surface nearby = supportAt(world, player, sight, footing);
        double height = nearby == null ? footing.height() : nearby.height();
        double eye = feet.y + player.getEyePosition().y - player.getY();
        return new LandingSight(ticks, (float)Math.toDegrees(Math.atan2(eye - height, ahead)));
    }

    static boolean runwayContinues(ClientLevel world, LocalPlayer player, Surface footing, Vec3 rear, float laneYaw) {
        if (supportAt(world, player, rear, footing) != null) return true;
        Direction lane = Direction.fromYRot(laneYaw);
        if (Math.abs(Mth.wrapDegrees(laneYaw - lane.toYRot())) > 0.01f) return false;
        // The center of the feet can overhang the side while the player is still
        // standing on the runway. Check the supported strip at the same forward distance.
        BlockPos block = footing.block();
        boolean alongX = lane.getAxis() == Direction.Axis.X;
        double cross = alongX ? rear.z : rear.x;
        int cell = alongX ? block.getZ() : block.getX();
        if (cross >= cell && cross < cell + 1) return false;
        double inside = Mth.clamp(cross, cell + .001, cell + .999);
        Vec3 supportedRear = alongX ? new Vec3(rear.x, rear.y, inside) : new Vec3(inside, rear.y, rear.z);
        return supportAt(world, player, supportedRear, footing) != null;
    }

    static Surface supportAt(ClientLevel world, LocalPlayer player, Vec3 sample, Surface from) {
        return supportAt(world, player, sample, from, .601);
    }

    private static Surface supportAt(ClientLevel world, LocalPlayer player, Vec3 sample, Surface from, double maxDrop) {
        BlockPos cell = BlockPos.containing(sample.x, from.block().getY(), sample.z);
        Surface best = null;
        for (int dy = -1; dy <= 1; dy++) {
            BlockPos candidate = cell.above(dy);
            var shape = world.getBlockState(candidate).getCollisionShape(world, candidate);
            for (AABB box : shape.toAabbs()) {
                double top = candidate.getY() + box.maxY;
                double x = sample.x - candidate.getX(), z = sample.z - candidate.getZ();
                if (x < box.minX || x > box.maxX || z < box.minZ || z > box.maxZ
                        || top > from.height() + .601 || top < from.height() - maxDrop || (best != null && top <= best.height())) continue;
                // At a tread boundary, sample just inside this surface. A box centered
                // on the seam would also collide with the neighboring, higher tread.
                double px = candidate.getX() + Mth.clamp(x, box.minX + 0.002, box.maxX - 0.002);
                double pz = candidate.getZ() + Mth.clamp(z, box.minZ + 0.002, box.maxZ - 0.002);
                AABB headroom = new AABB(px - 0.001, top + 0.001, pz - 0.001,
                        px + 0.001, top + player.getBbHeight(), pz + 0.001);
                if (world.noCollision(player, headroom)) best = new Surface(launchBase(world, candidate), top);
            }
        }
        return best;
    }

    static OpeningLedge atTakeoff(BlockPos footing, LocalPlayer player, OpeningLedge runwayEnd) {
        Vec3 heading = Entity.calculateViewVector(0, player.getYRot());
        // A foot can overhang the side as well as the front of the launch block.
        // Keep the exposed face found along the runway in that case.
        if (runwayEnd != null && footing.equals(runwayEnd.ledge) && player.level().getBlockState(footing.relative(runwayEnd.outward)).canBeReplaced()) return runwayEnd;
        OpeningLedge actual = along(footing, player, heading);
        if (runwayEnd == null || actual.outward != runwayEnd.outward) return actual;

        // At a seam vanilla reports one supporting block even when both rows
        // support the player. Keep the planned row if the jump is moving into it.
        Direction.Axis cross = actual.outward.getAxis() == Direction.Axis.Z ? Direction.Axis.X : Direction.Axis.Z;
        int offset = runwayEnd.ledge.get(cross) - footing.get(cross);
        if (Math.abs(offset) != 1 || !footing.relative(cross, offset).equals(runwayEnd.ledge)) return actual;
        var world = player.level();
        if (partial(world, player, footing) || partial(world, player, runwayEnd.ledge)
                || !world.getBlockState(runwayEnd.ledge.relative(runwayEnd.outward)).canBeReplaced()) return actual;
        double edge = Math.max(footing.get(cross), runwayEnd.ledge.get(cross));
        AABB feet = player.getBoundingBox();
        if (feet.min(cross) >= edge || feet.max(cross) <= edge) return actual;
        double lateral = player.getDeltaMovement().get(cross);
        return lateral * offset > 0 && heading.get(cross) * offset >= 0 ? runwayEnd : actual;
    }

    private static OpeningLedge along(BlockPos pos, LocalPlayer player, Vec3 heading) {
        double tx = Math.abs(heading.x) < 1e-6 ? Double.POSITIVE_INFINITY
                : (pos.getX() + (heading.x > 0 ? 1 : 0) - player.getX()) / heading.x;
        double tz = Math.abs(heading.z) < 1e-6 ? Double.POSITIVE_INFINITY
                : (pos.getZ() + (heading.z > 0 ? 1 : 0) - player.getZ()) / heading.z;
        Direction xSide = heading.x > 0 ? Direction.EAST : Direction.WEST;
        Direction zSide = heading.z > 0 ? Direction.SOUTH : Direction.NORTH;
        Direction side = tx < tz ? xSide : zSide;
        Direction other = tx < tz ? zSide : xSide;
        // Near a runway corner the ray can cross into the adjacent runway block
        // before it crosses the exposed front face used by the four-block row.
        if (!player.level().getBlockState(pos.relative(side)).canBeReplaced()
                && heading.dot(other.getUnitVec3()) > 0.7
                && player.level().getBlockState(pos.relative(other)).canBeReplaced()) side = other;
        return new OpeningLedge(pos, side);
    }

    boolean canApproach(ClientLevel world, LocalPlayer player, float approachYaw) {
        Vec3 forward = Entity.calculateViewVector(0, approachYaw);
        Vec3 normal = outward.getUnitVec3();
        double along = forward.dot(normal);
        if (along <= 0) return false;
        double toFace = Vec3.atCenterOf(ledge).subtract(player.getEyePosition()).dot(normal) + 0.5;
        // Preview the descending approach from beyond the ledge. The live click
        // repeats the raycast and the item-specific placement check from the real eye.
        for (double run : APPROACH_DISTANCES) {
            Vec3 point = player.getEyePosition().add(forward.scale((toFace + run) / along));
            Vec3 eye = new Vec3(point.x, ledge.getY() + 3.35, point.z);
            if (find(world, player, eye, approachYaw - 180, false) != null) return true;
        }
        return false;
    }

    Angles find(ClientLevel world, LocalPlayer player, Vec3 eye, float backYaw, boolean live) {
        return find(world, player, eye, backYaw, live, 0.5);
    }

    Angles find(ClientLevel world, LocalPlayer player, Vec3 eye, float backYaw, boolean live, double preferredHeight) {
        if (!(player.getMainHandItem().getItem() instanceof BlockItem)) return null;
        var face = new BridgeAim.Face(ledge, outward);
        VoxelShape shape = world.getBlockState(ledge).getShape(world, ledge, CollisionContext.of(player));
        boolean xNormal = outward.getAxis() == Direction.Axis.X;
        Vec3 back = Entity.calculateViewVector(0, backYaw);
        double reach = player.blockInteractionRange();
        Angles best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (AABB box : shape.toAabbs()) {
            double plane = outward.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? box.max(outward.getAxis()) : box.min(outward.getAxis());
            double run = xNormal ? (ledge.getX() + plane - eye.x) / back.x : (ledge.getZ() + plane - eye.z) / back.z;
            if (!(run > 0)) continue;
            double lo = xNormal ? box.minZ : box.minX, hi = xNormal ? box.maxZ : box.maxX;
            double aligned = xNormal ? eye.z + back.z * run - ledge.getZ() : eye.x + back.x * run - ledge.getX();
            for (int i = -1; i < WIDTHS.length; i++) {
                double width = i < 0 ? Mth.clamp(aligned, lo + 0.001, hi - 0.001) : lo + (hi - lo) * WIDTHS[i];
                for (int j = -1; j < HEIGHTS.length; j++) {
                    double fraction = j < 0 ? preferredHeight : HEIGHTS[j];
                    double height = box.minY + (box.maxY - box.minY) * fraction;
                    Vec3 target = new Vec3(ledge.getX() + (xNormal ? plane : width), ledge.getY() + height,
                            ledge.getZ() + (xNormal ? width : plane));
                    Vec3 delta = target.subtract(eye);
                    if (delta.lengthSqr() > reach * reach) continue;
                    float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
                    double score = Math.abs(Mth.wrapDegrees(yaw - backYaw)) + Math.abs(fraction - preferredHeight) * 0.01;
                    if (score >= bestScore) continue;
                    BlockHitResult hit = world.clip(new ClipContext(eye, eye.add(delta.normalize().scale(reach)),
                            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
                    if (!face.matches(hit) || hit.getLocation().distanceToSqr(target) > 1.0e-6
                            || !placeable(player, hit, live)) continue;
                    bestScore = score;
                    best = new Angles(yaw, (float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalDistance())));
                }
            }
        }
        return best;
    }

    boolean placeable(LocalPlayer player, BlockHitResult hit, boolean live) {
        if (!(player.getMainHandItem().getItem() instanceof BlockItem item)) return false;
        var context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, player.getMainHandItem(), hit);
        if (!context.canPlace()) return false;
        context = item.updatePlacementContext(context);
        BlockPos destination = ledge.relative(outward);
        if (context == null || !context.getClickedPos().equals(destination)) return false;
        // At takeoff the player can still overhang the future placement cell.
        // Check that collision from the actual pose before sending the first Use.
        if (!live && player.getBoundingBox().intersects(new AABB(destination))) return true;
        return ((MixinBlockItemAccessor) item).sprintbridge$placementState(context) != null;
    }
}
