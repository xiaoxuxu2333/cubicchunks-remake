package io.github.opencubicchunks.cubicchunks.world.level.cube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.opencubicchunks.cubicchunks.world.level.chunklike.CloPos;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Equivalence oracle and A/B benchmark for cube generation optimizations.
 * Verifies that lattice pre-sampling and single-NoiseChunk volume sampling produce
 * bit-for-bit identical results to the original per-point / per-column methods.
 */
class CubeGenerationOptimizationTest {
    private static final int SIZE = LevelCube.SIZE;
    private static PalettedContainerFactory factory;

    @BeforeAll
    static void bootstrapMc() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        factory = OverworldNoiseTestSupport.createFactory();
    }

    @Test
    void latticePreSamplingMatchesValueNoise3BitForBit() {
        long[] seeds = {0L, 123456789L, -987654321L, Long.MIN_VALUE};
        double[] freqs = {0.045D, 0.11D, 0.18D, 0.3D};
        int[][] origins = {{0, 0, 0}, {-320, -160, 288}, {317, -47, -999}, {-13, -64, 77}};
        for (long seed : seeds) {
            for (double freq : freqs) {
                for (int[] o : origins) {
                    CubicNoiseSampler.ValueNoise3Grid grid = new CubicNoiseSampler.ValueNoise3Grid(
                            o[0], o[1], o[2], SIZE, SIZE, SIZE, freq, seed);
                    for (int x = o[0]; x < o[0] + SIZE; x++) {
                        for (int y = o[1]; y < o[1] + SIZE; y += 3) {
                            for (int z = o[2]; z < o[2] + SIZE; z++) {
                                double expected = CubeMap.valueNoise3(x * freq, y * freq, z * freq, seed);
                                double actual = grid.sample(x * freq, y * freq, z * freq);
                                assertEquals(Double.doubleToLongBits(expected), Double.doubleToLongBits(actual),
                                        "valueNoise3 bit mismatch at " + x + "," + y + "," + z);
                                double actualLocal = grid.sampleLocal(x - o[0], y - o[1], z - o[2]);
                                assertEquals(Double.doubleToLongBits(expected), Double.doubleToLongBits(actualLocal),
                                        "valueNoise3 sampleLocal bit mismatch at " + x + "," + y + "," + z);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void undergroundSamplerMatchesPickUndergroundAcrossDensitiesAndBands() {
        long seed = 42424242L;
        double[] densities = {0.0D, 0.25D, 0.5D, 1.0D, 1.5D, 2.3D, 5.0D, 8.0D};
        // Bands covering deep (y<-32), shallow negative (-32<=y<0) and non-deep (y>=0, pocket variety)
        int[] originsY = {-96, -32, 0};
        Set<BlockState> defaultDensityDistinct = new HashSet<>();
        for (double density : densities) {
            long compared = 0;
            long mismatches = 0;
            for (int ox : new int[]{-640, 1280, 8192}) {
                int oz = 960;
                for (int oy : originsY) {
                    CubicNoiseSampler.UndergroundSampler sampler =
                            new CubicNoiseSampler.UndergroundSampler(ox, oy, oz, SIZE, seed, density);
                    for (int y = oy; y < oy + SIZE; y++) {
                        for (int x = 0; x < SIZE; x++) {
                            for (int z = 0; z < SIZE; z++) {
                                BlockState expected = CubeMap.pickUnderground(y, ox + x, oz + z, seed, density);
                                BlockState actual = sampler.pick(y, ox + x, oz + z);
                                BlockState actualLocal = sampler.pickLocal(x, y - oy, z);
                                if (expected != actual || expected != actualLocal) {
                                    mismatches++;
                                }
                                compared++;
                                if (density == 1.0D && actual != null) defaultDensityDistinct.add(actual);
                            }
                        }
                    }
                }
            }
            assertEquals(0, mismatches, "Underground mismatch for density=" + density);
            assertEquals(9L * SIZE * SIZE * SIZE, compared, "Expected exact sample count per density");
        }
        // Ensure default density produced a rich mix of ores and geological pocket blocks across the 9 cubes.
        assertTrue(defaultDensityDistinct.size() >= 10,
                "Expected rich ore/pocket variety at density 1.0, got " + defaultDensityDistinct.size() + ": " + defaultDensityDistinct);
    }

    @Test
    void equivalenceOracleDetectsSeedAndDensityMutants() {
        long seed = 777L;
        double density = 1.0D;
        int ox = 128, oy = -128, oz = -256;
        CubicNoiseSampler.UndergroundSampler sampler =
                new CubicNoiseSampler.UndergroundSampler(ox, oy, oz, SIZE, seed, density);

        long nonNullResults = 0;
        long wrongSeedMismatches = 0;
        long wrongDensityMismatches = 0;
        for (int y = oy; y < oy + SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                for (int z = 0; z < SIZE; z++) {
                    BlockState expected = CubeMap.pickUnderground(y, ox + x, oz + z, seed, density);
                    BlockState actual = sampler.pick(y, ox + x, oz + z);
                    assertEquals(expected, actual);
                    if (actual != null) nonNullResults++;

                    // Mutant 1: wrong seed (corrupted salt) must be flagged by cell-by-cell comparison
                    BlockState mutantSeed = CubeMap.pickUnderground(y, ox + x, oz + z, seed ^ 0x55AA55L, density);
                    if (mutantSeed != actual) wrongSeedMismatches++;

                    // Mutant 2: slightly wrong oreDensity (1.0 -> 1.01) must also be flagged
                    BlockState mutantDensity = CubeMap.pickUnderground(y, ox + x, oz + z, seed, 1.01D);
                    if (mutantDensity != actual) wrongDensityMismatches++;
                }
            }
        }
        assertTrue(nonNullResults > 500, "Oracle samples must exercise non-trivial ore/pocket output");
        assertTrue(wrongSeedMismatches > 1000, "Cell-wise oracle failed to catch wrong-seed mutant");
        assertTrue(wrongDensityMismatches > 0, "Cell-wise oracle failed to catch oreDensity mutant");
    }

    @Test
    void vanillaTerrainVolumeSamplingMatchesGetBaseColumnAndSurfaceY() throws Exception {
        long seed = 8675309L;
        OverworldNoiseTestSupport.Setup setup = OverworldNoiseTestSupport.create(seed);
        int minY = setup.settings().noiseSettings().minY();
        int height = setup.settings().noiseSettings().height();
        int maxY = minY + height;
        LevelHeightAccessor fullAccessor = LevelHeightAccessor.create(minY, height);
        RandomSource rand = RandomSource.create(2026L);

        long blocksChecked = 0, surfaceChecked = 0, mismatches = 0;
        for (int area = 0; area < 6; area++) {
            int cx = rand.nextInt(300) - 150;
            int cz = rand.nextInt(300) - 150;
            // Full vertical stack from cubeY = minY/SIZE (-2) to 9 (y up to 320), i.e. every vanilla cube layer.
            for (int cy = -2; cy <= 9; cy++) {
                int originY = cy * SIZE;
                if (originY >= maxY || originY + SIZE <= minY) continue;
                CubicTerrainSampler.VanillaSlice slice = CubicTerrainSampler.extract(
                        setup.generator(), fullAccessor, setup.randomState(), cx, cy, cz, minY, maxY);
                for (int lx = 0; lx < SIZE; lx++) {
                    for (int lz = 0; lz < SIZE; lz++) {
                        NoiseColumn ref = setup.generator().getBaseColumn((cx * SIZE) + lx, (cz * SIZE) + lz, fullAccessor, setup.randomState());
                        int refSurface = Integer.MIN_VALUE;
                        for (int wy = maxY - 1; wy >= minY; wy--) {
                            BlockState st = ref.getBlock(wy);
                            if (!st.isAir() && st.getFluidState().isEmpty()) {
                                refSurface = wy;
                                break;
                            }
                        }
                        surfaceChecked++;
                        if (slice.surfaceY[lx * SIZE + lz] != refSurface) mismatches++;

                        for (int wy = Math.max(minY, originY); wy < Math.min(maxY, originY + SIZE); wy++) {
                            blocksChecked++;
                            BlockState got = slice.blockAt(lx, wy, lz);
                            if (got != ref.getBlock(wy)) mismatches++;
                        }
                    }
                }
            }
        }
        assertTrue(blocksChecked > 1_500_000, "Expected >1.5M blocks verified, got " + blocksChecked);
        assertEquals(0, mismatches, "Terrain block or surfaceY mismatch vs getBaseColumn");
    }

    @Test
    void endToEndUndergroundDecorationMatchesOriginalAndBenchmarks() throws IOException {
        long seed = 135792468L;
        StringBuilder report = new StringBuilder();

        // 1. decorateUnderground full-cube equivalence & A/B timing on deep cubes
        int[] deepOriginYs = {-256, -160, -128};
        for (int oy : deepOriginYs) {
            LevelCube baseA = newCaveDeepCube(4, oy / SIZE, -7, seed, -64);
            LevelCube baseB = newCaveDeepCube(4, oy / SIZE, -7, seed, -64);
            assertCubeIdentical(baseA, baseB, "setup identical");

            double oreDensity = 1.0D;
            // Equivalence check 1: baseline vs optimized logic (direct calls)
            runOreLoopOriginal(baseA, seed, -64, oreDensity);
            runOreLoopOptimized(baseB, seed, -64, oreDensity);
            assertCubeIdentical(baseA, baseB, "Full cube after decorateUnderground A vs B at oy=" + oy);

            // Equivalence check 2: optimized logic vs ACTUAL production private decorateUnderground (via reflection)
            LevelCube baseProd = newCaveDeepCube(4, oy / SIZE, -7, seed, -64);
            invokeDecorateUnderground(baseProd, seed, -64, oreDensity);
            assertCubeIdentical(baseA, baseProd, "Production decorateUnderground vs baseline at oy=" + oy);
            assertCubeIdentical(baseB, baseProd, "Production decorateUnderground vs optimized at oy=" + oy);

            // Fair A/B timing: both sides called directly (JIT-inlinable), 5 independent rounds of 25 fresh cubes each.
            LevelCube template = newCaveDeepCube(4, oy / SIZE, -7, seed, -64);
            for (int i = 0; i < 25; i++) {
                LevelCube c1 = cloneCube(template, CloPos.cube(20 + i, oy / SIZE, 30));
                LevelCube c2 = cloneCube(template, CloPos.cube(20 + i, oy / SIZE, 30));
                runOreLoopOriginal(c1, seed, -64, oreDensity);
                runOreLoopOptimized(c2, seed, -64, oreDensity);
            }
            double[] roundAvgA = new double[5];
            double[] roundAvgB = new double[5];
            for (int r = 0; r < 5; r++) {
                // Allocate fresh cubes outside timing window for both arms equally
                List<LevelCube> poolA = new ArrayList<>();
                List<LevelCube> poolB = new ArrayList<>();
                for (int i = 0; i < 25; i++) {
                    poolA.add(cloneCube(template, CloPos.cube(1000 + r * 50 + i, oy / SIZE, -50)));
                    poolB.add(cloneCube(template, CloPos.cube(1000 + r * 50 + i, oy / SIZE, -50)));
                }
                System.gc();
                long sumA = 0, sumB = 0;
                for (int i = 0; i < 25; i++) {
                    LevelCube ca = poolA.get(i);
                    LevelCube cb = poolB.get(i);
                    long t0 = System.nanoTime();
                    runOreLoopOriginal(ca, seed, -64, oreDensity);
                    long t1 = System.nanoTime();
                    runOreLoopOptimized(cb, seed, -64, oreDensity);
                    long t2 = System.nanoTime();
                    sumA += (t1 - t0);
                    sumB += (t2 - t1);
                }
                roundAvgA[r] = sumA / 25.0;
                roundAvgB[r] = sumB / 25.0;
            }
            Arrays.sort(roundAvgA);
            Arrays.sort(roundAvgB);
            double medRoundA = roundAvgA[2] / 1e6;
            double medRoundB = roundAvgB[2] / 1e6;
            report.append(String.format(Locale.ROOT,
                    "decorateUnderground pass (cubeY=%d) ORIGINAL median-of-round-avgs=%.3f ms%n", oy / SIZE, medRoundA));
            report.append(String.format(Locale.ROOT,
                    "decorateUnderground pass (cubeY=%d) OPTIMIZED median-of-round-avgs=%.3f ms%n", oy / SIZE, medRoundB));
            report.append(String.format(Locale.ROOT, "  -> speedup x%.2f%n%n", medRoundA / Math.max(medRoundB, 1e-6)));
        }

        // 2. Cave valueNoise3 loop bit-for-bit equivalence & A/B
        runCaveNoiseBench(report, seed);

        // 3. Vanilla terrain extraction A/B: original slice getBaseColumn vs optimized CubicTerrainSampler
        try {
            runTerrainExtractionBench(report);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        Path out = Path.of(System.getProperty("java.io.tmpdir"), "cc_optimization_ab_report.txt");
        Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
    }

    /** Mirrors CubeMap.decorateUnderground line-for-line for direct-call JIT benchmarking. */
    private static void runOreLoopOptimized(LevelCube cube, long seed, int minY, double oreDensity) {
        int size = LevelCube.SIZE;
        CloPos cpos = cube.getCloPos();
        int originX = cpos.getX() * size, originY = cpos.getY() * size, originZ = cpos.getZ() * size;
        if (originY >= minY) return;
        int lastLocalY = Math.min(size, minY - originY);
        CubicNoiseSampler.UndergroundSampler sampler =
                new CubicNoiseSampler.UndergroundSampler(originX, originY, originZ, size, seed, oreDensity);
        for (int y = 0; y < lastLocalY; y++) {
            int worldY = originY + y;
            for (int x = 0; x < size; x++) {
                for (int z = 0; z < size; z++) {
                    BlockState base = cube.getBlockState(x, y, z);
                    if (!(base.is(Blocks.DEEPSLATE) || base.is(Blocks.STONE))) continue;
                    BlockState replaced = sampler.pickLocal(x, y, z);
                    if (replaced != null) cube.setBlockState(x, y, z, replaced);
                }
            }
        }
    }

    private static void runOreLoopOriginal(LevelCube cube, long seed, int minY, double oreDensity) {
        int size = LevelCube.SIZE;
        CloPos cpos = cube.getCloPos();
        int ox = cpos.getX() * size, oy = cpos.getY() * size, oz = cpos.getZ() * size;
        for (int y = 0; y < size; y++) {
            int worldY = oy + y;
            if (worldY >= minY) continue;
            for (int x = 0; x < size; x++) {
                for (int z = 0; z < size; z++) {
                    BlockState base = cube.getBlockState(x, y, z);
                    if (!(base.is(Blocks.DEEPSLATE) || base.is(Blocks.STONE))) continue;
                    BlockState replaced = CubeMap.pickUnderground(worldY, ox + x, oz + z, seed, oreDensity);
                    if (replaced != null) cube.setBlockState(x, y, z, replaced);
                }
            }
        }
    }

    private static void invokeDecorateUnderground(LevelCube cube, long seed, int minY, double oreDensity) {
        try {
            java.lang.reflect.Method m = CubeMap.class.getDeclaredMethod(
                    "decorateUnderground", LevelCube.class, long.class, int.class, double.class);
            m.setAccessible(true);
            m.invoke(null, cube, seed, minY, oreDensity);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static LevelCube newCaveDeepCube(int cx, int cy, int cz, long seed, int minY) {
        LevelCube cube = new LevelCube(CloPos.cube(cx, cy, cz), factory);
        fillDeepTerrainOriginal(cube, seed, minY);
        return cube;
    }

    private static void fillDeepTerrainOriginal(LevelCube cube, long seed, int minY) {
        int size = LevelCube.SIZE;
        int ox = cube.getCloPos().getX() * size, oy = cube.getCloPos().getY() * size, oz = cube.getCloPos().getZ() * size;
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                for (int y = 0; y < size; y++) {
                    int wy = oy + y;
                    if (wy >= minY) continue;
                    double cave = CubeMap.valueNoise3((ox + x) * 0.11D, wy * 0.11D, (oz + z) * 0.11D, seed);
                    BlockState state = cave > 0.70D ? air : deepslate;
                    if (!state.isAir()) cube.setBlockState(x, y, z, state);
                }
            }
        }
    }

    private static LevelCube cloneCube(LevelCube src, CloPos dstPos) {
        LevelCube copy = new LevelCube(dstPos, factory);
        // Same terrain, placed at new coordinates for sampler region coverage; copy local blocks directly
        for (int x = 0; x < SIZE; x++)
            for (int y = 0; y < SIZE; y++)
                for (int z = 0; z < SIZE; z++) {
                    BlockState st = src.getBlockState(x, y, z);
                    if (!st.isAir()) copy.setBlockState(x, y, z, st);
                }
        return copy;
    }

    private static void assertCubeIdentical(LevelCube a, LevelCube b, String label) {
        for (int x = 0; x < SIZE; x++) {
            for (int y = 0; y < SIZE; y++) {
                for (int z = 0; z < SIZE; z++) {
                    if (a.getBlockState(x, y, z) != b.getBlockState(x, y, z)) {
                        org.junit.jupiter.api.Assertions.fail(label + ": block mismatch at local " + x + "," + y + "," + z
                                + " a=" + a.getBlockState(x, y, z) + " b=" + b.getBlockState(x, y, z));
                    }
                }
            }
        }
    }

    private static void runCaveNoiseBench(StringBuilder report, long seed) {
        // Compare original loop (valueNoise3 + setBlockState) vs lattice grid + setBlockState into LevelCube
        long[] origTimes = new long[30];
        long[] optTimes = new long[30];
        for (int i = 0; i < 40; i++) {
            LevelCube a = new LevelCube(CloPos.cube(500 + i, -8, 500), factory);
            LevelCube b = new LevelCube(CloPos.cube(500 + i, -8, 500), factory);
            long t0 = System.nanoTime();
            fillDeepTerrainOriginal(a, seed, -64);
            long t1 = System.nanoTime();
            // B: grid pre-sampled
            int ox = b.getCloPos().getX() * SIZE, oy = b.getCloPos().getY() * SIZE, oz = b.getCloPos().getZ() * SIZE;
            CubicNoiseSampler.ValueNoise3Grid grid = new CubicNoiseSampler.ValueNoise3Grid(ox, oy, oz, SIZE, SIZE, SIZE, 0.11D, seed);
            BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
            BlockState air = Blocks.AIR.defaultBlockState();
            for (int x = 0; x < SIZE; x++) {
                for (int z = 0; z < SIZE; z++) {
                    for (int y = 0; y < SIZE; y++) {
                        int wy = oy + y;
                        if (wy >= -64) continue;
                        double cave = grid.sampleLocal(x, y, z);
                        BlockState st = cave > 0.70D ? air : deepslate;
                        if (!st.isAir()) b.setBlockState(x, y, z, st);                    }
                }
            }
            long t2 = System.nanoTime();
            if (i >= 10) {
                origTimes[i - 10] = t1 - t0;
                optTimes[i - 10] = t2 - t1;
                assertCubeIdentical(a, b, "cave terrain fill");
                // Also verify combined cave + underground ore decoration end-to-end
                runOreLoopOriginal(a, seed, -64, 1.0D);
                invokeDecorateUnderground(b, seed, -64, 1.0D);
                assertCubeIdentical(a, b, "cave + decorateUnderground combined end-to-end");
            }
        }
        appendStats(report, "deep cave fill loop (valueNoise3 + setBlockState) ORIGINAL", origTimes);
        appendStats(report, "deep cave fill loop (lattice grid + setBlockState) OPTIMIZED", optTimes);
        report.append(String.format(Locale.ROOT, "  -> speedup x%.2f%n",
                Arrays.stream(origTimes).average().orElse(1) / Math.max(Arrays.stream(optTimes).average().orElse(1), 1)));
    }

    private static void runTerrainExtractionBench(StringBuilder report) throws Exception {
        long seed = 8675309L;
        OverworldNoiseTestSupport.Setup setup = OverworldNoiseTestSupport.create(seed);
        int minY = setup.settings().noiseSettings().minY();
        int maxY = minY + setup.settings().noiseSettings().height();
        LevelHeightAccessor fullAccessor = LevelHeightAccessor.create(minY, setup.settings().noiseSettings().height());

        // Measure whole vertical stack (12 cubes) for each approach over 10 horizontal 32x32 columns
        int[][] columns = new int[10][2];
        RandomSource r = RandomSource.create(555L);
        for (int i = 0; i < 10; i++) {
            columns[i][0] = r.nextInt(400) - 200;
            columns[i][1] = r.nextInt(400) - 200;
        }

        // Original workspace slice approach: 1024x getBaseColumn(slice32) per cube, no cache
        long[] sliceCubeTimes = new long[10 * 12];
        int idx = 0;
        for (int i = 0; i < 3; i++) { // warmup
            extractWithSliceCalls(setup, columns[i][0], 2, columns[i][1], minY, maxY, -64);
        }
        for (int i = 0; i < 10; i++) {
            for (int cy = -2; cy <= 9; cy++) {
                LevelCube cube = new LevelCube(CloPos.cube(columns[i][0], cy, columns[i][1]), factory);
                long t0 = System.nanoTime();
                extractWithSliceCallsInto(setup, cube, minY, maxY, seed);
                sliceCubeTimes[idx++] = System.nanoTime() - t0;
            }
        }

        // Optimized approach: CubicTerrainSampler (thread-local column cache) + block write per cube
        long[] optCubeTimes = new long[10 * 12];
        idx = 0;
        for (int i = 0; i < 10; i++) {
            for (int cy = -2; cy <= 9; cy++) {
                LevelCube cube = new LevelCube(CloPos.cube(columns[i][0] + 500, cy, columns[i][1] + 500), factory);
                long t0 = System.nanoTime();
                CubicTerrainSampler.VanillaSlice slice = CubicTerrainSampler.extract(
                        setup.generator(), fullAccessor, setup.randomState(), columns[i][0] + 500, cy, columns[i][1] + 500, minY, maxY);
                BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
                BlockState dirt = Blocks.DIRT.defaultBlockState();
                BlockState sand = Blocks.SAND.defaultBlockState();
                int sliceH = slice.sliceMaxY - slice.sliceMinY;
                for (int x = 0; x < SIZE; x++) {
                    for (int z = 0; z < SIZE; z++) {
                        int surfaceY = slice.surfaceY[x * SIZE + z];
                        boolean underwater = surfaceY < 62;
                        int colBase = (x * SIZE + z) * sliceH - slice.sliceMinY;
                        for (int y = 0; y < SIZE; y++) {
                            int worldY = cy * SIZE + y;
                            if (worldY < minY || worldY >= maxY) continue;
                            BlockState st = slice.blocks[colBase + worldY];
                            if (!st.isAir() && st.getFluidState().isEmpty()) {
                                int depth = surfaceY - worldY;
                                if (depth == 0) st = underwater ? sand : grass;
                                else if (depth > 0 && depth <= 3) st = underwater ? sand : dirt;
                            }
                            if (!st.isAir()) cube.setBlockState(x, y, z, st);
                        }
                    }
                }
                optCubeTimes[idx++] = System.nanoTime() - t0;
            }
        }

        appendStats(report, "vanilla-band terrain per cube (slice getBaseColumn 1024x/cube, WORKSPACE BEFORE)", sliceCubeTimes);
        appendStats(report, "vanilla-band terrain per cube (NoiseChunk volume + column cache, AFTER)", optCubeTimes);
        report.append(String.format(Locale.ROOT, "  -> speedup x%.2f%n",
                Arrays.stream(sliceCubeTimes).average().orElse(1) / Math.max(Arrays.stream(optCubeTimes).average().orElse(1), 1)));
    }

    private static void extractWithSliceCalls(OverworldNoiseTestSupport.Setup setup, int cx, int cy, int cz, int minY, int maxY, int min) {
        LevelCube c = new LevelCube(CloPos.cube(cx, cy, cz), factory);
        extractWithSliceCallsInto(setup, c, minY, maxY, 8675309L);
    }

    private static void extractWithSliceCallsInto(OverworldNoiseTestSupport.Setup setup, LevelCube cube, int minY, int maxY, long seed) {
        int originX = cube.getCloPos().getX() * SIZE;
        int originY = cube.getCloPos().getY() * SIZE;
        int originZ = cube.getCloPos().getZ() * SIZE;
        boolean fullyBelow = originY + SIZE <= minY;
        if (originY >= maxY) return;
        int sliceMinY = Math.max(minY, originY);
        int sliceMaxY = Math.min(maxY, originY + SIZE);
        LevelHeightAccessor sliceHeight = !fullyBelow ? LevelHeightAccessor.create(sliceMinY, Math.max(16, sliceMaxY - sliceMinY)) : null;
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                NoiseColumn column = null;
                int surfaceY = Integer.MIN_VALUE;
                if (sliceHeight != null) {
                    column = setup.generator().getBaseColumn(originX + x, originZ + z, sliceHeight, setup.randomState());
                    for (int y = sliceMaxY - 1; y >= sliceMinY; y--) {
                        BlockState st = column.getBlock(y);
                        if (!st.isAir() && st.getFluidState().isEmpty()) { surfaceY = y; break; }
                    }
                    if (surfaceY == Integer.MIN_VALUE && sliceMaxY > sliceMinY) {
                        BlockState top = column.getBlock(sliceMaxY - 1);
                        if (!top.isAir() && top.getFluidState().isEmpty()) surfaceY = sliceMaxY + 16;
                    }
                }
                boolean underwater = surfaceY < 62;
                for (int y = 0; y < SIZE; y++) {
                    int worldY = originY + y;
                    BlockState st;
                    if (worldY >= maxY) continue;
                    else if (worldY < minY) {
                        double cave = CubeMap.valueNoise3((originX + x) * 0.11D, worldY * 0.11D, (originZ + z) * 0.11D, seed);
                        st = cave > 0.70D ? Blocks.AIR.defaultBlockState() : (worldY < 0 ? deepslate : Blocks.STONE.defaultBlockState());
                    } else {
                        st = column.getBlock(worldY);
                    }
                    if (!st.isAir() && st.getFluidState().isEmpty()) {
                        int depth = surfaceY - worldY;
                        if (depth == 0) st = underwater ? Blocks.SAND.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
                        else if (depth > 0 && depth <= 3) st = underwater ? Blocks.SAND.defaultBlockState() : Blocks.DIRT.defaultBlockState();
                        else if (worldY < 0) st = deepslate;
                    }
                    if (!st.isAir()) cube.setBlockState(x, y, z, st);
                }
            }
        }
    }

    private static void appendStats(StringBuilder sb, String label, long[] times) {
        long[] sorted = times.clone();
        Arrays.sort(sorted);
        double avgMs = Arrays.stream(times).average().orElse(0) / 1e6;
        double medMs = sorted[sorted.length / 2] / 1e6;
        sb.append(String.format(Locale.ROOT, "%-78s avg=%8.3f ms  median=%8.3f ms%n", label, avgMs, medMs));
    }
}
