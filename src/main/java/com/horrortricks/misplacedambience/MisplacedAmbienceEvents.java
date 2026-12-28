package com.horrortricks.misplacedambience;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent.Post;

@EventBusSubscriber(modid = "misplacedambience")
public final class MisplacedAmbienceEvents {
   private static final int DEBUG_COMMAND_PERMISSION_LEVEL = 2;
   private static final int SURVEY_VERTICAL_RANGE = 6;
   private static final int SHORT_RETRY_MIN_TICKS = 600;
   private static final int SHORT_RETRY_MAX_TICKS = 1200;
   static final SoundSource SOURCE = SoundSource.AMBIENT;
   private static final MisplacedAmbienceSound[] OPEN_AIR_FALLBACK_SOUNDS = new MisplacedAmbienceSound[]{
      MisplacedAmbienceSound.CAVE_AMBIENCE,
      MisplacedAmbienceSound.WOODEN_DOOR_OPEN,
      MisplacedAmbienceSound.CHEST_OPEN,
      MisplacedAmbienceSound.WOODEN_TRAPDOOR_OPEN,
      MisplacedAmbienceSound.BARREL_OPEN,
      MisplacedAmbienceSound.ARMOR_STAND_CREAK
   };
   /** Short sounds that work on their own after a silence. */
   private static final Set<MisplacedAmbienceSound> SINGLE_SOUNDS = EnumSet.of(
      MisplacedAmbienceSound.WOODEN_DOOR_OPEN,
      MisplacedAmbienceSound.WOODEN_DOOR_CLOSE,
      MisplacedAmbienceSound.IRON_DOOR_OPEN,
      MisplacedAmbienceSound.CHEST_OPEN,
      MisplacedAmbienceSound.CHEST_CLOSE,
      MisplacedAmbienceSound.BARREL_OPEN,
      MisplacedAmbienceSound.WOODEN_TRAPDOOR_OPEN,
      MisplacedAmbienceSound.FENCE_GATE_OPEN,
      MisplacedAmbienceSound.LEVER_CLICK,
      MisplacedAmbienceSound.ARMOR_STAND_CREAK
   );
   private static final Map<UUID, Long> NEXT_TRIGGER_GAME_TIME = new HashMap<>();

   private static final SuggestionProvider<CommandSourceStack> SOUND_SUGGESTIONS = (context, builder) -> {
      for (MisplacedAmbienceSound sound : MisplacedAmbienceSound.values()) {
         builder.suggest(sound.configKey());
      }
      return builder.buildFuture();
   };

   private MisplacedAmbienceEvents() {
   }

   @SubscribeEvent
   public static void onLevelTick(Post event) {
      if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) {
         return;
      }
      if (!MisplacedAmbienceConfig.ENABLED.get() || !MisplacedAmbienceHauntedBridge.isAutoTriggerAllowed()) {
         return;
      }
      long overworldTime = level.getGameTime();
      for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
         if (MisplacedAmbienceMoments.isBusy(player)) {
            postpone(player, overworldTime);
            continue;
         }
         processTimer(player.serverLevel(), player, overworldTime);
      }
   }

   @SubscribeEvent
   public static void onPlayerLoggedOut(PlayerLoggedOutEvent event) {
      NEXT_TRIGGER_GAME_TIME.remove(event.getEntity().getUUID());
   }

   @SubscribeEvent
   public static void onServerStopped(ServerStoppedEvent event) {
      NEXT_TRIGGER_GAME_TIME.clear();
   }

   @SubscribeEvent
   public static void onRegisterCommands(RegisterCommandsEvent event) {
      register(event.getDispatcher());
   }

   private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
      dispatcher.register(
         Commands.literal("misplacedambience")
            .requires(source -> source.hasPermission(DEBUG_COMMAND_PERMISSION_LEVEL))
            .then(
               Commands.literal("trigger")
                  .executes(ctx -> triggerForPlayers(ctx.getSource(), resolveDefaultTargets(ctx.getSource()), null))
                  .then(
                     Commands.literal("targets")
                        .then(
                           Commands.argument("targets", EntityArgument.players())
                              .executes(ctx -> triggerForPlayers(ctx.getSource(), EntityArgument.getPlayers(ctx, "targets"), null))
                              .then(
                                 Commands.argument("sound", StringArgumentType.word())
                                    .suggests(SOUND_SUGGESTIONS)
                                    .executes(ctx -> triggerForPlayers(
                                       ctx.getSource(),
                                       EntityArgument.getPlayers(ctx, "targets"),
                                       StringArgumentType.getString(ctx, "sound")
                                    ))
                              )
                        )
                  )
                  .then(
                     Commands.argument("sound", StringArgumentType.word())
                        .suggests(SOUND_SUGGESTIONS)
                        .executes(ctx -> triggerForPlayers(
                           ctx.getSource(),
                           resolveDefaultTargets(ctx.getSource()),
                           StringArgumentType.getString(ctx, "sound")
                        ))
                  )
                  .then(MisplacedAmbienceMoments.command(MisplacedAmbienceMoment.OPEN_DOOR))
                  .then(MisplacedAmbienceMoments.command(MisplacedAmbienceMoment.ECHO))
                  .then(MisplacedAmbienceMoments.command(MisplacedAmbienceMoment.SILENCE))
                  .then(MisplacedAmbienceMoments.command(MisplacedAmbienceMoment.SOMEONE_HOME))
            )
      );
   }

   static Collection<ServerPlayer> resolveDefaultTargets(CommandSourceStack source) {
      MinecraftServer server = source.getServer();
      List<ServerPlayer> all = server.getPlayerList().getPlayers();
      if (!all.isEmpty()) {
         return all;
      }
      return List.of();
   }

   private static int triggerForPlayers(CommandSourceStack source, Collection<ServerPlayer> targets, @Nullable String soundKey) {
      if (targets.isEmpty()) {
         source.sendFailure(Component.literal("No target players online for misplaced ambience."));
         return 0;
      }
      MisplacedAmbienceSound forced = null;
      if (soundKey != null) {
         forced = findByConfigKey(soundKey);
         if (forced == null) {
            source.sendFailure(Component.literal("Unknown sound '" + soundKey + "'."));
            return 0;
         }
      }

      int playedCount = 0;
      MisplacedAmbienceSound lastSound = null;
      for (ServerPlayer player : targets) {
         MisplacedAmbienceSound played = triggerAmbience(player.serverLevel(), player, forced);
         if (played != null) {
            playedCount++;
            lastSound = played;
         }
      }
      if (playedCount == 0) {
         source.sendFailure(Component.literal("Could not play misplaced ambience (no eligible sound or valid position)."));
         return 0;
      }
      int finalPlayed = playedCount;
      String soundLabel = forced != null ? forced.configKey() : (lastSound != null ? lastSound.configKey() : "ambient");
      source.sendSuccess(
         () -> Component.literal("Played misplaced ambience '" + soundLabel + "' near " + finalPlayed + " player(s)."),
         true
      );
      return playedCount;
   }

   private static void processTimer(ServerLevel level, ServerPlayer player, long overworldTime) {
      UUID id = player.getUUID();
      Long next = NEXT_TRIGGER_GAME_TIME.get(id);
      if (next == null) {
         scheduleNext(id, overworldTime, player.getRandom());
      } else if (overworldTime >= next) {
         MisplacedAmbienceSound played = triggerAmbience(level, player, null);
         if (played != null) {
            scheduleNext(id, overworldTime, player.getRandom());
         } else {
            scheduleShortRetry(id, overworldTime, player.getRandom());
         }
      }
   }

   private static void scheduleNext(UUID id, long overworldTime, RandomSource random) {
      int min = MisplacedAmbienceHauntedBridge.scaleIntervalTicks(MisplacedAmbienceConfig.MIN_INTERVAL_TICKS.get());
      int max = MisplacedAmbienceHauntedBridge.scaleIntervalTicks(
         Math.max(MisplacedAmbienceConfig.MIN_INTERVAL_TICKS.get(), MisplacedAmbienceConfig.MAX_INTERVAL_TICKS.get())
      );
      if (min == Integer.MAX_VALUE || max == Integer.MAX_VALUE) {
         return;
      }
      int delay = randomInclusive(random, Math.min(min, max), Math.max(min, max));
      NEXT_TRIGGER_GAME_TIME.put(id, overworldTime + delay);
   }

   private static void scheduleShortRetry(UUID id, long overworldTime, RandomSource random) {
      int delay = randomInclusive(random, SHORT_RETRY_MIN_TICKS, SHORT_RETRY_MAX_TICKS);
      NEXT_TRIGGER_GAME_TIME.put(id, overworldTime + delay);
   }

   /** Keeps the single sounds away from a longer event. */
   static void postpone(ServerPlayer player, long overworldTime) {
      Long next = NEXT_TRIGGER_GAME_TIME.get(player.getUUID());
      if (next != null && next < overworldTime + SHORT_RETRY_MIN_TICKS) {
         scheduleShortRetry(player.getUUID(), overworldTime, player.getRandom());
      }
   }

   private static int randomInclusive(RandomSource random, int min, int max) {
      long range = (long) max - min + 1L;
      return min + (int) Math.floorMod(random.nextLong(), range);
   }

   @Nullable
   private static MisplacedAmbienceSound triggerAmbience(ServerLevel level, ServerPlayer player, @Nullable MisplacedAmbienceSound forcedSound) {
      RandomSource random = player.getRandom();
      if (forcedSound != null) {
         BlockPos pos = null;
         if (forcedSound.requiresNearbyBlock()) {
            List<BlockPos> realMatches = surveyBlocks(level, player).get(forcedSound);
            if (realMatches != null && !realMatches.isEmpty()) {
               pos = realMatches.get(random.nextInt(realMatches.size()));
            }
         }
         if (pos == null) {
            pos = findBehindFallbackPos(level, player, random);
         }
         if (pos == null) {
            pos = findRandomValidPos(level, player, random);
         }
         if (pos == null) {
            return null;
         }
         playSoundAt(level, player, random, forcedSound, pos);
         return forcedSound;
      }

      List<Candidate> candidates = buildCandidates(level, player, random);
      if (!candidates.isEmpty()) {
         Candidate chosen = pickWeightedCandidate(level, player, candidates, random);
         playSoundAt(level, player, random, chosen.sound(), chosen.pos());
         return chosen.sound();
      }

      // Open-Air / OneBlock fallback: play a subtle creepy sound 5..9 b behind the player instead of going silent!
      if (MisplacedAmbienceConfig.ENABLE_OPEN_AIR_FALLBACK.get()) {
         MisplacedAmbienceSound fallbackSound = pickOpenAirFallbackSound(random);
         if (fallbackSound != null) {
            BlockPos pos = findBehindFallbackPos(level, player, random);
            if (pos != null) {
               playSoundAt(level, player, random, fallbackSound, pos);
               return fallbackSound;
            }
         }
      }
      return null;
   }

   /** The one sound after a silence: something real nearby if possible, otherwise somewhere behind the player. */
   @Nullable
   static Candidate pickSingleSound(ServerLevel level, ServerPlayer player) {
      RandomSource random = player.getRandom();
      List<Candidate> candidates = buildCandidates(level, player, random);
      candidates.removeIf(candidate -> !SINGLE_SOUNDS.contains(candidate.sound()) || !isSoundEnabled(candidate.sound()));
      if (!candidates.isEmpty()) {
         return pickWeightedCandidate(level, player, candidates, random);
      }
      List<MisplacedAmbienceSound> pool = new ArrayList<>();
      for (MisplacedAmbienceSound sound : OPEN_AIR_FALLBACK_SOUNDS) {
         if (SINGLE_SOUNDS.contains(sound) && isSoundEnabled(sound)) {
            pool.add(sound);
         }
      }
      BlockPos pos = pool.isEmpty() ? null : findBehindFallbackPos(level, player, random);
      return pos == null ? null : new Candidate(pool.get(random.nextInt(pool.size())), pos);
   }

   @Nullable
   private static MisplacedAmbienceSound pickOpenAirFallbackSound(RandomSource random) {
      List<MisplacedAmbienceSound> pool = new ArrayList<>();
      for (MisplacedAmbienceSound s : OPEN_AIR_FALLBACK_SOUNDS) {
         if (isSoundEnabled(s)) {
            pool.add(s);
         }
      }
      if (pool.isEmpty()) {
         for (MisplacedAmbienceSound s : MisplacedAmbienceSound.values()) {
            if (isSoundEnabled(s)) {
               pool.add(s);
            }
         }
      }
      if (pool.isEmpty()) {
         return null;
      }
      return pool.get(random.nextInt(pool.size()));
   }

   @Nullable
   private static BlockPos findBehindFallbackPos(ServerLevel level, ServerPlayer player, RandomSource random) {
      Vec3 look = player.getLookAngle();
      double horiz = Math.hypot(look.x, look.z);
      double backX;
      double backZ;
      if (horiz > 1.0E-4) {
         backX = -look.x / horiz;
         backZ = -look.z / horiz;
      } else {
         double a = random.nextDouble() * Math.PI * 2.0;
         backX = Math.cos(a);
         backZ = Math.sin(a);
      }

      for (int attempt = 0; attempt < 6; attempt++) {
         double spreadRad = Math.toRadians((random.nextDouble() * 2.0 - 1.0) * 55.0);
         double cos = Math.cos(spreadRad);
         double sin = Math.sin(spreadRad);
         double dirX = backX * cos - backZ * sin;
         double dirZ = backX * sin + backZ * cos;
         double dist = 5.0 + random.nextDouble() * 4.0; // 5..9 blocks behind player
         int x = (int) Math.floor(player.getX() + dirX * dist);
         int z = (int) Math.floor(player.getZ() + dirZ * dist);
         BlockPos pos = findValidPos(level, x, player.getBlockY(), z);
         if (pos != null) {
            return pos;
         }
      }
      return findRandomValidPos(level, player, random);
   }

   private static List<Candidate> buildCandidates(ServerLevel level, ServerPlayer player, RandomSource random) {
      List<Candidate> candidates = new ArrayList<>();
      if (anyBlockSoundEnabled()) {
         for (Entry<MisplacedAmbienceSound, List<BlockPos>> entry : surveyBlocks(level, player).entrySet()) {
            if (!isSoundEnabled(entry.getKey())) {
               continue;
            }
            for (BlockPos pos : entry.getValue()) {
               candidates.add(new Candidate(entry.getKey(), pos));
            }
         }
      }

      if (isSoundEnabled(MisplacedAmbienceSound.CAVE_AMBIENCE) && isCaveLike(level, player)) {
         addRandomPositionCandidate(candidates, level, player, random, MisplacedAmbienceSound.CAVE_AMBIENCE);
      }

      if (isSoundEnabled(MisplacedAmbienceSound.WATER_DRIP) && isWaterDripLike(level, player)) {
         addRandomPositionCandidate(candidates, level, player, random, MisplacedAmbienceSound.WATER_DRIP);
      }

      if (isSoundEnabled(MisplacedAmbienceSound.ARMOR_STAND_CREAK)) {
         for (BlockPos pos : findNearbyArmorStands(level, player)) {
            candidates.add(new Candidate(MisplacedAmbienceSound.ARMOR_STAND_CREAK, pos));
         }
      }

      if (isSoundEnabled(MisplacedAmbienceSound.DISTANT_MINING)) {
         BlockPos pos = findDistantMiningPos(level, player);
         if (pos != null) {
            candidates.add(new Candidate(MisplacedAmbienceSound.DISTANT_MINING, pos));
         }
      }

      return candidates;
   }

   private static boolean isSoundEnabled(MisplacedAmbienceSound sound) {
      return MisplacedAmbienceConfig.SOUND_ENABLED.get(sound).get();
   }

   private static void addRandomPositionCandidate(
      List<Candidate> candidates, ServerLevel level, ServerPlayer player, RandomSource random, MisplacedAmbienceSound sound
   ) {
      BlockPos pos = findRandomValidPos(level, player, random);
      if (pos != null) {
         candidates.add(new Candidate(sound, pos));
      }
   }

   private static Candidate pickWeightedCandidate(
      ServerLevel level, ServerPlayer player, List<Candidate> candidates, RandomSource random
   ) {
      Vec3 look = player.getLookAngle();
      double lookHorizontalLength = Math.sqrt(look.x * look.x + look.z * look.z);
      Vec3 eyePos = player.getEyePosition();
      double biasStrength = MisplacedAmbienceConfig.UNSEEN_SOURCE_BIAS_STRENGTH.get();
      double[] weights = new double[candidates.size()];
      double total = 0.0;

      for (int i = 0; i < candidates.size(); i++) {
         Candidate candidate = candidates.get(i);
         BlockPos pos = candidate.pos();
         double dx = pos.getX() + 0.5 - player.getX();
         double dz = pos.getZ() + 0.5 - player.getZ();
         double horizontalLength = Math.sqrt(dx * dx + dz * dz);
         double behindness = 0.0;
         if (horizontalLength > 1.0E-4 && lookHorizontalLength > 1.0E-4) {
            double dot = (dx * look.x + dz * look.z) / (horizontalLength * lookHorizontalLength);
            behindness = -dot;
         }

         boolean inFrontHemisphere = behindness < 0.0;
         boolean unseen;
         if (inFrontHemisphere) {
            Vec3 candidateEyePos = new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            unseen = !hasLineOfSight(level, eyePos, candidateEyePos);
         } else {
            unseen = true;
         }

         double behindBonus = Math.max(0.0, behindness) * 3.0;
         double unseenBonus = unseen ? 3.0 : 0.0;
         double baseWeight = candidate.sound() == MisplacedAmbienceSound.DISTANT_MINING
            ? MisplacedAmbienceConfig.DISTANT_MINING_WEIGHT.get()
            : 1.0;
         double weight = Math.max(baseWeight * (1.0 + biasStrength * (behindBonus + unseenBonus)), 0.01);
         weights[i] = weight;
         total += weight;
      }

      double roll = random.nextDouble() * total;
      double accumulated = 0.0;
      for (int i = 0; i < candidates.size(); i++) {
         accumulated += weights[i];
         if (roll < accumulated) {
            return candidates.get(i);
         }
      }
      return candidates.get(candidates.size() - 1);
   }

   private static boolean hasLineOfSight(ServerLevel level, Vec3 from, Vec3 to) {
      BlockHitResult result = level.clip(new ClipContext(from, to, Block.COLLIDER, Fluid.NONE, CollisionContext.empty()));
      return result.getType() == Type.MISS;
   }

   private static boolean isWaterDripLike(ServerLevel level, ServerPlayer player) {
      BlockPos pos = player.blockPosition();
      return !level.canSeeSky(pos) && level.getBrightness(LightLayer.SKY, pos) <= MisplacedAmbienceConfig.WATER_DRIP_MAX_SKY_LIGHT.get();
   }

   private static List<BlockPos> findNearbyArmorStands(ServerLevel level, ServerPlayer player) {
      double radius = Math.max(MisplacedAmbienceConfig.MIN_RADIUS.get(), MisplacedAmbienceConfig.MAX_RADIUS.get());
      AABB area = player.getBoundingBox().inflate(radius);
      List<BlockPos> positions = new ArrayList<>();
      for (ArmorStand stand : level.getEntitiesOfClass(ArmorStand.class, area)) {
         positions.add(stand.blockPosition());
      }
      return positions;
   }

   @Nullable
   private static BlockPos findDistantMiningPos(ServerLevel level, ServerPlayer player) {
      BlockPos anchor = player.getRespawnPosition();
      ResourceKey<Level> anchorDimension = player.getRespawnDimension();
      if (anchor != null && anchorDimension == level.dimension()) {
         double distance = Math.sqrt(player.blockPosition().distSqr(anchor));
         if (distance < MisplacedAmbienceConfig.DISTANT_MINING_MIN_DISTANCE.get()) {
            return null;
         }
         double dx = anchor.getX() - player.getX();
         double dz = anchor.getZ() - player.getZ();
         double horizontalLength = Math.sqrt(dx * dx + dz * dz);
         if (horizontalLength < 1.0E-4) {
            return null;
         }
         double minRadius = MisplacedAmbienceConfig.MIN_RADIUS.get();
         double maxRadius = Math.max(minRadius, MisplacedAmbienceConfig.MAX_RADIUS.get());
         double distanceOut = minRadius + player.getRandom().nextDouble() * (maxRadius - minRadius);
         int x = (int) Math.floor(player.getX() + dx / horizontalLength * distanceOut);
         int z = (int) Math.floor(player.getZ() + dz / horizontalLength * distanceOut);
         return findValidPos(level, x, player.getBlockY(), z);
      }
      return null;
   }

   private static Map<MisplacedAmbienceSound, List<BlockPos>> surveyBlocks(ServerLevel level, ServerPlayer player) {
      Map<MisplacedAmbienceSound, List<BlockPos>> matches = new EnumMap<>(MisplacedAmbienceSound.class);
      int radius = (int) Math.ceil(Math.max(MisplacedAmbienceConfig.MIN_RADIUS.get(), MisplacedAmbienceConfig.MAX_RADIUS.get()));
      BlockPos center = player.blockPosition();
      MutableBlockPos cursor = new MutableBlockPos();
      MisplacedAmbienceSound[] sounds = MisplacedAmbienceSound.values();

      for (int dx = -radius; dx <= radius; dx++) {
         for (int dz = -radius; dz <= radius; dz++) {
            for (int dy = -SURVEY_VERTICAL_RANGE; dy <= SURVEY_VERTICAL_RANGE; dy++) {
               cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
               if (level.isInWorldBounds(cursor) && level.isLoaded(cursor)) {
                  BlockState state = level.getBlockState(cursor);
                  for (MisplacedAmbienceSound sound : sounds) {
                     if (sound.requiresNearbyBlock() && sound.matchesBlock(state)) {
                        matches.computeIfAbsent(sound, unused -> new ArrayList<>()).add(cursor.immutable());
                     }
                  }
               }
            }
         }
      }
      return matches;
   }

   private static boolean anyBlockSoundEnabled() {
      for (MisplacedAmbienceSound sound : MisplacedAmbienceSound.values()) {
         if (sound.requiresNearbyBlock() && MisplacedAmbienceConfig.SOUND_ENABLED.get(sound).get()) {
            return true;
         }
      }
      return false;
   }

   private static boolean isCaveLike(ServerLevel level, ServerPlayer player) {
      BlockPos pos = player.blockPosition();
      return !level.canSeeSky(pos) && pos.getY() <= MisplacedAmbienceConfig.CAVE_AMBIENCE_MAX_Y.get();
   }

   @Nullable
   private static MisplacedAmbienceSound findByConfigKey(String key) {
      for (MisplacedAmbienceSound sound : MisplacedAmbienceSound.values()) {
         if (sound.configKey().equalsIgnoreCase(key)) {
            return sound;
         }
      }
      return null;
   }

   private static void playSoundAt(ServerLevel level, ServerPlayer player, RandomSource random, MisplacedAmbienceSound sound, BlockPos pos) {
      Loudness loudness = loudness(level, player, random, pos);
      level.playSound(
         null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, sound.soundEvent(), SOURCE, loudness.volume(), loudness.pitch()
      );
   }

   static Loudness loudness(ServerLevel level, @Nullable ServerPlayer player, RandomSource random, BlockPos pos) {
      float volume = (1.0F + random.nextFloat() * 0.25F) * MisplacedAmbienceConfig.VOLUME.get().floatValue();
      float pitch = 0.9F + random.nextFloat() * 0.2F;
      return player == null ? new Loudness(volume, pitch) : muffle(level, player, pos, volume, pitch);
   }

   static Loudness muffle(ServerLevel level, ServerPlayer player, BlockPos pos, float volume, float pitch) {
      if (MisplacedAmbienceConfig.WALL_MUFFLING_ENABLED.get() && isOccludedBehindWall(level, player, pos)) {
         volume *= MisplacedAmbienceConfig.WALL_MUFFLE_VOLUME_MULTIPLIER.get().floatValue();
         pitch *= MisplacedAmbienceConfig.WALL_MUFFLE_PITCH_MULTIPLIER.get().floatValue();
      }
      return new Loudness(volume, pitch);
   }

   private static boolean isOccludedBehindWall(ServerLevel level, ServerPlayer player, BlockPos soundPos) {
      Vec3 eye = player.getEyePosition();
      Vec3 target = Vec3.atCenterOf(soundPos);
      if (eye.distanceToSqr(target) < 1.5) {
         return false;
      }
      BlockHitResult hit = level.clip(new ClipContext(eye, target, Block.COLLIDER, Fluid.NONE, CollisionContext.empty()));
      return hit.getType() == Type.BLOCK && !hit.getBlockPos().equals(soundPos);
   }

   private static BlockPos findRandomValidPos(ServerLevel level, ServerPlayer player, RandomSource random) {
      double minRadius = MisplacedAmbienceConfig.MIN_RADIUS.get();
      double maxRadius = Math.max(minRadius, MisplacedAmbienceConfig.MAX_RADIUS.get());
      double angle = random.nextDouble() * Math.PI * 2.0;
      double distance = minRadius + random.nextDouble() * (maxRadius - minRadius);
      int x = (int) Math.floor(player.getX() + Math.cos(angle) * distance);
      int z = (int) Math.floor(player.getZ() + Math.sin(angle) * distance);
      int baseY = player.getBlockY();
      return findValidPos(level, x, baseY, z);
   }

   private static BlockPos findValidPos(ServerLevel level, int x, int baseY, int z) {
      for (int dy = 2; dy >= -8; dy--) {
         BlockPos pos = new BlockPos(x, baseY + dy, z);
         if (level.isInWorldBounds(pos) && level.isLoaded(pos)) {
            BlockState state = level.getBlockState(pos);
            if (state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty()) {
               return pos;
            }
         }
      }
      return null;
   }

   record Candidate(MisplacedAmbienceSound sound, BlockPos pos) {
   }

   record Loudness(float volume, float pitch) {
   }
}
