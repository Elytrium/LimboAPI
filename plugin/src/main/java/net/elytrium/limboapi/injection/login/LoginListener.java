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
 *
 * This file contains some parts of Velocity, licensed under the AGPLv3 License (AGPLv3).
 *
 * Copyright (C) 2018 Velocity Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package net.elytrium.limboapi.injection.login;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.GameProfileRequestEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.network.HandshakeIntent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.crypto.IdentifiedKey;
import com.velocitypowered.api.proxy.player.TabList;
import com.velocitypowered.api.util.GameProfile;
import com.velocitypowered.api.util.UuidUtils;
import com.velocitypowered.proxy.VelocityServer;
import com.velocitypowered.proxy.config.VelocityConfiguration;
import com.velocitypowered.proxy.connection.MinecraftConnection;
import com.velocitypowered.proxy.connection.client.AuthSessionHandler;
import com.velocitypowered.proxy.connection.client.ClientPlaySessionHandler;
import com.velocitypowered.proxy.connection.client.ConnectedPlayer;
import com.velocitypowered.proxy.connection.client.InitialInboundConnection;
import com.velocitypowered.proxy.connection.client.LoginInboundConnection;
import com.velocitypowered.proxy.crypto.IdentifiedKeyImpl;
import com.velocitypowered.proxy.network.Connections;
import com.velocitypowered.proxy.protocol.StateRegistry;
import com.velocitypowered.proxy.protocol.packet.ConnectionOptions;
import com.velocitypowered.proxy.protocol.packet.ServerLoginSuccessPacket;
import com.velocitypowered.proxy.protocol.packet.SetCompressionPacket;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelPipeline;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.elytrium.commons.utils.reflection.ReflectionException;
import net.elytrium.limboapi.LimboAPI;
import net.elytrium.limboapi.Settings;
import net.elytrium.limboapi.api.event.LoginLimboRegisterEvent;
import net.elytrium.limboapi.injection.dummy.ClosedChannel;
import net.elytrium.limboapi.injection.dummy.ClosedMinecraftConnection;
import net.elytrium.limboapi.injection.dummy.DummyEventPool;
import net.elytrium.limboapi.injection.login.confirmation.LoginConfirmHandler;
import net.elytrium.limboapi.injection.packet.ServerLoginSuccessHook;
import net.elytrium.limboapi.injection.tablist.RewritingKeyedVelocityTabList;
import net.elytrium.limboapi.injection.tablist.RewritingVelocityTabList;
import net.elytrium.limboapi.injection.tablist.RewritingVelocityTabListLegacy;
import net.elytrium.limboapi.utils.LambdaUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

public class LoginListener {

  private static final ClosedMinecraftConnection CLOSED_MINECRAFT_CONNECTION;

  private static final Method FORWARDING_MODE;
  private static final Constructor<? extends TabList> KEYED_TAB_LIST;
  private static final Constructor<? extends TabList> LEGACY_TAB_LIST;
  private static final MethodHandle DELEGATE_FIELD;
  private static final BiConsumer<Object, MinecraftConnection> MC_CONNECTION_SETTER;
  private static final BiConsumer<Object, ConnectedPlayer> CONNECTED_PLAYER_SETTER;
  private static final MethodHandle CONNECTED_PLAYER_CONSTRUCTOR;
  private static final MethodHandle SPAWNED_FIELD;
  private static final BiConsumer<ConnectedPlayer, TabList> TAB_LIST_SETTER;

  private final LimboAPI plugin;
  private final VelocityServer server;

  public LoginListener(LimboAPI plugin, VelocityServer server) {
    this.plugin = plugin;
    this.server = server;
  }

  @Subscribe
  public void hookInitialServer(PlayerChooseInitialServerEvent event) {
    if (this.plugin.hasNextServer(event.getPlayer())) {
      event.setInitialServer(this.plugin.getNextServer(event.getPlayer()));
    }

    this.plugin.setLimboJoined(event.getPlayer());
  }

  @SuppressWarnings("ConstantConditions")
  public void hookLoginSession(GameProfileRequestEvent event) throws Throwable {
    // The connection is not always a LoginInboundConnection: LimboAPI re-fires a GameProfileRequestEvent in
    // LoginTasksQueue#finish using the InitialInboundConnection delegate, and in some cases (e.g. if the player
    // logged out or was kicked right before this hook) the connection may be broken. We must check the type
    // before casting, otherwise we'd throw a ClassCastException instead of gracefully skipping it.
    if (event.getConnection() instanceof LoginInboundConnection inboundConnection) {
      // Changing mcConnection to the closed one. For what? To break the "initializePlayer"
      // method (which checks mcConnection.isActive()) and to override it. :)
      InitialInboundConnection inbound = (InitialInboundConnection) DELEGATE_FIELD.invokeExact(inboundConnection);
      MinecraftConnection connection = inbound.getConnection();

      // Ensure that this method is always invoked inside EventLoop.
      if (!connection.eventLoop().inEventLoop()) {
        connection.eventLoop().execute(() -> {
          try {
            this.hookLoginSession(event);
          } catch (Throwable e) {
            throw new IllegalStateException("failed to handle login request", e);
          }
        });
        return;
      }

      Object handler = connection.getActiveSessionHandler();
      MC_CONNECTION_SETTER.accept(handler, CLOSED_MINECRAFT_CONNECTION);

      LoginConfirmHandler loginHandler = null;
      if (connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_20_2) >= 0) {
        connection.setActiveSessionHandler(StateRegistry.LOGIN,
            loginHandler = new LoginConfirmHandler(this.plugin, connection));
      }

      // From Velocity.
      if (!connection.isClosed()) {
        try {
          IdentifiedKey playerKey = inboundConnection.getIdentifiedKey();
          if (playerKey != null) {
            if (playerKey.getSignatureHolder() == null) {
              if (playerKey instanceof IdentifiedKeyImpl unlinkedKey) {
                // Failsafe
                if (!unlinkedKey.internalAddHolder(event.getGameProfile().getId())) {
                  playerKey = null;
                }
              }
            } else if (!Objects.equals(playerKey.getSignatureHolder(), event.getGameProfile().getId())) {
              playerKey = null;
            }
          }

          // Initiate a regular connection and move over to it.
          ConnectedPlayer player = (ConnectedPlayer) CONNECTED_PLAYER_CONSTRUCTOR.invokeExact(
              this.server,
              event.getGameProfile(),
              connection,
              inboundConnection.getVirtualHost().orElse(null),
              inboundConnection.getRawVirtualHost().orElse(null),
              event.isOnlineMode(),
              inboundConnection.getHandshakeIntent(),
              playerKey
          );

          if (connection.getProtocolVersion().noLessThan(ProtocolVersion.MINECRAFT_1_19_3)) {
            TAB_LIST_SETTER.accept(player, new RewritingVelocityTabList(player));
          } else if (connection.getProtocolVersion().noLessThan(ProtocolVersion.MINECRAFT_1_8)) {
            TAB_LIST_SETTER.accept(player, KEYED_TAB_LIST.newInstance(player, this.server));
          } else {
            TAB_LIST_SETTER.accept(player, LEGACY_TAB_LIST.newInstance(player, this.server));
          }

          if (connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_20_2) >= 0) {
            loginHandler.setPlayer(player);
          } else {
            CONNECTED_PLAYER_SETTER.accept(handler, player);
          }
          if (this.server.canRegisterConnection(player)) {
            if (!connection.isClosed()) {
              // Complete the Login process.
              int threshold = this.server.getConfiguration().getCompressionThreshold();
              ChannelPipeline pipeline = connection.getChannel().pipeline();
              boolean compressionHandshake = connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_26_4) >= 0;
              boolean compressionEnabled = threshold >= 0 && connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_8) >= 0
                  && pipeline.context(Connections.FRAME_ENCODER) != null;
              if (compressionEnabled) {
                connection.write(new SetCompressionPacket(threshold));
                if (compressionHandshake) {
                  loginHandler.setPendingCompressionThreshold(threshold);
                } else {
                  this.plugin.applyCompression(pipeline, threshold);
                }
              }

              if (!Settings.IMP.MAIN.COMPATIBILITY_MODE) {
                pipeline.remove(Connections.FRAME_ENCODER);
              }

              this.plugin.inject3rdParty(connection, pipeline);
              if (!compressionHandshake) {
                this.plugin.notifyCompression(pipeline, compressionEnabled);
              }

              VelocityConfiguration configuration = this.server.getConfiguration();
              UUID playerUniqueID = player.getUniqueId();
              if ("NONE".equals(((Enum<?>) FORWARDING_MODE.invoke(configuration)).name())) {
                playerUniqueID = UuidUtils.generateOfflinePlayerUuid(player.getUsername());
              }

              ServerLoginSuccessPacket success = new ServerLoginSuccessPacket();
              success.setUsername(player.getUsername());
              success.setProperties(player.getGameProfileProperties());
              success.setUuid(playerUniqueID);
              success.setSessionId(this.server.getSessionId());
              if (compressionEnabled) {
                success.setOptions(ConnectionOptions.COMPRESSION);
              }

              if (Settings.IMP.MAIN.COMPATIBILITY_MODE) {
                connection.write(success);
              } else {
                ServerLoginSuccessHook successHook = new ServerLoginSuccessHook();
                successHook.setUsername(player.getUsername());
                successHook.setProperties(player.getGameProfileProperties());
                successHook.setUuid(playerUniqueID);
                successHook.setSessionId(this.server.getSessionId());
                if (compressionEnabled) {
                  successHook.setOptions(ConnectionOptions.COMPRESSION);
                }
                connection.write(successHook);

                ChannelHandler compressionHandler = pipeline.get(Connections.COMPRESSION_ENCODER);
                if (compressionHandler != null) {
                  connection.write(this.plugin.encodeSingleLogin(success, connection.getProtocolVersion(), connection.getChannel().alloc()));
                } else {
                  ChannelHandler frameHandler = pipeline.get(Connections.FRAME_ENCODER);
                  if (frameHandler != null) {
                    pipeline.remove(frameHandler);
                  }

                  connection.write(this.plugin.encodeSingleLoginUncompressed(success, connection.getProtocolVersion(), connection.getChannel().alloc()));
                }
              }

              this.plugin.setInitialID(player, playerUniqueID);

              if (connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_20_2) >= 0) {
                loginHandler.thenRun(() -> this.fireRegisterEvent(player, connection, inbound, handler));
              } else {
                connection.setState(StateRegistry.PLAY);
                this.fireRegisterEvent(player, connection, inbound, handler);
              }
            }
          } else {
            player.disconnect0(Component.translatable("velocity.error.already-connected-proxy", NamedTextColor.RED), true);
          }
        } catch (Throwable e) {
          inbound.getConnection().close();
          throw e;
        }
      }
    }
  }

  private void fireRegisterEvent(ConnectedPlayer player, MinecraftConnection connection,
      InitialInboundConnection inbound, Object handler) {
    this.server.getEventManager().fire(new LoginLimboRegisterEvent(player)).thenAcceptAsync(limboRegisterEvent -> {
      if (connection.isClosed()) {
        return;
      }

      LoginTasksQueue queue = new LoginTasksQueue(this.plugin, handler, this.server, player, inbound, limboRegisterEvent.getOnJoinCallbacks());
      this.plugin.addLoginQueue(player, queue);
      this.plugin.setKickCallback(player, limboRegisterEvent.getOnKickCallback());
      queue.next();
    }, connection.eventLoop()).exceptionally(t -> {
      LimboAPI.getLogger().error("Exception while registering LimboAPI login handlers for {}.", player, t);
      return null;
    });
  }

  @Subscribe
  public void hookPlaySession(ServerConnectedEvent event) {
    ConnectedPlayer player = (ConnectedPlayer) event.getPlayer();
    MinecraftConnection connection = player.getConnection();

    // 1.20.2+ can ignore this, as it should be despawned by default
    if (connection.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_20_2) >= 0) {
      return;
    }

    connection.eventLoop().execute(() -> {
      if (!(connection.getActiveSessionHandler() instanceof ClientPlaySessionHandler)) {
        try {
          ClientPlaySessionHandler playHandler = new ClientPlaySessionHandler(this.server, player);
          SPAWNED_FIELD.invokeExact(playHandler, this.plugin.isLimboJoined(player));
          connection.setActiveSessionHandler(connection.getState(), playHandler);
        } catch (Throwable e) {
          throw new ReflectionException(e);
        }
      }
    });
  }

  private static Constructor<? extends TabList> tabListConstructor(Class<? extends TabList> type) throws ReflectiveOperationException {
    try {
      type.getSuperclass().getConstructor(ConnectedPlayer.class, VelocityServer.class);
    } catch (NoSuchMethodException legacy) {
      return type.getConstructor(ConnectedPlayer.class, com.velocitypowered.api.proxy.ProxyServer.class);
    }
    return Class.forName(type.getName() + "442").asSubclass(TabList.class).getConstructor(ConnectedPlayer.class, VelocityServer.class);
  }

  static {
    CLOSED_MINECRAFT_CONNECTION = new ClosedMinecraftConnection(new ClosedChannel(new DummyEventPool()), null);

    try {
      KEYED_TAB_LIST = tabListConstructor(RewritingKeyedVelocityTabList.class);
      LEGACY_TAB_LIST = tabListConstructor(RewritingVelocityTabListLegacy.class);
      FORWARDING_MODE = VelocityConfiguration.class.getMethod("getPlayerInfoForwardingMode");
      CONNECTED_PLAYER_CONSTRUCTOR = MethodHandles.privateLookupIn(ConnectedPlayer.class, MethodHandles.lookup())
          .findConstructor(ConnectedPlayer.class,
              MethodType.methodType(
                  void.class,
                  VelocityServer.class,
                  GameProfile.class,
                  MinecraftConnection.class,
                  InetSocketAddress.class,
                  String.class,
                  boolean.class,
                  HandshakeIntent.class,
                  IdentifiedKey.class
              )
          );

      DELEGATE_FIELD = MethodHandles.privateLookupIn(LoginInboundConnection.class, MethodHandles.lookup())
          .findGetter(LoginInboundConnection.class, "delegate", InitialInboundConnection.class);

      Field mcConnectionField = AuthSessionHandler.class.getDeclaredField("mcConnection");
      mcConnectionField.setAccessible(true);
      MC_CONNECTION_SETTER = LambdaUtil.setterOf(mcConnectionField);

      Field connectedPlayerField = AuthSessionHandler.class.getDeclaredField("connectedPlayer");
      connectedPlayerField.setAccessible(true);
      CONNECTED_PLAYER_SETTER = LambdaUtil.setterOf(connectedPlayerField);

      SPAWNED_FIELD = MethodHandles.privateLookupIn(ClientPlaySessionHandler.class, MethodHandles.lookup())
          .findSetter(ClientPlaySessionHandler.class, "spawned", boolean.class);

      Field tabListField = ConnectedPlayer.class.getDeclaredField("tabList");
      tabListField.setAccessible(true);
      TAB_LIST_SETTER = LambdaUtil.setterOf(tabListField);
    } catch (Throwable e) {
      throw new ReflectionException(e);
    }
  }
}
