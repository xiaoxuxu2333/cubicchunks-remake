package io.github.opencubicchunks.cubicchunks.compat;

import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;

/**
 * Avoids Lithostitched's O(height^2) biome density resampling in {@code createResolverForChunk}.
 *
 * <p>Lithostitched 2.0.8's chunk resolver lambda calls {@code getDensitiesInChunk(samplers, volume)}
 * on every single {@link BiomeResolver#getNoiseBiome} query. Because {@code volume} spans the entire
 * chunk height ({@code sizeY = height / 4} quarts), in an 8192-block tall world each of the 32,768
 * quart lookups re-samples a 32,768-point volume for every injected density function, allocating a
 * fresh HashMap and fresh DensityBuffers every time.
 *
 * <p>The precomputed {@code DensityGetter} map returned by {@code getDensitiesInChunk} is immutable
 * in practice (its getters only read from the filled DensityBuffer via {@code indexOfBlock}, falling
 * back to {@code sampleValue} outside the volume), so computing it once per chunk and sharing it
 * across all queries produces identical results in O(height) instead of O(height^2).
 */
public final class BiomeDensityVolumeCache {
    private BiomeDensityVolumeCache() {
    }

    @FunctionalInterface
    public interface DensityBiomeQuery {
        Holder<Biome> query(int qx, int qy, int qz, BiomeResolver delegate, Climate.Sampler climate, Map<?, ?> densities);
    }

    public static BiomeResolver precomputedResolver(
            BiomeResolver delegate,
            Climate.Sampler climate,
            Supplier<Map<?, ?>> volumeDensitySupplier,
            DensityBiomeQuery query
    ) {
        // Compute density buffers for this volume exactly once, instead of once per quart lookup.
        Map<?, ?> densities = volumeDensitySupplier.get();
        return (qx, qy, qz) -> query.query(qx, qy, qz, delegate, climate, densities);
    }
}
