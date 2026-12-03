package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * TNT minecart. High levels insta-cart: draw the flame bow first, then place rail + cart and release in the
 * same moment so the burning arrow detonates the cart before the target steps off. Lower levels place first,
 * back off, then shoot. At range: flame arrows with lead.
 */
final class CartTactic implements Tactic {
	private MinecartTNT cart;
	private int draw;
	private int phaseTicks;

	public void reset() {
		cart = null;
		draw = 0;
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (cart != null && (cart.isRemoved() || cart.distanceTo(self) > 20 || ++phaseTicks > 160)) {
			cart = null;
			draw = 0;
			self.stopUsingItem();
		}
		boolean hasBow = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0;
		boolean arrows = BotInventory.hasArrows(s.inventory);
		boolean carts = BotInventory.has(s.inventory, Items.RAIL) && BotInventory.has(s.inventory, Items.TNT_MINECART);

		if (cart != null) {
			double cd = self.distanceTo(cart);
			Vec3 away = self.position().subtract(cart.position());
			if (cd < 4.5) Walker.steer(self, away, 1F);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			if (!hasBow || !arrows) return false;
			return shoot(b, level, self, s, cartEdge(self, cart), cd >= 3.5);
		}

		// block cart (cart guide): someone else's cart is set up next to us - a block between us takes the blast
		if (s.level >= 500 && b.actionCooldown <= 0 && blockCart(b, level, self, s)) return true;

		BlockPos spot = t.blockPosition();
		// double cart (cart guide): a cart threw them up; the next cart goes where they come down
		boolean landing = false;
		if (s.level >= 660 && !t.onGround() && t.getKnownMovement().y < 0.1 && t.getY() - self.getY() > 1.5 && dist < 6) {
			BlockPos land = landingSpot(level, t);
			if (land != null) {
				spot = land;
				landing = true;
			}
		}
		// a rail left from the last cart can take the next one
		boolean spotOk = Nav.solid(level, spot.below()) && (level.getBlockState(spot).canBeReplaced() || level.getBlockState(spot).is(Blocks.RAIL))
			&& level.getEntitiesOfClass(MinecartTNT.class, new AABB(spot)).isEmpty();
		boolean close = dist <= 4.2 && b.actionCooldown <= 0 && s.utility >= 0.2F && hasBow && arrows && carts && spotOk;
		if (close && s.utility >= 0.7F) {
			// insta-cart: pre-draw, then rail + cart + release together
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.BOW))) return false;
			BotBrain.stopShield(self);
			b.aim(self, s, t);
			if (!self.isUsingItem()) self.startUsingItem(InteractionHand.MAIN_HAND);
			if (++draw < 20 - Math.round(6 * s.utility)) return true;
			MinecartTNT c = placeCart(b, level, self, s, spot);
			if (c == null) return false;
			if (landing) b.stats.inc("double_cart");
			cart = c;
			phaseTicks = 0;
			return BowUse.release(b, level, self, s, cartEdge(self, c), draw, d -> draw = d);
		}
		if (close) {
			MinecartTNT c = placeCart(b, level, self, s, spot);
			if (c != null) {
				cart = c;
				phaseTicks = 0;
				draw = 0;
				return true;
			}
		}
		if (dist > 6 && dist < 28 && hasBow && arrows && self.hasLineOfSight(t)) {
			Vec3 at = t.position().add(t.getDeltaMovement().scale(dist / 3.0)).add(0, t.getBbHeight() * 0.5, 0);
			return shoot(b, level, self, s, at, true);
		}
		if (draw > 0) {
			draw = 0;
			self.stopUsingItem();
		}
		if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
		return false;
	}

	/** Where a falling target lands: its path for the next ticks, down to the first solid block. */
	private static BlockPos landingSpot(ServerLevel level, LivingEntity t) {
		Vec3 v = t.getKnownMovement();
		Vec3 p = t.position();
		for (int i = 0; i < 30; i++) {
			p = p.add(v.x, v.y, v.z);
			v = new Vec3(v.x * 0.91, (v.y - 0.08) * 0.98, v.z * 0.91);
			BlockPos at = BlockPos.containing(p);
			if (Nav.solid(level, at.below()) && level.getBlockState(at).canBeReplaced()) return at;
			if (Nav.solid(level, at)) return null;
		}
		return null;
	}

	/** An enemy's cart within 4 blocks: a block (planks, cobweb as a last resort) on the line between us. */
	private boolean blockCart(BotBrain b, ServerLevel level, Mannequin self, BotSettings s) {
		if (cart != null) return false;
		for (MinecartTNT c : level.getEntitiesOfClass(MinecartTNT.class, self.getBoundingBox().inflate(4.0))) {
			if (c == cart || c.tickCount > 30) continue;
			Vec3 dir = c.position().subtract(self.position());
			dir = new Vec3(dir.x, 0, dir.z);
			if (dir.lengthSqr() < 1.2) continue; // on top of us: too late for a block
			BlockPos p = BlockPos.containing(self.position().add(dir.normalize().scale(1.1)));
			// 1.15: the MCPVP Cart kit carries oak logs (older kits planks), a cobweb is the last resort
			var block = BotInventory.has(s.inventory, Items.OAK_LOG) ? Items.OAK_LOG : BotInventory.has(s.inventory, Items.OAK_PLANKS) ? Items.OAK_PLANKS
				: BotInventory.has(s.inventory, Items.COBWEB) ? Items.COBWEB : null;
			if (block == null) return false;
			net.minecraft.world.level.block.state.BlockState st = block == Items.OAK_LOG ? Blocks.OAK_LOG.defaultBlockState()
				: block == Items.OAK_PLANKS ? Blocks.OAK_PLANKS.defaultBlockState() : Blocks.COBWEB.defaultBlockState();
			boolean placed = false;
			for (BlockPos q : new BlockPos[]{p, p.above()}) {
				if (BotInventory.has(s.inventory, block) && BotBrain.place(level, self, q, st)) {
					BotInventory.remove(s.inventory, block, 1);
					placed = true;
				}
			}
			if (placed) {
				b.stats.inc("block_cart");
				b.actionCooldown = Math.max(2, s.actionDelay);
				return true;
			}
		}
		return false;
	}

	private static Vec3 cartEdge(Mannequin self, MinecartTNT cart) {
		// low at the cart's near edge: the target stands on it, and its hitbox is narrower than the cart's
		Vec3 toBot = self.position().subtract(cart.position());
		return cart.position().add(new Vec3(toBot.x, 0, toBot.z).normalize().scale(0.42)).add(0, 0.2, 0);
	}

	private static MinecartTNT placeCart(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, BlockPos spot) {
		if (level.getBlockState(spot).is(Blocks.RAIL)) {
			// reuse the rail: the cart goes on it by clicking the rail itself
			if (self.getEyePosition().distanceTo(Vec3.atCenterOf(spot)) > 5.0
				|| !BotBrain.canSee(level, self, Vec3.atBottomCenterOf(spot).add(0, 0.06, 0), spot)) return null;
		} else {
			if (!BotBrain.place(level, self, spot, Blocks.RAIL.defaultBlockState())) return null;
			BotInventory.remove(s.inventory, Items.RAIL, 1);
		}
		BotInventory.remove(s.inventory, Items.TNT_MINECART, 1);
		MinecartTNT c = EntityTypes.TNT_MINECART.create(level, EntitySpawnReason.TRIGGERED);
		if (c == null) return null;
		c.snapTo(spot.getX() + 0.5, spot.getY() + 0.0625, spot.getZ() + 0.5, self.getYRot(), 0F);
		level.addFreshEntity(c);
		b.stats.inc("tnt_cart");
		b.actionCooldown = Math.max(12, s.actionDelay * 4);
		return c;
	}

	private boolean shoot(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, boolean release) {
		return BowUse.tick(b, level, self, s, at, release, () -> draw++, d -> draw = d);
	}
}
