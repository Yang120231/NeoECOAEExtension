package cn.dancingsnow.neoecoae.mixins.ae2.accessor;

import appeng.me.service.helpers.NetworkCraftingProviders;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = NetworkCraftingProviders.ProviderState.class, remap = false)
public interface ProviderStateAccessor {
    @Accessor("priority")
    int neoecoae$priority();
}
