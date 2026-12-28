package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.PlayerMemory;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent.Post;

/** Decides when one of the longer events happens to a player, and keeps the running ones going. */
@EventBusSubscriber(modid = "misplacedambience")
final class MisplacedAmbienceMoments {
   static final int STEP = 20;
   /** Two of these never follow each other closely. */
   static final int REST = 6000;
   private static final int FORGET_INTERVAL = 1200;
   private static final Map<UUID, Performance> RUNNING = new HashMap<>();

   private MisplacedAmbienceMoments() {
   }

   /** Something that goes on for a while. Returns false once it is over. */
   interface Performance {
      boolean tick(ServerPlayer player);

      /** Called when it is cut short from outside. */
      default void stop(ServerPlayer player) {
      }
   }

   static boolean isBusy(ServerPlayer player) {
      return RUNNING.containsKey(player.getUUID());
   }

   @SubscribeEvent
   public static void onLevelTick(Post event) {
      if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) {
         return;
      }
      MinecraftServer server = level.getServer();
      MisplacedAmbienceDoor.tick(server);
      List<ServerPlayer> players = server.getPlayerList().getPlayers();
      for (ServerPlayer player : players) {
         Performance performance = RUNNING.get(player.getUUID());
         if (performance == null) {
            continue;
         }
         if (!player.isAlive()) {
            performance.stop(player);
            RUNNING.remove(player.getUUID());
         } else if (!performance.tick(player)) {
            RUNNING.remove(player.getUUID());
         }
      }
      if (server.getTickCount() % FORGET_INTERVAL == 0) {
         MisplacedAmbienceData.get(server).forgetOldTakes(level.getGameTime());
      }
      if (server.getTickCount() % STEP != 0 || !isAllowed()) {
         return;
      }
      for (ServerPlayer player : players) {
         advance(player);
      }
   }

   private static boolean isAllowed() {
      return MisplacedAmbienceConfig.ENABLED.get() && MisplacedAmbienceHauntedBridge.isAutoTriggerAllowed();
   }

   static boolean isEnabled(MisplacedAmbienceMoment moment) {
      return MisplacedAmbienceConfig.MOMENT_ENABLED.get(moment).get();
   }

   /** One second of play for one player. */
   static void advance(ServerPlayer player) {
      if (!player.isAlive() || player.isSpectator()) {
         return;
      }
      MisplacedAmbienceData data = MisplacedAmbienceData.get(player.server);
      PlayerMemory memory = data.player(player.getUUID());
      memory.played += STEP;
      data.setDirty();
      MisplacedAmbienceHome.noticePlayerAtHome(player, memory);

      List<MisplacedAmbienceMoment> ready = new ArrayList<>();
      for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
         if (!isEnabled(moment)) {
            continue;
         }
         Long due = memory.due.get(moment);
         if (due == null) {
            memory.due.put(moment, memory.played + delay(moment, player.getRandom(), 0.5, 1.0));
         } else if (memory.played >= due && memory.played >= memory.retryAt.getOrDefault(moment, 0L)) {
            ready.add(moment);
         }
      }
      if (ready.isEmpty() || memory.played < memory.restUntil || isBusy(player) || player.isSleeping()) {
         return;
      }
      Util.shuffle(ready, player.getRandom());
      for (MisplacedAmbienceMoment moment : ready) {
         if (start(moment, player, false) != null) {
            memory.due.put(moment, memory.played + delay(moment, player.getRandom(), 0.7, 1.3));
            memory.restUntil = memory.played + REST;
            return;
         }
         memory.retryAt.put(moment, memory.played + retryAfter(moment));
      }
   }

   private static long delay(MisplacedAmbienceMoment moment, RandomSource random, double from, double to) {
      long ticks = MisplacedAmbienceConfig.MOMENT_MINUTES.get(moment).get() * 1200L;
      int scaled = MisplacedAmbienceHauntedBridge.scaleIntervalTicks((int) Math.min(Integer.MAX_VALUE, ticks));
      return Math.round(scaled * (from + random.nextDouble() * (to - from)));
   }

   /** Looking for a door or a house costs a little, so it is not repeated every second. */
   private static int retryAfter(MisplacedAmbienceMoment moment) {
      return switch (moment) {
         case OPEN_DOOR, SILENCE -> 200;
         case ECHO -> 100;
         case SOMEONE_HOME -> 60;
      };
   }

   /**
    * Starts an event if everything it needs is there, and returns a line for the command that says what happens now.
    * Returns null if it is not possible here.
    */
   @Nullable
   static Component start(MisplacedAmbienceMoment moment, ServerPlayer player, boolean forced) {
      ServerLevel level = player.serverLevel();
      PlayerMemory memory = MisplacedAmbienceData.get(player.server).player(player.getUUID());
      Performance performance = null;
      Component line;
      switch (moment) {
         case OPEN_DOOR -> {
            BlockPos pos = MisplacedAmbienceDoor.open(level, player);
            if (pos == null) {
               return null;
            }
            line = text(
               "openDoor.started",
               "The door at %s %s %s is open now. It closes once somebody has seen it and looks away.",
               pos.getX(), pos.getY(), pos.getZ()
            );
         }
         case ECHO -> {
            MisplacedAmbienceEcho.Playback playback = MisplacedAmbienceEcho.start(player, memory, forced);
            if (playback == null) {
               return null;
            }
            performance = playback;
            BlockPos pos = BlockPos.containing(playback.take.notes().get(0).pos());
            line = text(
               "echo.started",
               "%s hears %s of their own sounds again, from %s %s %s.",
               player.getDisplayName(), playback.take.notes().size(), pos.getX(), pos.getY(), pos.getZ()
            );
         }
         case SILENCE -> {
            performance = MisplacedAmbienceSilence.start(level, player, forced);
            line = text("silence.started", "%s hears nothing for about ten seconds, then one sound.", player.getDisplayName());
         }
         case SOMEONE_HOME -> {
            performance = MisplacedAmbienceHome.start(level, player, memory, forced);
            line = text("someoneHome.started", "Somebody is in the house of %s. Opening a door ends it.", player.getDisplayName());
         }
         default -> throw new IllegalStateException();
      }
      if (moment != MisplacedAmbienceMoment.OPEN_DOOR) {
         if (performance == null) {
            return null;
         }
         run(player, performance);
      }
      MisplacedAmbienceEvents.postpone(player, player.server.overworld().getGameTime());
      return line;
   }

   static void run(ServerPlayer player, Performance performance) {
      Performance previous = RUNNING.put(player.getUUID(), performance);
      if (previous != null) {
         previous.stop(player);
      }
   }

   private static Component whyNot(MisplacedAmbienceMoment moment, ServerPlayer player) {
      return switch (moment) {
         case OPEN_DOOR -> text(
            "openDoor.failed",
            "Near %s there is no closed wooden door that is out of sight, without redstone and away from monsters and animals.",
            player.getDisplayName()
         );
         case ECHO -> text("echo.failed", "%s has not made enough sounds in this dimension yet.", player.getDisplayName());
         case SILENCE -> text("silence.failed", "%s does not have Haunted Sounds installed, so nothing can go quiet there.", player.getDisplayName());
         case SOMEONE_HOME -> text(
            "someoneHome.failed",
            "%s has to stand outside, close to the door of their closed and empty house. It needs their bed or spawn point and a chest, barrel or furnace.",
            player.getDisplayName()
         );
      };
   }

   /** The English line is shown if the player does not have the mod. */
   private static MutableComponent text(String key, String english, Object... args) {
      return Component.translatableWithFallback("commands.misplacedambience." + key, english, args);
   }

   static LiteralArgumentBuilder<CommandSourceStack> command(MisplacedAmbienceMoment moment) {
      return Commands.literal(moment.configKey())
         .executes(ctx -> run(ctx.getSource(), moment, MisplacedAmbienceEvents.resolveDefaultTargets(ctx.getSource())))
         .then(
            Commands.argument("targets", EntityArgument.players())
               .executes(ctx -> run(ctx.getSource(), moment, EntityArgument.getPlayers(ctx, "targets")))
         );
   }

   private static int run(CommandSourceStack source, MisplacedAmbienceMoment moment, Collection<ServerPlayer> targets) {
      if (targets.isEmpty()) {
         source.sendFailure(text("noPlayers", "There is no player to do this to."));
         return 0;
      }
      int started = 0;
      for (ServerPlayer player : targets) {
         Component line = start(moment, player, true);
         if (line == null) {
            source.sendFailure(whyNot(moment, player));
         } else {
            started++;
            source.sendSuccess(() -> line, true);
         }
      }
      return started;
   }

   @SubscribeEvent
   public static void onPlayerLoggedOut(PlayerLoggedOutEvent event) {
      RUNNING.remove(event.getEntity().getUUID());
   }

   @SubscribeEvent
   public static void onServerStopped(ServerStoppedEvent event) {
      RUNNING.clear();
   }
}
