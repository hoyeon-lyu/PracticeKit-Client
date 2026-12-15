package io.github.hoyeonlyu.pluginsp.mixin;

import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(WorldSelectionList.class)
public interface WorldSelectionListAccessor {
	@Accessor("entryType")
	WorldSelectionList.EntryType pluginsp$getEntryType();
}
