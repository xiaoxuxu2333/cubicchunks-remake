package io.github.opencubicchunks.cubicchunks.world.level.cube;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Pre-samples the lattice corners of {@link CubeMap#valueNoise3} over a cube's world-space bounds
 * so each corner's deterministic {@code hash3} is evaluated once instead of once per block corner.
 *
 * <p>Because {@code hash3}, IEEE-754 multiplication, {@code floor} and {@code smooth}/{@code lerp}
 * are pure deterministic functions evaluated in the exact same order, both {@code sample} and
 * {@code sampleLocal} are bit-for-bit identical to calling {@link CubeMap#valueNoise3} directly.</p>
 */
final class CubicNoiseSampler {
    private CubicNoiseSampler() {
    }

    /** Lattice corner table covering one 3D value-noise layer for a fixed cube region and frequency. */
    static final class ValueNoise3Grid {
        private final int originX;
        private final int originY;
        private final int originZ;
        private final int lengthX;
        private final int lengthY;
        private final int lengthZ;
        private final double freq;
        private final int minX0;
        private final int minY0;
        private final int minZ0;
        private final int sizeY;
        private final int sizeZ;
        private final double[] corners;
        private final int[] localX0;
        private final int[] localY0;
        private final int[] localZ0;
        private final double[] localSx;
        private final double[] localSy;
        private final double[] localSz;

        ValueNoise3Grid(int originX, int originY, int originZ, int lengthX, int lengthY, int lengthZ,
                        double freq, long noiseSeed) {
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            this.lengthX = lengthX;
            this.lengthY = lengthY;
            this.lengthZ = lengthZ;
            this.freq = freq;
            this.minX0 = (int) Math.floor(originX * freq);
            this.minY0 = (int) Math.floor(originY * freq);
            this.minZ0 = (int) Math.floor(originZ * freq);
            int maxX0 = (int) Math.floor((originX + lengthX - 1L) * freq);
            int maxY0 = (int) Math.floor((originY + lengthY - 1L) * freq);
            int maxZ0 = (int) Math.floor((originZ + lengthZ - 1L) * freq);
            // Corners accessed for an integer lattice cell x0 are x0 and x0+1.
            int sizeX = Math.max(1, maxX0 - this.minX0 + 2);
            this.sizeY = Math.max(1, maxY0 - this.minY0 + 2);
            this.sizeZ = Math.max(1, maxZ0 - this.minZ0 + 2);
            this.corners = new double[sizeX * this.sizeY * this.sizeZ];
            int i = 0;
            for (int ix = 0; ix < sizeX; ix++) {
                int wx = this.minX0 + ix;
                for (int iy = 0; iy < this.sizeY; iy++) {
                    int wy = this.minY0 + iy;
                    for (int iz = 0; iz < this.sizeZ; iz++) {
                        int wz = this.minZ0 + iz;
                        this.corners[i++] = CubeMap.hash3(wx, wy, wz, noiseSeed);
                    }
                }
            }
            this.localX0 = new int[lengthX];
            this.localSx = new double[lengthX];
            for (int lx = 0; lx < lengthX; lx++) {
                double f = (originX + lx) * freq;
                int c0 = (int) Math.floor(f);
                this.localX0[lx] = c0 - this.minX0;
                this.localSx[lx] = smooth(f - c0);
            }
            this.localY0 = new int[lengthY];
            this.localSy = new double[lengthY];
            for (int ly = 0; ly < lengthY; ly++) {
                double f = (originY + ly) * freq;
                int c0 = (int) Math.floor(f);
                this.localY0[ly] = c0 - this.minY0;
                this.localSy[ly] = smooth(f - c0);
            }
            this.localZ0 = new int[lengthZ];
            this.localSz = new double[lengthZ];
            for (int lz = 0; lz < lengthZ; lz++) {
                double f = (originZ + lz) * freq;
                int c0 = (int) Math.floor(f);
                this.localZ0[lz] = c0 - this.minZ0;
                this.localSz[lz] = smooth(f - c0);
            }
        }

        /** Equivalent to {@code CubeMap.valueNoise3(fx, fy, fz, seed)} for points in the covered region. */
        double sample(double fx, double fy, double fz) {
            int x0 = (int) Math.floor(fx);
            int y0 = (int) Math.floor(fy);
            int z0 = (int) Math.floor(fz);
            double sx = smooth(fx - x0);
            double sy = smooth(fy - y0);
            double sz = smooth(fz - z0);
            int ix = x0 - this.minX0;
            int iy = y0 - this.minY0;
            int iz = z0 - this.minZ0;
            return interpolate(ix, iy, iz, sx, sy, sz);
        }

        /**
         * Equivalent to {@code CubeMap.valueNoise3((originX+lx)*freq, (originY+ly)*freq, (originZ+lz)*freq, seed)}
         * using precomputed per-axis cell offsets and smooth weights.
         */
        double sampleLocal(int lx, int ly, int lz) {
            return interpolate(this.localX0[lx], this.localY0[ly], this.localZ0[lz],
                    this.localSx[lx], this.localSy[ly], this.localSz[lz]);
        }

        private double interpolate(int ix, int iy, int iz, double sx, double sy, double sz) {
            // Layout index: ((ix * sizeY) + iy) * sizeZ + iz
            int base000 = (ix * this.sizeY + iy) * this.sizeZ + iz;
            int strideX = this.sizeY * this.sizeZ;
            int strideY = this.sizeZ;

            double c000 = this.corners[base000];
            double c100 = this.corners[base000 + strideX];
            double c010 = this.corners[base000 + strideY];
            double c110 = this.corners[base000 + strideY + strideX];
            double c001 = this.corners[base000 + 1];
            double c101 = this.corners[base000 + strideX + 1];
            double c011 = this.corners[base000 + strideY + 1];
            double c111 = this.corners[base000 + strideY + strideX + 1];

            double x00 = lerp(c000, c100, sx);
            double x10 = lerp(c010, c110, sx);
            double x01 = lerp(c001, c101, sx);
            double x11 = lerp(c011, c111, sx);
            double y0v = lerp(x00, x10, sy);
            double y1v = lerp(x01, x11, sy);
            return lerp(y0v, y1v, sz);
        }

        private static double smooth(double t) {
            return t * t * (3.0D - 2.0D * t);
        }

        private static double lerp(double a, double b, double t) {
            return a + (b - a) * t;
        }
    }

    /**
     * Per-cube pre-sampled implementation of {@link CubeMap#pickUnderground(int, int, int, long, double)}.
     * Every branch condition, short-circuit order and arithmetic expression matches the scalar method.
     */
    static final class UndergroundSampler {
        private static final int[] BASE_SALTS = {0xA1, 0xA2, 0xA3, 0xA4, 0xA5, 0xA6, 0xA7, 0xA8};

        private final long seed;
        private final double oreDensity;
        private final int fullAttempts;
        private final double fractionChance;
        private final int originX;
        private final int originY;
        private final int originZ;
        private final int size;
        private final ValueNoise3Grid pocketGrid;
        private final ValueNoise3Grid pickGrid;
        private final ValueNoise3Grid[] baseVeinGrids;
        private final Map<Integer, ValueNoise3Grid> extraVeinGrids;

        UndergroundSampler(int originX, int originY, int originZ, int size, long seed, double oreDensity) {
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            this.size = size;
            this.seed = seed;
            this.oreDensity = oreDensity;
            double clamped = Math.min(oreDensity, 5.0D);
            this.fullAttempts = (int) Math.floor(clamped);
            this.fractionChance = clamped - this.fullAttempts;
            this.pocketGrid = new ValueNoise3Grid(originX, originY, originZ, size, size, size, 0.045D, seed ^ 0x1111L);
            this.pickGrid = new ValueNoise3Grid(originX, originY, originZ, size, size, size, 0.3D, seed ^ 0x2222L);
            this.baseVeinGrids = new ValueNoise3Grid[BASE_SALTS.length];
            boolean needsVeins = oreDensity > 0.0D;
            for (int i = 0; i < BASE_SALTS.length; i++) {
                // Only pre-sample base veins when veins can be triggered at all under this oreDensity.
                this.baseVeinGrids[i] = needsVeins
                        ? new ValueNoise3Grid(originX, originY, originZ, size, size, size, 0.18D, seed ^ BASE_SALTS[i])
                        : null;
            }
            this.extraVeinGrids = needsVeins && (clamped > 1.0D || clamped - Math.floor(clamped) > 0.0D)
                    ? new HashMap<>(4)
                    : null;
        }

        BlockState pick(int worldY, int worldX, int worldZ) {
            return pickInternal(worldY, worldX, worldZ, false, 0, 0, 0);
        }

        /** Equivalent to {@link #pick(int, int, int)} for local cube coordinates (lx, ly, lz) in [0, size). */
        BlockState pickLocal(int lx, int ly, int lz) {
            int worldX = this.originX + lx;
            int worldY = this.originY + ly;
            int worldZ = this.originZ + lz;
            return pickInternal(worldY, worldX, worldZ, true, lx, ly, lz);
        }

        private BlockState pickInternal(int worldY, int worldX, int worldZ, boolean local, int lx, int ly, int lz) {
            boolean deep = worldY < 0;
            double pocket = local
                    ? this.pocketGrid.sampleLocal(lx, ly, lz)
                    : this.pocketGrid.sample(worldX * 0.045D, worldY * 0.045D, worldZ * 0.045D);
            if (pocket > 0.86D) {
                double pick = local
                        ? this.pickGrid.sampleLocal(lx, ly, lz)
                        : this.pickGrid.sample(worldX * 0.3D, worldY * 0.3D, worldZ * 0.3D);
                if (deep) {
                    if (pick < 0.5D) {
                        return Blocks.TUFF.defaultBlockState();
                    }
                    if (pick < 0.75D) {
                        return Blocks.GRAVEL.defaultBlockState();
                    }
                    return Blocks.BLACKSTONE.defaultBlockState();
                }
                if (pick < 0.3D) {
                    return Blocks.GRANITE.defaultBlockState();
                }
                if (pick < 0.55D) {
                    return Blocks.DIORITE.defaultBlockState();
                }
                if (pick < 0.8D) {
                    return Blocks.ANDESITE.defaultBlockState();
                }
                return Blocks.GRAVEL.defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA1, 0.93D, this.baseVeinGrids[0], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_COAL_ORE : Blocks.COAL_ORE).defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA2, 0.93D, this.baseVeinGrids[1], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_COPPER_ORE : Blocks.COPPER_ORE).defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA3, 0.93D, this.baseVeinGrids[2], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_IRON_ORE : Blocks.IRON_ORE).defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA4, 0.95D, this.baseVeinGrids[3], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_GOLD_ORE : Blocks.GOLD_ORE).defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA5, 0.95D, this.baseVeinGrids[4], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_LAPIS_ORE : Blocks.LAPIS_ORE).defaultBlockState();
            }
            double precious = worldY < -32 ? 0.93D : 0.97D;
            if (vein(worldX, worldY, worldZ, 0xA6, precious, this.baseVeinGrids[5], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_DIAMOND_ORE : Blocks.DIAMOND_ORE).defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA7, precious, this.baseVeinGrids[6], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_REDSTONE_ORE : Blocks.REDSTONE_ORE).defaultBlockState();
            }
            if (vein(worldX, worldY, worldZ, 0xA8, 0.99D, this.baseVeinGrids[7], local, lx, ly, lz)) {
                return (deep ? Blocks.DEEPSLATE_EMERALD_ORE : Blocks.EMERALD_ORE).defaultBlockState();
            }
            return null;
        }

        private boolean vein(int x, int y, int z, int salt, double threshold, ValueNoise3Grid baseGrid,
                             boolean local, int lx, int ly, int lz) {
            if (this.oreDensity <= 0.0D) {
                return false;
            }
            int full = this.fullAttempts;
            double fraction = this.fractionChance;
            for (int attempt = 0; attempt < full; attempt++) {
                int attemptSalt = salt + attempt * 0x9E37;
                ValueNoise3Grid grid = attempt == 0 && baseGrid != null ? baseGrid : extraGrid(attemptSalt);
                double value = local ? grid.sampleLocal(lx, ly, lz) : grid.sample(x * 0.18D, y * 0.18D, z * 0.18D);
                if (value > threshold) {
                    return true;
                }
            }
            if (fraction > 0.0D) {
                double roll = CubeMap.hash3(x, y, z, this.seed ^ ((long) salt * 0x9E3779B1L) ^ 0xC0FFEEL);
                if (roll < fraction) {
                    ValueNoise3Grid grid = extraGrid(salt + full * 0x9E37);
                    double value = local ? grid.sampleLocal(lx, ly, lz) : grid.sample(x * 0.18D, y * 0.18D, z * 0.18D);
                    if (value > threshold) {
                        return true;
                    }
                }
            }
            return false;
        }

        private ValueNoise3Grid extraGrid(int salt) {
            return this.extraVeinGrids.computeIfAbsent(salt, s ->
                    new ValueNoise3Grid(this.originX, this.originY, this.originZ, this.size, this.size, this.size, 0.18D, this.seed ^ s));
        }
    }
}
