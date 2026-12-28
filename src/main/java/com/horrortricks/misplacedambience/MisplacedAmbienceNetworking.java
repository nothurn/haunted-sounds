package com.horrortricks.misplacedambience;

import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Only the silence needs the mod on the client. Everything else are normal sounds that every client can play. */
public final class MisplacedAmbienceNetworking {
   private MisplacedAmbienceNetworking() {
   }

   public static void onRegisterPayloadHandlers(RegisterPayloadHandlersEvent event) {
      event.registrar("1")
         .optional()
         .playToClient(SilenceStartPayload.TYPE, SilenceStartPayload.STREAM_CODEC, MisplacedAmbienceNetworking::handleSilenceStart)
         .playToClient(SilenceEndPayload.TYPE, SilenceEndPayload.STREAM_CODEC, MisplacedAmbienceNetworking::handleSilenceEnd);
   }

   private static void handleSilenceStart(SilenceStartPayload payload, IPayloadContext context) {
      context.enqueueWork(() -> {
         if (MisplacedAmbienceConfig.ENABLED.get() && MisplacedAmbienceMoments.isEnabled(MisplacedAmbienceMoment.SILENCE)) {
            MisplacedAmbienceHush.LOCAL.begin(payload.ticks());
         }
      });
   }

   private static void handleSilenceEnd(SilenceEndPayload payload, IPayloadContext context) {
      context.enqueueWork(() -> MisplacedAmbienceHush.LOCAL.end(payload.sound().orElse(null)));
   }

   static boolean canGoQuiet(ServerPlayer player) {
      return player.connection.hasChannel(SilenceStartPayload.TYPE) && player.connection.hasChannel(SilenceEndPayload.TYPE);
   }

   static void send(ServerPlayer player, CustomPacketPayload payload) {
      if (canGoQuiet(player)) {
         PacketDistributor.sendToPlayer(player, payload);
      }
   }

   /** The world falls silent. If the end never arrives, the client ends it on its own shortly after {@code ticks}. */
   public record SilenceStartPayload(int ticks) implements CustomPacketPayload {
      public static final Type<SilenceStartPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("misplacedambience", "silence_start"));
      public static final StreamCodec<RegistryFriendlyByteBuf, SilenceStartPayload> STREAM_CODEC = StreamCodec.composite(
         ByteBufCodecs.VAR_INT,
         SilenceStartPayload::ticks,
         SilenceStartPayload::new
      );

      @Override
      public Type<SilenceStartPayload> type() {
         return TYPE;
      }
   }

   /** The one sound, or none if the silence was cut short. */
   public record SilenceEndPayload(Optional<SingleSound> sound) implements CustomPacketPayload {
      public static final Type<SilenceEndPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("misplacedambience", "silence_end"));
      public static final StreamCodec<RegistryFriendlyByteBuf, SilenceEndPayload> STREAM_CODEC = StreamCodec.composite(
         ByteBufCodecs.optional(SingleSound.STREAM_CODEC),
         SilenceEndPayload::sound,
         SilenceEndPayload::new
      );

      @Override
      public Type<SilenceEndPayload> type() {
         return TYPE;
      }
   }

   public record SingleSound(Holder<SoundEvent> sound, double x, double y, double z, float volume, float pitch) {
      public static final StreamCodec<RegistryFriendlyByteBuf, SingleSound> STREAM_CODEC = StreamCodec.composite(
         SoundEvent.STREAM_CODEC,
         SingleSound::sound,
         ByteBufCodecs.DOUBLE,
         SingleSound::x,
         ByteBufCodecs.DOUBLE,
         SingleSound::y,
         ByteBufCodecs.DOUBLE,
         SingleSound::z,
         ByteBufCodecs.FLOAT,
         SingleSound::volume,
         ByteBufCodecs.FLOAT,
         SingleSound::pitch,
         SingleSound::new
      );
   }
}
