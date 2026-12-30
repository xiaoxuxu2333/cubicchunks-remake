package io.github.opencubicchunks.cubicchunks.world.level.chunk;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import com.mojang.serialization.Lifecycle;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;

public class SectionHeightSerializationTest {
    private static PalettedContainerFactory factory;

    @BeforeAll
    static void setup() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        SharedConstants.IS_RUNNING_IN_IDE = true;
        MappedRegistry<Biome> biomeRegistry = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        var unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Biome plains = (Biome) unsafe.allocateInstance(Biome.class);
        biomeRegistry.register(
            ResourceKey.create(Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace("plains")),
            plains,
            net.minecraft.core.RegistrationInfo.BUILT_IN
        );
        RegistryAccess access = new RegistryAccess.ImmutableRegistryAccess(
            java.util.List.of(biomeRegistry)
        ) {
            @Override
            public <T> Optional<net.minecraft.core.Registry<T>> lookup(net.minecraft.resources.ResourceKey<? extends net.minecraft.core.Registry<? extends T>> key) {
                if (key.equals(Registries.BIOME)) {
                    return Optional.of((net.minecraft.core.Registry<T>) biomeRegistry);
                }
                return super.lookup(key);
            }
        };
        factory = PalettedContainerFactory.create(access);
    }

    private static LevelHeightAccessor tallWorldHeight() {
        // Tectonic max_y = 8128, min_y = -64 -> 8192 blocks, 512 sections, section Y in [-4, 507]
        return LevelHeightAccessor.create(-64, 8192);
    }

    private static ListTag writeSectionsLikeVanilla(List<SerializableChunkData.SectionData> source, boolean useFix) {
        ListTag list = new ListTag();
        for (SerializableChunkData.SectionData sd : source) {
            CompoundTag tag = new CompoundTag();
            LevelChunkSection sec = sd.chunkSection();
            if (sec != null) {
                Tag bs = factory.blockStatesContainerCodec().encodeStart(NbtOps.INSTANCE, sec.getStates()).result().orElseThrow();
                Tag bm = factory.biomeContainerCodec().encodeStart(NbtOps.INSTANCE, sec.getBiomes()).result().orElseThrow();
                tag.put("block_states", bs);
                tag.put("biomes", bm);
            }
            if (useFix) {
                int y = SectionHeightCompat.captureWriteSectionY(sd);
                SectionHeightCompat.writeSectionY(tag, "Y", (byte) y);
            } else {
                tag.putByte("Y", (byte) sd.y());
            }
            if (!tag.isEmpty()) {
                list.add(tag);
            }
        }
        return list;
    }

    private static LevelChunkSection[] simulateVanillaReadPlacement(LevelHeightAccessor lha, List<SerializableChunkData.SectionData> sectionData) {
        LevelChunkSection[] sections = new LevelChunkSection[lha.getSectionsCount()];
        for (int i = 0; i < sections.length; i++) {
            sections[i] = new LevelChunkSection(factory.createForBlockStates(), factory.createForBiomes());
        }
        // Exact mapping from SerializableChunkData.read():
        for (SerializableChunkData.SectionData sd : sectionData) {
            if (sd.chunkSection() != null) {
                sections[lha.getSectionIndexFromSectionY(sd.y())] = sd.chunkSection();
            }
        }
        return sections;
    }

    private static long countNonAir(LevelChunkSection[] sections, int fromIndex, int toExclusive) {
        long count = 0;
        for (int i = fromIndex; i < toExclusive; i++) {
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        if (!sections[i].getBlockState(x, y, z).isAir()) count++;
                    }
                }
            }
        }
        return count;
    }

    private static List<SerializableChunkData.SectionData> fullEmptySectionData(LevelHeightAccessor lha) {
        List<SerializableChunkData.SectionData> list = new ArrayList<>(lha.getSectionsCount());
        for (int i = 0; i < lha.getSectionsCount(); i++) {
            int y = lha.getSectionYFromSectionIndex(i);
            list.add(new SerializableChunkData.SectionData(y,
                new LevelChunkSection(factory.createForBlockStates(), factory.createForBiomes()), null, null));
        }
        return list;
    }

    private static void fillSolid(LevelChunkSection section, BlockState state) {
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    section.setBlockState(x, y, z, state, false);
                }
            }
        }
    }

    private static SerializableChunkData dummyContainer(LevelHeightAccessor lha, List<SerializableChunkData.SectionData> sections) {
        return new SerializableChunkData(
            factory,
            new net.minecraft.world.level.ChunkPos(0, 0),
            lha.getMinSectionY(),
            0L, 0L,
            net.minecraft.world.level.chunk.status.ChunkStatus.FULL,
            null, null, null,
            java.util.Map.of(),
            new net.minecraft.world.level.chunk.ChunkAccess.PackedTicks(java.util.List.of(), java.util.List.of()),
            new it.unimi.dsi.fastutil.shorts.ShortList[lha.getSectionsCount()],
            true,
            sections,
            java.util.List.of(),
            java.util.List.of(),
            new CompoundTag()
        );
    }

    @Test
    public void vanillaByteStorageCorruptsSectionsBeyondByteRangeOnReload() {
        LevelHeightAccessor lha = tallWorldHeight();
        assertTrue(SectionHeightCompat.needsIntSectionY(lha));

        List<SerializableChunkData.SectionData> source = fullEmptySectionData(lha);
        // Sections[0..23] correspond to real block heights -64..319: fill them with stone
        for (int i = 0; i < 24; i++) {
            fillSolid(source.get(i).chunkSection(), Blocks.STONE.defaultBlockState());
        }

        // Vanilla write truncates Y to byte; vanilla parse + read maps by byte Y - minSectionY
        CompoundTag root = new CompoundTag();
        root.putString("Status", "minecraft:full");
        root.putInt("xPos", 0);
        root.putInt("zPos", 0);
        root.put("sections", writeSectionsLikeVanilla(source, false));

        SerializableChunkData vanillaParsed = SerializableChunkData.parse(lha, factory, root);
        assertNotNull(vanillaParsed);
        LevelChunkSection[] memAfterVanilla = simulateVanillaReadPlacement(lha, vanillaParsed.sectionData());

        long undergroundNonAirAfterVanilla = countNonAir(memAfterVanilla, 0, 24);
        assertEquals(0L, undergroundNonAirAfterVanilla,
            "Vanilla byte-Y wrap-around overwrites sections[0..23] with high-altitude air sections");
    }

    @Test
    public void fixPreservesAllSectionsUpTo8128AcrossMultipleRoundTrips() {
        LevelHeightAccessor lha = tallWorldHeight();
        List<SerializableChunkData.SectionData> source = fullEmptySectionData(lha);

        fillSolid(source.get(0).chunkSection(), Blocks.DEEPSLATE.defaultBlockState());       // index 0   (y=-64..-49)
        fillSolid(source.get(5).chunkSection(), Blocks.STONE.defaultBlockState());            // index 5   (y=16..31)
        fillSolid(source.get(23).chunkSection(), Blocks.DIRT.defaultBlockState());            // index 23  (y=304..319)
        fillSolid(source.get(100).chunkSection(), Blocks.OAK_PLANKS.defaultBlockState());     // index 100 (y=1536)
        // Section Y = 128 (first section beyond byte 127)
        source.get(132).chunkSection().setBlockState(3, 7, 11, Blocks.GOLD_BLOCK.defaultBlockState(), false);
        // Section Y = 252 (wraps to byte -4 in vanilla, the exact culprit overwriting sections[0])
        fillSolid(source.get(256).chunkSection(), Blocks.DIAMOND_BLOCK.defaultBlockState());  // index 256 (y=4032..4047)
        // Highest section Y = 507 (block height 8112)
        source.get(511).chunkSection().setBlockState(1, 2, 3, Blocks.EMERALD_BLOCK.defaultBlockState(), false);

        long expectedTotal = countNonAirInSectionData(source);
        assertTrue(expectedTotal > 0);

        // Simulate multiple save-and-reload cycles
        List<SerializableChunkData.SectionData> current = source;
        for (int cycle = 1; cycle <= 3; cycle++) {
            CompoundTag root = new CompoundTag();
            root.putString("Status", "minecraft:full");
            root.putInt("xPos", 0);
            root.putInt("zPos", 0);
            root.put("sections", writeSectionsLikeVanilla(current, true));

            // Verify section 256 is stored as IntTag 252 (not wrapped byte -4)
            CompoundTag sec256Tag = root.getListOrEmpty("sections").getCompound(256).orElseThrow();
            assertInstanceOf(IntTag.class, sec256Tag.get("Y"));
            assertEquals(252, SectionHeightCompat.readSectionY(sec256Tag));

            // Run vanilla parse, then our mixin-equivalent post-parse fix, then vanilla read placement
            SerializableChunkData vanillaParsed = SerializableChunkData.parse(lha, factory, root);
            SerializableChunkData fixed = SectionHeightCompat.fixParsedSectionData(lha, factory, root, vanillaParsed);
            LevelChunkSection[] mem = simulateVanillaReadPlacement(lha, fixed.sectionData());

            assertEquals(4096L, countNonAir(mem, 0, 1), "Cycle " + cycle + ": deepslate layer must survive at y=-64");
            assertEquals(4096L, countNonAir(mem, 5, 6), "Cycle " + cycle + ": stone at y=16 must survive");
            assertEquals(4096L, countNonAir(mem, 23, 24), "Cycle " + cycle + ": dirt at y=304 must survive");
            assertEquals(4096L, countNonAir(mem, 100, 101), "Cycle " + cycle + ": planks at y=1536 must survive");
            assertEquals(4096L, countNonAir(mem, 256, 257), "Cycle " + cycle + ": diamond blocks at y=4032 must survive");
            assertEquals(expectedTotal, countNonAir(mem, 0, lha.getSectionsCount()),
                "Cycle " + cycle + ": total non-air blocks must match exactly");

            assertEquals(Blocks.DEEPSLATE.defaultBlockState(), mem[0].getBlockState(0, 0, 0));
            assertEquals(Blocks.STONE.defaultBlockState(), mem[5].getBlockState(0, 0, 0));
            assertEquals(Blocks.DIRT.defaultBlockState(), mem[23].getBlockState(0, 0, 0));
            assertEquals(Blocks.GOLD_BLOCK.defaultBlockState(), mem[132].getBlockState(3, 7, 11));
            assertTrue(mem[132].getBlockState(0, 0, 0).isAir());
            assertEquals(Blocks.DIAMOND_BLOCK.defaultBlockState(), mem[256].getBlockState(0, 0, 0));
            assertEquals(Blocks.EMERALD_BLOCK.defaultBlockState(), mem[511].getBlockState(1, 2, 3));

            // Carry forward for the next simulated reload cycle
            current = new ArrayList<>(lha.getSectionsCount());
            for (int i = 0; i < mem.length; i++) {
                current.add(new SerializableChunkData.SectionData(lha.getSectionYFromSectionIndex(i), mem[i], null, null));
            }
        }
    }

    @Test
    public void legacyByteTagSavesAreReadSafelyWithoutOverwritingLowSections() {
        LevelHeightAccessor lha = tallWorldHeight();
        List<SerializableChunkData.SectionData> source = fullEmptySectionData(lha);
        for (int i = 0; i < 24; i++) {
            fillSolid(source.get(i).chunkSection(), Blocks.STONE.defaultBlockState());
        }

        // Legacy ByteTag format on disk (from a save written before this fix)
        CompoundTag root = new CompoundTag();
        root.putString("Status", "minecraft:full");
        root.putInt("xPos", 0);
        root.putInt("zPos", 0);
        root.put("sections", writeSectionsLikeVanilla(source, false));

        SerializableChunkData vanillaParsed = SerializableChunkData.parse(lha, factory, root);
        SerializableChunkData fixed = SectionHeightCompat.fixParsedSectionData(lha, factory, root, vanillaParsed);
        LevelChunkSection[] mem = simulateVanillaReadPlacement(lha, fixed.sectionData());

        assertEquals(24L * 4096L, countNonAir(mem, 0, 24),
            "Legacy saves still on disk must not have sections[0..23] overwritten by wrapped high-altitude air");
    }

    @Test
    public void normalVanillaHeightWorldIsNotTouched() {
        LevelHeightAccessor lha = LevelHeightAccessor.create(-64, 384); // [-64, 320) + margin -> section Y in [-4, 19]
        assertFalse(SectionHeightCompat.needsIntSectionY(lha));
        List<SerializableChunkData.SectionData> list = fullEmptySectionData(lha);
        SerializableChunkData dummy = dummyContainer(lha, list);
        assertSame(dummy, SectionHeightCompat.fixParsedSectionData(lha, factory, new CompoundTag(), dummy));
    }

    private static long countNonAirInSectionData(List<SerializableChunkData.SectionData> list) {
        long count = 0;
        for (SerializableChunkData.SectionData sd : list) {
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        if (!sd.chunkSection().getBlockState(x, y, z).isAir()) count++;
                    }
                }
            }
        }
        return count;
    }
}





