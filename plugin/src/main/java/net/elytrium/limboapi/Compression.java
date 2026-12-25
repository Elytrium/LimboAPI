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

package net.elytrium.limboapi;

import com.velocitypowered.natives.compression.VelocityCompressor;
import com.velocitypowered.natives.encryption.JavaVelocityCipher;
import com.velocitypowered.natives.util.BufferPreference;
import com.velocitypowered.natives.util.Natives;
import com.velocitypowered.proxy.protocol.ProtocolUtils;
import com.velocitypowered.proxy.protocol.netty.MinecraftCompressDecoder;
import com.velocitypowered.proxy.protocol.netty.MinecraftCompressorAndLengthEncoder;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Arrays;
import net.elytrium.commons.utils.reflection.ReflectionException;

public final class Compression {

  private static final Constructor<MinecraftCompressorAndLengthEncoder> ENCODER;
  private static final Constructor<MinecraftCompressDecoder> DECODER;
  private static final Object FACTORY;
  private static final Method CREATE;
  private static final boolean DIRECT;
  private static final boolean JAVA_CIPHER;

  static {
    try {
      ClassLoader loader = MinecraftCompressDecoder.class.getClassLoader();
      // A plugin may expose both codec libraries. The proxy constructor determines the ABI.
      Class<?> type = Arrays.stream(MinecraftCompressorAndLengthEncoder.class.getConstructors())
          .filter(ctor -> ctor.getParameterCount() == 2 && ctor.getParameterTypes()[0] == int.class)
          .findFirst().orElseThrow().getParameterTypes()[1];
      Object factory;
      Method create;
      boolean direct;
      boolean javaCipher;
      if (type.getName().equals("io.papermc.crumple.compression.CrumpleCompressor")) {
        Class<?> crumple = loader.loadClass("io.papermc.crumple.Crumple");
        Object compression = crumple.getMethod("compress").invoke(null);
        final Object cipher = crumple.getMethod("cipher").invoke(null);
        factory = compression.getClass().getMethod("factory").invoke(compression);
        create = loader.loadClass("io.papermc.crumple.compression.CrumpleCompressorFactory").getMethod("create", int.class);
        direct = compression.getClass().getMethod("bufferPreference").invoke(compression).toString().startsWith("DIRECT_");
        javaCipher = !(boolean) cipher.getClass().getMethod("isNative").invoke(cipher);
      } else if (type.getName().equals("com.velocitypowered.natives.compression.VelocityCompressor")) {
        factory = null;
        create = null;
        try (VelocityCompressor compressor = Natives.compress.get().create(1)) {
          BufferPreference preference = compressor.preferredBufferType();
          direct = preference == BufferPreference.DIRECT_PREFERRED || preference == BufferPreference.DIRECT_REQUIRED;
        }
        javaCipher = Natives.cipher.get() == JavaVelocityCipher.FACTORY;
      } else {
        throw new IllegalStateException("Unsupported proxy compressor " + type);
      }
      FACTORY = factory;
      CREATE = create;
      DIRECT = direct;
      JAVA_CIPHER = javaCipher;
      ENCODER = MinecraftCompressorAndLengthEncoder.class.getConstructor(int.class, type);
      DECODER = MinecraftCompressDecoder.class.getConstructor(int.class, type, ProtocolUtils.Direction.class);
    } catch (ReflectiveOperationException e) {
      throw new ReflectionException(e);
    }
  }

  private Compression() {
  }

  public static boolean directBuffers() {
    return DIRECT;
  }

  public static boolean javaCipher() {
    return JAVA_CIPHER;
  }

  private static Object compressor(int level) throws ReflectiveOperationException {
    return CREATE == null ? Natives.compress.get().create(level) : CREATE.invoke(FACTORY, level);
  }

  public static MinecraftCompressorAndLengthEncoder encoder(int threshold, int level) {
    try {
      return ENCODER.newInstance(threshold, compressor(level));
    } catch (ReflectiveOperationException e) {
      throw new ReflectionException(e);
    }
  }

  static MinecraftCompressDecoder decoder(int threshold, int level) {
    try {
      return DECODER.newInstance(threshold, compressor(level), ProtocolUtils.Direction.SERVERBOUND);
    } catch (ReflectiveOperationException e) {
      throw new ReflectionException(e);
    }
  }
}
