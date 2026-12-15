package io.github.hoyeonlyu.pluginsp.screen;

import com.mojang.blaze3d.Blaze3D;
import io.github.hoyeonlyu.pluginsp.PluginSp;
import io.github.hoyeonlyu.pluginsp.PluginSpClient;
import io.github.hoyeonlyu.pluginsp.PluginSpConfig;
import io.github.hoyeonlyu.pluginsp.RelayTunnel;
import io.github.hoyeonlyu.pluginsp.ServerSession;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Public address through a bore tunnel: friends anywhere join "bore.pub:41234" without your IP or port forwarding. */
public class PublicAddressScreen extends BaseScreen {
	private final WorldRef world;
	private boolean enabled;
	private String host;
	private WorldServerSettings.TunnelProvider provider;
	private String relay;
	private @org.jspecify.annotations.Nullable Component relayNote;

	public PublicAddressScreen(Screen parent, WorldRef world) {
		super(parent, Component.translatable("pluginsp.public.title", world.levelName()));
		this.world = world;
		WorldServerSettings s = world.loadSettings();
		enabled = s.publicAddress;
		host = s.tunnelHost;
		provider = s.tunnelProvider;
		PluginSpConfig cfg = PluginSpClient.config();
		relay = cfg == null ? "" : cfg.relayAddress;
	}

	@Override
	protected void init() {
		WorldServerSettings s = world.loadSettings();
		infoLines.clear();
		infoLines.add(Component.translatable("pluginsp.public.help"));
		infoLines.add(Component.translatable("pluginsp.public.warning").withStyle(ChatFormatting.YELLOW));
		if (enabled && !s.whitelistEnabled) infoLines.add(Component.translatable("pluginsp.public.whitelist_off").withStyle(ChatFormatting.RED));

		String live = world.isRunning() ? ServerSession.current().publicAddress() : null;
		if (live != null) {
			infoLines.add(Component.translatable("pluginsp.public.live", live).withStyle(ChatFormatting.GREEN));
		} else if (world.isRunning() && ServerSession.current().publicError() != null) {
			infoLines.add(Component.translatable("pluginsp.public.failed", ServerSession.current().publicError()).withStyle(ChatFormatting.RED));
		} else if (world.isRunning()) {
			infoLines.add(Component.translatable("pluginsp.settings.restart_note"));
		}

		if (relayNote != null) infoLines.add(relayNote); // before contentTop() so the buttons move down
		int x = width / 2 - 155, col2 = width / 2 + 5;
		int y = contentTop();
		addRenderableWidget(CycleButton.onOffBuilder(enabled)
			.create(x, y, 150, 20, Component.translatable("pluginsp.public.enabled"), (b, v) -> { enabled = v; rebuildWidgets(); }));
		EditBox hostBox = new EditBox(font, col2, y, 150, 20, Component.translatable("pluginsp.public.host"));
		hostBox.setMaxLength(100);
		hostBox.setValue(host);
		hostBox.setHint(Component.literal("bore.pub"));
		hostBox.setResponder(v -> host = v);
		hostBox.setTooltip(Tooltip.create(Component.translatable("pluginsp.public.host.tooltip")));
		addRenderableWidget(hostBox);
		y += 24;
		addRenderableWidget(io.github.hoyeonlyu.pluginsp.ui.Cycles.<WorldServerSettings.TunnelProvider>cycle(
				v -> Component.translatable("pluginsp.public.provider." + v.name().toLowerCase()), provider)
			.withValues(WorldServerSettings.TunnelProvider.values())
			.create(x, y, 310, 20, Component.translatable("pluginsp.public.provider"), (b, v) -> provider = v))
			.setTooltip(Tooltip.create(Component.translatable("pluginsp.public.provider.tooltip")));
		y += 24;

		// own relay (relay.js on e.g. Weirdhost): shared by all worlds on this computer
		EditBox relayBox = new EditBox(font, x, y, 200, 20, Component.translatable("pluginsp.public.relay"));
		relayBox.setMaxLength(100);
		relayBox.setValue(relay);
		relayBox.setHint(Component.translatable("pluginsp.public.relay.hint"));
		relayBox.setResponder(v -> relay = v);
		relayBox.setTooltip(Tooltip.create(Component.translatable("pluginsp.public.relay.tooltip")));
		addRenderableWidget(relayBox);
		addRenderableWidget(Button.builder(Component.translatable("pluginsp.public.relay.script"), b -> makeScript())
			.bounds(x + 205, y, 105, 20).build())
			.setTooltip(Tooltip.create(Component.translatable("pluginsp.public.relay.script.tooltip")));
		y += 24;

		if (live != null) {
			addRenderableWidget(Button.builder(Component.translatable("pluginsp.public.copy"), b -> {
				minecraft.keyboardHandler.setClipboard(live);
				b.setMessage(Component.translatable("pluginsp.public.copied"));
			}).bounds(x, y, 310, 20).build());
			y += 24;
		}
		if (enabled && !s.whitelistEnabled) {
			addRenderableWidget(Button.builder(Component.translatable("pluginsp.settings.whitelist"),
				b -> minecraft.gui.setScreen(new WhitelistScreen(this, world))).bounds(x, y, 310, 20).build());
		}

		int bottom = height - 28;
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> save()).bounds(x, bottom, 150, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(col2, bottom, 150, 20).build());
	}

	private void makeScript() {
		PluginSpConfig cfg = PluginSpClient.config();
		if (cfg == null) return;
		try {
			java.nio.file.Path dir = PluginSp.root().resolve("relay");
			RelayTunnel.writeRelayScript(dir, cfg.relayToken);
			cfg.save();
			relayNote = Component.translatable("pluginsp.public.relay.script.done").withStyle(ChatFormatting.GREEN);
			Blaze3D.openPath(dir);
		} catch (java.io.IOException e) {
			relayNote = Component.translatable("pluginsp.public.relay.script.failed", e.getMessage()).withStyle(ChatFormatting.RED);
		}
		rebuildWidgets();
	}

	private void save() {
		PluginSpConfig cfg = PluginSpClient.config();
		boolean relayChanged = false;
		if (cfg != null) {
			String r = relay.trim().toLowerCase().replaceFirst("^(tcp|https?)://", "").replaceAll("/+$", "");
			if (!r.isEmpty() && !r.matches("[a-z0-9.-]+:\\d{1,5}")) {
				relayNote = Component.translatable("pluginsp.public.relay.bad").withStyle(ChatFormatting.RED);
				rebuildWidgets();
				return;
			}
			if (!r.equals(cfg.relayAddress)) {
				cfg.relayAddress = r;
				cfg.save();
				relayChanged = true;
			}
		}
		WorldServerSettings s = world.loadSettings();
		String h = host.trim().toLowerCase();
		if (!h.matches("[a-z0-9.-]{1,100}(:\\d{1,5})?")) h = "bore.pub";
		if (!h.equals(s.tunnelHost)) {
			s.lastPublicPort = 0;
			s.lastPackPublicPort = 0;
		}
		boolean changedRelay = relayChanged || !h.equals(s.tunnelHost) || provider != s.tunnelProvider;
		boolean was = s.publicAddress;
		s.tunnelHost = h;
		s.tunnelProvider = provider;
		s.publicAddress = enabled;
		s.save(world);
		if (world.isRunning()) {
			ServerSession live = ServerSession.current();
			if (enabled != was) live.setPublicLive(enabled); // no restart needed
			else if (enabled && changedRelay) live.setPublicLive(true, true);
		}
		onClose();
	}
}
