package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.PlayerMemory;
import com.horrortricks.misplacedambience.MisplacedAmbienceHome.Cue;
import com.horrortricks.misplacedambience.MisplacedAmbienceHome.Visit;
import com.horrortricks.misplacedambience.MisplacedAmbienceHouse.Station;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("misplacedambience")
@PrefixGameTestTemplate(false)
public final class HomeGameTests {
   private static final BlockPos BED = new BlockPos(11, 2, 14);
   private static final BlockPos CHEST = new BlockPos(17, 2, 14);
   private static final BlockPos FURNACE = new BlockPos(17, 2, 19);
   private static final BlockPos BARREL = new BlockPos(12, 3, 26);
   private static final BlockPos FRONT_DOOR = new BlockPos(14, 2, 12);
   private static final BlockPos INNER_DOOR = new BlockPos(14, 2, 21);

   /** Two rooms with a door between them, one door to the outside and a window. The player's side is at small z. */
   private static void build(GameTestHelper helper) {
      DoorGameTests.floor(helper);
      for (int x = 10; x <= 18; x++) {
         for (int z = 12; z <= 27; z++) {
            for (int y = 2; y <= 5; y++) {
               boolean wall = x == 10 || x == 18 || z == 12 || z == 27 || z == 21 || y == 5;
               helper.setBlock(x, y, z, wall ? Blocks.OAK_PLANKS : Blocks.AIR);
            }
         }
      }
      helper.setBlock(10, 3, 16, Blocks.GLASS);
      DoorGameTests.placeDoor(helper, FRONT_DOOR, Blocks.OAK_DOOR, false);
      DoorGameTests.placeDoor(helper, INNER_DOOR, Blocks.OAK_DOOR, false);
      var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
      int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
      helper.getLevel().setBlock(helper.absolutePos(BED), bed.setValue(BedBlock.PART, BedPart.FOOT), flags);
      helper.getLevel().setBlock(helper.absolutePos(BED.north()), bed.setValue(BedBlock.PART, BedPart.HEAD), flags);
      helper.setBlock(CHEST, Blocks.CHEST);
      helper.setBlock(FURNACE, Blocks.FURNACE);
      helper.setBlock(12, 2, 26, Blocks.OAK_PLANKS);
      helper.setBlock(BARREL, Blocks.BARREL);
   }

   private static TestPlayer owner(GameTestHelper helper, double x, double y, double z) {
      TestPlayer owner = TestPlayer.join(helper, x, y, z, 0);
      owner.player.setRespawnPosition(helper.getLevel().dimension(), helper.absolutePos(BED), 0.0F, true, false);
      PlayerMemory memory = memory(owner);
      memory.played = 10000;
      memory.lastAtHome = 0;
      owner.forget();
      return owner;
   }

   private static PlayerMemory memory(TestPlayer player) {
      return MisplacedAmbienceData.get(player.player.server).player(player.player.getUUID());
   }

   private static boolean starts(TestPlayer owner) {
      return MisplacedAmbienceMoments.start(MisplacedAmbienceMoment.SOMEONE_HOME, owner.player, false) != null;
   }

   @GameTest(template = "empty", batch = "home_house")
   public static void finds_the_house_around_the_bed(GameTestHelper helper) {
      build(helper);
      MisplacedAmbienceHouse house = MisplacedAmbienceHouse.find(helper.getLevel(), helper.absolutePos(BED));
      helper.assertTrue(house != null, "no house");
      helper.assertTrue(house.outerDoors().equals(List.of(helper.absolutePos(FRONT_DOOR))), "outer doors: " + house.outerDoors());
      Set<BlockPos> things = house.stations().stream().map(Station::pos).collect(Collectors.toSet());
      Set<BlockPos> expected = Set.of(helper.absolutePos(CHEST), helper.absolutePos(FURNACE), helper.absolutePos(BARREL));
      helper.assertTrue(things.equals(expected), "things: " + things + " instead of " + expected);
      helper.assertTrue(house.contains(helper.absolutePos(new BlockPos(14, 3, 24))), "the back room is missing");
      helper.assertFalse(house.contains(helper.absolutePos(new BlockPos(14, 2, 11))), "the garden is not part of it");

      helper.setBlock(14, 5, 24, Blocks.AIR);
      house = MisplacedAmbienceHouse.find(helper.getLevel(), helper.absolutePos(BED));
      helper.assertTrue(house != null && !house.contains(helper.absolutePos(new BlockPos(14, 3, 24))), "the back room has no roof any more");
      helper.setBlock(14, 5, 16, Blocks.AIR);
      helper.assertTrue(MisplacedAmbienceHouse.find(helper.getLevel(), helper.absolutePos(BED)) == null, "no roof, no house");
      helper.setBlock(14, 5, 16, Blocks.OAK_PLANKS);
      DoorGameTests.placeDoor(helper, FRONT_DOOR, Blocks.OAK_DOOR, true);
      helper.assertTrue(MisplacedAmbienceHouse.find(helper.getLevel(), helper.absolutePos(BED)) == null, "the front door is open");
      helper.succeed();
   }

   @GameTest(template = "empty", batch = "home_visit", timeoutTicks = 600)
   public static void sounds_come_from_real_things_and_stop_at_the_door(GameTestHelper helper) {
      build(helper);
      TestPlayer owner = owner(helper, 14.5, 2, 6.5);
      TestPlayer other = TestPlayer.join(helper, 15.5, 2, 6.5, 0);
      Visit visit = MisplacedAmbienceHome.start(helper.getLevel(), owner.player, memory(owner), false);
      helper.assertTrue(visit != null, "nobody at home");
      MisplacedAmbienceMoments.run(owner.player, visit);
      helper.startSequence()
         .thenIdle(300)
         .thenExecute(() -> {
            List<ClientboundSoundPacket> sounds = owner.sounds();
            helper.assertTrue(sounds.size() >= 6, "only " + sounds.size() + " sounds");
            int things = 0;
            for (int i = 0; i < sounds.size(); i++) {
               Cue cue = visit.cues.get(i);
               ClientboundSoundPacket sound = sounds.get(i);
               helper.assertTrue(sound.getSound().value() == cue.sound(), "wrong order at " + i);
               // the packet is only exact to about a block this far out, where these tests run
               Vec3 pos = new Vec3(sound.getX(), sound.getY(), sound.getZ());
               helper.assertTrue(pos.closerThan(cue.pos().getCenter(), 1.0), "wrong place at " + i);
               String path = cue.sound().getLocation().getPath();
               if (path.endsWith(".step")) {
                  helper.assertTrue(path.equals("block.stone.step"), "wrong floor: " + path);
                  helper.assertTrue(helper.getLevel().getBlockState(cue.pos()).isAir(), "walked through a wall");
               } else {
                  String block = helper.getLevel().getBlockState(cue.pos()).getBlockHolder().unwrapKey().orElseThrow().location().getPath();
                  helper.assertTrue(path.contains("." + block + "."), path + " comes from " + block);
                  things++;
               }
            }
            helper.assertTrue(things >= 2, "nothing was used");
            helper.assertTrue(other.sounds().isEmpty(), "only the owner hears it");
            helper.assertTrue(owner.packets(ClientboundStopSoundPacket.class).isEmpty(), "stopped too early");
            owner.forget();
            DoorGameTests.placeDoor(helper, FRONT_DOOR, Blocks.OAK_DOOR, true);
         })
         .thenIdle(2)
         .thenExecute(() -> helper.assertFalse(MisplacedAmbienceMoments.isBusy(owner.player), "still running"))
         .thenIdle(120)
         .thenExecute(() -> helper.assertTrue(owner.sounds().isEmpty(), "still somebody there after opening the door"))
         .thenExecute(owner::leave)
         .thenExecute(other::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "home_cut", timeoutTicks = 200)
   public static void a_lid_does_not_ring_out(GameTestHelper helper) {
      build(helper);
      TestPlayer owner = owner(helper, 14.5, 2, 6.5);
      helper.assertTrue(starts(owner), "nobody at home");
      helper.startSequence()
         .thenWaitUntil(() -> helper.assertFalse(owner.sounds().isEmpty(), "waiting for the first sound"))
         .thenExecute(() -> DoorGameTests.placeDoor(helper, FRONT_DOOR, Blocks.OAK_DOOR, true))
         .thenIdle(2)
         .thenExecute(() -> {
            Set<Object> played = owner.sounds().stream().map(sound -> sound.getSound().value().getLocation()).collect(Collectors.toSet());
            Set<Object> stopped = owner.packets(ClientboundStopSoundPacket.class).stream().map(ClientboundStopSoundPacket::getName).collect(Collectors.toSet());
            helper.assertTrue(played.equals(stopped), "played " + played + ", stopped " + stopped);
         })
         .thenExecute(owner::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "home_refused")
   public static void nobody_there_when_it_would_be_wrong(GameTestHelper helper) {
      build(helper);
      TestPlayer owner = owner(helper, 14.5, 2, 6.5);
      PlayerMemory memory = memory(owner);
      List<String> wrong = new ArrayList<>();

      memory.lastAtHome = memory.played - 400;
      refuse(wrong, owner, "only just left the house");
      memory.lastAtHome = 0;

      owner.moveTo(helper, 14.5, 2, 16.5);
      refuse(wrong, owner, "standing inside");
      // a closed cellar under the garden
      BlockPos cellar = helper.absolutePos(new BlockPos(14, -1, 8));
      for (BlockPos pos : BlockPos.betweenClosed(cellar.offset(-1, -1, -1), cellar.offset(1, 2, 1))) {
         helper.getLevel().setBlockAndUpdate(pos, pos.getX() == cellar.getX() && pos.getZ() == cellar.getZ() && pos.getY() >= cellar.getY() && pos.getY() <= cellar.getY() + 1
            ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState());
      }
      owner.moveTo(helper, 14.5, -1, 8.5);
      refuse(wrong, owner, "in a closed room under the garden");
      owner.moveTo(helper, 14.5, 2, 6.5);

      TestPlayer guest = TestPlayer.join(helper, 14.5, 2, 24.5, 0);
      refuse(wrong, owner, "there really is somebody inside");
      guest.leave();
      Mob villager = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 14, 2, 16);
      refuse(wrong, owner, "a villager is inside");
      villager.discard();

      helper.setBlock(CHEST, Blocks.AIR);
      helper.setBlock(FURNACE, Blocks.AIR);
      helper.setBlock(BARREL, Blocks.AIR);
      refuse(wrong, owner, "there is nothing to use");
      helper.setBlock(CHEST, Blocks.CHEST);
      helper.assertTrue(wrong.isEmpty(), "somebody at home although: " + wrong);
      helper.assertTrue(starts(owner), "one chest is enough");
      owner.leave();
      helper.succeed();
   }

   private static void refuse(List<String> wrong, TestPlayer owner, String why) {
      if (starts(owner)) {
         wrong.add(why);
      }
   }
}
