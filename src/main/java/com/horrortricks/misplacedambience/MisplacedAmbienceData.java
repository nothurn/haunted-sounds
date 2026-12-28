package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceEcho.Take;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

/** What the mod remembers in the world save: the timers and sounds of each player, and doors that still have to be closed. */
final class MisplacedAmbienceData extends SavedData {
   private static final String NAME = "misplacedambience";
   private static final Factory<MisplacedAmbienceData> FACTORY = new Factory<>(MisplacedAmbienceData::new, MisplacedAmbienceData::load);

   private final Map<UUID, PlayerMemory> players = new HashMap<>();
   private final List<OpenDoor> openDoors = new ArrayList<>();

   static MisplacedAmbienceData get(MinecraftServer server) {
      return server.overworld().getDataStorage().computeIfAbsent(FACTORY, NAME);
   }

   PlayerMemory player(UUID id) {
      return this.players.computeIfAbsent(id, unused -> new PlayerMemory());
   }

   List<OpenDoor> openDoors() {
      return this.openDoors;
   }

   void forgetOldTakes(long gameTime) {
      for (PlayerMemory memory : this.players.values()) {
         memory.takes.removeIf(take -> gameTime - take.time() > MisplacedAmbienceEcho.MAX_AGE);
      }
   }

   static MisplacedAmbienceData load(CompoundTag tag, HolderLookup.Provider registries) {
      MisplacedAmbienceData data = new MisplacedAmbienceData();
      for (Tag entry : tag.getList("players", Tag.TAG_COMPOUND)) {
         CompoundTag playerTag = (CompoundTag) entry;
         if (playerTag.hasUUID("id")) {
            data.players.put(playerTag.getUUID("id"), PlayerMemory.load(playerTag));
         }
      }
      for (Tag entry : tag.getList("openDoors", Tag.TAG_COMPOUND)) {
         CompoundTag doorTag = (CompoundTag) entry;
         ResourceLocation dimension = ResourceLocation.tryParse(doorTag.getString("dimension"));
         if (dimension != null) {
            NbtUtils.readBlockPos(doorTag, "pos").ifPresent(pos -> {
               OpenDoor door = new OpenDoor(ResourceKey.create(Registries.DIMENSION, dimension), pos);
               door.noticed = true; // the moment is over, it only has to be closed
               data.openDoors.add(door);
            });
         }
      }
      return data;
   }

   @Override
   public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
      ListTag playerList = new ListTag();
      this.players.forEach((id, memory) -> {
         CompoundTag playerTag = memory.save();
         playerTag.putUUID("id", id);
         playerList.add(playerTag);
      });
      tag.put("players", playerList);

      ListTag doorList = new ListTag();
      for (OpenDoor door : this.openDoors) {
         CompoundTag doorTag = new CompoundTag();
         doorTag.putString("dimension", door.dimension.location().toString());
         doorTag.put("pos", NbtUtils.writeBlockPos(door.pos));
         doorList.add(doorTag);
      }
      tag.put("openDoors", doorList);
      return tag;
   }

   /** A door this mod has opened. {@code pos} is its lower half. */
   static final class OpenDoor {
      final ResourceKey<Level> dimension;
      final BlockPos pos;
      int age;
      int seenFor;
      int unseenFor;
      boolean noticed;

      OpenDoor(ResourceKey<Level> dimension, BlockPos pos) {
         this.dimension = dimension;
         this.pos = pos;
      }
   }

   /** All times are ticks this player has spent in the world, so nothing piles up while they are away. */
   static final class PlayerMemory {
      final Map<MisplacedAmbienceMoment, Long> due = new EnumMap<>(MisplacedAmbienceMoment.class);
      final Deque<Take> takes = new ArrayDeque<>();
      long played;
      long restUntil;
      // not saved
      final Map<MisplacedAmbienceMoment, Long> retryAt = new EnumMap<>(MisplacedAmbienceMoment.class);
      long lastAtHome = -1L;

      private CompoundTag save() {
         CompoundTag tag = new CompoundTag();
         tag.putLong("played", this.played);
         tag.putLong("restUntil", this.restUntil);
         CompoundTag dueTag = new CompoundTag();
         this.due.forEach((moment, time) -> dueTag.putLong(moment.configKey(), time));
         tag.put("due", dueTag);
         ListTag takeList = new ListTag();
         for (Take take : this.takes) {
            takeList.add(take.save());
         }
         tag.put("takes", takeList);
         return tag;
      }

      private static PlayerMemory load(CompoundTag tag) {
         PlayerMemory memory = new PlayerMemory();
         memory.played = tag.getLong("played");
         memory.restUntil = tag.getLong("restUntil");
         CompoundTag dueTag = tag.getCompound("due");
         for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
            if (dueTag.contains(moment.configKey(), Tag.TAG_LONG)) {
               memory.due.put(moment, dueTag.getLong(moment.configKey()));
            }
         }
         for (Tag takeTag : tag.getList("takes", Tag.TAG_COMPOUND)) {
            Take take = Take.load((CompoundTag) takeTag);
            if (take != null) {
               memory.takes.add(take);
            }
         }
         return memory;
      }
   }
}
