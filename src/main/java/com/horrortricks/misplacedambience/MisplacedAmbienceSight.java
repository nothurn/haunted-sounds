package com.horrortricks.misplacedambience;

import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Who can see what. Looks through glass and never loads chunks. */
final class MisplacedAmbienceSight {
   private static final double MAX_DISTANCE = 128.0;
   /** About 84 degrees to each side, wider than any field of view the game offers. */
   private static final double EDGE_OF_VIEW = 0.1;
   private static final double[][] SAMPLES = new double[][]{{0.5, 0.5}, {0.06, 0.06}, {0.94, 0.06}, {0.06, 0.94}, {0.94, 0.94}};

   private MisplacedAmbienceSight() {
   }

   static boolean isSeenByAnyone(ServerLevel level, BlockPos pos, int height) {
      for (ServerPlayer player : level.players()) {
         if (isSeenBy(level, player, pos, height)) {
            return true;
         }
      }
      return false;
   }

   static boolean isSeenBy(ServerLevel level, ServerPlayer player, BlockPos pos, int height) {
      return check(level, player, pos, height, player.getLookAngle());
   }

   /** Whether the player could see it from where they stand if they turned towards it. */
   static boolean isInTheOpen(ServerLevel level, ServerPlayer player, BlockPos pos, int height) {
      return check(level, player, pos, height, null);
   }

   private static boolean check(ServerLevel level, ServerPlayer player, BlockPos pos, int height, @Nullable Vec3 look) {
      Vec3 eye = player.getEyePosition();
      if (player.level() != level || eye.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_DISTANCE * MAX_DISTANCE) {
         return false;
      }
      int eyeX = Mth.floor(eye.x);
      int eyeZ = Mth.floor(eye.z);
      if (!level.hasChunksAt(Math.min(eyeX, pos.getX()), Math.min(eyeZ, pos.getZ()), Math.max(eyeX, pos.getX()), Math.max(eyeZ, pos.getZ()))) {
         return false;
      }
      for (int dy = 0; dy < height; dy++) {
         for (double[] sample : SAMPLES) {
            Vec3 point = new Vec3(pos.getX() + sample[0], pos.getY() + dy + 0.5, pos.getZ() + sample[1]);
            Vec3 direction = point.subtract(eye);
            if (look != null && direction.lengthSqr() > 1.0 && direction.normalize().dot(look) < EDGE_OF_VIEW) {
               continue;
            }
            BlockHitResult hit = level.clip(new ClipContext(eye, point, Block.VISUAL, Fluid.NONE, CollisionContext.empty()));
            if (hit.getType() == Type.MISS || isPartOf(hit.getBlockPos(), pos, height)) {
               return true;
            }
         }
      }
      return false;
   }

   private static boolean isPartOf(BlockPos hit, BlockPos pos, int height) {
      return hit.getX() == pos.getX() && hit.getZ() == pos.getZ() && hit.getY() >= pos.getY() && hit.getY() < pos.getY() + height;
   }

   static boolean isEnemyNear(ServerLevel level, BlockPos pos, double radius) {
      AABB area = new AABB(pos).inflate(radius, radius * 0.5, radius);
      return !level.getEntitiesOfClass(Entity.class, area, entity -> entity instanceof Enemy && entity.isAlive()).isEmpty();
   }
}
