package io.github.opencubicchunks.cubicchunks.world.level.chunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;

/**
 * Supports section Y coordinates outside the vanilla NBT {@code byte} range (-128..127) for
 * ultra-tall worlds (e.g. min_y=-64, max_y=8128 -> section Y in [-4, 507]).
 *
 * Vanilla {@link SerializableChunkData} writes section Y with {@code putByte("Y", (byte) y)} and
 * reads it with {@code getByteOr("Y", (byte) 0)}, mapping entries back by {@code y - minSectionY}.
 * When section Y exceeds 127, the byte wraps around (e.g. section index 256 has Y=252 -> byte -4),
 * causing high-altitude empty sections to overwrite real underground/terrain sections on load.
 *
 * When (and only when) a world's section Y range exceeds [-128, 127], this helper:
 *  - writes section "Y" as a 32-bit IntTag (never truncated), and
 *  - reads section "Y" via {@link NumericTag#intValue()} (compatible with both IntTag and legacy ByteTag),
 *    placing each section at its true index with strict array bounds checks.
 * Normal-height worlds are left completely untouched and use the unmodified vanilla path.
 */
public final class SectionHeightCompat {
    private static final Logger LOGGER = LoggerFactory.getLogger("cubicchunks");
    private static final ThreadLocal<Integer> PENDING_WRITE_SECTION_Y = new ThreadLocal<>();
    private static final AtomicBoolean LOGGED_WRITE = new AtomicBoolean();
    private static final AtomicBoolean LOGGED_READ = new AtomicBoolean();

    private SectionHeightCompat() {
    }

    /**
     * @return true if any section Y in this dimension can exceed the signed byte range [-128, 127].
     */
    public static boolean needsIntSectionY(LevelHeightAccessor heightAccessor) {
        if (heightAccessor == null) return false;
        int minSectionY = heightAccessor.getMinSectionY();
        int maxSectionY = minSectionY + heightAccessor.getSectionsCount() - 1;
        return minSectionY < -128 || maxSectionY > 127;
    }

    /**
     * Reads the full integer section Y from a section NBT tag, accepting both IntTag (new writes)
     * and ByteTag (unmodified vanilla / older saves).
     */
    public static int readSectionY(CompoundTag sectionTag) {
        Tag tag = sectionTag.get("Y");
        if (tag instanceof NumericTag num) {
            return num.intValue();
        }
        return 0;
    }

    /**
     * Called at the SectionData.y field read inside SerializableChunkData#write, before the vanilla
     * i2b cast truncates it. Captures the true int value for the immediately following putByte call.
     */
    public static int captureWriteSectionY(SerializableChunkData.SectionData sectionData) {
        int y = sectionData.y();
        PENDING_WRITE_SECTION_Y.set(y);
        return y;
    }

    /**
     * Redirects CompoundTag#putByte inside SerializableChunkData#write. Writes the section "Y" as
     * an IntTag so coordinates beyond [-128, 127] survive round trips without wrap-around.
     */
    public static void writeSectionY(CompoundTag tag, String key, byte vanillaByteValue) {
        if ("Y".equals(key)) {
            Integer fullY = PENDING_WRITE_SECTION_Y.get();
            PENDING_WRITE_SECTION_Y.remove();
            if (fullY != null) {
                tag.putInt(key, fullY);
                if (LOGGED_WRITE.compareAndSet(false, true)) {
                    LOGGER.info("CubicChunks: Ultra-tall section Y IntTag storage active (first saved section Y={})", fullY);
                }
                return;
            }
        }
        tag.putByte(key, vanillaByteValue);
    }

    /**
     * Replaces a vanilla-parsed SerializableChunkData's section list with one mapped by true integer Y
     * when the dimension exceeds byte section coordinates. Otherwise returns the original instance.
     */
    public static SerializableChunkData fixParsedSectionData(
        LevelHeightAccessor heightAccessor,
        PalettedContainerFactory factory,
        CompoundTag originalTag,
        SerializableChunkData vanillaParsed
    ) {
        if (vanillaParsed == null || !needsIntSectionY(heightAccessor)) {
            return vanillaParsed;
        }

        List<SerializableChunkData.SectionData> rebuilt =
            buildSectionDataList(heightAccessor, factory, originalTag.getListOrEmpty("sections"));

        if (LOGGED_READ.compareAndSet(false, true)) {
            LOGGER.info("CubicChunks: Ultra-tall section Y IntTag reading active (minSectionY={}, sectionCount={}, sections={})",
                heightAccessor.getMinSectionY(), heightAccessor.getSectionsCount(), rebuilt.size());
        }

        return new SerializableChunkData(
            vanillaParsed.containerFactory(),
            vanillaParsed.chunkPos(),
            vanillaParsed.minSectionY(),
            vanillaParsed.lastUpdateTime(),
            vanillaParsed.inhabitedTime(),
            vanillaParsed.chunkStatus(),
            vanillaParsed.blendingData(),
            vanillaParsed.belowZeroRetrogen(),
            vanillaParsed.upgradeData(),
            vanillaParsed.heightmaps(),
            vanillaParsed.packedTicks(),
            vanillaParsed.postProcessingSections(),
            vanillaParsed.lightCorrect(),
            rebuilt,
            vanillaParsed.entities(),
            vanillaParsed.blockEntities(),
            vanillaParsed.structureData()
        );
    }

    /**
     * Decodes each section using its full integer Y and vanilla's codecs, so the subsequent vanilla
     * {@code sections[y - minSectionY] = chunkSection} placement lands on exact positions.
     */
    public static List<SerializableChunkData.SectionData> buildSectionDataList(
        LevelHeightAccessor heightAccessor,
        PalettedContainerFactory factory,
        ListTag sectionsTag
    ) {
        List<SerializableChunkData.SectionData> result = new ArrayList<>(sectionsTag.size());
        int minSectionY = heightAccessor.getMinSectionY();
        int sectionCount = heightAccessor.getSectionsCount();
        boolean[] occupied = new boolean[sectionCount];

        for (int i = 0; i < sectionsTag.size(); i++) {
            Optional<CompoundTag> opt = sectionsTag.getCompound(i);
            if (opt.isEmpty()) continue;
            CompoundTag s = opt.get();

            int index;
            Tag yTag = s.get("Y");
            if (yTag instanceof net.minecraft.nbt.IntTag) {
                // New format: exact 32-bit integer section Y.
                int y = ((NumericTag) yTag).intValue();
                index = y - minSectionY;
            } else if (yTag instanceof NumericTag num) {
                // Legacy ByteTag format: if list preserves vanilla write order, position i is the exact
                // array slot (byte Y wraps every 256 entries). Otherwise fall back to byte Y without
                // allowing later wrapped entries to overwrite already-placed lower sections.
                int byteY = num.byteValue();
                if (i < sectionCount && (byte) (minSectionY + i) == (byte) byteY) {
                    index = i;
                } else {
                    index = byteY - minSectionY;
                }
            } else {
                index = i; // fallback to list order if Y tag is missing
                index = i;
            }

            if (index < 0 || index >= sectionCount || occupied[index]) {
                continue;
            }
            occupied[index] = true;
            int realY = minSectionY + index;

            PalettedContainer<BlockState> states = s.getCompound("block_states")
                .flatMap(c -> factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE, c).result())
                .orElseGet(factory::createForBlockStates);

            PalettedContainerRO<Holder<Biome>> biomes = s.getCompound("biomes")
                .flatMap(c -> factory.biomeContainerCodec().parse(NbtOps.INSTANCE, c).result())
                .map(PalettedContainerRO.class::cast)
                .orElseGet(() -> factory.createForBiomes());

            LevelChunkSection section = new LevelChunkSection(states, biomes);
            DataLayer blockLight = s.getByteArray("BlockLight").map(DataLayer::new).orElse(null);
            DataLayer skyLight = s.getByteArray("SkyLight").map(DataLayer::new).orElse(null);

            result.add(new SerializableChunkData.SectionData(realY, section, blockLight, skyLight));
        }
        return result;
    }
}

