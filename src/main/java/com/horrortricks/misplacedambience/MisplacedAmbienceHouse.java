package com.horrortricks.misplacedambience;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The closed rooms around a bed or spawn point. Follows the air from there; a closed door leads to another room of the
 * house, or outside if there is open sky or too much space behind it. Only looks at loaded chunks.
 */
final class MisplacedAmbienceHouse {
   private static final int MAX_CELLS = 1600;
   private static final int RADIUS = 20;
   private static final int VERTICAL_RADIUS = 12;
   private static final int MAX_DOORS = 24;

   private final LongSet inside;
   private final Set<BlockPos> floor;
   private final List<BlockPos> outerDoors;
   private final List<Station> stations;

   private MisplacedAmbienceHouse(LongSet inside, Set<BlockPos> floor, List<BlockPos> outerDoors, List<Station> stations) {
      this.inside = inside;
      this.floor = floor;
      this.outerDoors = outerDoors;
      this.stations = stations;
   }

   /** Null if there is no closed house with a way out. */
   @Nullable
   static MisplacedAmbienceHouse find(ServerLevel level, BlockPos anchor) {
      if (!level.isLoaded(anchor)) {
         return null;
      }
      List<BlockPos> seeds = new ArrayList<>();
      if (isAiry(level, anchor)) {
         seeds.add(anchor);
      } else {
         for (Direction direction : Direction.values()) {
            BlockPos next = anchor.relative(direction);
            if (level.isLoaded(next) && isAiry(level, next)) {
               seeds.add(next);
            }
         }
      }
      LongSet inside = new LongOpenHashSet();
      Set<BlockPos> found = new LinkedHashSet<>();
      if (seeds.isEmpty() || !fill(level, anchor, seeds, inside, found)) {
         return null;
      }

      List<BlockPos> outerDoors = new ArrayList<>();
      Set<BlockPos> known = new LinkedHashSet<>(found);
      Deque<BlockPos> open = new ArrayDeque<>(found);
      while (!open.isEmpty()) {
         BlockPos door = open.poll();
         Direction facing = level.getBlockState(door).getValue(DoorBlock.FACING);
         for (BlockPos side : List.of(door.relative(facing), door.relative(facing.getOpposite()))) {
            if (inside.contains(side.asLong()) || !level.isLoaded(side) || !isAiry(level, side)) {
               continue;
            }
            LongSet room = new LongOpenHashSet();
            Set<BlockPos> more = new LinkedHashSet<>();
            if (known.size() <= MAX_DOORS && fill(level, anchor, List.of(side), room, more) && inside.size() + room.size() <= MAX_CELLS) {
               inside.addAll(room);
               for (BlockPos next : more) {
                  if (known.add(next)) {
                     open.add(next);
                  }
               }
            } else {
               outerDoors.add(door);
            }
         }
      }
      if (outerDoors.isEmpty()) {
         return null;
      }

      Set<BlockPos> floor = new LinkedHashSet<>();
      for (LongIterator cells = inside.iterator(); cells.hasNext(); ) {
         BlockPos cell = BlockPos.of(cells.nextLong());
         if (inside.contains(cell.above().asLong()) && isFloor(level, cell)) {
            floor.add(cell);
         }
      }
      return new MisplacedAmbienceHouse(inside, floor, outerDoors, findStations(level, inside, floor));
   }

   /** Under the open sky or in a place much larger than a room, like a cave. */
   static boolean isOutside(ServerLevel level, BlockPos pos) {
      return !fill(level, pos, List.of(pos), new LongOpenHashSet(), new LinkedHashSet<>());
   }

   /** Collects one room. Returns false if it is open to the sky or too large to be one. */
   private static boolean fill(ServerLevel level, BlockPos anchor, List<BlockPos> seeds, LongSet room, Set<BlockPos> doors) {
      Deque<BlockPos> queue = new ArrayDeque<>();
      for (BlockPos seed : seeds) {
         if (room.add(seed.asLong())) {
            queue.add(seed);
         }
      }
      while (!queue.isEmpty()) {
         BlockPos pos = queue.poll();
         if (room.size() > MAX_CELLS
            || Math.abs(pos.getX() - anchor.getX()) > RADIUS
            || Math.abs(pos.getZ() - anchor.getZ()) > RADIUS
            || Math.abs(pos.getY() - anchor.getY()) > VERTICAL_RADIUS
            || pos.getY() >= level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ())) {
            return false;
         }
         for (Direction direction : Direction.values()) {
            BlockPos next = pos.relative(direction);
            if (!level.isInWorldBounds(next) || !level.isLoaded(next)) {
               return false;
            }
            if (room.contains(next.asLong())) {
               continue;
            }
            BlockState state = level.getBlockState(next);
            if (state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN)) {
               doors.add(state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? next : next.below());
            } else if (isAiry(level, next)) {
               room.add(next.asLong());
               queue.add(next);
            }
         }
      }
      return true;
   }

   private static boolean isAiry(ServerLevel level, BlockPos pos) {
      BlockState state = level.getBlockState(pos);
      if (state.isAir() || state.is(BlockTags.CLIMBABLE)) {
         return true;
      }
      if (state.getBlock() instanceof DoorBlock) {
         return state.getValue(DoorBlock.OPEN);
      }
      if (state.getBlock() instanceof TrapDoorBlock) {
         return state.getValue(TrapDoorBlock.OPEN);
      }
      VoxelShape shape = state.getCollisionShape(level, pos);
      return shape.isEmpty() || shape.max(Axis.Y) <= 0.2; // carpets
   }

   private static boolean isFloor(ServerLevel level, BlockPos cell) {
      if (!level.getFluidState(cell).isEmpty()) {
         return false;
      }
      BlockPos below = cell.below();
      BlockState ground = level.getBlockState(below);
      return Kind.of(ground) == null
         && (ground.isFaceSturdy(level, below, Direction.UP) || ground.getBlock() instanceof StairBlock || ground.getBlock() instanceof SlabBlock);
   }

   private static List<Station> findStations(ServerLevel level, LongSet inside, Set<BlockPos> floor) {
      Map<BlockPos, Station> stations = new HashMap<>();
      for (BlockPos stand : floor) {
         for (Direction direction : Direction.Plane.HORIZONTAL) {
            for (int dy = 0; dy <= 1; dy++) {
               BlockPos pos = stand.relative(direction).above(dy);
               if (stations.containsKey(pos) || !level.isLoaded(pos) || !inside.contains(stand.above(dy).asLong())) {
                  continue;
               }
               Kind kind = Kind.of(level.getBlockState(pos));
               if (kind != null && !(kind == Kind.CHEST && ChestBlock.isChestBlockedAt(level, pos))) {
                  stations.put(pos, new Station(pos, stand, kind));
               }
            }
         }
      }
      return new ArrayList<>(stations.values());
   }

   List<BlockPos> outerDoors() {
      return this.outerDoors;
   }

   List<Station> stations() {
      return this.stations;
   }

   List<BlockPos> floor() {
      return new ArrayList<>(this.floor);
   }

   boolean contains(BlockPos pos) {
      return this.inside.contains(pos.asLong());
   }

   /** False as soon as one of the doors to the outside is open or gone. */
   boolean isShut(ServerLevel level) {
      for (BlockPos door : this.outerDoors) {
         if (level.isLoaded(door)) {
            BlockState state = level.getBlockState(door);
            if (!(state.getBlock() instanceof DoorBlock) || state.getValue(DoorBlock.OPEN)) {
               return false;
            }
         }
      }
      return true;
   }

   /** The way over the floor from one place to the first that matches, both included. Empty if there is none. */
   List<BlockPos> walk(BlockPos from, Predicate<BlockPos> target) {
      Map<BlockPos, BlockPos> cameFrom = new HashMap<>();
      Deque<BlockPos> queue = new ArrayDeque<>();
      cameFrom.put(from, from);
      queue.add(from);
      while (!queue.isEmpty()) {
         BlockPos pos = queue.poll();
         if (target.test(pos)) {
            List<BlockPos> path = new ArrayList<>();
            for (BlockPos step = pos; !step.equals(from); step = cameFrom.get(step)) {
               path.add(step);
            }
            path.add(from);
            Collections.reverse(path);
            return path;
         }
         for (Direction direction : Direction.Plane.HORIZONTAL) {
            for (int dy = 1; dy >= -1; dy--) {
               BlockPos next = pos.relative(direction).above(dy);
               if (this.floor.contains(next) && cameFrom.putIfAbsent(next, pos) == null) {
                  queue.add(next);
               }
            }
         }
      }
      return List.of();
   }

   /** Something in the house that can be used, and where one stands to do it. */
   record Station(BlockPos pos, BlockPos stand, Kind kind) {
   }

   enum Kind {
      CHEST(SoundEvents.CHEST_OPEN, SoundEvents.CHEST_CLOSE),
      BARREL(SoundEvents.BARREL_OPEN, SoundEvents.BARREL_CLOSE),
      FURNACE(SoundEvents.FURNACE_FIRE_CRACKLE, null),
      BLAST_FURNACE(SoundEvents.BLASTFURNACE_FIRE_CRACKLE, null),
      SMOKER(SoundEvents.SMOKER_SMOKE, null);

      final SoundEvent sound;
      /** Null for furnaces, they keep crackling instead. */
      @Nullable
      final SoundEvent closing;

      Kind(SoundEvent sound, @Nullable SoundEvent closing) {
         this.sound = sound;
         this.closing = closing;
      }

      @Nullable
      static Kind of(BlockState state) {
         if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)) {
            return CHEST;
         }
         if (state.is(Blocks.BARREL)) {
            return BARREL;
         }
         if (state.is(Blocks.FURNACE)) {
            return FURNACE;
         }
         if (state.is(Blocks.BLAST_FURNACE)) {
            return BLAST_FURNACE;
         }
         return state.is(Blocks.SMOKER) ? SMOKER : null;
      }
   }
}
