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

package net.elytrium.limboapi.server.world.chunk;

import java.util.Arrays;
import java.util.List;
import net.elytrium.limboapi.api.chunk.VirtualBiome;
import net.elytrium.limboapi.api.chunk.VirtualBlock;
import net.elytrium.limboapi.api.chunk.VirtualBlockEntity;
import net.elytrium.limboapi.api.chunk.data.ChunkSnapshot;
import net.elytrium.limboapi.api.chunk.data.LightSection;
import net.elytrium.limboapi.server.world.SimpleBlock;

public class SimpleChunkSnapshot implements ChunkSnapshot {

  private final int posX;
  private final int posZ;
  private final boolean fullChunk;
  private final SimpleSection[] sections;
  private final LightSection[] light;
  private final VirtualBiome[][] biomes;
  private final VirtualBiome defaultBiome;
  private final List<VirtualBlockEntity.Entry> blockEntityEntries;

  private VirtualBiome[] defaultSection;
  private VirtualBiome[] flatBiomes;

  public SimpleChunkSnapshot(int posX, int posZ, boolean fullChunk, SimpleSection[] sections, LightSection[] light,
                             VirtualBiome[][] biomes, VirtualBiome defaultBiome, List<VirtualBlockEntity.Entry> blockEntityEntries) {
    this.posX = posX;
    this.posZ = posZ;
    this.fullChunk = fullChunk;
    this.sections = sections;
    this.light = light;
    this.biomes = new VirtualBiome[biomes.length][];
    for (int i = 0; i < biomes.length; ++i) {
      if (biomes[i] != null) {
        this.biomes[i] = Arrays.copyOf(biomes[i], biomes[i].length);
      }
    }
    this.defaultBiome = defaultBiome;
    this.blockEntityEntries = blockEntityEntries;
  }

  @Override
  public VirtualBlock getBlock(int posX, int posY, int posZ) {
    SimpleSection section = this.sections[posY >> 4];
    return section == null ? SimpleBlock.AIR : section.getBlockAt(posX, posY & 15, posZ);
  }

  @Override
  public int getPosX() {
    return this.posX;
  }

  @Override
  public int getPosZ() {
    return this.posZ;
  }

  @Override
  public boolean isFullChunk() {
    return this.fullChunk;
  }

  @Override
  public SimpleSection[] getSections() {
    return this.sections;
  }

  @Override
  public LightSection[] getLight() {
    return this.light;
  }

  @Override
  public VirtualBiome[] getBiomes() {
    if (this.flatBiomes == null) {
      int size = SimpleChunk.MAX_BIOMES_PER_SECTION;
      VirtualBiome[] flat = new VirtualBiome[this.biomes.length * size];
      for (int i = 0; i < this.biomes.length; ++i) {
        System.arraycopy(this.getBiomeSection(i), 0, flat, i * size, size);
      }

      this.flatBiomes = flat;
    }

    return this.flatBiomes;
  }

  @Override
  public VirtualBiome[] getBiomeSection(int sectionIndex) {
    VirtualBiome[] section = this.biomes[sectionIndex];
    if (section != null) {
      return section;
    }

    if (this.defaultSection == null) {
      VirtualBiome[] defaultSection = new VirtualBiome[SimpleChunk.MAX_BIOMES_PER_SECTION];
      Arrays.fill(defaultSection, this.defaultBiome);
      this.defaultSection = defaultSection;
    }

    return this.defaultSection;
  }

  @Override
  public List<VirtualBlockEntity.Entry> getBlockEntityEntries() {
    return this.blockEntityEntries;
  }
}
