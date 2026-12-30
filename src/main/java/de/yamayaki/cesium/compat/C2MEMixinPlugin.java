package de.yamayaki.cesium.compat;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Applies Cesium's optional C2ME compatibility mixins only when C2ME's chunk IO rewrite is present.
 * Cesium works unchanged when C2ME is not installed.
 */
public final class C2MEMixinPlugin implements IMixinConfigPlugin {
    private static final String C2ME_WORKER = "com/ishland/c2me/rewrites/chunkio/common/C2MEStorageVanillaInterface.class";
    private boolean apply;

    @Override
    public void onLoad(String mixinPackage) {
        FabricLoader loader = FabricLoader.getInstance();
        // Do not require the outer aggregate mod id "c2me": c2me-rewrites-chunkio only depends on c2me-base
        // and can also be installed as a standalone module without the aggregate outer mod.
        this.apply = loader.isModLoaded("c2me-rewrites-chunkio")
                && C2MEMixinPlugin.class.getClassLoader().getResource(C2ME_WORKER) != null;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return this.apply;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
