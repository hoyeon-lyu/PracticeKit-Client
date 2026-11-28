package kr.hoyeon.practicekit.mixin;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import kr.hoyeon.practicekit.net.FakeLag;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.TimeUnit;

/** Delays incoming play packets on the singleplayer (memory) connection for /ping set. */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
	@Shadow
	private Channel channel;
	@Shadow
	private volatile PacketListener packetListener;

	@Shadow
	public abstract boolean isMemoryConnection();

	@Shadow
	protected abstract void channelRead0(ChannelHandlerContext ctx, Packet<?> packet);

	@Unique
	private long practicekit$lastDue;
	@Unique
	private boolean practicekit$replaying;

	@Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true)
	private void practicekit$delay(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
		if (practicekit$replaying || !isMemoryConnection()) return;
		long now = System.nanoTime();
		boolean pending = practicekit$lastDue > now; // packets still queued: never let a new one overtake them
		if (!FakeLag.active() && !pending) return;
		PacketListener listener = packetListener;
		if (listener == null || listener.protocol() != ConnectionProtocol.PLAY) return;
		long due = Math.max(now + (FakeLag.active() ? FakeLag.oneWayNanos() : 0), practicekit$lastDue);
		practicekit$lastDue = due;
		ci.cancel();
		channel.eventLoop().schedule(() -> {
			practicekit$replaying = true;
			try {
				channelRead0(ctx, packet);
			} finally {
				practicekit$replaying = false;
			}
		}, Math.max(0, due - now), TimeUnit.NANOSECONDS);
	}
}
