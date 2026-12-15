package io.github.hoyeonlyu.pluginsp.ui;

import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.network.chat.Component;

import java.util.function.Function;

/** CycleButton builders with a starting value (1.21.11 takes it in builder(); older versions in withInitialValue). */
public final class Cycles {
	private Cycles() {
	}

	public static <T> CycleButton.Builder<T> cycle(Function<T, Component> name, T initial) {
		//#if MC >= 1.21.11
		return CycleButton.builder(name, initial);
		//#else
		//$$ return CycleButton.builder(name).withInitialValue(initial);
		//#endif
	}
}
