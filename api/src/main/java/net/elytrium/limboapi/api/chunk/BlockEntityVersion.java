/*
 * Copyright (C) 2021 - 2025 Elytrium
 *
 * The LimboAPI (excluding the LimboAPI plugin) is licensed under the terms of the MIT License. For more details,
 * reference the LICENSE file in the api top-level directory.
 */

package net.elytrium.limboapi.api.chunk;

import com.velocitypowered.api.network.ProtocolVersion;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import net.elytrium.limboapi.api.utils.EnumUniverse;

public enum BlockEntityVersion {
  LEGACY(EnumSet.range(ProtocolVersion.MINECRAFT_1_7_2, ProtocolVersion.MINECRAFT_1_18_2)),
  MINECRAFT_1_19(ProtocolVersion.MINECRAFT_1_19),
  MINECRAFT_1_19_1(ProtocolVersion.MINECRAFT_1_19_1),
  MINECRAFT_1_19_3(ProtocolVersion.MINECRAFT_1_19_3),
  MINECRAFT_1_19_4(ProtocolVersion.MINECRAFT_1_19_4),
  MINECRAFT_1_20(ProtocolVersion.MINECRAFT_1_20),
  MINECRAFT_1_20_2(ProtocolVersion.MINECRAFT_1_20_2),
  MINECRAFT_1_20_3(ProtocolVersion.MINECRAFT_1_20_3),
  MINECRAFT_1_20_5(ProtocolVersion.MINECRAFT_1_20_5),
  MINECRAFT_1_21(ProtocolVersion.MINECRAFT_1_21),
  MINECRAFT_1_21_2(ProtocolVersion.MINECRAFT_1_21_2),
  MINECRAFT_1_21_4(ProtocolVersion.MINECRAFT_1_21_4),
  MINECRAFT_1_21_5(ProtocolVersion.MINECRAFT_1_21_5),
  MINECRAFT_1_21_6(ProtocolVersion.MINECRAFT_1_21_6),
  MINECRAFT_1_21_7(ProtocolVersion.MINECRAFT_1_21_7),
  MINECRAFT_1_21_9(ProtocolVersion.MINECRAFT_1_21_9),
  MINECRAFT_1_21_11(ProtocolVersion.MINECRAFT_1_21_11),
  MINECRAFT_26_1(ProtocolVersion.MINECRAFT_26_1),
  MINECRAFT_26_2(ProtocolVersion.MINECRAFT_26_2),
  MINECRAFT_26_3(ProtocolVersion.MINECRAFT_26_3),
  MINECRAFT_26_4(ProtocolVersion.MINECRAFT_26_4),
  MINECRAFT_26_4_1(ProtocolVersion.MINECRAFT_26_4_1);

  private static final EnumMap<ProtocolVersion, BlockEntityVersion> MC_VERSION_TO_ITEM_VERSIONS = new EnumMap<>(ProtocolVersion.class);
  private static final Map<String, BlockEntityVersion> KEY_LOOKUP = Map.copyOf(EnumUniverse.createProtocolLookup(values(), version -> version.versions));

  private final Set<ProtocolVersion> versions;

  BlockEntityVersion(ProtocolVersion... versions) {
    this.versions = EnumSet.copyOf(Arrays.asList(versions));
  }

  BlockEntityVersion(Set<ProtocolVersion> versions) {
    this.versions = versions;
  }

  public ProtocolVersion getMinSupportedVersion() {
    return this.versions.iterator().next();
  }

  public Set<ProtocolVersion> getVersions() {
    return this.versions;
  }

  static {
    for (BlockEntityVersion version : BlockEntityVersion.values()) {
      for (ProtocolVersion protocolVersion : version.getVersions()) {
        MC_VERSION_TO_ITEM_VERSIONS.put(protocolVersion, version);
      }
    }
  }

  public static BlockEntityVersion parse(String from) {
    BlockEntityVersion version = KEY_LOOKUP.get(from);
    if (version == null) {
      throw new IllegalStateException("no block entity version found for " + from);
    }

    return version;
  }

  public static BlockEntityVersion from(ProtocolVersion protocolVersion) {
    return MC_VERSION_TO_ITEM_VERSIONS.get(protocolVersion);
  }
}
