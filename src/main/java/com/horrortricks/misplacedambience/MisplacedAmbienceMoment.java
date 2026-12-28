package com.horrortricks.misplacedambience;

/** The rare, longer events. Unlike the single sounds, each of them has its own timer per player. */
public enum MisplacedAmbienceMoment {
   OPEN_DOOR(
      "openDoor",
      60,
      "A real wooden door near you creaks open while nobody is looking at it.",
      "It closes again once somebody has seen it and looks away. Never iron doors, doors with redstone or with monsters nearby."
   ),
   ECHO(
      "echo",
      60,
      "Far away from there and in the dark, you hear again what you did a few minutes ago:",
      "your own steps, blocks and chests, in the same order and from the place where you made them."
   ),
   SILENCE(
      "silence",
      100,
      "Everything goes quiet for about ten seconds, then you hear exactly one sound.",
      "Only for players who have this mod installed themselves. Never touches the volume settings."
   ),
   SOMEONE_HOME(
      "someoneHome",
      80,
      "In front of your own house (your bed or spawn point) you hear steps, chests and furnaces from inside.",
      "Only things that really stand there. It stops as soon as the door opens."
   );

   private final String configKey;
   private final int defaultMinutes;
   private final String[] description;

   MisplacedAmbienceMoment(String configKey, int defaultMinutes, String... description) {
      this.configKey = configKey;
      this.defaultMinutes = defaultMinutes;
      this.description = description;
   }

   public String configKey() {
      return this.configKey;
   }

   public int defaultMinutes() {
      return this.defaultMinutes;
   }

   public String[] description() {
      return this.description;
   }
}
