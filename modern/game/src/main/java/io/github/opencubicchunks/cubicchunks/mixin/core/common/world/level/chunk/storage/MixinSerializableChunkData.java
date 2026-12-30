package io.github.opencubicchunks.cubicchunks.mixin.core.common.world.level.chunk.storage;

import io.github.opencubicchunks.cubicchunks.world.level.chunk.SectionHeightCompat;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fixes vanilla chunk section Y wrap-around in ultra-tall dimensions (e.g. max_y=8128) where
 * section coordinates exceed the signed byte range [-128, 127].
 */
@Mixin(SerializableChunkData.class)
public abstract class MixinSerializableChunkData {
    @Redirect(
        method = "write",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/world/level/chunk/storage/SerializableChunkData$SectionData;y:I"
        )
    )
    private int cc_captureSectionY(SerializableChunkData.SectionData sectionData) {
        return SectionHeightCompat.captureWriteSectionY(sectionData);
    }

    @Redirect(
        method = "write",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/nbt/CompoundTag;putByte(Ljava/lang/String;B)V"
        )
    )
    private void cc_writeSectionY(CompoundTag tag, String key, byte value) {
        SectionHeightCompat.writeSectionY(tag, key, value);
    }

    @Inject(
        method = "parse",
        at = @At("RETURN"),
        cancellable = true
    )
    private static void cc_readFullSectionY(
        LevelHeightAccessor heightAccessor,
        PalettedContainerFactory factory,
        CompoundTag tag,
        CallbackInfoReturnable<SerializableChunkData> cir
    ) {
        SerializableChunkData original = cir.getReturnValue();
        SerializableChunkData fixed = SectionHeightCompat.fixParsedSectionData(heightAccessor, factory, tag, original);
        if (fixed != original) {
            cir.setReturnValue(fixed);
        }
    }
}
