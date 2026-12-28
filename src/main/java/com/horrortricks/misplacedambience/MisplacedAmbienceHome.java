package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.PlayerMemory;
import com.horrortricks.misplacedambience.MisplacedAmbienceHouse.Station;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Somebody walks around in the player's own closed house and uses what stands there. Only that player hears it. */
final class MisplacedAmbienceHome {
   private static final double ANCHOR_RADIUS = 40.0;
   private static final double AT_HOME_RADIUS = 6.0;
   private static final int AWAY_FOR = 1200;
   private static final double CLOSEST_DOOR = 3.0;
   private static final double FARTHEST_DOOR = 14.0;
   private static final double GIVE_UP_DISTANCE = 32.0;
   private static final int VISITS = 4;
   private static final int STEP_TICKS = 8;
   private static final int TAIL = 40;

   private MisplacedAmbienceHome() {
   }

   /** Coming home only means something if one was away. */
   static void noticePlayerAtHome(ServerPlayer player, PlayerMemory memory) {
      BlockPos anchor = findAnchor(player);
      if (memory.lastAtHome < 0L || anchor != null && player.position().closerThan(anchor.getCenter(), AT_HOME_RADIUS)) {
         memory.lastAtHome = memory.played;
      }
   }

   /** The bed (or respawn anchor) if there is one, otherwise the spawn point of the world. */
   @Nullable
   static BlockPos findAnchor(ServerPlayer player) {
      if (player.getRespawnPosition() != null) {
         return player.getRespawnDimension() == player.level().dimension() ? player.getRespawnPosition() : null;
      }
      return player.level().dimension() == Level.OVERWORLD ? player.serverLevel().getSharedSpawnPos() : null;
   }

   @Nullable
   static Visit start(ServerLevel level, ServerPlayer player, PlayerMemory memory, boolean forced) {
      if (!forced && memory.played - memory.lastAtHome < AWAY_FOR) {
         return null;
      }
      BlockPos anchor = findAnchor(player);
      if (anchor == null || !player.position().closerThan(anchor.getCenter(), ANCHOR_RADIUS)) {
         return null;
      }
      MisplacedAmbienceHouse house = MisplacedAmbienceHouse.find(level, anchor);
      if (house == null
         || house.contains(player.blockPosition())
         || !MisplacedAmbienceHouse.isOutside(level, player.blockPosition())
         || isAnyoneInside(level, house, anchor)) {
         return null;
      }
      BlockPos door = nearestDoor(house, player);
      double distance = Math.sqrt(player.distanceToSqr(door.getCenter()));
      if (distance > FARTHEST_DOOR || !forced && distance < CLOSEST_DOOR) {
         return null;
      }
      List<Cue> cues = write(level, player, house, door, player.getRandom());
      return cues.isEmpty() ? null : new Visit(level.dimension(), house, door, cues);
   }

   private static BlockPos nearestDoor(MisplacedAmbienceHouse house, ServerPlayer player) {
      BlockPos nearest = house.outerDoors().get(0);
      for (BlockPos door : house.outerDoors()) {
         if (player.distanceToSqr(door.getCenter()) < player.distanceToSqr(nearest.getCenter())) {
            nearest = door;
         }
      }
      return nearest;
   }

   private static boolean isAnyoneInside(ServerLevel level, MisplacedAmbienceHouse house, BlockPos anchor) {
      return !level.getEntitiesOfClass(
         LivingEntity.class,
         new AABB(anchor).inflate(24.0),
         entity -> (entity instanceof Player || entity instanceof AbstractVillager || entity instanceof Enemy) && house.contains(entity.blockPosition())
      ).isEmpty();
   }

   /**
    * Writes down the whole visit: walk to a chest or furnace, use it, walk to the next one. At the end the steps come to
    * the door where the player is, and stop there.
    */
   private static List<Cue> write(ServerLevel level, ServerPlayer player, MisplacedAmbienceHouse house, BlockPos door, RandomSource random) {
      List<Station> stations = new ArrayList<>(house.stations());
      // A chest that can be seen through a window would have to move.
      stations.removeIf(station -> MisplacedAmbienceSight.isInTheOpen(level, player, station.pos(), 1));
      if (stations.isEmpty()) {
         return List.of();
      }
      Util.shuffle(stations, random);
      List<BlockPos> floor = house.floor();
      List<Cue> cues = new ArrayList<>();
      BlockPos at = floor.get(random.nextInt(floor.size()));
      int time = 0;
      for (int visit = 0; visit < VISITS; visit++) {
         Station station = stations.get(visit % stations.size());
         if (visit > 0 && stations.size() == 1) {
            // Only one thing to use, so walk somewhere else in between.
            BlockPos detour = floor.get(random.nextInt(floor.size()));
            List<BlockPos> path = house.walk(at, detour::equals);
            if (!path.isEmpty()) {
               time = addSteps(level, path, cues, time, random) + 15 + random.nextInt(20);
               at = detour;
            }
         }
         // No way there means another floor without stairs. Then the visit simply goes on over there.
         time = addSteps(level, house.walk(at, station.stand()::equals), cues, time, random);
         at = station.stand();
         time += 10 + random.nextInt(8);
         time = addUse(station, cues, time, random);
         time += 25 + random.nextInt(30);
      }
      addSteps(level, house.walk(at, pos -> pos.distManhattan(door) == 1), cues, time, random);
      return cues;
   }

   private static int addSteps(ServerLevel level, List<BlockPos> path, List<Cue> cues, int time, RandomSource random) {
      for (int i = 1; i < path.size(); i++) {
         BlockPos cell = path.get(i);
         BlockState cover = level.getBlockState(cell);
         boolean carpet = cover.is(BlockTags.INSIDE_STEP_SOUND_BLOCKS) || cover.is(BlockTags.COMBINATION_STEP_SOUND_BLOCKS);
         BlockPos ground = carpet ? cell : cell.below();
         SoundEvent sound = level.getBlockState(ground).getSoundType(level, ground, null).getStepSound();
         cues.add(new Cue(time, cell, sound, 0.5F, 0.95F + random.nextFloat() * 0.1F, false));
         time += STEP_TICKS + random.nextInt(2);
      }
      return time;
   }

   private static int addUse(Station station, List<Cue> cues, int time, RandomSource random) {
      float pitch = 0.9F + random.nextFloat() * 0.1F;
      if (station.kind().closing != null) {
         cues.add(new Cue(time, station.pos(), station.kind().sound, 0.8F, pitch, true));
         time += 30 + random.nextInt(35);
         cues.add(new Cue(time, station.pos(), station.kind().closing, 0.8F, pitch, true));
         return time;
      }
      for (int i = 0; i < 3; i++) {
         cues.add(new Cue(time, station.pos(), station.kind().sound, 1.0F, pitch, true));
         time += 18 + random.nextInt(14);
      }
      return time;
   }

   /** One sound of the visit. {@code thing} is true for a chest or furnace and false for a step. */
   record Cue(int time, BlockPos pos, SoundEvent sound, float volume, float pitch, boolean thing) {
   }

   static final class Visit implements MisplacedAmbienceMoments.Performance {
      final ResourceKey<Level> dimension;
      final MisplacedAmbienceHouse house;
      final BlockPos door;
      final List<Cue> cues;
      private final Map<SoundEvent, Integer> playedAt = new LinkedHashMap<>();
      private int ticks;
      private int next;

      Visit(ResourceKey<Level> dimension, MisplacedAmbienceHouse house, BlockPos door, List<Cue> cues) {
         this.dimension = dimension;
         this.house = house;
         this.door = door;
         this.cues = cues;
      }

      @Override
      public boolean tick(ServerPlayer player) {
         ServerLevel level = player.serverLevel();
         if (level.dimension() != this.dimension
            || !this.house.isShut(level)
            || this.house.contains(player.blockPosition())
            || !player.position().closerThan(this.door.getCenter(), GIVE_UP_DISTANCE)) {
            this.stop(player);
            return false;
         }
         while (this.next < this.cues.size() && this.cues.get(this.next).time <= this.ticks) {
            this.play(level, player, this.cues.get(this.next++));
         }
         this.ticks++;
         return this.next < this.cues.size();
      }

      private void play(ServerLevel level, ServerPlayer player, Cue cue) {
         if (cue.thing && MisplacedAmbienceSight.isInTheOpen(level, player, cue.pos, 1)) {
            return;
         }
         MisplacedAmbienceEvents.Loudness loudness = MisplacedAmbienceEvents.muffle(
            level, player, cue.pos, cue.volume * MisplacedAmbienceConfig.VOLUME.get().floatValue(), cue.pitch
         );
         player.connection.send(new ClientboundSoundPacket(
            BuiltInRegistries.SOUND_EVENT.wrapAsHolder(cue.sound),
            MisplacedAmbienceEvents.SOURCE,
            cue.pos.getX() + 0.5,
            cue.pos.getY() + 0.5,
            cue.pos.getZ() + 0.5,
            loudness.volume(),
            loudness.pitch(),
            player.getRandom().nextLong()
         ));
         this.playedAt.put(cue.sound, this.ticks);
      }

      /** Silent at once, not even the last sound rings out. */
      @Override
      public void stop(ServerPlayer player) {
         this.playedAt.forEach((sound, time) -> {
            if (this.ticks - time <= TAIL) {
               player.connection.send(new ClientboundStopSoundPacket(sound.getLocation(), MisplacedAmbienceEvents.SOURCE));
            }
         });
      }
   }
}
