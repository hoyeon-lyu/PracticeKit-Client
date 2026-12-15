package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import kr.hoyeon.practicekit.item.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

/**
 * What a bot does when its target is too far away to see and it has no Player Tracker yet:
 * find iron and redstone (scanning the nearby blocks a few layers per tick), mine them, smelt the raw
 * iron, craft a compass and then a Player Tracker (compass + 2 redstone, same recipe players use).
 * If nothing can be found within FarmTimeout ticks (a flat world, or mining switched off) it improvises
 * a tracker so the chase can go on.
 */
public final class Farming {
	private static final int RADIUS = 20;
	private static final int SMELT_TICKS = 60;

	private long startedAt = -1;
	private int scanY;               // next layer to scan, relative to the scan origin
	private BlockPos scanOrigin;
	private BlockPos bestOre;
	private double bestDist;
	private BlockPos ore;            // chosen ore
	private int smelt;
	private BlockPos exploreGoal;
	private int exploreTicks;
	private String status = "";

	public String status() {
		return status;
	}

	public void reset() {
		startedAt = -1;
		scanOrigin = null;
		ore = null;
		exploreGoal = null;
		status = "";
	}

	public static boolean hasTracker(List<ItemStack> inv, Mannequin self) {
		return BotInventory.has(inv, ModItems.PLAYER_TRACKER)
			|| self.getMainHandItem().is(ModItems.PLAYER_TRACKER) || self.getOffhandItem().is(ModItems.PLAYER_TRACKER);
	}

	public static boolean mayMine(ServerLevel level, BotSettings s) {
		return s.canMine && level.getGameRules().get(GameRules.MOB_GRIEFING);
	}

	/** One tick of gathering. Returns true once the bot owns a Player Tracker. */
	public boolean tick(ServerLevel level, Mannequin self, BotSettings s, Walker walker, Consumer<Float> turnTo) {
		List<ItemStack> inv = s.inventory;
		if (hasTracker(inv, self)) {
			reset();
			return true;
		}
		long now = level.getGameTime();
		if (startedAt < 0) startedAt = now;

		int ingots = BotInventory.count(inv, Items.IRON_INGOT);
		int raw = BotInventory.count(inv, Items.RAW_IRON);
		int redstone = BotInventory.count(inv, Items.REDSTONE);
		boolean compass = BotInventory.has(inv, Items.COMPASS);

		// craft
		if (compass && redstone >= 2) {
			BotInventory.remove(inv, Items.COMPASS, 1);
			BotInventory.remove(inv, Items.REDSTONE, 2);
			BotInventory.add(inv, new ItemStack(ModItems.PLAYER_TRACKER));
			level.playSound(null, self.blockPosition(), SoundEvents.LODESTONE_COMPASS_LOCK, SoundSource.NEUTRAL, 1F, 1F);
			status = "추적 나침반 제작";
			return true;
		}
		if (!compass && ingots >= 4 && redstone >= 1) {
			BotInventory.remove(inv, Items.IRON_INGOT, 4);
			BotInventory.remove(inv, Items.REDSTONE, 1);
			BotInventory.add(inv, new ItemStack(Items.COMPASS));
			level.playSound(null, self.blockPosition(), SoundEvents.VILLAGER_WORK_CARTOGRAPHER, SoundSource.NEUTRAL, 1F, 1F);
			status = "나침반 제작";
			return false;
		}
		// smelt raw iron (a portable furnace stand-in: the bot stands still for 3 seconds per ingot)
		boolean needIron = !compass && ingots < 4;
		if (needIron && raw > 0) {
			walker.stopMining(level, self);
			if (++smelt >= SMELT_TICKS) {
				smelt = 0;
				BotInventory.remove(inv, Items.RAW_IRON, 1);
				BotInventory.add(inv, new ItemStack(Items.IRON_INGOT));
				level.playSound(null, self.blockPosition(), SoundEvents.FURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 1F, 1F);
			}
			if (now % 5 == 0) {
				level.sendParticles(ParticleTypes.SMOKE, self.getX(), self.getY() + 1.0, self.getZ(), 2, 0.2, 0.2, 0.2, 0.01);
				level.sendParticles(ParticleTypes.FLAME, self.getX(), self.getY() + 0.8, self.getZ(), 1, 0.15, 0.1, 0.15, 0.0);
			}
			status = "철 제련 중";
			return false;
		}

		// give up and improvise when this takes too long
		if (s.farmTimeout > 0 && now - startedAt > s.farmTimeout) {
			BotInventory.add(inv, new ItemStack(ModItems.PLAYER_TRACKER));
			level.sendParticles(ParticleTypes.ENCHANT, self.getX(), self.getY() + 1, self.getZ(), 30, 0.4, 0.6, 0.4, 0.5);
			level.playSound(null, self.blockPosition(), SoundEvents.LODESTONE_COMPASS_LOCK, SoundSource.NEUTRAL, 1F, 1F);
			status = "재료를 못 찾아 나침반을 즉석 제작";
			return true;
		}

		boolean needRed = redstone < (compass ? 2 : 3);
		boolean mine = mayMine(level, s);
		// 1.9: the fighting kit is the player's exactly (no spare pickaxe in it); going off to gather, it makes one
		if (mine && pickaxe(self, inv).isEmpty() && (s.spareTools & 1) == 0) {
			BotInventory.add(inv, new ItemStack(Items.IRON_PICKAXE));
			s.spareTools |= 1; // once (items are finite: a broken pickaxe is gone)
		}
		ItemStack pick = pickaxe(self, inv);

		// keep scanning for ore around the bot
		scan(level, self, needIron, needRed, mine);
		if (ore == null || !wanted(level.getBlockState(ore), needIron, needRed)) {
			ore = null;
			if (bestOre != null && scanOrigin == null) {
				ore = bestOre;
				bestOre = null;
			}
		}

		if (ore != null) {
			Vec3 c = Vec3.atCenterOf(ore);
			double reach = self.getEyePosition().distanceTo(c);
			if (reach <= 4.3 && visibleFace(level, ore, self)) {
				BotInventory.hold(self, inv, EquipmentSlot.MAINHAND, st -> st.is(net.minecraft.tags.ItemTags.PICKAXES));
				turnTo.accept(Walker.yawTo(self.position(), c));
				self.setXRot((float) -(Mth.atan2(c.y - self.getEyeY(), Math.sqrt(sq(c.x - self.getX()) + sq(c.z - self.getZ()))) * Mth.RAD_TO_DEG));
				if (walker.mineTick(level, self, ore, self.getMainHandItem())) {
					for (ItemStack drop : walker.lastDrops) BotInventory.add(inv, drop);
					walker.lastDrops = List.of();
					ore = null;
				}
				status = "광석 채굴 중";
				return false;
			}
			status = "광석으로 이동 중";
			if (mine) {
				BotInventory.hold(self, inv, EquipmentSlot.MAINHAND, st -> st.is(net.minecraft.tags.ItemTags.PICKAXES));
				walker.tunnelToward(level, self, c, self.getMainHandItem(), turnTo, false);
				collect(walker, inv);
			} else {
				walker.tick(level, self, c, 2.5, false, true, false, pick, turnTo);
			}
			return false;
		}

		// nothing in sight: go looking
		status = "광석 탐색 중";
		if (exploreGoal == null || --exploreTicks <= 0 || self.blockPosition().distSqr(exploreGoal) < 9) {
			float yaw = self.getRandom().nextFloat() * 360F;
			int dist = 24;
			int down = 0;
			if (mine && self.getY() > 16) down = (int) Math.min(24, self.getY() - 12);
			exploreGoal = BlockPos.containing(self.getX() - Mth.sin(yaw * Mth.DEG_TO_RAD) * dist, self.getY() - down,
				self.getZ() + Mth.cos(yaw * Mth.DEG_TO_RAD) * dist);
			exploreTicks = 400;
		}
		if (mine) {
			BotInventory.hold(self, inv, EquipmentSlot.MAINHAND, st -> st.is(net.minecraft.tags.ItemTags.PICKAXES));
			walker.tunnelToward(level, self, Vec3.atBottomCenterOf(exploreGoal), self.getMainHandItem(), turnTo, false);
			collect(walker, inv);
		} else {
			walker.tick(level, self, Vec3.atBottomCenterOf(exploreGoal), 2, false, true, false, pick, turnTo);
		}
		return false;
	}

	/** Picks up what the walker just mined (ore found while tunnelling counts too). */
	private static void collect(Walker walker, List<ItemStack> inv) {
		if (walker.lastDrops.isEmpty()) return;
		for (ItemStack drop : walker.lastDrops) {
			if (drop.is(Items.RAW_IRON) || drop.is(Items.REDSTONE) || drop.is(Items.IRON_INGOT) || drop.is(Items.COBBLESTONE)) {
				BotInventory.add(inv, drop);
			}
		}
		walker.lastDrops = List.of();
	}

	private static ItemStack pickaxe(Mannequin self, List<ItemStack> inv) {
		if (self.getMainHandItem().is(net.minecraft.tags.ItemTags.PICKAXES)) return self.getMainHandItem();
		for (ItemStack s : inv) if (s.is(net.minecraft.tags.ItemTags.PICKAXES)) return s;
		return ItemStack.EMPTY;
	}

	/** Scans a few layers of the cube around the bot each tick; keeps the nearest wanted ore. */
	private void scan(ServerLevel level, Mannequin self, boolean needIron, boolean needRed, boolean mine) {
		if (scanOrigin == null) {
			if (ore != null) return;
			scanOrigin = self.blockPosition();
			scanY = -RADIUS;
			bestOre = null;
			bestDist = Double.MAX_VALUE;
		}
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int layer = 0; layer < 3 && scanOrigin != null; layer++) {
			int y = scanOrigin.getY() + scanY;
			if (y >= level.getMinY() && y < level.getMaxY()) {
				for (int x = -RADIUS; x <= RADIUS; x++) {
					for (int z = -RADIUS; z <= RADIUS; z++) {
						m.set(scanOrigin.getX() + x, y, scanOrigin.getZ() + z);
						if (!level.hasChunkAt(m)) continue;
						BlockState st = level.getBlockState(m);
						if (!wanted(st, needIron, needRed)) continue;
						if (!exposed(level, m)) continue; // no x-ray: only ore a player could see (open to air or water)
						double d = m.distSqr(self.blockPosition());
						if (d < bestDist) {
							bestDist = d;
							bestOre = m.immutable();
						}
					}
				}
			}
			if (++scanY > RADIUS) scanOrigin = null; // done; pick bestOre next tick
		}
	}

	private static boolean wanted(BlockState st, boolean iron, boolean red) {
		if (iron && (st.is(Blocks.IRON_ORE) || st.is(Blocks.DEEPSLATE_IRON_ORE) || st.is(Blocks.RAW_IRON_BLOCK))) return true;
		return red && (st.is(Blocks.REDSTONE_ORE) || st.is(Blocks.DEEPSLATE_REDSTONE_ORE));
	}

	private static boolean exposed(ServerLevel level, BlockPos p) {
		for (Direction d : Direction.values()) {
			if (!Nav.solid(level, p.relative(d))) return true;
		}
		return false;
	}

	private static boolean visibleFace(ServerLevel level, BlockPos p, Mannequin self) {
		BlockPos eye = BlockPos.containing(self.getEyePosition());
		// adjacent or with an open face toward the bot
		if (p.distManhattan(eye) <= 1 || p.distManhattan(self.blockPosition()) <= 1) return true;
		var hit = level.clip(new net.minecraft.world.level.ClipContext(self.getEyePosition(), Vec3.atCenterOf(p),
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
		return hit.getBlockPos().equals(p); // the first block on the line from the eyes is the ore itself
	}

	private static double sq(double v) {
		return v * v;
	}
}
