package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.PlayerMemory;
import com.horrortricks.misplacedambience.MisplacedAmbienceEcho.Note;
import com.horrortricks.misplacedambience.MisplacedAmbienceEcho.Take;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("misplacedambience")
@PrefixGameTestTemplate(false)
public final class EchoGameTests {
   private static final int[] OFFSETS = {0, 7, 19, 40};

   private static PlayerMemory memory(TestPlayer player) {
      return MisplacedAmbienceData.get(player.player.server).player(player.player.getUUID());
   }

   private static void step(TestPlayer player) {
      player.player.playSound(SoundEvents.STONE_STEP, 0.15F, 1.0F);
   }

   private static Note note(int offset, SoundEvent sound, Vec3 pos, float volume) {
      return new Note(offset, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), pos, volume, 1.0F);
   }

   private static Take take(ResourceKey<Level> dimension, long time, Vec3 pos) {
      return new Take(dimension, time, List.of(
         note(OFFSETS[0], SoundEvents.STONE_STEP, pos, 0.15F),
         note(OFFSETS[1], SoundEvents.CHEST_OPEN, pos.add(1, 0, 0), 0.5F),
         note(OFFSETS[2], SoundEvents.CHEST_CLOSE, pos.add(1, 0, 0), 0.5F),
         note(OFFSETS[3], SoundEvents.STONE_BREAK, pos.add(0, 1, 3), 1.0F)
      ));
   }

   @GameTest(template = "empty", batch = "echo_listen", timeoutTicks = 200)
   public static void remembers_own_sounds_in_order(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      ServerLevel level = helper.getLevel();
      helper.setBlock(16, 2, 14, Blocks.CHEST);
      helper.setBlock(18, 2, 16, Blocks.DIRT);
      BlockPos chest = helper.absolutePos(new BlockPos(16, 2, 14));
      BlockPos dirt = helper.absolutePos(new BlockPos(18, 2, 16));
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      TestPlayer other = TestPlayer.join(helper, 19.5, 2, 16.5, 180);
      memory(player).takes.clear();
      helper.startSequence()
         .thenExecute(() -> step(player))
         .thenIdle(3)
         .thenExecute(() -> step(other)) // not mine
         .thenExecute(() -> level.playSound(null, chest.north(3), SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 1.0F, 1.0F)) // nobody's
         .thenIdle(4)
         .thenExecute(() -> player.player.gameMode.useItemOn(
            player.player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, new BlockHitResult(chest.getCenter(), Direction.SOUTH, chest, false)
         ))
         .thenIdle(12)
         .thenExecute(() -> player.player.closeContainer())
         .thenIdle(21)
         .thenExecute(() -> player.player.gameMode.destroyBlock(dirt))
         .thenIdle(60)
         .thenExecute(() -> step(player)) // after a pause, this begins the next take
         .thenExecute(() -> {
            helper.assertTrue(memory(player).takes.size() == 1, "one take expected, got " + memory(player).takes.size());
            List<Note> notes = memory(player).takes.peekLast().notes();
            List<String> heard = notes.stream().map(n -> n.offset() + " " + n.sound().value().getLocation().getPath()).toList();
            List<String> expected = List.of("0 block.stone.step", "7 block.chest.open", "19 block.chest.close", "40 block.gravel.break");
            helper.assertTrue(heard.equals(expected), "heard " + heard);
            helper.assertTrue(notes.get(0).pos().closerThan(player.player.position(), 0.1), "step at the wrong place");
            helper.assertTrue(notes.get(1).pos().closerThan(chest.getCenter(), 0.6), "chest at the wrong place");
            helper.assertTrue(notes.get(3).pos().closerThan(dirt.getCenter(), 0.6), "block at the wrong place");
            helper.assertTrue(memory(other).takes.isEmpty(), "the other player got a take from one step");
         })
         .thenExecute(player::leave)
         .thenExecute(other::leave)
         .thenSucceed();
   }

   /** Machines, and Uninvited when it asks land claims, act as a stand-in with the name and id of the real player. */
   @GameTest(template = "empty", batch = "echo_stand_in", timeoutTicks = 200)
   public static void a_stand_in_is_not_the_player(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      ServerLevel level = helper.getLevel();
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      FakePlayer standIn = FakePlayerFactory.get(level, player.player.getGameProfile());
      BlockPos far = helper.absolutePos(new BlockPos(28, 2, 28));
      memory(player).takes.clear();
      helper.startSequence()
         .thenExecute(() -> {
            for (int i = 0; i < 6; i++) {
               NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, far, Blocks.TORCH.defaultBlockState(), standIn));
               standIn.playSound(SoundEvents.STONE_STEP, 0.15F, 1.0F);
               BlockHitResult hit = new BlockHitResult(far.getCenter(), Direction.UP, far, false);
               NeoForge.EVENT_BUS.post(new PlayerInteractEvent.RightClickBlock(standIn, InteractionHand.MAIN_HAND, far, hit));
               level.playSound(null, far, SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 0.5F, 1.0F);
            }
         })
         .thenIdle(MisplacedAmbienceEcho.LONGEST_PAUSE + 5)
         .thenExecute(() -> {
            step(player); // ends the take before, if there is one
            List<Take> takes = List.copyOf(memory(player).takes);
            helper.assertTrue(takes.isEmpty(), "the player would hear something he never did: " + takes);
         })
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "echo_play", timeoutTicks = 200)
   public static void plays_the_same_again_from_there(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      ServerLevel level = helper.getLevel();
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      TestPlayer other = TestPlayer.join(helper, 17.5, 2, 16.5, 180);
      Vec3 there = player.player.position().add(45, -6, 20);
      memory(player).takes.clear();
      memory(player).takes.add(take(level.dimension(), level.getGameTime() - 5000, there));
      long dayTime = level.getDayTime();
      level.setDayTime(18000);
      List<Long> times = new ArrayList<>();
      long[] begin = new long[1];
      helper.onEachTick(() -> {
         while (times.size() < player.sounds().size()) {
            times.add(level.getGameTime());
         }
      });
      helper.startSequence()
         .thenIdle(3)
         .thenExecute(() -> {
            player.forget();
            other.forget();
            begin[0] = level.getGameTime();
            helper.assertTrue(MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.ECHO, player.player, false) != null, "no echo in the dark");
            helper.assertTrue(memory(player).takes.isEmpty(), "a take is used only once");
         })
         .thenIdle(60)
         .thenExecute(() -> {
            level.setDayTime(dayTime);
            List<Note> notes = take(level.dimension(), 0, there).notes();
            List<ClientboundSoundPacket> sounds = player.sounds();
            helper.assertTrue(sounds.size() == notes.size(), "sounds: " + sounds.size());
            for (int i = 0; i < notes.size(); i++) {
               Note note = notes.get(i);
               ClientboundSoundPacket sound = sounds.get(i);
               helper.assertTrue(sound.getSound().value() == note.sound().value(), "wrong order at " + i);
               helper.assertTrue(times.get(i) - times.get(0) == note.offset(), "wrong rhythm at " + i + ": " + times);
               Vec3 pos = new Vec3(sound.getX(), sound.getY(), sound.getZ());
               // the packet is only exact to about a block this far out, where these tests run
               helper.assertTrue(pos.closerThan(note.pos(), 1.0), "wrong place at " + i);
               helper.assertTrue(sound.getPitch() < note.pitch() * 0.9F, "not muffled at " + i);
               double distance = pos.distanceTo(player.player.getEyePosition());
               double arrives = arrives(sound.getVolume(), distance);
               helper.assertTrue(arrives > 0.1 && arrives < 0.5, "cannot be heard properly at " + i + ": " + arrives);
            }
            helper.assertTrue(other.sounds().isEmpty(), "somebody else heard it");
            helper.assertFalse(MisplacedAmbienceMoments.isBusy(player.player), "still running");
         })
         .thenExecute(player::leave)
         .thenExecute(other::leave)
         .thenSucceed();
   }

   /** What the game does with a packet volume: louder than 1 only reaches farther, and it fades out linearly. */
   private static double arrives(double volume, double distance) {
      return Math.min(1.0, volume) * Math.max(0.0, 1.0 - distance / (16.0 * Math.max(1.0, volume)));
   }

   @GameTest(template = "empty", batch = "echo_conditions", timeoutTicks = 400)
   public static void only_far_away_later_and_in_the_dark(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      ServerLevel level = helper.getLevel();
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      Vec3 here = player.player.position();
      List<String> wrong = new ArrayList<>();
      long dayTime = level.getDayTime();
      level.setDayTime(18000);
      helper.startSequence()
         .thenIdle(3)
         .thenExecute(() -> {
            long now = level.getGameTime();
            refuse(wrong, player, take(level.dimension(), now - 5000, here.add(10, 0, 0)), "too close");
            refuse(wrong, player, take(level.dimension(), now - 5000, here.add(400, 0, 0)), "too far to be heard");
            refuse(wrong, player, take(level.dimension(), now - 600, here.add(50, 0, 0)), "only just now");
            refuse(wrong, player, take(level.dimension(), now - 40000, here.add(50, 0, 0)), "forgotten long ago");
            refuse(wrong, player, take(Level.NETHER, now - 5000, here.add(50, 0, 0)), "another dimension");
            helper.setBlock(17, 2, 16, Blocks.GLOWSTONE);
         })
         .thenWaitUntil(() -> helper.assertTrue(light(player) > 12, "waiting for the light"))
         .thenExecute(() -> {
            refuse(wrong, player, take(level.dimension(), level.getGameTime() - 5000, here.add(50, 0, 0)), "bright here");
            helper.assertTrue(wrong.isEmpty(), "echo although: " + wrong);
            helper.setBlock(17, 2, 16, Blocks.AIR);
         })
         .thenWaitUntil(() -> helper.assertTrue(light(player) < 5, "waiting for the dark"))
         .thenExecute(() -> {
            helper.assertTrue(starts(player, take(level.dimension(), level.getGameTime() - 5000, here.add(50, 0, 0))), "now it fits");
            level.setDayTime(dayTime);
            memory(player).takes.clear();
         })
         .thenExecute(player::leave)
         .thenSucceed();
   }

   private static int light(TestPlayer player) {
      return player.player.level().getMaxLocalRawBrightness(player.player.blockPosition());
   }

   private static void refuse(List<String> wrong, TestPlayer player, Take take, String why) {
      if (starts(player, take)) {
         wrong.add(why);
      }
   }

   private static boolean starts(TestPlayer player, Take take) {
      memory(player).takes.clear();
      memory(player).takes.add(take);
      return MisplacedAmbienceEcho.start(player.player, memory(player), false) != null;
   }

   @GameTest(template = "empty", batch = "echo_memory")
   public static void memory_stays_small_and_survives_a_restart(GameTestHelper helper) {
      ServerLevel level = helper.getLevel();
      MisplacedAmbienceData data = new MisplacedAmbienceData();
      PlayerMemory memory = data.player(java.util.UUID.randomUUID());
      Vec3 pos = new Vec3(1.5, 64, -20.25);
      Take better = take(level.dimension(), 100, pos);
      Take plain = new Take(level.dimension(), 300, better.notes().subList(0, 2));
      MisplacedAmbienceEcho.keep(memory, better);
      MisplacedAmbienceEcho.keep(memory, plain);
      helper.assertTrue(List.copyOf(memory.takes).equals(List.of(better)), "a worse take right afterwards has to be dropped");
      for (int i = 1; i <= 40; i++) {
         MisplacedAmbienceEcho.keep(memory, take(level.dimension(), 100 + i * 700L, pos));
      }
      helper.assertTrue(memory.takes.size() == MisplacedAmbienceEcho.MOST_TAKES, "takes: " + memory.takes.size());

      CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
      CompoundTag again = MisplacedAmbienceData.load(saved, level.registryAccess()).save(new CompoundTag(), level.registryAccess());
      helper.assertTrue(saved.equals(again) && saved.toString().contains("block.chest.open"), "takes changed while saving");

      data.forgetOldTakes(100 + 40 * 700L + MisplacedAmbienceEcho.MAX_AGE);
      helper.assertTrue(memory.takes.size() == 1, "old takes stay in the save forever: " + memory.takes.size());

      for (float loudness : new float[]{0.05F, 0.3F, 0.44F, 0.9F}) {
         for (double distance : new double[]{0, 3, 8, 12, 28, 60, 160}) {
            double arrives = arrives(MisplacedAmbienceEcho.volumeFor(distance, loudness), distance);
            helper.assertTrue(Math.abs(arrives - loudness) < 0.001, "at " + distance + " blocks " + arrives + " instead of " + loudness);
         }
      }
      helper.succeed();
   }
}
