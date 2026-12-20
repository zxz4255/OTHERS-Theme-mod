package dev.sprintbridge.client;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** A straight row of side-face placements. Each click is checked against the real crosshair. */
final class FlatBridge {
    private final BridgeAim aim;

    FlatBridge(BridgeAim aim) { this.aim = aim; }

    BlockPos block(int index) { return aim.ledge().relative(aim.outward(), index); }

    static boolean canReachFive(LocalPlayer player, OpeningLedge ledge) {
        return fiveAdvance(player, ledge, false) >= 4.85;
    }

    static int fiveEntryDelay(LocalPlayer player, OpeningLedge ledge) {
        double clearance = fiveAdvance(player, ledge, true) - 4.5;
        return Math.clamp((int)Math.ceil((.10 - clearance) / .04), 0, 3);
    }

    private static double fiveAdvance(LocalPlayer player, OpeningLedge ledge, boolean beforeLanding) {
        Vec3 outward = ledge.outward().getUnitVec3();
        Vec3 facing = Entity.calculateViewVector(0, player.getYRot());
        Vec3 start = player.position().subtract(Vec3.atCenterOf(ledge.ledge()));
        double alignment = facing.dot(outward);
        if (alignment < 0.94 || player.getDeltaMovement().dot(outward) <= 0) return 0;

        // Predict the powered sprint jump from the actual launch position. The first
        // move uses ground friction, then the remaining moves use air acceleration.
        Vec3 move = player.getDeltaMovement().add(facing.scale(0.2 + 0.1274));
        Vec3 travel = start.add(move);
        Vec3 velocity = move.scale(0.546);
        double feet = player.getY() + 0.42;
        double rise = (0.42 - 0.08) * 0.98;
        double floor = ledge.ledge().getY() + 1;
        for (int tick = 2; tick <= 20; tick++) {
            move = velocity.add(outward.scale(tick <= 3 ? 0.02548 : 0.0196));
            feet += rise;
            if (beforeLanding && rise <= 0 && feet <= floor) break;
            travel = travel.add(move);
            if (rise <= 0 && feet <= floor) break;
            velocity = move.scale(0.91);
            rise = (rise - 0.08) * 0.98;
        }
        // Block five starts 4.5 blocks from the launch block's center. Allow some
        // room on its top for the final face contact and the first-grounded jump.
        double lateral = ledge.outward().getStepX() == 0 ? travel.x : travel.z;
        return Math.abs(lateral) <= 0.55 ? travel.dot(outward) : 0;
    }

    static int ticksToFloor(LocalPlayer player, int floorY) {
        double y = player.getY(), v = player.getDeltaMovement().y;
        for (int tick = 1; tick <= 20; tick++) {
            y += v;
            if (v < 0 && y <= floorY) return tick;
            v = (v - 0.08) * 0.98;
        }
        return 21;
    }

    // Choose a vanilla sprint diagonal during the early ascent of a chained flat.
    // A small reduction here avoids releasing S close to touchdown, after most of
    // the opportunity to recover that speed has passed.
    int sprintStrafe(LocalPlayer player, double target) {
        if (!(target >= .465) || !player.isSprinting()) return 0;
        int ticks = ticksToFloor(player, block(4).getY() + 1);
        if (ticks < 8 || ticks > 11) return 0;
        Vec3 along = aim.outward().getUnitVec3(), across = new Vec3(-along.z, 0, along.x);
        Vec3 position = player.position().subtract(Vec3.atCenterOf(block(4)));
        double carry = (1 - Math.pow(.91, ticks)) / .09;
        Vec3 projected = position.add(player.getDeltaMovement().scale(carry));
        double edge = projected.dot(along) - .5;
        double lane = projected.dot(across);
        double travel = 0;
        for (int remaining = 1; remaining <= ticks; remaining++) {
            travel = 1 + .91 * travel;
            double input = remaining > 6 || remaining == 1 ? .02548 : .0196;
            edge += input * travel;
        }
        if (edge <= target + .012) return 0;
        Vec3 straight = Entity.calculateViewVector(0, player.getYRot());
        int best = 0;
        double bestCost = Math.abs(edge - target) + .12 * Math.abs(lane);
        for (int side = -1; side <= 1; side += 2) {
            Vec3 delta = Entity.calculateViewVector(0, player.getYRot() + side * 45).subtract(straight).scale(.02548 * carry);
            double nextLane = lane + delta.dot(across);
            if (Math.abs(nextLane) > Math.max(.19, Math.abs(lane) - .025)) continue;
            double cost = Math.abs(edge + delta.dot(along) - target) + .12 * Math.abs(nextLane);
            if (cost + .004 < bestCost) {
                bestCost = cost;
                best = side;
            }
        }
        return best;
    }

    private static double landingCost(double atTouchdown, double beforeTouchdown, double target, double limit) {
        return Math.abs(atTouchdown - target) + 16 * Math.max(0, beforeTouchdown - limit);
    }

    boolean wouldOvershoot(LocalPlayer player, int ticks, double target, boolean consecutive) {
        Vec3 position = player.getEyePosition(), velocity = player.getDeltaMovement();
        Vec3 beforeLanding = position;
        for (int t = ticks; t > 0; t--) {
            if (t == 1) beforeLanding = position;
            // At the start of the placement turn W gives way to strafe/back.
            // Forecast the shorter sprint window before deciding to release W.
            boolean sprint = Double.isFinite(target) ? t > 7 : t > 4 || t == 1;
            double acceleration = sprint ? .02548 : .0196;
            Vec3 step = velocity.subtract(aim.back().scale(acceleration));
            position = position.add(step);
            velocity = step.scale(0.91);
        }
        Vec3 front = Vec3.atCenterOf(block(4)).add(aim.outward().getUnitVec3().scale(0.5));
        // Let the feet approach the edge, keeping a strip of the footprint on the block.
        double safeOverhang = player.getBbWidth() / 2.0 - .07;
        double powered = position.subtract(front).dot(aim.outward().getUnitVec3());
        if (!Double.isFinite(target)) return powered > safeOverhang;
        // Even the highest target requires positive footing before the last horizontal move.
        double margin = .013 - Math.min(.007, Math.max(0, target - .545));
        double overlapLimit = player.getBbWidth() * .5 - margin;
        if (consecutive) {
            double preceding = beforeLanding.subtract(front).dot(aim.outward().getUnitVec3());
            // Preserve late acceleration inside the landing tolerance. An unnecessary
            // release here costs speed on the rebound, when there is no time to regain it.
            if (target >= .465 && ticks <= 4 && powered <= target + .018
                    && preceding <= overlapLimit - .008) return false;
            double best = landingCost(powered, preceding, target, overlapLimit);
            boolean releaseNow = false;
            // On the touchdown move the support check has already happened. A release
            // then costs takeoff speed on the following flat without improving support.
            for (int remaining = 2; remaining <= ticks; remaining++) {
                // Compare a coast now to a smaller one later; early release also drops sprint.
                double input = remaining > 7 ? .02548 : .0196;
                double loss = input * (1 - Math.pow(.91, remaining)) / .09;
                double previousLoss = remaining == 1 ? 0 : (loss - input) / .91;
                double cost = landingCost(powered - loss, preceding - previousLoss, target, overlapLimit)
                        + (remaining > 7 ? .025 : .001) + (remaining == 2 ? .014 : 0);
                if (cost < best) {
                    best = cost;
                    releaseNow = remaining == ticks;
                }
            }
            return releaseNow;
        }
        if (beforeLanding.subtract(front).dot(aim.outward().getUnitVec3()) > overlapLimit) return true;
        // Withholding one air input affects every remaining move. Coast only
        // when it brings the expected landing closer to the selected coordinate.
        double coastDistance = .02548 * (1 - Math.pow(.91, ticks)) / (1 - .91);
        return powered - target > .5 * coastDistance;
    }

}
