package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.Crossplay;
import io.github.hoyeonlyu.pluginsp.Crossplay.Addon;
import io.github.hoyeonlyu.pluginsp.Crossplay.Status;
import io.github.hoyeonlyu.pluginsp.MemoryMonitor;
import io.github.hoyeonlyu.pluginsp.PluginSp;
import io.github.hoyeonlyu.pluginsp.ServerFiles;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings.BedrockAuth;
import java.io.IOException;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Bedrock players (Geyser/Floodgate) and other Java versions (ViaVersion/ViaBackwards/ViaRewind/ViaFabric). */
public class CrossplayScreen extends BaseScreen {
	private final WorldRef world;
	private EditBox portBox, versionsBox;
	private CycleButton<BedrockAuth> auth;
	private String portText, versionsText;
	private BedrockAuth authValue;
	private Component addressLine;
	private int addressY = -1;

	public CrossplayScreen(Screen parent, WorldRef world) {
		super(parent, Component.translatable("pluginsp.cross.title", world.levelName()));
		this.world = world;
		WorldServerSettings s = world.loadSettings();
		portText = s.bedrockPort == 19132 ? "" : String.valueOf(s.bedrockPort);
		versionsText = String.join(", ", s.blockedVersions);
		authValue = s.bedrockAuth;
	}

	@Override
	protected void init() {
		WorldServerSettings s = world.loadSettings();
		infoLines.clear();
		boolean any = Crossplay.anyInstalled(world, s);
		if (!any) infoLines.add(Component.translatable(s.usesPlugins()
			? "pluginsp.cross.none_paper" : "pluginsp.cross.none_fabric").withStyle(ChatFormatting.YELLOW));
		if (world.isRunning()) infoLines.add(Component.translatable("pluginsp.settings.restart_note"));

		int x = width / 2 - 155, col2 = width / 2 + 5;
		int y = contentTop();

		// ---- Bedrock
		addon(Addon.GEYSER, "pluginsp.cross.geyser", x, y, s);
		addon(Addon.FLOODGATE, "pluginsp.cross.floodgate", col2, y, s);
		y += 24;
		boolean geyser = Crossplay.status(world, s, Addon.GEYSER) != Status.MISSING;
		auth = addRenderableWidget(io.github.hoyeonlyu.pluginsp.ui.Cycles.<BedrockAuth>cycle(
				v -> Component.translatable("pluginsp.cross.auth." + v.name().toLowerCase()), authValue)
			.withValues(BedrockAuth.values())
			.create(x, y, 150, 20, Component.translatable("pluginsp.cross.auth"), (b, v) -> authValue = v));
		auth.setTooltip(Tooltip.create(Component.translatable("pluginsp.cross.auth.tooltip")));
		auth.active = geyser;
		portBox = new EditBox(font, col2, y, 150, 20, Component.translatable("pluginsp.cross.port"));
		portBox.setMaxLength(5);
		portBox.setValue(portText);
		portBox.setHint(Component.translatable("pluginsp.cross.port.hint"));
		portBox.setResponder(v -> { portText = v; updateAddress(); });
		portBox.setTooltip(Tooltip.create(Component.translatable("pluginsp.cross.port.tooltip")));
		portBox.active = geyser;
		portBox.setEditable(geyser);
		addRenderableWidget(portBox);
		y += 24;

		addressY = -1;
		if (geyser) {
			if (!s.allowLan) {
				addRenderableWidget(Button.builder(Component.translatable("pluginsp.cross.enable_lan"), b -> {
						WorldServerSettings fresh = world.loadSettings();
						fresh.allowLan = true;
						fresh.save(world);
						MemoryMonitor.onSettingsChanged(world);
						rebuildWidgets();
					}).bounds(x, y, 310, 20)
					.tooltip(Tooltip.create(Component.translatable("pluginsp.cross.enable_lan.tooltip"))).build());
				y += 24;
			} else {
				addressY = y + 6;
				updateAddress();
				// the internal IP is not shown on screen; this copies it for typing into the phone/console
				addRenderableWidget(Button.builder(Component.translatable("pluginsp.cross.copy_ip"), b -> {
					List<String> ips = ServerFiles.lanAddresses();
					if (!ips.isEmpty()) {
						minecraft.keyboardHandler.setClipboard(ips.get(0));
						b.setMessage(Component.translatable("pluginsp.public.copied"));
					}
				}).bounds(x + 210, y, 100, 20).build());
				y += 24;
			}
		}

		// ---- other Java versions
		// plugin ViaVersion (Paper/hybrid) or ViaFabric (Fabric, or hybrid without the plugin)
		boolean paper = s.usesPlugins() && (s.serverType == WorldServerSettings.ServerType.PAPER || Crossplay.status(world, s, Addon.VIAFABRIC) == Status.MISSING);
		if (paper) {
			addon(Addon.VIAVERSION, "pluginsp.cross.viaversion", x, y, s);
		} else {
			addon(Addon.VIAFABRIC, "pluginsp.cross.viafabric", x, y, s);
		}
		addon(Addon.VIABACKWARDS, "pluginsp.cross.viabackwards", col2, y, s);
		y += 24;
		addon(Addon.VIAREWIND, "pluginsp.cross.viarewind", x, y, s);
		boolean via = Crossplay.status(world, s, paper ? Addon.VIAVERSION : Addon.VIAFABRIC) != Status.MISSING;
		versionsBox = new EditBox(font, col2, y, 150, 20, Component.translatable("pluginsp.cross.block"));
		versionsBox.setMaxLength(200);
		versionsBox.setValue(versionsText);
		versionsBox.setHint(Component.translatable("pluginsp.cross.block.hint"));
		versionsBox.setResponder(v -> versionsText = v);
		versionsBox.setTooltip(Tooltip.create(Component.translatable("pluginsp.cross.block.tooltip")));
		versionsBox.active = via;
		versionsBox.setEditable(via);
		addRenderableWidget(versionsBox);

		int bottom = height - 28;
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> save()).bounds(x, bottom, 150, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(col2, bottom, 150, 20).build());
	}

	/** On/off button for one addon; greyed out with a hint when it isn't installed. */
	private void addon(Addon addon, String key, int x, int y, WorldServerSettings s) {
		Status st = Crossplay.status(world, s, addon);
		MutableComponent state = switch (st) {
			case ON -> Component.translatable("options.on").withStyle(ChatFormatting.GREEN);
			case OFF -> Component.translatable("options.off").withStyle(ChatFormatting.RED);
			case MISSING -> Component.translatable("pluginsp.cross.missing").withStyle(ChatFormatting.DARK_GRAY);
		};
		Button b = Button.builder(Component.translatable(key).append(": ").append(state), btn -> {
				try {
					Crossplay.setEnabled(world, world.loadSettings(), addon, st != Status.ON);
					MemoryMonitor.onSettingsChanged(world);
				} catch (IOException e) {
					PluginSp.LOGGER.error("Could not toggle {}", addon, e);
				}
				rebuildWidgets();
			}).bounds(x, y, 150, 20).build();
		b.active = st != Status.MISSING;
		b.setTooltip(Tooltip.create(Component.translatable(st == Status.MISSING ? "pluginsp.cross.missing.tooltip" : "pluginsp.cross." + addon.name().toLowerCase() + ".tooltip")));
		addRenderableWidget(b);
	}

	private int port() {
		try {
			int p = portText.isBlank() ? 19132 : Integer.parseInt(portText.trim());
			return p >= 1 && p <= 65535 ? p : -1;
		} catch (NumberFormatException e) {
			return -1;
		}
	}

	private void updateAddress() {
		if (addressY < 0) return;
		int p = port();
		if (p < 0) {
			addressLine = Component.translatable("pluginsp.cross.port.invalid").withStyle(ChatFormatting.RED);
			return;
		}
		addressLine = Component.translatable("pluginsp.cross.address", String.valueOf(p)).withStyle(ChatFormatting.AQUA);
	}

	private void save() {
		int p = port();
		if (p < 0) return; // red note is shown
		WorldServerSettings s = world.loadSettings();
		s.bedrockPort = p;
		s.bedrockAuth = authValue;
		s.blockedVersions = Crossplay.parseVersions(versionsText);
		s.save(world);
		// write it into existing config files right away (live files while running, saved copy otherwise)
		Crossplay.apply(world, s, world.editableServerFilesDir());
		onClose();
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractRenderState(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		//#if MC >= 26.4
		//$$ super.extractRenderState(g);
		//#else
		super.extractRenderState(g, mouseX, mouseY, a);
		//#endif
		if (addressY >= 0 && addressLine != null) g.text(font, addressLine, width / 2 - 155, addressY, 0xFFFFFFFF, false);
	}
}
