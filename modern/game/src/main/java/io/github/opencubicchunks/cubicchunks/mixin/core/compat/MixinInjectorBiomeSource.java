package io.github.opencubicchunks.cubicchunks.mixin.core.compat;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.opencubicchunks.cubicchunks.compat.BiomeDensityVolumeCache;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Compatibility fix for Lithostitched's InjectorBiomeSource chunk resolver performance.
 *
 * <p>Only enabled when Lithostitched is present (enforced by CubicMixinConfigPlugin).
 * Uses Mojang official names for Minecraft types; Lithostitched targets are not remapped.
 */
@Mixin(targets = "dev.worldgen.lithostitched.impl.worldgen.biomeinjector.internal.InjectorBiomeSource", remap = false)
public abstract class MixinInjectorBiomeSource {
    private static final Logger CC_BIOME_LOGGER = LoggerFactory.getLogger("cubicchunks");
    private static final AtomicBoolean CC_LOGGED = new AtomicBoolean(false);

    @Shadow(remap = false)
    @Final
    private BiomeSource directDelegate;

    @Shadow(remap = false)
    @Final
    private RandomState randomState;

    @Invoker(value = "getDensitiesInChunk", remap = false)
    abstract Map<?, ?> cc$getDensitiesInChunk(DensitySamplerSet samplers, DensityVolume volume);

    @Invoker(value = "getNoiseBiome", remap = false)
    abstract Holder<Biome> cc$getNoiseBiome(int qx, int qy, int qz, BiomeResolver delegate, Climate.Sampler climate, Map<?, ?> densities);

    @Inject(method = "createResolverForChunk", at = @At("HEAD"), cancellable = true, remap = false)
    private void cc$precomputeChunkDensitiesOnce(
        Climate.Sampler climate,
        int qx,
        int qy,
        int qz,
        int sizeX,
        int sizeY,
        int sizeZ,
        CallbackInfoReturnable<BiomeResolver> cir
    ) {
        BiomeResolver delegate = this.directDelegate.createResolverForChunk(climate, qx, qy, qz, sizeX, sizeY, sizeZ);
        SamplerContext context = SamplerContext.builder().enableCaches().build();
        DensitySamplerSet samplers = this.randomState.samplersWithContext(context);
        DensityVolume volume = new DensityVolume(
            sizeX, sizeY, sizeZ,
            QuartPos.toBlock(qx), QuartPos.toBlock(qy), QuartPos.toBlock(qz),
            4, 4, 4
        );
        if (CC_LOGGED.compareAndSet(false, true)) {
            CC_BIOME_LOGGER.info("CubicChunks: Lithostitched chunk biome density precomputation active (fixing O(H^2) resampling, sizeY={})", sizeY);
        }
        cir.setReturnValue(BiomeDensityVolumeCache.precomputedResolver(
            delegate,
            climate,
            () -> this.cc$getDensitiesInChunk(samplers, volume),
            (x, y, z, dl, c, m) -> this.cc$getNoiseBiome(x, y, z, dl, c, m)
        ));
    }
}
