package io.github.opencubicchunks.cubicchunks.world.level.cube;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import com.mojang.serialization.MapCodec;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.IdMap;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** Test-only helper that loads vanilla Overworld NoiseGeneratorSettings + NoiseBasedChunkGenerator without a server. */
final class OverworldNoiseTestSupport {
    record Setup(NoiseBasedChunkGenerator generator, RandomState randomState, NoiseGeneratorSettings settings) {}

    private OverworldNoiseTestSupport() {}

    static Setup create(long worldSeed) throws Exception {
        URL url = OverworldNoiseTestSupport.class.getResource("/data/minecraft/worldgen/noise_settings/overworld.json");
        if (url == null) throw new IllegalStateException("overworld.json not found on classpath");
        URI uri = url.toURI();
        String uriStr = uri.toString();
        URI jarRoot = URI.create("jar:" + uriStr.substring(uriStr.indexOf("file:"), uriStr.indexOf("!/")));
        FileSystem fs;
        try {
            fs = FileSystems.newFileSystem(jarRoot, Map.of());
        } catch (java.nio.file.FileSystemAlreadyExistsException e) {
            fs = FileSystems.getFileSystem(jarRoot);
        }
        try {
            MappedRegistry<NormalNoise> noiseReg = new MappedRegistry<>(Registries.NOISE, Lifecycle.stable());
            MappedRegistry<MaterialCondition> condReg = new MappedRegistry<>(Registries.MATERIAL_CONDITION, Lifecycle.stable());
            MappedRegistry<MaterialRule> ruleReg = new MappedRegistry<>(Registries.MATERIAL_RULE, Lifecycle.stable());
            MappedRegistry<DensityFunction> densityReg = new MappedRegistry<>(Registries.DENSITY_FUNCTION, Lifecycle.stable());
            MappedRegistry<NoiseGeneratorSettings> settingsReg = new MappedRegistry<>(Registries.NOISE_SETTINGS, Lifecycle.stable());

            var ops1 = HolderLookup.Provider.create(Stream.of((HolderLookup.RegistryLookup<?>) noiseReg))
                    .createSerializationContext(JsonOps.INSTANCE);
            for (ResourceKey<NormalNoise> key : collectKeys(fs, "data/minecraft/worldgen/noise", Registries.NOISE)) {
                JsonElement el = readKeyJson(fs, "data/minecraft/worldgen/noise", key.identifier());
                noiseReg.register(key, NormalNoise.DIRECT_CODEC.parse(ops1, el).getOrThrow(), RegistrationInfo.BUILT_IN);
            }
            noiseReg.freeze();

            List<ResourceKey<MaterialCondition>> condKeys = collectKeys(fs, "data/minecraft/worldgen/material_condition", Registries.MATERIAL_CONDITION);
            decodeMultiPass(fs, "data/minecraft/worldgen/material_condition", condKeys, () ->
                    HolderLookup.Provider.create(Stream.of((HolderLookup.RegistryLookup<?>) noiseReg, (HolderLookup.RegistryLookup<?>) condReg))
                            .createSerializationContext(JsonOps.INSTANCE),
                    (key, el, ops) -> condReg.register(key, MaterialCondition.DIRECT_CODEC.parse(ops, el).getOrThrow(), RegistrationInfo.BUILT_IN));
            condReg.freeze();

            for (ResourceKey<MaterialRule> key : collectKeys(fs, "data/minecraft/worldgen/material_rule", Registries.MATERIAL_RULE)) {
                MaterialRule dummy = new MaterialRule() {
                    @Override public net.minecraft.world.level.levelgen.material.rule.RuleEvaluator compile(net.minecraft.world.level.levelgen.material.MaterialRuleContext ctx) { return null; }
                    @Override public MapCodec<? extends MaterialRule> codec() { return null; }
                };
                ruleReg.register(key, dummy, RegistrationInfo.BUILT_IN);
            }
            ruleReg.freeze();

            List<ResourceKey<DensityFunction>> dfKeys = collectKeys(fs, "data/minecraft/worldgen/density_function", Registries.DENSITY_FUNCTION);
            decodeMultiPass(fs, "data/minecraft/worldgen/density_function", dfKeys, () ->
                    HolderLookup.Provider.create(Stream.of(
                            (HolderLookup.RegistryLookup<?>) noiseReg,
                            (HolderLookup.RegistryLookup<?>) condReg,
                            (HolderLookup.RegistryLookup<?>) ruleReg,
                            (HolderLookup.RegistryLookup<?>) densityReg)).createSerializationContext(JsonOps.INSTANCE),
                    (key, el, ops) -> densityReg.register(key, DensityFunction.CODEC.parse(ops, el).getOrThrow(), RegistrationInfo.BUILT_IN));
            densityReg.freeze();

            HolderLookup.Provider provider = HolderLookup.Provider.create(Stream.of(
                    (HolderLookup.RegistryLookup<?>) noiseReg,
                    (HolderLookup.RegistryLookup<?>) condReg,
                    (HolderLookup.RegistryLookup<?>) ruleReg,
                    (HolderLookup.RegistryLookup<?>) densityReg,
                    (HolderLookup.RegistryLookup<?>) settingsReg));
            var opsFinal = provider.createSerializationContext(JsonOps.INSTANCE);
            JsonElement rootJson = JsonParser.parseString(Files.readString(fs.getPath("data/minecraft/worldgen/noise_settings/overworld.json"), StandardCharsets.UTF_8));
            NoiseGeneratorSettings settings = NoiseGeneratorSettings.DIRECT_CODEC.parse(opsFinal, rootJson).getOrThrow();
            Holder<NoiseGeneratorSettings> settingsHolder = settingsReg.register(NoiseGeneratorSettings.OVERWORLD, settings, RegistrationInfo.BUILT_IN);
            settingsReg.freeze();

            RandomState randomState = RandomState.create(provider.lookupOrThrow(Registries.NOISE), worldSeed, settings);
            BiomeSource biomeSource = new BiomeSource() {
                @Override protected MapCodec<? extends BiomeSource> codec() { return null; }
                @Override protected Stream<Holder<Biome>> collectPossibleBiomes() { return Stream.empty(); }
                @Override public BiomeResolver createResolver(Climate.Sampler sampler) {
                    return (x, y, z) -> null;
                }
            };
            return new Setup(new NoiseBasedChunkGenerator(biomeSource, settingsHolder), randomState, settings);
        } finally {
            fs.close();
        }
    }

    static PalettedContainerFactory createFactory() {
        Strategy<BlockState> blockStrategy = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
        BlockState air = Blocks.AIR.defaultBlockState();
        var blockCodec = PalettedContainer.codecRW(BlockState.CODEC, blockStrategy, air);
        Holder<Biome> biome = Holder.direct(null);
        IdMap<Holder<Biome>> biomeIds = new IdMap<>() {
            @Override public int getId(Holder<Biome> value) { return 0; }
            @Override public Holder<Biome> byId(int id) { return biome; }
            @Override public int size() { return 1; }
            @Override public java.util.Iterator<Holder<Biome>> iterator() { return List.of(biome).iterator(); }
        };
        Strategy<Holder<Biome>> biomeStrategy = Strategy.createForBiomes(biomeIds);
        return new PalettedContainerFactory(blockStrategy, air, blockCodec, biomeStrategy, biome, null);
    }

    private interface MultiParser<T> { void parse(ResourceKey<T> key, JsonElement el, DynamicOps<JsonElement> ops); }

    private static <T> List<ResourceKey<T>> collectKeys(FileSystem fs, String dir, ResourceKey<? extends Registry<T>> regKey) throws IOException {
        List<ResourceKey<T>> keys = new ArrayList<>();
        try (Stream<Path> s = Files.walk(fs.getPath(dir))) {
            List<Path> files = s.filter(p -> p.toString().endsWith(".json")).sorted(Comparator.comparing(Path::toString)).toList();
            String prefix = dir + "/";
            for (Path p : files) {
                String rel = p.toString().replace('\\', '/').substring(prefix.length());
                rel = rel.substring(0, rel.length() - ".json".length());
                Identifier id = Identifier.fromNamespaceAndPath("minecraft", rel);
                @SuppressWarnings("unchecked")
                ResourceKey<T> key = (ResourceKey<T>) ResourceKey.create(regKey, id);
                keys.add(key);
            }
        }
        return keys;
    }

    private static JsonElement readKeyJson(FileSystem fs, String dir, Identifier id) throws IOException {
        return JsonParser.parseString(Files.readString(fs.getPath(dir + "/" + id.getPath() + ".json"), StandardCharsets.UTF_8));
    }

    private static <T> void decodeMultiPass(FileSystem fs, String dir, List<ResourceKey<T>> allKeys,
                                            java.util.function.Supplier<DynamicOps<JsonElement>> opsSupplier,
                                            MultiParser<T> parser) throws IOException {
        List<ResourceKey<T>> pending = new ArrayList<>(allKeys);
        for (int pass = 0; pass < 30 && !pending.isEmpty(); pass++) {
            var ops = opsSupplier.get();
            List<ResourceKey<T>> next = new ArrayList<>();
            for (ResourceKey<T> key : pending) {
                try {
                    parser.parse(key, readKeyJson(fs, dir, key.identifier()), ops);
                } catch (RuntimeException ex) {
                    next.add(key);
                }
            }
            if (next.size() == pending.size()) {
                throw new IllegalStateException("Unresolved references remaining: " + next);
            }
            pending = next;
        }
    }
}
