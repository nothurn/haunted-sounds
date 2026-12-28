package com.horrortricks.misplacedambience;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.horrortricks.misplacedambience.MisplacedAmbienceData.PlayerMemory;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SilenceStartPayload;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.lang.reflect.Field;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("misplacedambience")
@PrefixGameTestTemplate(false)
public final class MomentGameTests {
   private static PlayerMemory memory(TestPlayer player) {
      return MisplacedAmbienceData.get(player.player.server).player(player.player.getUUID());
   }

   private static void minutes(int minutes) {
      for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
         MisplacedAmbienceConfig.MOMENT_MINUTES.get(moment).set(minutes == 0 ? moment.defaultMinutes() : minutes);
      }
   }

   /** Seconds of play until the silence begins, or -1. */
   private static int secondsUntilSilence(TestPlayer player, int atMost) {
      int before = player.payloads(SilenceStartPayload.class).size();
      for (int second = 1; second <= atMost; second++) {
         MisplacedAmbienceMoments.advance(player.player);
         if (player.payloads(SilenceStartPayload.class).size() > before) {
            return second;
         }
      }
      return -1;
   }

   @GameTest(template = "empty", batch = "moments_timer", timeoutTicks = 500)
   public static void rare_and_separate_for_each_player(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      TestPlayer other = TestPlayer.join(helper, 17.5, 2, 16.5, 180);
      minutes(10);
      int first = secondsUntilSilence(player, 900);
      helper.assertTrue(first >= 300 && first <= 610, "first after " + first + " seconds, expected 5 to 10 minutes");
      helper.assertTrue(MisplacedAmbienceMoments.isBusy(player.player), "not running");
      helper.assertTrue(memory(other).played < 200 && !MisplacedAmbienceMoments.isBusy(other.player), "the other player's timer moved too");
      long rest = memory(player).restUntil - memory(player).played;
      long next = memory(player).due.get(MisplacedAmbienceMoment.SILENCE) - memory(player).played;
      helper.assertTrue(rest == MisplacedAmbienceMoments.REST, "no rest: " + rest);
      helper.assertTrue(next >= 0.7 * 12000 && next <= 1.3 * 12000, "next one after " + next + " ticks");
      minutes(1);
      memory(player).due.put(MisplacedAmbienceMoment.SILENCE, 0L);
      helper.startSequence()
         .thenIdle(MisplacedAmbienceSilence.LENGTH + 100)
         .thenExecute(() -> {
            int again = secondsUntilSilence(player, 400);
            helper.assertTrue(again > 250 && again <= 301, "second one after " + again + " seconds although it has to rest for five minutes");
            minutes(0);
         })
         .thenExecute(player::leave)
         .thenExecute(other::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "moments_switches", timeoutTicks = 100)
   public static void every_switch_works(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      minutes(1);
      try {
         MisplacedAmbienceConfig.MOMENT_ENABLED.get(MisplacedAmbienceMoment.SILENCE).set(false);
         helper.assertTrue(secondsUntilSilence(player, 300) == -1, "silence although it is switched off");
         helper.assertTrue(memory(player).due.size() == 3, "timers: " + memory(player).due);

         MisplacedAmbienceConfig.MOMENT_ENABLED.get(MisplacedAmbienceMoment.OPEN_DOOR).set(false);
         DoorGameTests.placeDoor(helper, new BlockPos(16, 2, 21), Blocks.OAK_DOOR, false);
         secondsUntilSilence(player, 300);
         DoorGameTests.assertOpen(helper, new BlockPos(16, 2, 21), false, "door switched off");
         MisplacedAmbienceConfig.MOMENT_ENABLED.get(MisplacedAmbienceMoment.OPEN_DOOR).set(true);
         secondsUntilSilence(player, 300);
         DoorGameTests.assertOpen(helper, new BlockPos(16, 2, 21), true, "door switched on again");
         MisplacedAmbienceDoor.closeAll(helper.getLevel().getServer());

         MisplacedAmbienceConfig.MOMENT_ENABLED.get(MisplacedAmbienceMoment.ECHO).set(false);
         memory(player).takes.clear();
         for (int i = 0; i < 6; i++) {
            player.player.playSound(SoundEvents.STONE_STEP, 0.15F, 1.0F);
         }
         MisplacedAmbienceEcho.start(player.player, memory(player), true);
         helper.assertTrue(memory(player).takes.isEmpty() && MisplacedAmbienceEcho.start(player.player, memory(player), true) == null, "it still listens");
      } finally {
         for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
            MisplacedAmbienceConfig.MOMENT_ENABLED.get(moment).set(true);
         }
         minutes(0);
      }
      player.leave();
      helper.succeed();
   }

   /** The single sounds from [sounds], with a chest as the only block around that has one. */
   @GameTest(template = "empty", batch = "single_switches", timeoutTicks = 100)
   public static void a_single_sound_can_be_switched_off(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      helper.setBlock(16, 2, 20, Blocks.CHEST);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      try {
         helper.assertTrue(chestSounds(player) > 0, "cross-check: switched on, the chest is never heard");
         MisplacedAmbienceConfig.SOUND_ENABLED.get(MisplacedAmbienceSound.CHEST_OPEN).set(false);
         MisplacedAmbienceConfig.SOUND_ENABLED.get(MisplacedAmbienceSound.CHEST_CLOSE).set(false);
         long heard = chestSounds(player);
         helper.assertTrue(heard == 0, "chest heard " + heard + " times although both of its sounds are switched off");
      } finally {
         MisplacedAmbienceConfig.SOUND_ENABLED.get(MisplacedAmbienceSound.CHEST_OPEN).set(true);
         MisplacedAmbienceConfig.SOUND_ENABLED.get(MisplacedAmbienceSound.CHEST_CLOSE).set(true);
      }
      player.leave();
      helper.succeed();
   }

   private static long chestSounds(TestPlayer player) {
      player.forget();
      MinecraftServer server = player.player.server;
      String command = "misplacedambience trigger targets " + player.player.getGameProfile().getName();
      for (int i = 0; i < 40; i++) {
         server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
      }
      return player.sounds().stream()
         .map(packet -> packet.getSound().value())
         .filter(sound -> sound == SoundEvents.CHEST_OPEN || sound == SoundEvents.CHEST_CLOSE)
         .count();
   }

   /** Stands in for the config class of Haunted Core, which is not there in this test. */
   public static final class FakeCore {
      static boolean enabled = true;
      static double intensity = 1.0;

      public static boolean isMasterEnabled() {
         return enabled;
      }

      public static double getGlobalIntensity() {
         return intensity;
      }

      public static int scaleIntervalTicks(int ticks) {
         return enabled && intensity > 0.0 ? (int) Math.round(ticks / intensity) : Integer.MAX_VALUE;
      }
   }

   private static void connect(boolean connected) {
      MisplacedAmbienceHauntedBridge.isAutoTriggerAllowed();
      try {
         for (String name : new String[]{"isMasterEnabled", "getGlobalIntensity", "scaleIntervalTicks"}) {
            Field field = MisplacedAmbienceHauntedBridge.class.getDeclaredField(name + "Method");
            field.setAccessible(true);
            field.set(null, !connected ? null : name.startsWith("scale") ? FakeCore.class.getMethod(name, int.class) : FakeCore.class.getMethod(name));
         }
      } catch (ReflectiveOperationException e) {
         throw new IllegalStateException(e);
      }
   }

   @GameTest(template = "empty", batch = "moments_core", timeoutTicks = 200)
   public static void haunted_core_is_in_charge(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      connect(true);
      FakeCore.enabled = false;
      long[] played = new long[1];
      helper.startSequence()
         .thenIdle(5)
         .thenExecute(() -> played[0] = memory(player).played)
         .thenIdle(50)
         .thenExecute(() -> helper.assertTrue(memory(player).played == played[0], "timers go on although Haunted Core is switched off"))
         .thenExecute(() -> FakeCore.enabled = true)
         .thenIdle(50)
         .thenExecute(() -> {
            helper.assertTrue(memory(player).played > played[0], "timers stand still although Haunted Core is on");
            FakeCore.intensity = 4.0;
            minutes(20);
            memory(player).due.clear();
            int first = secondsUntilSilence(player, 900);
            connect(false);
            FakeCore.intensity = 1.0;
            minutes(0);
            helper.assertTrue(first >= 150 && first <= 310, "at four times the intensity 20 minutes became " + first + " seconds");
         })
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "moments_save")
   public static void timers_survive_a_restart(GameTestHelper helper) {
      ServerLevel level = helper.getLevel();
      MisplacedAmbienceData data = new MisplacedAmbienceData();
      UUID one = UUID.randomUUID();
      UUID two = UUID.randomUUID();
      data.player(one).played = 12340;
      data.player(one).restUntil = 18000;
      data.player(one).due.put(MisplacedAmbienceMoment.ECHO, 77777L);
      data.player(two).due.put(MisplacedAmbienceMoment.SILENCE, 5L);
      MisplacedAmbienceData loaded = MisplacedAmbienceData.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
      helper.assertTrue(loaded.player(one).played == 12340 && loaded.player(one).restUntil == 18000, "times lost");
      helper.assertTrue(loaded.player(one).due.equals(data.player(one).due) && loaded.player(two).due.equals(data.player(two).due), "timers lost or mixed up");
      helper.succeed();
   }

   /** One block in the empty sky, like the start of a OneBlock world. */
   @GameTest(template = "empty", batch = "moments_empty_world", timeoutTicks = 100)
   public static void empty_world(GameTestHelper helper) {
      ServerLevel level = helper.getLevel();
      TestPlayer player = TestPlayer.join(helper, 16.5, 101, 16.5, 180);
      level.setBlockAndUpdate(player.player.blockPosition().below(), Blocks.GRASS_BLOCK.defaultBlockState());
      memory(player).played = 100000;
      memory(player).lastAtHome = 0;
      for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
         boolean started = MisplacedAmbienceMoments.start(moment, player.player, false) != null;
         helper.assertTrue(started == (moment == MisplacedAmbienceMoment.SILENCE), moment.configKey() + " in an empty world: " + started);
      }
      helper.startSequence()
         .thenIdle(30)
         .thenExecute(() -> level.removeBlock(player.player.blockPosition().below(), false))
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "moments_command", timeoutTicks = 100)
   public static void commands_for_operators(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      ServerLevel level = helper.getLevel();
      MinecraftServer server = level.getServer();
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      CommandSourceStack operator = player.player.createCommandSourceStack().withPermission(2);
      String name = player.player.getGameProfile().getName();
      for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
         String command = "misplacedambience trigger " + moment.configKey();
         boolean refused = false;
         try {
            server.getCommands().getDispatcher().execute(command, player.player.createCommandSourceStack());
         } catch (CommandSyntaxException e) {
            refused = true;
         }
         helper.assertTrue(refused, command + " works without permission");
         try {
            int result = server.getCommands().getDispatcher().execute(command + " " + name, operator);
            helper.assertTrue(result == (moment == MisplacedAmbienceMoment.SILENCE ? 1 : 0), command + " returned " + result);
         } catch (CommandSyntaxException e) {
            helper.fail(command + ": " + e.getMessage());
         }
      }
      DoorGameTests.placeDoor(helper, new BlockPos(16, 2, 21), Blocks.OAK_DOOR, false);
      Component line = MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.OPEN_DOOR, player.player, true);
      helper.assertTrue(
         line != null && line.getContents() instanceof TranslatableContents text && text.getFallback() != null && text.getFallback().startsWith("The door at"),
         "a player without the mod would see a raw key"
      );
      MisplacedAmbienceDoor.closeAll(server);
      player.leave();
      helper.succeed();
   }

   /** A file from 1.1.1 with values the player has chosen. */
   @GameTest(template = "empty", batch = "moments_config")
   public static void an_old_config_keeps_its_values(GameTestHelper helper) {
      CommentedConfig old = new TomlParser().parse("""
         configSchemaVersion = 2
         enabled = false
         minIntervalTicks = 777
         maxIntervalTicks = 24000
         minRadius = 4.0
         maxRadius = 12.0
         volume = 2.5
         [sounds]
         woodenDoorOpen = false
         """);
      MisplacedAmbienceConfig.SPEC.correct(old);
      helper.assertTrue(
         old.get("enabled").equals(false) && old.get("minIntervalTicks").equals(777) && old.get("maxIntervalTicks").equals(24000)
            && old.get("volume").equals(2.5) && old.get("sounds.woodenDoorOpen").equals(false),
         "own values changed: " + old
      );
      for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
         helper.assertTrue(old.get("moments." + moment.configKey()).equals(true), moment + " is not switched on");
         helper.assertTrue(old.get("moments." + moment.configKey() + "Minutes").equals(moment.defaultMinutes()), moment + " has no interval");
      }
      helper.succeed();
   }
}
