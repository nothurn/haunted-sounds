package com.horrortricks.misplacedambience;

import com.mojang.logging.LogUtils;
import java.util.EnumMap;
import java.util.Map;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec.BooleanValue;
import net.neoforged.neoforge.common.ModConfigSpec.Builder;
import net.neoforged.neoforge.common.ModConfigSpec.DoubleValue;
import net.neoforged.neoforge.common.ModConfigSpec.IntValue;

public final class MisplacedAmbienceConfig {
   private static final Builder BUILDER = new Builder();

   public static final IntValue CONFIG_SCHEMA_VERSION = BUILDER.comment(
         "Internal config schema version for one-time safe default migrations (do not lower)."
      )
      .defineInRange("configSchemaVersion", 1, 1, 100);

   public static final BooleanValue ENABLED = BUILDER.comment("Master switch for the misplaced ambience effect.").define("enabled", true);

   public static final IntValue MIN_INTERVAL_TICKS = BUILDER.comment(
         new String[]{"Minimum ticks (20 ticks/second) between misplaced ambient sounds for a given player.", "Default of 4800 is 4 minutes."}
      )
      .defineInRange("minIntervalTicks", 4800, 20, Integer.MAX_VALUE);

   public static final IntValue MAX_INTERVAL_TICKS = BUILDER.comment(
         new String[]{"Maximum ticks (20 ticks/second) between misplaced ambient sounds for a given player.", "Default of 12000 is 10 minutes."}
      )
      .defineInRange("maxIntervalTicks", 12000, 20, Integer.MAX_VALUE);

   public static final DoubleValue MIN_RADIUS = BUILDER.comment("Minimum horizontal distance (in blocks) from the player the sound can play at.")
      .defineInRange("minRadius", 4.0, 1.0, 64.0);

   public static final DoubleValue MAX_RADIUS = BUILDER.comment("Maximum horizontal distance (in blocks) from the player the sound can play at.")
      .defineInRange("maxRadius", 12.0, 1.0, 64.0);

   public static final DoubleValue VOLUME = BUILDER.comment("Volume multiplier applied on top of each sound's own default volume.")
      .defineInRange("volume", 1.0, 0.0, 5.0);

   public static final BooleanValue WALL_MUFFLING_ENABLED = BUILDER.comment(
         "If true, sounds originating behind solid walls or closed doors are subtly muffled (lower volume & pitch)."
      )
      .define("wallMufflingEnabled", true);

   public static final DoubleValue WALL_MUFFLE_VOLUME_MULTIPLIER = BUILDER.comment(
         "Volume multiplier applied when a sound is occluded behind a wall/door. Default 0.74."
      )
      .defineInRange("wallMuffleVolumeMultiplier", 0.74, 0.1, 1.0);

   public static final DoubleValue WALL_MUFFLE_PITCH_MULTIPLIER = BUILDER.comment(
         "Pitch multiplier applied when a sound is occluded behind a wall/door. Default 0.88."
      )
      .defineInRange("wallMufflePitchMultiplier", 0.88, 0.5, 1.0);

   public static final BooleanValue ENABLE_OPEN_AIR_FALLBACK = BUILDER.comment(
         new String[]{
            "If true and no matching blocks/caves exist nearby (e.g. open OneBlock sky islands),",
            "plays an eerie enabled fallback sound 5..9 blocks behind the player instead of staying silent."
         }
      )
      .define("enableOpenAirFallback", true);

   public static final IntValue CAVE_AMBIENCE_MAX_Y = BUILDER.comment(
         new String[]{
            "The cave ambience burst is only eligible when the player has no sky access AND is at or",
            "below this Y level - default of 50 is a bit below sea level, well into typical cave depth,",
            "so it doesn't also trigger for someone merely standing indoors near the surface."
         }
      )
      .defineInRange("caveAmbienceMaxY", 50, -64, 320);

   public static final IntValue WATER_DRIP_MAX_SKY_LIGHT = BUILDER.comment(
         new String[]{
            "The water drip sound is only eligible when the player has no sky access AND the residual",
            "sky light level at their position is at or below this - default of 3 is quite dim, so it",
            "reads as a genuinely enclosed cave pocket rather than just under a thin roof."
         }
      )
      .defineInRange("waterDripMaxSkyLight", 3, 0, 15);

   public static final DoubleValue UNSEEN_SOURCE_BIAS_STRENGTH = BUILDER.comment(
         new String[]{
            "How strongly the chosen sound's position prefers being behind the player and out of their",
            "sight (line-of-sight blocked, or outside their general facing direction) over a uniformly",
            "random eligible position, when several plausible sources qualify at once."
         }
      )
      .defineInRange("unseenSourceBiasStrength", 1.0, 0.0, 5.0);

   public static final DoubleValue DISTANT_MINING_WEIGHT = BUILDER.comment(
         new String[]{
            "Relative selection weight for the distant mining sound compared to every other eligible",
            "sound (which each implicitly weigh 1.0). Only eligible if the player has a respawn anchor",
            "set in their current dimension."
         }
      )
      .defineInRange("distantMiningWeight", 0.15, 0.0, 5.0);

   public static final DoubleValue DISTANT_MINING_MIN_DISTANCE = BUILDER.comment(
         "How far (in blocks) the player must be from their respawn anchor for the distant mining sound to become eligible."
      )
      .defineInRange("distantMiningMinDistance", 100.0, 1.0, 10000.0);

   public static final Map<MisplacedAmbienceSound, BooleanValue> SOUND_ENABLED;
   public static final Map<MisplacedAmbienceMoment, BooleanValue> MOMENT_ENABLED;
   public static final Map<MisplacedAmbienceMoment, IntValue> MOMENT_MINUTES;
   public static final ModConfigSpec SPEC;

   private MisplacedAmbienceConfig() {
   }

   public static void migrateLegacyDefaultsIfNeeded() {
      if (!SPEC.isLoaded()) {
         return;
      }
      int schema = CONFIG_SCHEMA_VERSION.get();
      if (schema < 2) {
         // Only the untouched pair. If one of them was changed, the other one was kept on purpose.
         if (MIN_INTERVAL_TICKS.get() == 6000 && MAX_INTERVAL_TICKS.get() == 24000) {
            MIN_INTERVAL_TICKS.set(4800);
            MAX_INTERVAL_TICKS.set(12000);
         }
         CONFIG_SCHEMA_VERSION.set(2);
         try {
            SPEC.save();
         } catch (RuntimeException e) {
            // A write-protected file must not stop the game. The new values apply anyway.
            LogUtils.getLogger().warn("Could not save the updated defaults", e);
         }
      }
   }

   static {
      BUILDER.push("sounds");
      Map<MisplacedAmbienceSound, BooleanValue> soundEnabled = new EnumMap<>(MisplacedAmbienceSound.class);
      for (MisplacedAmbienceSound sound : MisplacedAmbienceSound.values()) {
         soundEnabled.put(sound, BUILDER.comment("Whether " + sound.description() + " can be picked.").define(sound.configKey(), true));
      }
      SOUND_ENABLED = soundEnabled;
      BUILDER.pop();

      BUILDER.push("moments");
      Map<MisplacedAmbienceMoment, BooleanValue> momentEnabled = new EnumMap<>(MisplacedAmbienceMoment.class);
      Map<MisplacedAmbienceMoment, IntValue> momentMinutes = new EnumMap<>(MisplacedAmbienceMoment.class);
      for (MisplacedAmbienceMoment moment : MisplacedAmbienceMoment.values()) {
         momentEnabled.put(moment, BUILDER.comment(moment.description()).define(moment.configKey(), true));
         momentMinutes.put(
            moment,
            BUILDER.comment("Average minutes a player has to play before this can happen (again).")
               .defineInRange(moment.configKey() + "Minutes", moment.defaultMinutes(), 1, 100000)
         );
      }
      MOMENT_ENABLED = momentEnabled;
      MOMENT_MINUTES = momentMinutes;
      BUILDER.pop();
      SPEC = BUILDER.build();
   }
}
