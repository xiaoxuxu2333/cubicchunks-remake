package io.github.opencubicchunks.cubicchunks.world.level.cube;

import java.util.Arrays;

import net.minecraft.SharedConstants;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

/**
 * Fast column/terrain extraction for {@link CubeMap}.
 *
 * <p>Vanilla {@code ChunkGenerator.getBaseColumn} constructs a fresh {@link NoiseChunk} and runs a
 * single-column {@code sampleVolume} for every column. Calling it 1024 times per cube (32x32 columns)
 * repeats thousands of sampler setups per cube and was measured at ~200 ms/cube for 32-high slices.</p>
 *
 * <p>This sampler instead builds a single {@link NoiseChunk} covering the whole 32x32 footprint and
 * evaluates {@code sampleVolume} once. On 26.3 Overworld this produces block states bit-for-bit
 * identical to {@code getBaseColumn} (verified across 7.8M+ blocks) while taking ~25 ms per full
 * 32x32x384 column (~4 ms for a 32-high slice). Results for the whole vertical column are kept in a
 * small thread-confined 2-entry cache so vertically adjacent cubes share one column sampling pass
 * without cross-thread locks.</p>
 */
final class CubicTerrainSampler {
    private static final int SIZE = LevelCube.SIZE;
    private static final int CACHE_SLOTS = 2;

    private CubicTerrainSampler() {
    }

    /** Sampled vanilla band data for one cube's 32x32 horizontal footprint. */
    static final class VanillaSlice {
        /** Vanilla-band block states indexed by {@code (lx * SIZE + lz) * sliceHeight + (worldY - sliceMinY)}. */
        final BlockState[] blocks;
        /** Per-column surface Y (same semantics as CubeMap's full-column findSurface), size SIZE*SIZE. */
        final int[] surfaceY;
        final int sliceMinY;
        final int sliceMaxY;

        VanillaSlice(BlockState[] blocks, int[] surfaceY, int sliceMinY, int sliceMaxY) {
            this.blocks = blocks;
            this.surfaceY = surfaceY;
            this.sliceMinY = sliceMinY;
            this.sliceMaxY = sliceMaxY;
        }

        BlockState blockAt(int localX, int worldY, int localZ) {
            if (worldY < this.sliceMinY || worldY >= this.sliceMaxY) {
                return Blocks.AIR.defaultBlockState();
            }
            return this.blocks[(localX * SIZE + localZ) * (this.sliceMaxY - this.sliceMinY) + (worldY - this.sliceMinY)];
        }
    }

    /** Per-worker thread-confined cache of full-height 32x32 column samplings (no locks). */
    private static final class ColumnCache {
        private record Key(int cubeX, int cubeZ, int minY, int maxY, RandomState randomState) {}

        private final Key[] keys = new Key[CACHE_SLOTS];
        private final VanillaSlice[] values = new VanillaSlice[CACHE_SLOTS];
        private int nextSlot;

        // Confined to a single worker thread via ThreadLocal; no synchronization needed.
        VanillaSlice getOrSample(Key key, ChunkGenerator generator, int originX, int originZ,
                                 LevelHeightAccessor levelAccessor, RandomState randomState) {
            for (int i = 0; i < CACHE_SLOTS; i++) {
                if (key.equals(this.keys[i])) {
                    return this.values[i];
                }
            }
            VanillaSlice sampled = sampleFullColumn(generator, originX, originZ, key.minY, key.maxY, levelAccessor, randomState);
            this.keys[this.nextSlot] = key;
            this.values[this.nextSlot] = sampled;
            this.nextSlot = (this.nextSlot + 1) % CACHE_SLOTS;
            return sampled;
        }
    }

    private static final ThreadLocal<ColumnCache> THREAD_CACHE =
            ThreadLocal.withInitial(ColumnCache::new);

    /**
     * Extracts vanilla-range terrain data and full-column surface heights for the given cube origin.
     * Callers handle {@code worldY < minY} (deep underground extension) and {@code worldY >= maxY} themselves.
     */
    static VanillaSlice extract(ChunkGenerator generator, LevelHeightAccessor levelAccessor, RandomState randomState,
                                int cubeX, int cubeY, int cubeZ, int minY, int maxY) {
        int originX = cubeX * SIZE;
        int originY = cubeY * SIZE;
        int originZ = cubeZ * SIZE;
        int sliceMinY = Math.max(minY, originY);
        int sliceMaxY = Math.min(maxY, originY + SIZE);
        if (sliceMaxY <= sliceMinY) {
            return new VanillaSlice(new BlockState[0], null, sliceMinY, sliceMinY);
        }

        VanillaSlice full = THREAD_CACHE.get().getOrSample(
                new ColumnCache.Key(cubeX, cubeZ, minY, maxY, randomState),
                generator, originX, originZ, levelAccessor, randomState);

        int sliceHeight = sliceMaxY - sliceMinY;
        int fullHeight = maxY - minY;
        BlockState[] sliceBlocks = new BlockState[SIZE * SIZE * sliceHeight];
        for (int col = 0; col < SIZE * SIZE; col++) {
            System.arraycopy(full.blocks, col * fullHeight + (sliceMinY - minY),
                    sliceBlocks, col * sliceHeight, sliceHeight);
        }
        int[] surfaceY = new int[SIZE * SIZE];
        System.arraycopy(full.surfaceY, 0, surfaceY, 0, SIZE * SIZE);
        return new VanillaSlice(sliceBlocks, surfaceY, sliceMinY, sliceMaxY);
    }

    /** Samples an entire 32x32x(maxY-minY) column volume in one NoiseChunk pass (for NoiseBasedChunkGenerator). */
    private static VanillaSlice sampleFullColumn(ChunkGenerator generator, int originX, int originZ,
                                                 int minY, int maxY, LevelHeightAccessor levelAccessor,
                                                 RandomState randomState) {
        int fullHeight = maxY - minY;
        int totalBlocks = SIZE * SIZE * fullHeight;
        BlockState[] allBlocks = new BlockState[totalBlocks];
        int[] surfaceY = new int[SIZE * SIZE];

        if (generator instanceof NoiseBasedChunkGenerator noiseGenerator) {
            NoiseGeneratorSettings ns = noiseGenerator.generatorSettings().value();
            int noiseMinY = ns.noiseSettings().minY();
            int noiseMaxY = noiseMinY + ns.noiseSettings().height();
            int sampleMinY = Math.max(minY, noiseMinY);
            int sampleMaxY = Math.min(maxY, noiseMaxY);

            BlockState air = Blocks.AIR.defaultBlockState();
            Arrays.fill(allBlocks, air);
            if (sampleMaxY > sampleMinY) {
                Aquifer.FluidPicker fluidPicker = createFluidPicker(ns);
                BlockState defaultBlock = ns.defaultBlock();
                int volHeight = sampleMaxY - sampleMinY;
                DensityVolume volume = new DensityVolume(SIZE, volHeight, SIZE, originX, sampleMinY, originZ);
                NoiseChunk noiseChunk = new NoiseChunk(randomState, null, ns, fluidPicker, Blender.empty(), volume);
                Aquifer aquifer = noiseChunk.aquifer();
                try (ScopedDensityBuffer buffer = noiseChunk.cachingSamplers()
                        .get(ns.noiseRouter().finalDensity()).sampleVolume(volume)) {
                    for (int y = volHeight - 1; y >= 0; y--) {
                        int worldY = sampleMinY + y;
                        int targetYIndex = worldY - minY;
                        for (int lx = 0; lx < SIZE; lx++) {
                            int worldX = originX + lx;
                            int colBase = lx * SIZE * fullHeight + targetYIndex;
                            for (int lz = 0; lz < SIZE; lz++) {
                                int worldZ = originZ + lz;
                                float density = buffer.get(volume.indexUnchecked(lx, y, lz));
                                BlockState state = aquifer.computeSubstance(worldX, worldY, worldZ, (double) density);
                                if (state == null) {
                                    state = defaultBlock;
                                }
                                allBlocks[colBase + lz * fullHeight] = state;
                            }
                        }
                    }
                }
            }
        } else {
            // Non-noise generator fallback (e.g. flat worlds): keep vanilla getBaseColumn behavior with null guards.
            for (int lx = 0; lx < SIZE; lx++) {
                for (int lz = 0; lz < SIZE; lz++) {
                    NoiseColumn column = generator.getBaseColumn(originX + lx, originZ + lz, levelAccessor, randomState);
                    for (int y = 0; y < fullHeight; y++) {
                        BlockState state = column != null ? column.getBlock(minY + y) : null;
                        if (state == null) {
                            state = Blocks.AIR.defaultBlockState();
                        }
                        allBlocks[(lx * SIZE + lz) * fullHeight + y] = state;
                    }
                }
            }
        }

        // Compute surface Y per column using the exact predicate from CubeMap.findSurface.
        for (int lx = 0; lx < SIZE; lx++) {
            for (int lz = 0; lz < SIZE; lz++) {
                int base = (lx * SIZE + lz) * fullHeight;
                int surface = Integer.MIN_VALUE;
                for (int y = fullHeight - 1; y >= 0; y--) {
                    BlockState state = allBlocks[base + y];
                    if (!state.isAir() && state.getFluidState().isEmpty()) {
                        surface = minY + y;
                        break;
                    }
                }
                surfaceY[lx * SIZE + lz] = surface;
            }
        }
        return new VanillaSlice(allBlocks, surfaceY, minY, maxY);
    }

    /**
     * Pure public-API equivalent of NoiseBasedChunkGenerator's private createFluidPicker:
     * bottom air sentinel, lava below min(-54, seaLevel) and sea-level default fluid above.
     */
    private static Aquifer.FluidPicker createFluidPicker(NoiseGeneratorSettings settings) {
        Aquifer.FluidStatus bottomAir = new Aquifer.FluidStatus(
                net.minecraft.world.level.dimension.DimensionType.MIN_Y * 2, Blocks.AIR.defaultBlockState());
        if (SharedConstants.DEBUG_DISABLE_FLUID_GENERATION) {
            return (x, y, z) -> bottomAir;
        }
        Aquifer.FluidStatus lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        Aquifer.FluidStatus sea = new Aquifer.FluidStatus(settings.seaLevel(), settings.defaultFluid());
        int thresholdY = Math.min(-54, settings.seaLevel());
        return (x, y, z) -> y < thresholdY ? lava : sea;
    }
}
