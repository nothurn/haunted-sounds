package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SingleSound;
import javax.annotation.Nullable;
import net.minecraft.sounds.SoundSource;

/**
 * The client side of the silence, without any client classes: fade out, silent, one sound, fade in. It only ever turns
 * down what comes out of the speakers. The volume settings are read but never written, and every way out of here ends
 * with full volume and nothing on hold.
 */
public final class MisplacedAmbienceHush {
   public static final MisplacedAmbienceHush LOCAL = new MisplacedAmbienceHush();
   static final int FADE_OUT = 30;
   static final int FADE_IN = 40;
   /** How long the world stays quiet after the one sound has begun. */
   static final int HOLD = 50;
   /** How long to wait for the server if it is late. */
   static final int PATIENCE = 60;
   private static final int FADE_IN_AFTER_SCARE = 6;

   private volatile Phase phase = Phase.OFF;
   private float world = 1.0F;
   private int ticks;
   private int limit;
   private float rise;
   private boolean onHold;
   @Nullable
   private SingleSound next;

   public enum Phase {
      OFF,
      FADING_OUT,
      SILENT,
      SINGLE_SOUND,
      FADING_IN
   }

   /** What the client has to be able to do. */
   public interface Speakers {
      /** 0 is silent, 1 is whatever the player has set. */
      void setVolume(float volume);

      /** Pauses everything that is still playing, mainly music and loops. */
      void hold();

      void release();

      void play(SingleSound sound);
   }

   public Phase phase() {
      return this.phase;
   }

   public void begin(int length) {
      if (this.phase == Phase.OFF) {
         this.ticks = 0;
         this.limit = Math.max(FADE_OUT, length) + PATIENCE;
         this.next = null;
         this.phase = Phase.FADING_OUT;
      }
   }

   /** Without a sound the world just comes back quickly, because something has happened that should be heard. */
   public void end(@Nullable SingleSound sound) {
      if (this.phase != Phase.FADING_OUT && this.phase != Phase.SILENT) {
         return;
      }
      if (sound == null) {
         this.fadeIn(FADE_IN_AFTER_SCARE);
      } else {
         this.next = sound;
         this.ticks = 0;
         this.world = 0.0F;
         this.phase = Phase.SINGLE_SOUND;
      }
   }

   public void tick(Speakers speakers, boolean scared) {
      if (this.phase == Phase.OFF) {
         return;
      }
      this.ticks++;
      if (scared && this.phase != Phase.FADING_IN) {
         this.fadeIn(FADE_IN_AFTER_SCARE);
      }
      switch (this.phase) {
         case FADING_OUT -> {
            this.world = Math.max(0.0F, 1.0F - (float) this.ticks / FADE_OUT);
            speakers.setVolume(this.world * this.world);
            if (this.ticks >= FADE_OUT) {
               this.phase = Phase.SILENT;
            }
         }
         case SILENT -> {
            speakers.setVolume(0.0F);
            if (this.ticks >= this.limit) {
               this.fadeIn(FADE_IN);
            }
         }
         case SINGLE_SOUND -> {
            if (this.ticks == 1) {
               speakers.setVolume(0.0F);
               speakers.hold();
               this.onHold = true;
            } else if (this.ticks == 2) {
               speakers.setVolume(1.0F);
               speakers.play(this.next);
            } else if (this.ticks >= HOLD) {
               this.fadeIn(FADE_IN);
               speakers.setVolume(0.0F);
               this.releaseIfHeld(speakers);
            }
         }
         case FADING_IN -> {
            this.world = Math.min(1.0F, this.world + this.rise);
            speakers.setVolume(this.world * this.world);
            this.releaseIfHeld(speakers);
            if (this.world >= 1.0F) {
               this.phase = Phase.OFF;
            }
         }
         default -> {
         }
      }
   }

   private void fadeIn(int length) {
      this.rise = 1.0F / length;
      this.phase = Phase.FADING_IN;
   }

   /** Everything back to normal at once. */
   public void stop(Speakers speakers) {
      if (this.phase != Phase.OFF) {
         this.phase = Phase.OFF;
         this.world = 1.0F;
         speakers.setVolume(1.0F);
         this.releaseIfHeld(speakers);
      }
   }

   private void releaseIfHeld(Speakers speakers) {
      if (this.onHold) {
         this.onHold = false;
         speakers.release();
      }
   }

   /**
    * Whether a sound that is about to begin is dropped, so that it does not show up in the subtitles either. Music,
    * records and loops go on unheard instead, because they have to be there afterwards.
    */
   public boolean drops(@Nullable SoundSource source, boolean looping) {
      if (goesOn(source, looping)) {
         return false;
      }
      // Clicks in menus are heard again as soon as the volume is up.
      return this.phase == Phase.SILENT || this.phase == Phase.SINGLE_SOUND && source != SoundSource.MASTER;
   }

   /** Whether a sound that has just begun has to wait until the world is back. */
   public boolean holds(@Nullable SoundSource source, boolean looping) {
      return this.phase == Phase.SINGLE_SOUND && goesOn(source, looping);
   }

   private static boolean goesOn(@Nullable SoundSource source, boolean looping) {
      return looping || source == SoundSource.MUSIC || source == SoundSource.RECORDS;
   }
}
