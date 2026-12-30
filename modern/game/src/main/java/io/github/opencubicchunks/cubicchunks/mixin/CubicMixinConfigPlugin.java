package io.github.opencubicchunks.cubicchunks.mixin;

import java.io.InputStream;
import java.util.List;
import java.util.Set;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Minimal Mixin config plugin so both loaders can share the same config. */
public class CubicMixinConfigPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {
    }

    @Override public String getRefMapperConfig() {
        return null;
    }

    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith("MixinInjectorBiomeSource")) {
            return isLithostitchedInjectorCompatible();
        }
        return true;
    }

    /**
     * Only apply the Lithostitched biome density fix when the target class and its expected
     * internal members exist, so worlds without Lithostitched (or with an incompatible future
     * Lithostitched build) fall back cleanly to vanilla/Lithostitched behavior.
     *
     * <p>IMPORTANT: must inspect raw class bytes via ASM ClassReader without calling Class.forName
     * or reflection on the target class, otherwise classes like BiomeSource would be loaded before
     * Mixin transforms them, causing MixinTargetAlreadyLoadedException.
     */
    private static boolean isLithostitchedInjectorCompatible() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = CubicMixinConfigPlugin.class.getClassLoader();
        }
        String res = "dev/worldgen/lithostitched/impl/worldgen/biomeinjector/internal/InjectorBiomeSource.class";
        try (InputStream in = loader.getResourceAsStream(res)) {
            if (in == null) {
                return false;
            }
            ClassNode cn = new ClassNode();
            new ClassReader(in).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

            boolean hasChunkMethod = false;
            boolean hasDensityMethod = false;
            boolean hasNoiseBiomeMethod = false;
            for (MethodNode m : cn.methods) {
                if (m.name.equals("createResolverForChunk")
                    && m.desc.equals("(Lnet/minecraft/world/level/biome/Climate$Sampler;IIIIII)Lnet/minecraft/world/level/biome/BiomeResolver;")) {
                    hasChunkMethod = true;
                } else if (m.name.equals("getDensitiesInChunk")
                    && m.desc.equals("(Lnet/minecraft/world/level/levelgen/densityfunction/DensitySamplerSet;Lnet/minecraft/world/level/levelgen/densityfunction/DensityVolume;)Ljava/util/Map;")) {
                    hasDensityMethod = true;
                } else if (m.name.equals("getNoiseBiome")
                    && m.desc.equals("(IIILnet/minecraft/world/level/biome/BiomeResolver;Lnet/minecraft/world/level/biome/Climate$Sampler;Ljava/util/Map;)Lnet/minecraft/core/Holder;")) {
                    hasNoiseBiomeMethod = true;
                }
            }
            boolean hasDelegateField = false;
            boolean hasRandomStateField = false;
            for (FieldNode f : cn.fields) {
                if (f.name.equals("directDelegate") && f.desc.equals("Lnet/minecraft/world/level/biome/BiomeSource;")) {
                    hasDelegateField = true;
                } else if (f.name.equals("randomState") && f.desc.equals("Lnet/minecraft/world/level/levelgen/RandomState;")) {
                    hasRandomStateField = true;
                }
            }
            return hasChunkMethod && hasDensityMethod && hasNoiseBiomeMethod && hasDelegateField && hasRandomStateField;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override public List<String> getMixins() {
        return null;
    }

    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
