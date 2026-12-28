package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceHush.Phase;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SilenceEndPayload;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SilenceStartPayload;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SingleSound;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("misplacedambience")
@PrefixGameTestTemplate(false)
public final class SilenceGameTests {
   private static final SingleSound SOUND = new SingleSound(
      BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.CHEST_OPEN), 1.5, 2.5, -3.5, 1.0F, 0.9F
   );

   private static final class FakeSpeakers implements MisplacedAmbienceHush.Speakers {
      private float volume = 1.0F;
      private boolean held;
      private final List<SingleSound> played = new ArrayList<>();
      private float volumeWhenPlayed;
      private boolean heldWhenPlayed;

      @Override
      public void setVolume(float volume) {
         this.volume = volume;
      }

      @Override
      public void hold() {
         this.held = true;
      }

      @Override
      public void release() {
         this.held = false;
      }

      @Override
      public void play(SingleSound sound) {
         this.played.add(sound);
         this.volumeWhenPlayed = this.volume;
         this.heldWhenPlayed = this.held;
      }

      private boolean isNormal() {
         return this.volume == 1.0F && !this.held;
      }
   }

   private static void run(MisplacedAmbienceHush hush, FakeSpeakers speakers, int ticks) {
      for (int i = 0; i < ticks; i++) {
         hush.tick(speakers, false);
      }
   }

   @GameTest(template = "empty", batch = "silence_hush")
   public static void quiet_then_one_sound_then_normal(GameTestHelper helper) {
      MisplacedAmbienceHush hush = new MisplacedAmbienceHush();
      FakeSpeakers speakers = new FakeSpeakers();
      helper.assertFalse(hush.drops(SoundSource.HOSTILE, false), "drops sounds without a reason");
      hush.begin(230);
      run(hush, speakers, 15);
      helper.assertTrue(speakers.volume > 0.1F && speakers.volume < 0.6F, "no fade: " + speakers.volume);
      run(hush, speakers, 15);
      run(hush, speakers, 200);
      helper.assertTrue(speakers.volume == 0.0F && hush.phase() == Phase.SILENT, "not silent");
      helper.assertTrue(hush.drops(SoundSource.HOSTILE, false) && hush.drops(SoundSource.PLAYERS, false), "short sounds have to be dropped");
      helper.assertFalse(hush.drops(SoundSource.MUSIC, false) || hush.drops(SoundSource.RECORDS, false) || hush.drops(SoundSource.NEUTRAL, true), "music and loops would be gone afterwards");

      hush.end(SOUND);
      hush.end(SOUND);
      run(hush, speakers, 2);
      helper.assertTrue(speakers.played.equals(List.of(SOUND)), "sounds: " + speakers.played.size());
      helper.assertTrue(speakers.volumeWhenPlayed == 1.0F && speakers.heldWhenPlayed, "the one sound is not alone or not audible");
      helper.assertTrue(hush.holds(SoundSource.MUSIC, false) && !hush.holds(SoundSource.AMBIENT, false), "a new song would play over it, or the sound itself is held");
      run(hush, speakers, MisplacedAmbienceHush.HOLD - 3);
      helper.assertTrue(speakers.held && speakers.volume == 1.0F, "the world came back too early");
      run(hush, speakers, 2);
      helper.assertTrue(!speakers.held && speakers.volume < 0.1F, "the world has to fade in from silence");
      run(hush, speakers, MisplacedAmbienceHush.FADE_IN);
      helper.assertTrue(speakers.isNormal() && hush.phase() == Phase.OFF, "not back to normal");
      helper.assertTrue(speakers.played.size() == 1, "more than one sound");
      helper.succeed();
   }

   @GameTest(template = "empty", batch = "silence_never_stuck")
   public static void never_gets_stuck(GameTestHelper helper) {
      // the server never answers
      MisplacedAmbienceHush hush = new MisplacedAmbienceHush();
      FakeSpeakers speakers = new FakeSpeakers();
      hush.begin(230);
      run(hush, speakers, 230 + MisplacedAmbienceHush.PATIENCE + MisplacedAmbienceHush.FADE_IN + 5);
      helper.assertTrue(speakers.isNormal() && hush.phase() == Phase.OFF, "stuck without an answer");

      // leaving, dying, being hit and packets at any time and in any order
      for (int seed = 0; seed < 3000; seed++) {
         Random random = new Random(seed);
         hush = new MisplacedAmbienceHush();
         speakers = new FakeSpeakers();
         for (int i = 0; i < 400; i++) {
            switch (random.nextInt(40)) {
               case 0 -> hush.begin(random.nextInt(300));
               case 1 -> hush.end(SOUND);
               case 2 -> hush.end(null);
               case 3 -> hush.stop(speakers);
               default -> hush.tick(speakers, random.nextInt(60) == 0);
            }
            if (hush.phase() == Phase.OFF) {
               helper.assertTrue(speakers.isNormal(), "off, but not normal, seed " + seed);
            }
         }
         run(hush, speakers, 500);
         helper.assertTrue(speakers.isNormal() && hush.phase() == Phase.OFF, "stuck, seed " + seed);
      }
      helper.succeed();
   }

   @GameTest(template = "empty", batch = "silence_server", timeoutTicks = 500)
   public static void server_sends_exactly_one_sound(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      helper.setBlock(16, 2, 21, Blocks.CHEST);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      TestPlayer other = TestPlayer.join(helper, 17.5, 2, 16.5, 180);
      helper.assertTrue(MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.SILENCE, player.player, false) != null, "not started");
      helper.assertTrue(player.payloads(SilenceStartPayload.class).size() == 1, "client was not told");
      helper.startSequence()
         .thenIdle(MisplacedAmbienceSilence.LENGTH - 5)
         .thenExecute(() -> helper.assertTrue(player.payloads(SilenceEndPayload.class).isEmpty(), "too early"))
         .thenExecute(() -> helper.assertTrue(player.sounds().isEmpty(), "something else was played"))
         .thenIdle(10)
         .thenExecute(() -> {
            List<SilenceEndPayload> ends = player.payloads(SilenceEndPayload.class);
            helper.assertTrue(ends.size() == 1 && ends.get(0).sound().isPresent(), "no sound at the end");
            SingleSound sound = ends.get(0).sound().get();
            String path = sound.sound().value().getLocation().getPath();
            helper.assertTrue(path.startsWith("block.chest"), "there is a chest behind the player, but it was " + path);
            helper.assertTrue(BlockPos.containing(sound.x(), sound.y(), sound.z()).equals(helper.absolutePos(new BlockPos(16, 2, 21))), "not at the chest");
            helper.assertTrue(MisplacedAmbienceMoments.isBusy(player.player), "other sounds may already play over it");
         })
         .thenIdle(100)
         .thenExecute(() -> helper.assertFalse(MisplacedAmbienceMoments.isBusy(player.player), "never ends"))
         .thenExecute(() -> helper.assertTrue(player.payloads(SilenceEndPayload.class).size() == 1, "ended twice"))
         .thenExecute(() -> helper.assertTrue(other.payloads(SilenceStartPayload.class).isEmpty() && other.payloads(SilenceEndPayload.class).isEmpty(), "somebody else went deaf"))
         .thenExecute(player::leave)
         .thenExecute(other::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "silence_danger", timeoutTicks = 200)
   public static void danger_brings_the_sound_back(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180);
      Mob zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 16, 2, 24);
      helper.assertTrue(MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.SILENCE, player.player, false) == null, "started next to a zombie");
      zombie.discard();
      helper.assertTrue(MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.SILENCE, player.player, false) != null, "not started");
      helper.startSequence()
         .thenIdle(20)
         .thenExecute(() -> helper.assertTrue(player.payloads(SilenceEndPayload.class).isEmpty(), "ended without a reason"))
         .thenExecute(() -> helper.spawnWithNoFreeWill(EntityType.CREEPER, 16, 2, 22))
         .thenIdle(8)
         .thenExecute(() -> {
            List<SilenceEndPayload> ends = player.payloads(SilenceEndPayload.class);
            helper.assertTrue(ends.size() == 1 && ends.get(0).sound().isEmpty(), "a creeper comes and it stays silent");
            helper.assertFalse(MisplacedAmbienceMoments.isBusy(player.player), "still running");
            helper.killAllEntitiesOfClass(Mob.class);
         })
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "silence_vanilla", timeoutTicks = 100)
   public static void players_without_the_mod_are_left_alone(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 16.5, 180, false);
      helper.assertTrue(MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.SILENCE, player.player, true) == null, "started for a client that cannot do it");
      helper.assertFalse(MisplacedAmbienceMoments.isBusy(player.player), "busy with nothing");
      helper.assertTrue(player.payloads(SilenceStartPayload.class).isEmpty(), "unknown packet sent");

      // but the rest works there, because it is made of normal sounds
      DoorGameTests.placeDoor(helper, new BlockPos(16, 2, 21), Blocks.OAK_DOOR, false);
      helper.assertTrue(MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.OPEN_DOOR, player.player, false) != null, "door");
      helper.assertTrue(player.sounds().size() == 1, "creak not sent");
      MisplacedAmbienceDoor.closeAll(helper.getLevel().getServer());

      RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
      SilenceEndPayload.STREAM_CODEC.encode(buffer, new SilenceEndPayload(Optional.of(SOUND)));
      SilenceEndPayload.STREAM_CODEC.encode(buffer, new SilenceEndPayload(Optional.empty()));
      helper.assertTrue(SilenceEndPayload.STREAM_CODEC.decode(buffer).sound().equals(Optional.of(SOUND)), "sound changed on the way");
      helper.assertTrue(SilenceEndPayload.STREAM_CODEC.decode(buffer).sound().isEmpty() && !buffer.isReadable(), "empty end changed on the way");
      player.leave();
      helper.succeed();
   }
}
