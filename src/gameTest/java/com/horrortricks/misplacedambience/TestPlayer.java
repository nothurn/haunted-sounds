package com.horrortricks.misplacedambience;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** A real player on the server whose connection ends in memory, so a test can read what was sent to it. */
final class TestPlayer {
   final ServerPlayer player;
   private final EmbeddedChannel channel;
   private final List<Object> received = new ArrayList<>();

   private TestPlayer(ServerPlayer player, EmbeddedChannel channel) {
      this.player = player;
      this.channel = channel;
   }

   static TestPlayer join(GameTestHelper helper, double x, double y, double z, float yaw) {
      return join(helper, x, y, z, yaw, true);
   }

   static TestPlayer join(GameTestHelper helper, double x, double y, double z, float yaw, boolean hasMod) {
      ServerLevel level = helper.getLevel();
      UUID id = UUID.randomUUID();
      CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(id, "t" + id.toString().substring(0, 8)), false);
      ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
      Connection connection = new Connection(PacketFlow.SERVERBOUND);
      EmbeddedChannel channel = new EmbeddedChannel(connection);
      if (hasMod) {
         NetworkRegistry.configureMockConnection(connection);
      }
      level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
      player.setGameMode(GameType.SURVIVAL);
      TestPlayer test = new TestPlayer(player, channel);
      test.moveTo(helper, x, y, z);
      test.look(yaw);
      test.forget();
      return test;
   }

   void moveTo(GameTestHelper helper, double x, double y, double z) {
      Vec3 pos = helper.absoluteVec(new Vec3(x, y, z));
      this.player.setPos(pos);
      this.player.serverLevel().getChunkSource().move(this.player);
   }

   /** 0 looks towards +z, 180 towards -z. */
   void look(float yaw) {
      this.player.setYRot(yaw);
      this.player.setYHeadRot(yaw);
      this.player.setXRot(0.0F);
   }

   void leave() {
      if (this.player.server.getPlayerList().getPlayers().contains(this.player)) {
         this.player.server.getPlayerList().remove(this.player);
      }
   }

   private void read() {
      this.channel.flush(); // during a tick the server only collects packets
      for (Object message = this.channel.readOutbound(); message != null; message = this.channel.readOutbound()) {
         if (message instanceof ClientboundBundlePacket bundle) {
            bundle.subPackets().forEach(this.received::add);
         } else {
            this.received.add(message);
         }
      }
   }

   void forget() {
      this.read();
      this.received.clear();
   }

   <T extends Packet<?>> List<T> packets(Class<T> type) {
      this.read();
      return this.received.stream().filter(type::isInstance).map(type::cast).toList();
   }

   List<ClientboundSoundPacket> sounds() {
      return this.packets(ClientboundSoundPacket.class);
   }

   <T extends CustomPacketPayload> List<T> payloads(Class<T> type) {
      return this.packets(ClientboundCustomPayloadPacket.class).stream()
         .map(ClientboundCustomPayloadPacket::payload)
         .filter(type::isInstance)
         .map(type::cast)
         .toList();
   }
}
