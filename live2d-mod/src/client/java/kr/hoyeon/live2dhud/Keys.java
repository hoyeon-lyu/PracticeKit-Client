package kr.hoyeon.live2dhud;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * What the player presses, for the character's keyboard and mouse: the movement keys, jump, sneak, sprint and the
 * two mouse buttons as bound in the controls (labels show the bound keys), clicks per second, and a short "tap" for
 * each hand whenever one of its keys goes down.
 */
final class Keys {
	enum Key {
		FORWARD, LEFT, BACK, RIGHT, JUMP, SNEAK, SPRINT, ATTACK, USE
	}

	private static final boolean[] down = new boolean[Key.values().length];
	private static final boolean[] was = new boolean[Key.values().length];
	private static final ArrayDeque<Long> leftClicks = new ArrayDeque<>(), rightClicks = new ArrayDeque<>();
	/** Seconds since each hand last pressed something (screen-left hand: keyboard, screen-right hand: mouse). */
	static float keyboardTap = 9, mouseTap = 9;
	private static long lastNanos;
	/** Where the hand has pushed the mouse on its pad (canvas units), following the turning of the view. */
	static float mouseX, mouseY;
	private static float lastYaw = Float.NaN, lastPitch;

	private Keys() {
	}

	static boolean down(Key k) {
		return down[k.ordinal()];
	}

	static int cps(boolean left) {
		return (left ? leftClicks : rightClicks).size();
	}

	private static KeyMapping mapping(Minecraft mc, Key k) {
		var o = mc.options;
		return switch (k) {
			case FORWARD -> o.keyUp;
			case LEFT -> o.keyLeft;
			case BACK -> o.keyDown;
			case RIGHT -> o.keyRight;
			case JUMP -> o.keyJump;
			case SNEAK -> o.keyShift;
			case SPRINT -> o.keySprint;
			case ATTACK -> o.keyAttack;
			case USE -> o.keyUse;
		};
	}

	/** Every frame. Keys count only in game (no screen open), like the game itself sees them. */
	static void poll() {
		Minecraft mc = Minecraft.getInstance();
		long now = System.nanoTime();
		float dt = lastNanos == 0 ? 0 : Math.min(0.1F, (now - lastNanos) / 1e9F);
		lastNanos = now;
		keyboardTap += dt;
		mouseTap += dt;
		if (mc.options == null) return;
		boolean inGame = Mc.screen() == null;
		// the mouse slides with the view's turning (and drifts back to the middle of the pad)
		var p = mc.player;
		if (p != null && dt > 0) {
			float yaw = p.getYRot(), pitch = p.getXRot();
			if (!Float.isNaN(lastYaw) && inGame) {
				float vx = (yaw - lastYaw) / dt, vy = (pitch - lastPitch) / dt; // degrees per second
				float tx = Math.max(-22, Math.min(22, vx * 0.06F)), ty = Math.max(-10, Math.min(10, vy * 0.04F));
				float k = 1 - (float) Math.exp(-dt * 12);
				mouseX += (tx - mouseX) * k;
				mouseY += (ty - mouseY) * k;
			}
			lastYaw = yaw;
			lastPitch = pitch;
		}
		long ms = System.currentTimeMillis();
		for (Key k : Key.values()) {
			int i = k.ordinal();
			down[i] = inGame && mapping(mc, k).isDown();
			if (down[i] && !was[i]) {
				if (k == Key.ATTACK || k == Key.USE) {
					mouseTap = 0;
					(k == Key.ATTACK ? leftClicks : rightClicks).add(ms);
				} else {
					keyboardTap = 0;
				}
			}
			was[i] = down[i];
		}
		while (!leftClicks.isEmpty() && ms - leftClicks.peekFirst() > 1000) leftClicks.pollFirst();
		while (!rightClicks.isEmpty() && ms - rightClicks.peekFirst() > 1000) rightClicks.pollFirst();
	}

	/** The bound key, short: "W", "LMB", "SPACE", "SHFT". */
	static String label(Key k) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options == null) return "?";
		String n = mapping(mc, k).getTranslatedKeyMessage().getString();
		String low = n.toLowerCase(Locale.ROOT);
		if (low.contains("left button") || low.equals("button 1") || n.contains("왼쪽 버튼") || n.contains("왼쪽 클릭")) return "LMB";
		if (low.contains("right button") || low.equals("button 2") || n.contains("오른쪽 버튼") || n.contains("오른쪽 클릭")) return "RMB";
		if (low.contains("middle button") || low.equals("button 3") || n.contains("가운데")) return "MMB";
		if (low.equals("space") || n.startsWith("스페이스")) return "SPACE";
		if (low.contains("shift")) return "SHIFT";
		if (low.contains("control") || low.contains("ctrl")) return "CTRL";
		return n.length() > 5 ? n.substring(0, 5) : n.toUpperCase(Locale.ROOT);
	}
}
