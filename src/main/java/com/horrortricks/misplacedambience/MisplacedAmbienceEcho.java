package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.PlayerMemory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock;
import net.neoforged.neoforge.event.level.BlockEvent.BreakEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Listens to the sounds a player makes, keeps a few short takes of them with place and timing, and plays one back later
 * when the player is far away from there and in the dark. Only that player hears it.
 */
@EventBusSubscriber(modid = "misplacedambience")
final class MisplacedAmbienceEcho {
   static final int LONGEST_PAUSE = 50;
   static final int LONGEST_TAKE = 160;
   static final int FEWEST_NOTES = 4;
   private static final int MOST_NOTES = 40;
   static final int MOST_TAKES = 12;
   static final int TAKE_SPACING = 600;
   static final int MIN_AGE = 2400;
   static final int MAX_AGE = 18000;
   static final double MIN_DISTANCE = 28.0;
   static final double MAX_DISTANCE = 160.0;
   private static final int MAX_LIGHT = 7;
   private static final double REACH = 2.5;
   private static final float PITCH = 0.85F;
   private static final Map<UUID, Recorder> RECORDERS = new HashMap<>();

   private MisplacedAmbienceEcho() {
   }

   // Listening

   @SubscribeEvent(priority = EventPriority.LOWEST)
   public static void onSoundAtPosition(PlayLevelSoundEvent.AtPosition event) {
      if (!(event.getLevel() instanceof ServerLevel level) || event.getSound() == null || !isListening()) {
         return;
      }
      SoundSource source = event.getSource();
      if (source != SoundSource.PLAYERS && source != SoundSource.BLOCKS) {
         return;
      }
      for (ServerPlayer player : level.players()) {
         if (source == SoundSource.PLAYERS ? isOwnBody(player, event.getPosition()) : isOwnBlock(player, event.getPosition())) {
            hear(player, event.getSound(), event.getPosition(), event.getNewVolume(), event.getNewPitch());
            return;
         }
      }
   }

   @SubscribeEvent(priority = EventPriority.LOWEST)
   public static void onSoundAtEntity(PlayLevelSoundEvent.AtEntity event) {
      if (event.getEntity() instanceof ServerPlayer player && event.getSound() != null && isListeningTo(player)) {
         hear(player, event.getSound(), player.position(), event.getNewVolume(), event.getNewPitch());
      }
   }

   /** The game sends breaking a block as a particle effect with a sound, not as a sound of its own. */
   @SubscribeEvent(priority = EventPriority.LOWEST)
   public static void onBreak(BreakEvent event) {
      if (event.getPlayer() instanceof ServerPlayer player && isListeningTo(player)) {
         SoundType type = event.getState().getSoundType(player.level(), event.getPos(), player);
         Holder<SoundEvent> sound = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(type.getBreakSound());
         hear(player, sound, Vec3.atCenterOf(event.getPos()), (type.getVolume() + 1.0F) / 2.0F, type.getPitch() * 0.8F);
      }
   }

   @SubscribeEvent(priority = EventPriority.LOWEST)
   public static void onClick(RightClickBlock event) {
      if (event.getEntity() instanceof ServerPlayer player && isListeningTo(player)) {
         Recorder recorder = recorder(player);
         recorder.clicked = event.getPos();
         recorder.clickedAt = now(player);
      }
   }

   @SubscribeEvent
   public static void onContainerOpen(PlayerContainerEvent.Open event) {
      if (event.getEntity() instanceof ServerPlayer player && isListeningTo(player)) {
         Recorder recorder = recorder(player);
         recorder.container = isFreshClick(recorder, now(player)) ? recorder.clicked : null;
      }
   }

   @SubscribeEvent
   public static void onContainerClose(PlayerContainerEvent.Close event) {
      Recorder recorder = RECORDERS.get(event.getEntity().getUUID());
      if (recorder != null && event.getEntity() instanceof ServerPlayer) {
         recorder.container = null; // the lid has already made its sound
      }
   }

   @SubscribeEvent
   public static void onPlayerLoggedOut(PlayerLoggedOutEvent event) {
      if (event.getEntity() instanceof ServerPlayer player) {
         Recorder recorder = RECORDERS.remove(player.getUUID());
         if (recorder != null) {
            finish(player, recorder);
         }
      }
   }

   @SubscribeEvent
   public static void onServerStopped(ServerStoppedEvent event) {
      RECORDERS.clear();
   }

   private static boolean isListening() {
      return MisplacedAmbienceConfig.ENABLED.get() && MisplacedAmbienceConfig.MOMENT_ENABLED.get(MisplacedAmbienceMoment.ECHO).get();
   }

   /** Stand-ins used by machines and other mods can have the name and id of a real player, but he did not do it. */
   private static boolean isListeningTo(ServerPlayer player) {
      return isListening() && !player.isFakePlayer();
   }

   private static boolean isOwnBody(ServerPlayer player, Vec3 pos) {
      return !player.isSpectator() && player.distanceToSqr(pos) < 0.25;
   }

   private static boolean isOwnBlock(ServerPlayer player, Vec3 pos) {
      Recorder recorder = RECORDERS.get(player.getUUID());
      if (recorder == null) {
         return false;
      }
      return isFreshClick(recorder, now(player)) && recorder.clicked.getCenter().closerThan(pos, REACH)
         || recorder.container != null && recorder.container.getCenter().closerThan(pos, 1.5);
   }

   private static boolean isFreshClick(Recorder recorder, long now) {
      return recorder.clicked != null && now - recorder.clickedAt <= 1L;
   }

   private static Recorder recorder(ServerPlayer player) {
      return RECORDERS.computeIfAbsent(player.getUUID(), unused -> new Recorder());
   }

   private static long now(ServerPlayer player) {
      return player.server.overworld().getGameTime();
   }

   static void hear(ServerPlayer player, Holder<SoundEvent> sound, Vec3 pos, float volume, float pitch) {
      if (volume <= 0.0F) {
         return;
      }
      Recorder recorder = recorder(player);
      long now = now(player);
      if (!recorder.notes.isEmpty()
         && (recorder.dimension != player.level().dimension()
            || now - recorder.last > LONGEST_PAUSE
            || now - recorder.start > LONGEST_TAKE
            || recorder.notes.size() >= MOST_NOTES)) {
         finish(player, recorder);
      }
      if (recorder.notes.isEmpty()) {
         recorder.dimension = player.level().dimension();
         recorder.start = now;
      }
      recorder.last = now;
      recorder.notes.add(new Note((int) (now - recorder.start), sound, pos, volume, pitch));
   }

   private static void finish(ServerPlayer player, Recorder recorder) {
      if (recorder.notes.size() >= FEWEST_NOTES) {
         MisplacedAmbienceData data = MisplacedAmbienceData.get(player.server);
         keep(data.player(player.getUUID()), new Take(recorder.dimension, recorder.start, List.copyOf(recorder.notes)));
         data.setDirty();
      }
      recorder.notes.clear();
   }

   /** Takes that follow each other closely are from the same place, so only the better one stays. */
   static void keep(PlayerMemory memory, Take take) {
      Take previous = memory.takes.peekLast();
      if (previous != null && previous.dimension == take.dimension && take.time - previous.time < TAKE_SPACING) {
         if (take.variety() <= previous.variety()) {
            return;
         }
         memory.takes.removeLast();
      }
      memory.takes.addLast(take);
      while (memory.takes.size() > MOST_TAKES) {
         memory.takes.removeFirst();
      }
   }

   // Playing back

   /** Forced by the command: any take will do, no matter how old or near it is and how bright it is here. */
   @Nullable
   static Playback start(ServerPlayer player, PlayerMemory memory, boolean forced) {
      Recorder recorder = RECORDERS.get(player.getUUID());
      if (recorder != null && (forced || now(player) - recorder.last > LONGEST_PAUSE)) {
         finish(player, recorder);
      }
      if (!forced && player.level().getMaxLocalRawBrightness(player.blockPosition()) > MAX_LIGHT) {
         return null;
      }
      Take best = null;
      for (Take take : memory.takes) {
         if (take.dimension == player.level().dimension()
            && (forced || isOldEnough(take, now(player)) && isFarEnough(take, player.position()))
            && (best == null || take.variety() >= best.variety())) {
            best = take;
         }
      }
      if (best == null) {
         return null;
      }
      memory.takes.remove(best);
      return new Playback(best);
   }

   static boolean isOldEnough(Take take, long gameTime) {
      long age = gameTime - take.time;
      return age >= MIN_AGE && age <= MAX_AGE;
   }

   static boolean isFarEnough(Take take, Vec3 listener) {
      for (Note note : take.notes) {
         double distance = note.pos.distanceTo(listener);
         if (distance < MIN_DISTANCE || distance > MAX_DISTANCE) {
            return false;
         }
      }
      return true;
   }

   /**
    * The packet volume with which a sound at its real place arrives with the wanted loudness (0 to 1). The game fades a
    * sound out linearly over 16 blocks, and a volume above 1 makes that distance longer instead of the sound louder.
    */
   static float volumeFor(double distance, float loudness) {
      double farReaching = distance / (16.0 * (1.0 - loudness));
      return (float) (farReaching >= 1.0 ? farReaching : loudness / (1.0 - distance / 16.0));
   }

   /** Steps stay quieter than blocks, but everything is much fainter than it was. */
   static float loudnessOf(Note note) {
      float loudness = (0.14F + 0.3F * Math.min(1.0F, note.volume)) * MisplacedAmbienceConfig.VOLUME.get().floatValue();
      return Math.min(0.9F, loudness);
   }

   private static final class Recorder {
      private final List<Note> notes = new ArrayList<>();
      private ResourceKey<Level> dimension;
      private long start;
      private long last;
      private BlockPos clicked;
      private long clickedAt;
      private BlockPos container;
   }

   /** One sound. {@code offset} counts the ticks since the first sound of the take. */
   record Note(int offset, Holder<SoundEvent> sound, Vec3 pos, float volume, float pitch) {
   }

   record Take(ResourceKey<Level> dimension, long time, List<Note> notes) {
      /** Different sounds make a take recognizable, plain walking does not. */
      int variety() {
         Set<ResourceLocation> sounds = new HashSet<>();
         for (Note note : this.notes) {
            sounds.add(note.sound.value().getLocation());
         }
         return this.notes.size() + 6 * sounds.size();
      }

      CompoundTag save() {
         CompoundTag tag = new CompoundTag();
         tag.putString("dimension", this.dimension.location().toString());
         tag.putLong("time", this.time);
         ListTag list = new ListTag();
         for (Note note : this.notes) {
            CompoundTag noteTag = new CompoundTag();
            noteTag.putInt("offset", note.offset);
            noteTag.putString("sound", note.sound.value().getLocation().toString());
            noteTag.putDouble("x", note.pos.x);
            noteTag.putDouble("y", note.pos.y);
            noteTag.putDouble("z", note.pos.z);
            noteTag.putFloat("volume", note.volume);
            noteTag.putFloat("pitch", note.pitch);
            list.add(noteTag);
         }
         tag.put("notes", list);
         return tag;
      }

      @Nullable
      static Take load(CompoundTag tag) {
         ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
         List<Note> notes = new ArrayList<>();
         for (Tag entry : tag.getList("notes", Tag.TAG_COMPOUND)) {
            CompoundTag noteTag = (CompoundTag) entry;
            ResourceLocation id = ResourceLocation.tryParse(noteTag.getString("sound"));
            SoundEvent sound = id == null ? null : BuiltInRegistries.SOUND_EVENT.get(id);
            if (sound != null) {
               notes.add(new Note(
                  noteTag.getInt("offset"),
                  BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                  new Vec3(noteTag.getDouble("x"), noteTag.getDouble("y"), noteTag.getDouble("z")),
                  noteTag.getFloat("volume"),
                  noteTag.getFloat("pitch")
               ));
            }
         }
         if (dimension == null || notes.isEmpty()) {
            return null;
         }
         return new Take(ResourceKey.create(Registries.DIMENSION, dimension), tag.getLong("time"), List.copyOf(notes));
      }
   }

   static final class Playback implements MisplacedAmbienceMoments.Performance {
      final Take take;
      private int ticks;
      private int next;

      Playback(Take take) {
         this.take = take;
      }

      @Override
      public boolean tick(ServerPlayer player) {
         if (player.level().dimension() != this.take.dimension) {
            return false;
         }
         while (this.next < this.take.notes.size() && this.take.notes.get(this.next).offset <= this.ticks) {
            Note note = this.take.notes.get(this.next++);
            Vec3 pos = note.pos;
            float volume = volumeFor(player.getEyePosition().distanceTo(pos), loudnessOf(note));
            player.connection.send(new ClientboundSoundPacket(
               note.sound, MisplacedAmbienceEvents.SOURCE, pos.x, pos.y, pos.z, volume, note.pitch * PITCH, player.getRandom().nextLong()
            ));
         }
         this.ticks++;
         return this.next < this.take.notes.size();
      }
   }
}
