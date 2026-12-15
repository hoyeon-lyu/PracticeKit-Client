package kr.hoyeon.practicekit.client.mixin;

import kr.hoyeon.practicekit.ui.ServerMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
//#if MC >= 26.1
import net.minecraft.world.inventory.ContainerInput;
//#else
//$$ import net.minecraft.world.inventory.ClickType;
//#endif
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 2.3: no client-side guess for clicks in PracticeKit's server-run menus (see ServerMenu). Singleplayer only: the
 * client looks at the integrated server's open menu for the same container id.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
	//#if MC >= 26.1
	@Redirect(method = "handleContainerInput", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;clicked(IILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V"))
	private void practicekit$noGuess(AbstractContainerMenu menu, int slot, int button, ContainerInput input, Player player) {
	//#else
	//$$ @Redirect(method = "handleInventoryMouseClick", at = @At(value = "INVOKE",
	//$$ 	target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;clicked(IILnet/minecraft/world/inventory/ClickType;Lnet/minecraft/world/entity/player/Player;)V"))
	//$$ private void practicekit$noGuess(AbstractContainerMenu menu, int slot, int button, ClickType input, Player player) {
	//#endif
		if (serverRun(menu.containerId, player)) return; // the server's answer will show what happened
		menu.clicked(slot, button, input, player);
	}

	private static boolean serverRun(int containerId, Player player) {
		MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
		if (server == null || containerId == 0) return false;
		ServerPlayer sp = server.getPlayerList().getPlayer(player.getUUID());
		if (sp == null) return false;
		AbstractContainerMenu open = sp.containerMenu;
		return open instanceof ServerMenu && open.containerId == containerId;
	}
}
