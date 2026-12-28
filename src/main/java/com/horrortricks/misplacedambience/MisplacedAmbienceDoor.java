package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.OpenDoor;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/** A closed wooden door opens while nobody looks, and closes again once somebody has seen it and turned away. */
@EventBusSubscriber(modid = "misplacedambience")
final class MisplacedAmbienceDoor {
   static final int CHECK_INTERVAL = 5;
   static final int LONGEST_OPEN = 2400;
   static final int NOTICED_AFTER = 10;
   static final int CLOSE_AFTER_UNSEEN = 20;
   private static final int RADIUS = 14;
   private static final int VERTICAL_RADIUS = 5;
   private static final double CLOSEST = 3.0;
   private static final double ENEMY_RADIUS = 24.0;
   private static final double ENEMY_RADIUS_WHILE_OPEN = 14.0;
   private static final double ANIMAL_RADIUS = 6.0;

   private MisplacedAmbienceDoor() {
   }

   /** Opens one suitable door near the player. Returns its lower half, or null if there is none. */
   @Nullable
   static BlockPos open(ServerLevel level, ServerPlayer player) {
      if (MisplacedAmbienceSight.isEnemyNear(level, player.blockPosition(), ENEMY_RADIUS)) {
         return null;
      }
      List<BlockPos> doors = findClosedDoors(level, player);
      Util.shuffle(doors, player.getRandom());
      for (BlockPos pos : doors) {
         if (canOpen(level, pos) && isAllowed(level, player, pos)) {
            BlockState state = level.getBlockState(pos);
            level.setBlock(pos, state.setValue(DoorBlock.OPEN, true), 10);
            playDoorSound(level, player, pos, ((DoorBlock) state.getBlock()).type().doorOpen());
            remember(level, pos);
            return pos;
         }
      }
      return null;
   }

   private static List<BlockPos> findClosedDoors(ServerLevel level, ServerPlayer player) {
      List<BlockPos> doors = new ArrayList<>();
      BlockPos center = player.blockPosition();
      MutableBlockPos cursor = new MutableBlockPos();
      for (int dx = -RADIUS; dx <= RADIUS; dx++) {
         for (int dz = -RADIUS; dz <= RADIUS; dz++) {
            for (int dy = -VERTICAL_RADIUS; dy <= VERTICAL_RADIUS; dy++) {
               cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
               if (level.isInWorldBounds(cursor)
                  && level.isLoaded(cursor)
                  && isWoodenDoor(level.getBlockState(cursor), false)
                  && player.distanceToSqr(cursor.getCenter()) >= CLOSEST * CLOSEST) {
                  doors.add(cursor.immutable());
               }
            }
         }
      }
      return doors;
   }

   /** The lower half of a wooden door that is not held by redstone. */
   private static boolean isWoodenDoor(BlockState state, boolean open) {
      return state.getBlock() instanceof DoorBlock door
         && state.is(BlockTags.WOODEN_DOORS)
         && door.type().canOpenByHand()
         && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
         && state.getValue(DoorBlock.OPEN) == open
         && !state.getValue(DoorBlock.POWERED);
   }

   private static boolean canOpen(ServerLevel level, BlockPos pos) {
      BlockState upper = level.getBlockState(pos.above());
      return upper.is(level.getBlockState(pos).getBlock())
         && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
         && !hasRedstone(level, pos)
         && !MisplacedAmbienceSight.isSeenByAnyone(level, pos, 2)
         && !MisplacedAmbienceSight.isEnemyNear(level, pos, ENEMY_RADIUS)
         && !isAnimalNear(level, pos);
   }

   /** Also true for a button or pressure plate that is off right now, the door belongs to it. */
   private static boolean hasRedstone(ServerLevel level, BlockPos pos) {
      for (BlockPos near : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 2, 1))) {
         if (!level.isLoaded(near) || level.getBlockState(near).isSignalSource()) {
            return true;
         }
      }
      return level.hasNeighborSignal(pos) || level.hasNeighborSignal(pos.above());
   }

   /** Animals behind a door could get out. Tamed ones stay with their owner. */
   private static boolean isAnimalNear(ServerLevel level, BlockPos pos) {
      return !level.getEntitiesOfClass(
         Animal.class,
         new AABB(pos).inflate(ANIMAL_RADIUS),
         animal -> !(animal instanceof TamableAnimal tamable && tamable.isTame())
      ).isEmpty();
   }

   /** Spawn protection and claims: only where this player may change blocks themselves. */
   private static boolean isAllowed(ServerLevel level, ServerPlayer player, BlockPos pos) {
      return level.mayInteract(player, pos)
         && player.mayBuild()
         && !EventHooks.onBlockPlace(player, BlockSnapshot.create(level.dimension(), level, pos), Direction.UP);
   }

   private static void remember(ServerLevel level, BlockPos pos) {
      MisplacedAmbienceData data = MisplacedAmbienceData.get(level.getServer());
      data.openDoors().add(new OpenDoor(level.dimension(), pos));
      data.setDirty();
      // Written at once, so that the door is closed again even after a crash.
      level.getServer().overworld().getDataStorage().save();
   }

   /** Runs even when the mod is switched off, a door that was opened has to be closed. */
   static void tick(MinecraftServer server) {
      if (server.getTickCount() % CHECK_INTERVAL != 0) {
         return;
      }
      MisplacedAmbienceData data = MisplacedAmbienceData.get(server);
      if (data.openDoors().removeIf(door -> isDone(server, door))) {
         data.setDirty();
      }
   }

   private static boolean isDone(MinecraftServer server, OpenDoor door) {
      ServerLevel level = server.getLevel(door.dimension);
      if (level == null) {
         return true;
      }
      // The neighbours too, otherwise closing it would load them.
      if (!level.hasChunksAt(door.pos.offset(-1, 0, -1), door.pos.offset(1, 0, 1))) {
         return false;
      }
      BlockState state = level.getBlockState(door.pos);
      if (!isWoodenDoor(state, true)) {
         return true; // somebody closed or removed it
      }
      door.age += CHECK_INTERVAL;
      if (MisplacedAmbienceSight.isEnemyNear(level, door.pos, ENEMY_RADIUS_WHILE_OPEN)) {
         shut(level, door.pos, state);
         playDoorSound(level, null, door.pos, ((DoorBlock) state.getBlock()).type().doorClose());
         return true;
      }
      if (MisplacedAmbienceSight.isSeenByAnyone(level, door.pos, 2)) {
         door.seenFor += CHECK_INTERVAL;
         door.unseenFor = 0;
         door.noticed |= door.seenFor >= NOTICED_AFTER;
         return false;
      }
      door.unseenFor += CHECK_INTERVAL;
      if ((door.noticed && door.unseenFor >= CLOSE_AFTER_UNSEEN || door.age >= LONGEST_OPEN) && !isBlocked(level, door.pos)) {
         shut(level, door.pos, state);
         return true;
      }
      return false;
   }

   private static boolean isBlocked(ServerLevel level, BlockPos pos) {
      AABB doorway = new AABB(pos).expandTowards(0.0, 1.0, 0.0);
      return !level.getEntitiesOfClass(LivingEntity.class, doorway).isEmpty();
   }

   private static void shut(ServerLevel level, BlockPos pos, BlockState state) {
      level.setBlock(pos, state.setValue(DoorBlock.OPEN, false), 10);
   }

   private static void playDoorSound(ServerLevel level, @Nullable ServerPlayer player, BlockPos pos, SoundEvent sound) {
      MisplacedAmbienceEvents.Loudness loudness = MisplacedAmbienceEvents.loudness(level, player, level.getRandom(), pos);
      level.playSound(
         null, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, sound, MisplacedAmbienceEvents.SOURCE, loudness.volume(), loudness.pitch()
      );
   }

   /** Fired right before the chunk is saved, so the closed door is what ends up on disk. */
   @SubscribeEvent
   public static void onChunkUnload(ChunkEvent.Unload event) {
      if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) {
         return;
      }
      MisplacedAmbienceData data = MisplacedAmbienceData.get(level.getServer());
      Iterator<OpenDoor> doors = data.openDoors().iterator();
      while (doors.hasNext()) {
         OpenDoor door = doors.next();
         if (door.dimension == level.dimension() && chunk.getPos().equals(new ChunkPos(door.pos))) {
            closeInChunk(chunk, door.pos);
            doors.remove();
            data.setDirty();
         }
      }
   }

   private static void closeInChunk(LevelChunk chunk, BlockPos pos) {
      BlockState lower = chunk.getBlockState(pos);
      if (!isWoodenDoor(lower, true)) {
         return;
      }
      chunk.setBlockState(pos, lower.setValue(DoorBlock.OPEN, false), false);
      BlockState upper = chunk.getBlockState(pos.above());
      if (upper.is(lower.getBlock())) {
         chunk.setBlockState(pos.above(), upper.setValue(DoorBlock.OPEN, false), false);
      }
   }

   @SubscribeEvent
   public static void onServerStopping(ServerStoppingEvent event) {
      closeAll(event.getServer());
   }

   /** Doors in chunks that are not loaded stay in the list and are closed when somebody comes back. */
   static void closeAll(MinecraftServer server) {
      MisplacedAmbienceData data = MisplacedAmbienceData.get(server);
      boolean changed = data.openDoors().removeIf(door -> {
         ServerLevel level = server.getLevel(door.dimension);
         if (level == null || !level.isLoaded(door.pos)) {
            return level == null;
         }
         closeInChunk(level.getChunkAt(door.pos), door.pos);
         return true;
      });
      if (changed) {
         data.setDirty();
      }
   }
}
