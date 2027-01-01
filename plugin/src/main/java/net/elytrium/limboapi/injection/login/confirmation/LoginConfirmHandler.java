/*
 * Copyright (C) 2021 - 2025 Elytrium
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package net.elytrium.limboapi.injection.login.confirmation;

import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.proxy.connection.MinecraftConnection;
import com.velocitypowered.proxy.connection.MinecraftSessionHandler;
import com.velocitypowered.proxy.connection.client.ConnectedPlayer;
import com.velocitypowered.proxy.network.Connections;
import com.velocitypowered.proxy.protocol.MinecraftPacket;
import com.velocitypowered.proxy.protocol.StateRegistry;
import com.velocitypowered.proxy.protocol.packet.ConnectionOptions;
import com.velocitypowered.proxy.protocol.packet.LoginAcknowledgedPacket;
import com.velocitypowered.proxy.protocol.packet.ServerLoginSuccessPacket;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.util.ReferenceCountUtil;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.elytrium.commons.utils.reflection.ReflectionException;
import net.elytrium.limboapi.LimboAPI;
import net.elytrium.limboapi.Settings;

public class LoginConfirmHandler implements MinecraftSessionHandler {

  private static final boolean BACKPRESSURE_LOG =
      Boolean.getBoolean("velocity.log-server-backpressure");

  private static final MethodHandle TEARDOWN_METHOD;

  private final LimboAPI plugin;
  private final CompletableFuture<Object> confirmation = new CompletableFuture<>();
  private final List<MinecraftPacket> queuedPackets = new ArrayList<>();
  private final MinecraftConnection connection;
  private int pendingCompressionThreshold = -1;
  private ServerLoginSuccessPacket loginSuccess;
  private ConnectedPlayer player;

  public LoginConfirmHandler(LimboAPI plugin, MinecraftConnection connection) {
    this.plugin = plugin;
    this.connection = connection;
  }

  public void setPlayer(ConnectedPlayer player) {
    this.player = player;
  }

  public void setPendingCompressionThreshold(int pendingCompressionThreshold) {
    this.pendingCompressionThreshold = pendingCompressionThreshold;
  }

  public void setLoginSuccess(ServerLoginSuccessPacket loginSuccess) {
    this.loginSuccess = loginSuccess;
  }

  public boolean isDone() {
    return this.confirmation.isDone();
  }

  public CompletableFuture<Void> thenRun(Runnable runnable) {
    return this.confirmation.thenRun(runnable);
  }

  public void waitForConfirmation(Runnable runnable) {
    this.thenRun(() -> {
      try {
        runnable.run();
      } catch (Throwable throwable) {
        LimboAPI.getLogger().error("Failed to confirm transition for " + this.player, throwable);
      }

      try {
        ChannelHandlerContext ctx = this.connection.getChannel().pipeline().context(this.connection);
        for (MinecraftPacket packet : this.queuedPackets) {
          try {
            this.connection.channelRead(ctx, packet);
          } catch (Throwable throwable) {
            LimboAPI.getLogger().error("{}: exception handling exception in {}", ctx.channel().remoteAddress(),
                this.connection.getActiveSessionHandler(), throwable);
          }
        }

        this.queuedPackets.clear();
      } catch (Throwable throwable) {
        LimboAPI.getLogger().error("Failed to process packet queue for " + this.player, throwable);
      }
    });
  }

  @Override
  public boolean handle(LoginAcknowledgedPacket packet) {
    ServerLoginSuccessPacket sentLoginSuccess = this.loginSuccess;
    this.loginSuccess = null;
    if (this.connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_26_4) >= 0
        && this.pendingCompressionThreshold >= 0
        && (sentLoginSuccess == null || ConnectionOptions.isCompression(sentLoginSuccess.getOptions()))) {
      ChannelPipeline pipeline = this.connection.getChannel().pipeline();
      this.plugin.applyCompression(pipeline, this.pendingCompressionThreshold);
      this.plugin.notifyCompression(pipeline, true);
      if (!Settings.IMP.MAIN.COMPATIBILITY_MODE && pipeline.get(Connections.COMPRESSION_ENCODER) == null) {
        ChannelHandler frameHandler = pipeline.get(Connections.FRAME_ENCODER);
        if (frameHandler != null) {
          pipeline.remove(frameHandler);
        }
      }
    }

    this.plugin.setState(this.connection, StateRegistry.CONFIG);
    this.confirmation.complete(this);
    return true;
  }

  @Override
  public void handleGeneric(MinecraftPacket packet) {
    // As Velocity/LimboAPI can easly skip packets due to random delays, packets should be queued
    if (this.connection.getState() == StateRegistry.CONFIG) {
      this.queuedPackets.add(ReferenceCountUtil.retain(packet));
    }
  }

  @Override
  public void handleUnknown(ByteBuf buf) {
    this.connection.close(true);
  }

  @Override
  public void writabilityChanged() {
    if (BACKPRESSURE_LOG) {
      if (this.connection.getChannel().isWritable()) {
        LimboAPI.getLogger().info("{} is writable, will auto-read", this.player);
      } else {
        LimboAPI.getLogger().info("{} is not writable, not auto-reading", this.player);
      }
    }
  }

  @Override
  public void disconnected() {
    this.loginSuccess = null;
    try {
      if (this.player != null) {
        try {
          TEARDOWN_METHOD.invokeExact(this.player);
        } catch (Throwable e) {
          throw new ReflectionException(e);
        }
      }
    } finally {
      for (MinecraftPacket packet : this.queuedPackets) {
        ReferenceCountUtil.release(packet);
      }
    }
  }

  static {
    try {
      TEARDOWN_METHOD = MethodHandles.privateLookupIn(ConnectedPlayer.class, MethodHandles.lookup())
          .findVirtual(ConnectedPlayer.class, "teardown", MethodType.methodType(void.class));
    } catch (NoSuchMethodException | IllegalAccessException e) {
      throw new ReflectionException(e);
    }
  }
}
