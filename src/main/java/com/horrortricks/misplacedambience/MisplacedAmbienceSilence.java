package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SilenceEndPayload;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SilenceStartPayload;
import com.horrortricks.misplacedambience.MisplacedAmbienceNetworking.SingleSound;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** The server side of the silence: when it may begin, when it has to break off, and which sound ends it. */
final class MisplacedAmbienceSilence implements MisplacedAmbienceMoments.Performance {
   /** Ten seconds plus the time in which the world fades out. */
   static final int LENGTH = 200 + MisplacedAmbienceHush.FADE_OUT;
   private static final int AFTERWARDS = MisplacedAmbienceHush.HOLD + MisplacedAmbienceHush.FADE_IN;
   private static final double ENEMY_RADIUS = 24.0;
   private static final double ENEMY_RADIUS_WHILE_SILENT = 14.0;

   private final boolean forced;
   private int ticks;

   private MisplacedAmbienceSilence(boolean forced) {
      this.forced = forced;
   }

   @Nullable
   static MisplacedAmbienceSilence start(ServerLevel level, ServerPlayer player, boolean forced) {
      if (!MisplacedAmbienceNetworking.canGoQuiet(player)) {
         return null;
      }
      if (!forced && (player.hurtTime > 0 || MisplacedAmbienceSight.isEnemyNear(level, player.blockPosition(), ENEMY_RADIUS))) {
         return null;
      }
      MisplacedAmbienceNetworking.send(player, new SilenceStartPayload(LENGTH));
      return new MisplacedAmbienceSilence(forced);
   }

   @Override
   public boolean tick(ServerPlayer player) {
      this.ticks++;
      if (this.ticks < LENGTH && this.isDangerous(player)) {
         this.stop(player);
         return false;
      }
      if (this.ticks == LENGTH) {
         MisplacedAmbienceNetworking.send(player, new SilenceEndPayload(Optional.ofNullable(pickSound(player))));
      }
      return this.ticks < LENGTH + AFTERWARDS;
   }

   /** Nobody should die because they could not hear a creeper. */
   private boolean isDangerous(ServerPlayer player) {
      return player.hurtTime > 0
         || !this.forced
            && this.ticks % 5 == 0
            && MisplacedAmbienceSight.isEnemyNear(player.serverLevel(), player.blockPosition(), ENEMY_RADIUS_WHILE_SILENT);
   }

   @Override
   public void stop(ServerPlayer player) {
      if (this.ticks < LENGTH) {
         MisplacedAmbienceNetworking.send(player, new SilenceEndPayload(Optional.empty()));
      }
   }

   @Nullable
   private static SingleSound pickSound(ServerPlayer player) {
      ServerLevel level = player.serverLevel();
      MisplacedAmbienceEvents.Candidate candidate = MisplacedAmbienceEvents.pickSingleSound(level, player);
      if (candidate == null) {
         return null;
      }
      BlockPos pos = candidate.pos();
      MisplacedAmbienceEvents.Loudness loudness = MisplacedAmbienceEvents.loudness(level, player, player.getRandom(), pos);
      return new SingleSound(
         BuiltInRegistries.SOUND_EVENT.wrapAsHolder(candidate.sound().soundEvent()),
         pos.getX() + 0.5,
         pos.getY() + 0.5,
         pos.getZ() + 0.5,
         loudness.volume(),
         loudness.pitch()
      );
   }
}
