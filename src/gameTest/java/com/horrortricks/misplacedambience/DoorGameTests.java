package com.horrortricks.misplacedambience;

import com.horrortricks.misplacedambience.MisplacedAmbienceData.OpenDoor;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("misplacedambience")
@PrefixGameTestTemplate(false)
public final class DoorGameTests {
   private static final BlockPos DOOR = new BlockPos(16, 2, 16);
   private static final List<String> WRONG = new ArrayList<>();

   static void floor(GameTestHelper helper) {
      for (int x = 0; x < 32; x++) {
         for (int z = 0; z < 32; z++) {
            helper.setBlock(x, 1, z, Blocks.STONE);
         }
      }
   }

   static void placeDoor(GameTestHelper helper, BlockPos pos, Block block, boolean open) {
      placeDoor(helper.getLevel(), helper.absolutePos(pos), block, open);
   }

   private static void placeDoor(ServerLevel level, BlockPos pos, Block block, boolean open) {
      int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
      BlockState state = block.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH).setValue(DoorBlock.OPEN, open);
      level.setBlock(pos, state, flags);
      level.setBlock(pos.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), flags);
   }

   static void assertOpen(GameTestHelper helper, BlockPos pos, boolean open, String when) {
      for (BlockPos half : new BlockPos[]{pos, pos.above()}) {
         BlockState state = helper.getBlockState(half);
         helper.assertTrue(state.getBlock() instanceof DoorBlock, when + ": no door at " + half);
         helper.assertTrue(state.getValue(DoorBlock.OPEN) == open, when + ": door should be " + (open ? "open" : "closed"));
      }
   }

   private static boolean heard(TestPlayer player, SoundEvent sound) {
      return player.sounds().stream().anyMatch(packet -> packet.getSound().value() == sound);
   }

   private static BlockPos open(GameTestHelper helper, TestPlayer player) {
      return MisplacedAmbienceDoor.open(helper.getLevel(), player.player);
   }

   @GameTest(template = "empty", batch = "door_unseen", timeoutTicks = 300)
   public static void opens_unseen_and_closes_after_a_look(GameTestHelper helper) {
      floor(helper);
      placeDoor(helper, DOOR, Blocks.OAK_DOOR, false);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 8.5, 180);
      TestPlayer other = TestPlayer.join(helper, 14.5, 2, 8.5, 180);
      BlockPos opened = open(helper, player);
      helper.assertTrue(helper.absolutePos(DOOR).equals(opened), "the door behind the player was not opened");
      assertOpen(helper, DOOR, true, "right after the creak");
      helper.assertTrue(heard(player, SoundEvents.WOODEN_DOOR_OPEN), "no creak");
      helper.assertTrue(heard(other, SoundEvents.WOODEN_DOOR_OPEN), "a real door is heard by everyone near it");
      helper.startSequence()
         .thenIdle(80)
         .thenExecute(() -> assertOpen(helper, DOOR, true, "nobody has seen it yet"))
         .thenExecute(() -> other.look(0))
         .thenIdle(60)
         .thenExecute(() -> assertOpen(helper, DOOR, true, "somebody is looking"))
         .thenExecute(() -> other.look(180))
         .thenExecute(player::forget)
         .thenIdle(40)
         .thenExecute(() -> assertOpen(helper, DOOR, false, "looked away again"))
         .thenExecute(() -> helper.assertFalse(heard(player, SoundEvents.WOODEN_DOOR_CLOSE), "it has to close without a sound"))
         .thenExecute(() -> helper.assertTrue(MisplacedAmbienceData.get(helper.getLevel().getServer()).openDoors().isEmpty(), "door still remembered"))
         .thenExecute(player::leave)
         .thenExecute(other::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "door_refused")
   public static void stays_closed_when_it_should(GameTestHelper helper) {
      floor(helper);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 8.5, 180);
      refused(helper, player, Blocks.IRON_DOOR, "iron door", () -> { });
      refused(helper, player, Blocks.COPPER_DOOR, "copper door", () -> { });
      refused(helper, player, Blocks.OAK_DOOR, "lever next to it", () -> helper.setBlock(17, 2, 15, Blocks.LEVER));
      refused(helper, player, Blocks.OAK_DOOR, "pressure plate in front", () -> helper.setBlock(16, 2, 15, Blocks.OAK_PRESSURE_PLATE));
      refused(helper, player, Blocks.OAK_DOOR, "observer above it", () -> helper.setBlock(16, 4, 16, Blocks.OBSERVER));

      // seen by somebody else, directly and through glass, but not through stone
      TestPlayer other = TestPlayer.join(helper, 16.5, 2, 26.5, 180);
      refused(helper, player, Blocks.OAK_DOOR, "in view of another player", () -> { });
      Consumer<Block> wall = block -> {
         for (int x = 8; x < 25; x++) {
            for (int y = 2; y < 9; y++) {
               helper.setBlock(x, y, 21, block);
            }
         }
      };
      refused(helper, player, Blocks.OAK_DOOR, "in view through glass", () -> wall.accept(Blocks.GLASS));
      wall.accept(Blocks.STONE);
      placeDoor(helper, DOOR, Blocks.OAK_DOOR, false);
      helper.assertTrue(open(helper, player) != null, "hidden behind stone it has to open");
      forgetDoors(helper);
      other.leave();

      Mob zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 16, 2, 28);
      refused(helper, player, Blocks.OAK_DOOR, "monster nearby", () -> { });
      zombie.discard();
      Mob cow = helper.spawnWithNoFreeWill(EntityType.COW, 16, 2, 19);
      refused(helper, player, Blocks.OAK_DOOR, "cow behind it", () -> { });
      cow.discard();

      Consumer<BlockEvent.EntityPlaceEvent> claim = event -> event.setCanceled(true);
      NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, claim);
      try {
         refused(helper, player, Blocks.OAK_DOOR, "claimed land", () -> { });
      } finally {
         NeoForge.EVENT_BUS.unregister(claim);
      }
      player.player.setGameMode(GameType.ADVENTURE);
      refused(helper, player, Blocks.OAK_DOOR, "adventure mode", () -> { });
      player.player.setGameMode(GameType.SURVIVAL);

      placeDoor(helper, DOOR, Blocks.OAK_DOOR, false);
      helper.assertTrue(open(helper, player) != null, "after all of that a plain door has to open");
      forgetDoors(helper);
      player.leave();
      helper.assertTrue(WRONG.isEmpty(), "opened although: " + WRONG);
      helper.succeed();
   }

   private static void refused(GameTestHelper helper, TestPlayer player, Block door, String why, Runnable setup) {
      placeDoor(helper, DOOR, door, false);
      setup.run();
      if (open(helper, player) != null || helper.getBlockState(DOOR).getValue(DoorBlock.OPEN)) {
         WRONG.add(why);
      }
      for (BlockPos pos : BlockPos.betweenClosed(new BlockPos(15, 2, 15), new BlockPos(17, 4, 17))) {
         helper.getLevel().setBlock(helper.absolutePos(pos), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
      }
   }

   private static void forgetDoors(GameTestHelper helper) {
      MisplacedAmbienceData.get(helper.getLevel().getServer()).openDoors().clear();
   }

   @GameTest(template = "empty", batch = "door_monster", timeoutTicks = 100)
   public static void closes_at_once_when_a_monster_comes(GameTestHelper helper) {
      floor(helper);
      placeDoor(helper, DOOR, Blocks.SPRUCE_DOOR, false);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 8.5, 180);
      helper.assertTrue(open(helper, player) != null, "not opened");
      helper.startSequence()
         .thenIdle(10)
         .thenExecute(() -> assertOpen(helper, DOOR, true, "before the monster"))
         .thenExecute(() -> helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 16, 2, 26))
         .thenIdle(12)
         .thenExecute(() -> assertOpen(helper, DOOR, false, "monster nearby"))
         .thenExecute(() -> helper.assertTrue(heard(player, SoundEvents.WOODEN_DOOR_CLOSE), "it falls shut, that can be heard"))
         .thenExecute(() -> helper.killAllEntitiesOfClass(Mob.class))
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "door_by_hand", timeoutTicks = 200)
   public static void leaves_a_door_alone_that_was_used(GameTestHelper helper) {
      floor(helper);
      placeDoor(helper, DOOR, Blocks.OAK_DOOR, false);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 8.5, 180);
      helper.assertTrue(open(helper, player) != null, "not opened");
      helper.startSequence()
         .thenExecute(() -> placeDoor(helper, DOOR, Blocks.OAK_DOOR, false))
         .thenIdle(10)
         .thenExecute(() -> placeDoor(helper, DOOR, Blocks.OAK_DOOR, true))
         .thenExecute(() -> player.look(0))
         .thenIdle(20)
         .thenExecute(() -> player.look(180))
         .thenIdle(60)
         .thenExecute(() -> assertOpen(helper, DOOR, true, "the player has opened it themselves"))
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "door_switched_off", timeoutTicks = 200)
   public static void closes_even_if_the_mod_is_switched_off(GameTestHelper helper) {
      floor(helper);
      placeDoor(helper, DOOR, Blocks.OAK_DOOR, false);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 8.5, 180);
      helper.assertTrue(open(helper, player) != null, "not opened");
      MisplacedAmbienceConfig.ENABLED.set(false);
      helper.startSequence()
         .thenExecute(() -> player.look(0))
         .thenIdle(20)
         .thenExecute(() -> player.look(180))
         .thenIdle(40)
         .thenExecute(() -> MisplacedAmbienceConfig.ENABLED.set(true))
         .thenExecute(() -> assertOpen(helper, DOOR, false, "switched off meanwhile"))
         .thenExecute(player::leave)
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "door_unload", timeoutTicks = 1200)
   public static void is_closed_when_its_chunk_unloads(GameTestHelper helper) {
      ServerLevel level = helper.getLevel();
      ChunkPos chunk = new ChunkPos(new ChunkPos(helper.absolutePos(BlockPos.ZERO)).x + 90, 40);
      BlockPos pos = chunk.getBlockAt(15, -50, 15); // in the corner, right at two other chunks
      level.setChunkForced(chunk.x, chunk.z, true);
      level.getChunk(chunk.x, chunk.z);
      placeDoor(level, pos, Blocks.OAK_DOOR, true);
      level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 18);
      MisplacedAmbienceData data = MisplacedAmbienceData.get(level.getServer());
      data.openDoors().add(new OpenDoor(level.dimension(), pos));
      helper.startSequence()
         .thenIdle(20)
         .thenExecute(() -> helper.assertTrue(level.getBlockState(pos).getValue(DoorBlock.OPEN), "closed too early"))
         .thenExecute(() -> level.setChunkForced(chunk.x, chunk.z, false))
         .thenWaitUntil(() -> helper.assertFalse(level.isLoaded(pos), "still loaded"))
         .thenWaitUntil(() -> helper.assertTrue(data.openDoors().isEmpty(), "still remembered after unloading"))
         .thenIdle(40)
         .thenExecute(() -> {
            level.getChunk(chunk.x, chunk.z);
            helper.assertTrue(level.getBlockState(pos).is(Blocks.OAK_DOOR), "door is gone");
            helper.assertFalse(level.getBlockState(pos).getValue(DoorBlock.OPEN), "lower half was saved open");
            helper.assertFalse(level.getBlockState(pos.above()).getValue(DoorBlock.OPEN), "upper half was saved open");
         })
         .thenSucceed();
   }

   @GameTest(template = "empty", batch = "door_stop")
   public static void is_closed_when_the_server_stops(GameTestHelper helper) {
      floor(helper);
      ServerLevel level = helper.getLevel();
      placeDoor(helper, DOOR, Blocks.OAK_DOOR, false);
      TestPlayer player = TestPlayer.join(helper, 16.5, 2, 8.5, 180);
      helper.assertTrue(open(helper, player) != null, "not opened");
      MisplacedAmbienceData data = MisplacedAmbienceData.get(level.getServer());
      BlockPos farAway = new BlockPos(500000, 70, 500000);
      data.openDoors().add(new OpenDoor(level.dimension(), farAway));
      MisplacedAmbienceDoor.onServerStopping(new ServerStoppingEvent(level.getServer()));
      assertOpen(helper, DOOR, false, "server stopping");
      helper.assertFalse(level.isLoaded(farAway), "a chunk was loaded just to close a door");
      helper.assertTrue(data.openDoors().size() == 1 && data.openDoors().get(0).pos.equals(farAway), "the unloaded door must stay remembered");

      // and that one is still known after the restart, and closed without having to be seen again
      MisplacedAmbienceData loaded = MisplacedAmbienceData.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
      helper.assertTrue(loaded.openDoors().size() == 1, "door lost in the save");
      OpenDoor door = loaded.openDoors().get(0);
      helper.assertTrue(door.pos.equals(farAway) && door.dimension == level.dimension() && door.noticed, "door saved wrongly");
      data.openDoors().clear();
      player.leave();
      helper.succeed();
   }

   @GameTest(template = "empty", batch = "door_left_over", timeoutTicks = 100)
   public static void a_door_left_over_from_a_crash_is_closed(GameTestHelper helper) {
      floor(helper);
      placeDoor(helper, DOOR, Blocks.OAK_DOOR, true);
      OpenDoor door = new OpenDoor(helper.getLevel().dimension(), helper.absolutePos(DOOR));
      door.noticed = true;
      MisplacedAmbienceData.get(helper.getLevel().getServer()).openDoors().add(door);
      helper.startSequence()
         .thenIdle(40)
         .thenExecute(() -> assertOpen(helper, DOOR, false, "left over"))
         .thenSucceed();
   }
}
