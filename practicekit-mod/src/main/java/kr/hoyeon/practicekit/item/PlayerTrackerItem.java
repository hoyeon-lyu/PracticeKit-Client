package kr.hoyeon.practicekit.item;

import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.entity.EntityTypeTest;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Player Tracker (플레이어 추적 나침반): a compass whose needle follows the nearest other player.
 * Crafted from a compass and two redstone. Practice bots craft one to hunt a player who ran far away.
 * When held by a player with nobody else around, it points at the nearest practice bot instead.
 * The needle uses the vanilla lodestone compass rendering: the target is written into the
 * lodestone_tracker component every half second (tracked=false, so no lodestone block is needed).
 */
public class PlayerTrackerItem extends Item {
	public PlayerTrackerItem(Properties properties) {
		super(properties);
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
		if (level.getGameTime() % 10 != 0) return;
		point(stack, level, findTarget(level, owner));
	}

	public static void point(ItemStack stack, ServerLevel level, @Nullable Entity target) {
		if (target == null) {
			if (stack.has(DataComponents.LODESTONE_TRACKER)) stack.remove(DataComponents.LODESTONE_TRACKER);
			return;
		}
		LodestoneTracker t = new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), target.blockPosition())), false);
		if (!t.equals(stack.get(DataComponents.LODESTONE_TRACKER))) stack.set(DataComponents.LODESTONE_TRACKER, t);
	}

	private static @Nullable Entity findTarget(ServerLevel level, Entity owner) {
		Entity best = null;
		double bestD = Double.MAX_VALUE;
		for (Player p : level.players()) {
			if (p == owner || p.isSpectator() || !p.isAlive()) continue;
			double d = p.distanceToSqr(owner);
			if (d < bestD) {
				bestD = d;
				best = p;
			}
		}
		if (best != null || !(owner instanceof Player)) return best;
		for (Mannequin m : level.getEntities(EntityTypeTest.forClass(Mannequin.class), m -> ((PracticeBotHolder) m).practicekit$isBot())) {
			double d = m.distanceToSqr(owner);
			if (d < bestD) {
				bestD = d;
				best = m;
			}
		}
		return best;
	}
}
