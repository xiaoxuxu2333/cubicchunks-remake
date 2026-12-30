package io.github.opencubicchunks.cubicchunks.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.opencubicchunks.cubicchunks.mixin.CubicMixinConfigPlugin;
import org.junit.jupiter.api.Test;

class BiomeDensityVolumeCacheTest {
    @Test
    void precomputesVolumeDensitiesOnlyOnceAndReusesMap() {
        AtomicInteger computeCalls = new AtomicInteger(0);
        Map<String, Integer> sharedDensities = new HashMap<>();
        sharedDensities.put("marker", 42);

        List<String> seenPoints = new ArrayList<>();
        var resolver = BiomeDensityVolumeCache.precomputedResolver(
            null,
            null,
            () -> {
                computeCalls.incrementAndGet();
                return sharedDensities;
            },
            (qx, qy, qz, delegate, climate, densities) -> {
                assertSame(sharedDensities, densities);
                seenPoints.add(qx + ":" + qy + ":" + qz);
                return null;
            }
        );

        assertEquals(1, computeCalls.get(), "Volume densities must be precomputed exactly once up front");

        int totalQueries = 512 * 64; // 512 sections * 64 quart points per section
        for (int i = 0; i < totalQueries; i++) {
            resolver.getNoiseBiome(i & 3, i % 2048, (i >> 2) & 3);
        }

        assertEquals(1, computeCalls.get(), "Querying all 32,768 chunk quart points must not trigger recomputation");
        assertEquals(totalQueries, seenPoints.size());
        assertEquals("0:0:0", seenPoints.get(0));
    }

    @Test
    void lithostitchedMixinSkippedWhenModNotOnClasspath() {
        CubicMixinConfigPlugin plugin = new CubicMixinConfigPlugin();
        assertFalse(plugin.shouldApplyMixin(
            "dev.worldgen.lithostitched.impl.worldgen.biomeinjector.internal.InjectorBiomeSource",
            "io.github.opencubicchunks.cubicchunks.mixin.core.compat.MixinInjectorBiomeSource"
        ), "Lithostitched-specific mixin must not apply when Lithostitched is absent");
        assertTrue(plugin.shouldApplyMixin(
            "net.minecraft.world.level.TicketStorage",
            "io.github.opencubicchunks.cubicchunks.mixin.core.common.server.level.MixinTicketStorage"
        ));
    }
}
