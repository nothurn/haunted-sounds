package com.horrortricks.misplacedambience.client;

import com.horrortricks.misplacedambience.MisplacedAmbienceHush;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SingleSound;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut;
import net.neoforged.neoforge.client.event.ClientTickEvent.Post;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundSourceEvent;
import net.neoforged.neoforge.client.event.sound.PlayStreamingSourceEvent;
import net.neoforged.neoforge.client.event.sound.SoundEvent.SoundSourceEvent;

/** Carries out what {@link MisplacedAmbienceHush} decides. */
@EventBusSubscriber(modid = "misplacedambience", value = Dist.CLIENT)
public final class MisplacedAmbienceClientEvents {
   private static final MisplacedAmbienceHush.Speakers SPEAKERS = new GameSpeakers();
   private static SoundInstance singleSound;

   private MisplacedAmbienceClientEvents() {
   }

   @SubscribeEvent
   public static void onClientTick(Post event) {
      if (MisplacedAmbienceHush.LOCAL.phase() == MisplacedAmbienceHush.Phase.OFF) {
         return;
      }
      Minecraft minecraft = Minecraft.getInstance();
      if (minecraft.level == null || minecraft.player == null || minecraft.screen instanceof PauseScreen || isGamePausing(minecraft)) {
         MisplacedAmbienceHush.LOCAL.stop(SPEAKERS);
      } else {
         MisplacedAmbienceHush.LOCAL.tick(SPEAKERS, minecraft.player.hurtTime > 0 || minecraft.player.isDeadOrDying());
      }
   }

   @SubscribeEvent
   public static void onLoggingOut(LoggingOut event) {
      MisplacedAmbienceHush.LOCAL.stop(SPEAKERS);
   }

   @SubscribeEvent(priority = EventPriority.LOWEST)
   public static void onPlaySound(PlaySoundEvent event) {
      SoundInstance sound = event.getOriginalSound();
      if (sound != singleSound && MisplacedAmbienceHush.LOCAL.drops(sound.getSource(), sound.isLooping())) {
         event.setSound(null);
      }
   }

   @SubscribeEvent
   public static void onSoundStarted(PlaySoundSourceEvent event) {
      holdIfNeeded(event);
   }

   @SubscribeEvent
   public static void onSongStarted(PlayStreamingSourceEvent event) {
      holdIfNeeded(event);
   }

   /** Called on the sound thread. */
   private static void holdIfNeeded(SoundSourceEvent event) {
      if (MisplacedAmbienceHush.LOCAL.holds(event.getSound().getSource(), event.getSound().isLooping())) {
         event.getChannel().pause();
      }
   }

   private static boolean isGamePausing(Minecraft minecraft) {
      return minecraft.isPaused()
         || minecraft.hasSingleplayerServer()
            && !minecraft.getSingleplayerServer().isPublished()
            && minecraft.screen != null
            && minecraft.screen.isPauseScreen();
   }

   private static final class GameSpeakers implements MisplacedAmbienceHush.Speakers {
      /** Cannot be heard. At exactly 0 the game would throw away everything that is playing, music included. */
      private static final float INAUDIBLE = 1.0E-4F;

      @Override
      public void setVolume(float volume) {
         Minecraft minecraft = Minecraft.getInstance();
         float master = minecraft.options.getSoundSourceVolume(SoundSource.MASTER);
         if (master > 0.0F) {
            // Goes straight to the sound engine. The option itself is not touched.
            minecraft.getSoundManager().updateSourceVolume(SoundSource.MASTER, Math.max(INAUDIBLE, master * volume));
         }
      }

      @Override
      public void hold() {
         Minecraft.getInstance().getSoundManager().pause();
      }

      @Override
      public void release() {
         // A paused game starts its sounds again by itself.
         if (!isGamePausing(Minecraft.getInstance())) {
            Minecraft.getInstance().getSoundManager().resume();
         }
      }

      @Override
      public void play(SingleSound sound) {
         singleSound = new SimpleSoundInstance(
            sound.sound().value(), SoundSource.AMBIENT, sound.volume(), sound.pitch(), RandomSource.create(), sound.x(), sound.y(), sound.z()
         );
         Minecraft.getInstance().getSoundManager().play(singleSound);
      }
   }
}
