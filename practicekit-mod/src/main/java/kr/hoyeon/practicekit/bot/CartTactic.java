package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//#endif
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
	// 2.0 cart variations
	private int waitArrow, arrowFirstDraw, pearlCooldown, comboCooldown, boomTicks, maceTicks;
	private int blockedTicks, blockCartCooldown, cartShots; // 2.3: ticks the cart has been out of a clear shot; a wall block's wait
	private boolean maceSmashed;

	public void reset() {
		cart = null;
		draw = 0;
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (pearlCooldown > 0) pearlCooldown--;
		if (comboCooldown > 0) comboCooldown--;
		if (cart != null && (cart.isRemoved() || cart.distanceTo(self) > 20 || ++phaseTicks > 160)) {
			if (cart.isRemoved() && cart.distanceTo(t) < 4) { boomTicks = 10; b.stats.inc("cart_boom"); } // it went off next to them
			else if (!cart.isRemoved()) b.stats.inc("cart_lost");
			cart = null;
			draw = 0;
			waitArrow = 0;
			self.stopUsingItem();
		}
		// 2.0 cart + mace (cart guides, with a mace and wind charges in the kit): the cart threw them up - a wind
		// burst under us, and the mace comes down on them
		if (maceTicks > 0) {
			maceTicks--;
			if (self.onGround() && maceTicks < 54) {
				maceTicks = 0;
			} else {
				MaceTactic.holdMace(self, s);
				Walker.steer(self, t.position().subtract(self.position()), 1F);
				if (self.getDeltaMovement().y < 0 && self.fallDistance > 1.5 && BotBrain.reachTo(self, t) <= s.reach + 0.3) {
					if (!maceSmashed) b.ticksSinceAttack = 1000;
					int before = b.ticksSinceAttack;
					b.melee(level, self, s, t, dist, false);
					if (b.ticksSinceAttack == 0 && before > 0) maceSmashed = true;
				}
				return true;
			}
		}
		if (boomTicks > 0) {
			boomTicks--;
			if (BotSettings.knows(self, s, "cart_mace", 640, false) && self.onGround() && !t.onGround() && t.getDeltaMovement().y > 0.15 && dist < 7
				&& BotInventory.has(s.inventory, Items.WIND_CHARGE)
				&& (BotInventory.has(s.inventory, Items.MACE) || self.getMainHandItem().is(Items.MACE) || self.getOffhandItem().is(Items.MACE))) {
				MaceTactic.throwWindDown(b, level, self, s);
				maceTicks = 60;
				maceSmashed = false;
				boomTicks = 0;
				b.stats.inc("cart_mace");
				return true;
			}
		}
		boolean hasBow = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0;
		boolean arrows = BotInventory.hasArrows(s.inventory);
		boolean carts = BotInventory.has(s.inventory, Items.RAIL) && BotInventory.has(s.inventory, Items.TNT_MINECART);

		if (cart != null) {
			double cd = self.distanceTo(cart);
			Vec3 away = self.position().subtract(cart.position());
			if (cd < 4.5) Walker.steer(self, away, 1F);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			// the arrow shot first is still coming down onto the cart: don't spend another one
			if (waitArrow > 0) {
				waitArrow--;
				return true;
			}
			if (!hasBow || !arrows) return false;
			// 2.3: only a shot that can reach the cart - nothing in the way, not their body either (the arrow would
			// stop in them). Out of a clear line the bot sidesteps for one; after a second it gives up the cart and
			// goes back to the sword instead of standing there drawing at a wall
			Vec3 edge = cartEdge(self, cart);
			if (!clearShot(level, self, t, cart, edge)) {
				if (draw > 0) {
					draw = 0;
					self.stopUsingItem();
				}
				if (++blockedTicks > 20) {
					cart = null;
					blockedTicks = 0;
					b.stats.inc("cart_given_up");
					b.holdWeapon(self, s);
					return false;
				}
				Vec3 to = cart.position().subtract(self.position());
				Walker.steer(self, new Vec3(-to.z, 0, to.x).scale(blockedTicks < 10 ? 1 : -1), 1F);
				return true;
			}
			blockedTicks = 0;
			// a flame arrow sets a cart off at any power: a short draw is enough at this range
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.BOW))) return false;
			BotBrain.stopShield(self);
			b.lookAt(self, s, edge, 0F, 0F);
			if (!self.isUsingItem()) self.startUsingItem(InteractionHand.MAIN_HAND);
			int quick = cd < 6 ? 7 + Math.round(4 * (1 - s.utility)) : 20 - Math.round(6 * s.utility);
			if (++draw < quick || cd < 2.6) return true;
			if (BowUse.release(b, level, self, s, edge, draw, d -> draw = d) && ++cartShots >= 4) {
				// four arrows and it is still there: leave it, back to the sword
				cart = null;
				cartShots = 0;
				b.stats.inc("cart_given_up");
				b.holdWeapon(self, s);
			}
			return true;
		}

		// block cart (cart guide): someone else's cart is set up next to us - a block between us takes the blast
		if (BotSettings.knows(self, s, "block_cart", 500, true) && b.actionCooldown <= 0 && blockCart(b, level, self, s)) return true;

		BlockPos spot = t.blockPosition();
		// double cart (cart guide): a cart threw them up; the next cart goes where they come down
		boolean landing = false;
		if (BotSettings.knows(self, s, "double_cart", 660, true) && !t.onGround() && t.getKnownMovement().y < 0.1 && t.getY() - self.getY() > 1.5 && dist < 6
			&& b.clean(self, s, "double_cart", 660, true)) {
			BlockPos land = landingSpot(level, t);
			if (land != null) {
				spot = land;
				landing = true;
			}
		}
		// a rail left from the last cart can take the next one
		boolean spotOk = Nav.solid(level, spot.below()) && (level.getBlockState(spot).canBeReplaced() || level.getBlockState(spot).is(Blocks.RAIL))
			&& level.getEntitiesOfClass(MinecartTNT.class, new AABB(spot)).isEmpty();
		// 2.0 sponge (cart guides): water by them washes rails away - a sponge next to it soaks it up first
		if (carts && dist <= 4.6 && b.actionCooldown <= 0 && BotSettings.knows(self, s, "cart_sponge", 500, false) && BotInventory.has(s.inventory, Items.SPONGE)
			&& sponge(b, level, self, s, spot)) return true;
		// 2.3: the sword fight comes first - a cart goes in as the follow-up to a hit (they were just hit and fly
		// back, or they are stuck in a web or cornered), not as the opener; the bot fights with the sword otherwise
		boolean webbedT = level.getBlockState(t.blockPosition()).is(Blocks.COBWEB);
		boolean followUp = (t.hurtTime > 0 || b.ticksSinceAttack < 8) && b.ticksSinceAttack < 12 || webbedT || t.horizontalCollision && t.onGround();
		boolean close = dist <= 4.2 && dist >= 2.2 && followUp && b.actionCooldown <= 0 && s.utility >= 0.2F && hasBow && arrows && carts && spotOk;
		boolean closeAny = dist <= 4.2 && dist >= 2.6 && followUp && b.actionCooldown <= 0 && carts && spotOk && t.onGround() && comboCooldown <= 0;
		// 2.0 rail, cart, fire, crossbow (cart guides): a fire on our side of the cart and a crossbow bolt through
		// it - the bolt catches fire on the way and sets the cart off (flint and steel and a loaded crossbow)
		if (closeAny && BotSettings.knows(self, s, "cart_fire_crossbow", 600, false) && BotInventory.has(s.inventory, Items.FLINT_AND_STEEL) && CrossbowUse.hasLoaded(self, s)
			&& BotSettings.tech(level.getRandom(), 0.3F + 0.4F * s.utility) && b.clean(self, s, "cart_fire_crossbow", 600, false)) {
			Vec3 toSelf = self.position().subtract(Vec3.atBottomCenterOf(spot)).multiply(1, 0, 1).normalize();
			BlockPos fire = BlockPos.containing(Vec3.atBottomCenterOf(spot).add(toSelf));
			if (!fire.equals(spot) && !fire.equals(self.blockPosition()) && level.getBlockState(fire).isAir() && Nav.solid(level, fire.below())) {
				MinecartTNT c = placeCart(b, level, self, s, spot);
				if (c != null) {
					level.setBlockAndUpdate(fire, net.minecraft.world.level.block.BaseFireBlock.getState(level, fire));
					level.playSound(null, fire, net.minecraft.sounds.SoundEvents.FLINTANDSTEEL_USE, net.minecraft.sounds.SoundSource.BLOCKS, 1F, 1F);
					wearFlint(s);
					cart = c;
					phaseTicks = 0;
					comboCooldown = 80;
					if (CrossbowUse.fireAt(b, level, self, s, cartEdge(self, c))) b.stats.inc("cart_fire_crossbow");
					return true;
				}
			}
		}
		// 2.0 arrow first (cart guides): a flame arrow up in a short arc, then rail and cart where it comes down -
		// the cart is there before they see it coming, and the arrow arrives on it
		if (close && BotSettings.knows(self, s, "cart_arrow_first", 720, false) && (arrowFirstDraw > 0 || comboCooldown <= 0 && BotSettings.tech(level.getRandom(), 0.25F + 0.3F * s.utility)
			&& b.clean(self, s, "cart_arrow_first", 720, false))) {
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.BOW))) return false;
			BotBrain.stopShield(self);
			b.lookAt(self, s, Vec3.atCenterOf(spot), 0F, 0F);
			if (!self.isUsingItem()) self.startUsingItem(InteractionHand.MAIN_HAND);
			if (++arrowFirstDraw < 20 - Math.round(6 * s.utility)) return true;
			Vec3 to = Vec3.atBottomCenterOf(spot).add(0, 0.3, 0);
			float[] arc = highArc(self.getEyePosition().add(0, -0.1, 0), to);
			int drawn = arrowFirstDraw;
			// a draw in progress survives a tick or two out of range; further off it is dropped
		if (arrowFirstDraw > 0 && (dist > 5.5 || !carts)) {
			arrowFirstDraw = 0;
			self.stopUsingItem();
		}
			if (arc == null) {
				self.stopUsingItem();
				comboCooldown = 40; // no arc from here: the plain insta-cart for a while
				return false;
			}
			if (!shootArc(b, level, self, s, to, arc[0], arc[1], drawn)) return false;
			MinecartTNT c = placeCart(b, level, self, s, spot);
			if (c != null) {
				cart = c;
				phaseTicks = 0;
				waitArrow = Math.round(arc[2]) + 4;
				comboCooldown = 60;
				b.stats.inc("cart_arrow_first");
			}
			return true;
		}
		arrowFirstDraw = 0;
		// 2.2: pressing all three at once is the hard part - a fumble is the slow version (cart first, shot after)
		if (close && s.utility >= 0.7F && draw == 0 && b.clean(self, s, "insta_cart", 520, true)) {
			// 2.3 hit, then cart: rail and cart under them as they fly back, the bow comes out for a short draw
			// (the cart branch above), the sword back in hand after
			MinecartTNT c = placeCart(b, level, self, s, spot);
			if (c != null) {
				if (landing) b.stats.inc("double_cart");
				cart = c;
				phaseTicks = 0;
				cartShots = 0;
				b.stats.inc("hit_cart");
				return true;
			}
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
		// 2.0 pearl cart (cart guides): from far off, pearl in next to them - the cart follows at once on landing
		if (dist > 8 && dist < 18 && carts && hasBow && arrows && BotSettings.knows(self, s, "cart_pearl", 620, true) && pearlCooldown <= 0 && t.onGround() && self.onGround()
			&& self.hasLineOfSight(t) && BotSettings.tech(level.getRandom(), 0.04F + 0.08F * s.utility) && b.clean(self, s, "cart_pearl", 620, true)) {
			Vec3 near = t.position().add(self.position().subtract(t.position()).multiply(1, 0, 1).normalize().scale(3.2));
			if (b.pearl(level, self, s, near, dist)) {
				pearlCooldown = 120;
				b.stats.inc("cart_pearl");
				return true;
			}
			pearlCooldown = 10;
		}
		// 2.2: with carts left the kit's game is up close (rail, cart, flame arrow) - walk in rather than stand and
		// shoot from range; the bow from afar is for when they are far off or the carts are gone
		boolean closeIn = carts && dist < 13 && self.hasLineOfSight(t) && Math.abs(t.getY() - self.getY()) < 4;
		if (dist > 6 && dist < 28 && hasBow && arrows && self.hasLineOfSight(t) && !closeIn && !BowUse.resting(b, level, draw)) {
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

	/**
	 * A flame arrow arc that comes down on {@code to} after 12-35 ticks (a short lob, "slightly up"): {power, pitch,
	 * ticks}, or null. Arrow flight as in vanilla: drag 0.99, gravity 0.05.
	 */
	private static float[] highArc(Vec3 from, Vec3 to) {
		double dx = to.x - from.x, dz = to.z - from.z, d = Math.sqrt(dx * dx + dz * dz);
		float[] best = null;
		double bestScore = Double.MAX_VALUE;
		for (float power = 1.0F; power >= 0.149F; power -= 0.05F) {
			double speed = power * 3.0;
			for (int deg = 25; deg <= 89; deg++) {
				double rad = Math.toRadians(deg);
				double vh = Math.cos(rad) * speed, vy = Math.sin(rad) * speed, h = 0, y = from.y;
				for (int tick = 1; tick <= 80; tick++) {
					h += vh;
					y += vy;
					vh *= 0.99;
					vy = vy * 0.99 - 0.05;
					if (vy < 0 && y <= to.y) {
						double err = Math.abs(h - d);
						if (err < 0.5 && tick >= 10 && tick <= 45) {
							double score = Math.abs(tick - 18) + err * 10;
							if (score < bestScore) {
								bestScore = score;
								best = new float[]{power, -deg, tick};
							}
						}
						break;
					}
				}
			}
		}
		return best;
	}

	/** Lets go of the drawn bow with this power and pitch toward {@code to}. */
	private static boolean shootArc(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 to, float power, float pitch, int drawn) {
		self.stopUsingItem();
		var bow = self.getMainHandItem();
		if (!bow.is(Items.BOW)) return false;
		var arrow = BowUse.takeArrow(s, bow);
		if (arrow.isEmpty()) return false;
		power = Math.min(power, net.minecraft.world.item.BowItem.getPowerForTime(drawn));
		var a = net.minecraft.world.entity.projectile.ProjectileUtil.getMobArrow(self, arrow, power, bow);
		float yaw = Walker.yawTo(self.position(), to);
		final float speed = power * 3.0F, fp = pitch;
		net.minecraft.world.entity.projectile.Projectile.spawnProjectile(a, level, arrow, p -> p.shootFromRotation(self, fp, yaw, 0F, speed, 0.2F));
		level.playSound(null, self.getX(), self.getY(), self.getZ(), net.minecraft.sounds.SoundEvents.ARROW_SHOOT, net.minecraft.sounds.SoundSource.NEUTRAL, 1F, 1F);
		b.stats.inc("arrow");
		return true;
	}

	/** Soaks up water by the cart spot with a sponge placed next to it (not on the spot, not on us). */
	private boolean sponge(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, BlockPos spot) {
		BlockPos wet = null;
		for (BlockPos q : new BlockPos[]{spot, spot.north(), spot.south(), spot.east(), spot.west(), spot.below()}) {
			if (level.getFluidState(q).is(net.minecraft.tags.FluidTags.WATER)) {
				wet = q;
				break;
			}
		}
		if (wet == null) return false;
		for (BlockPos q : new BlockPos[]{wet.north(), wet.south(), wet.east(), wet.west(), wet.above(), wet}) {
			if (q.equals(spot) || q.equals(self.blockPosition()) || q.equals(self.blockPosition().above())) continue;
			if (!level.getBlockState(q).canBeReplaced() || self.getEyePosition().distanceTo(Vec3.atCenterOf(q)) > 4.5) continue;
			if (BotBrain.place(level, self, q, Blocks.SPONGE.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.SPONGE, 1);
				b.stats.inc("cart_sponge");
				b.actionCooldown = Math.max(2, s.actionDelay);
				return true;
			}
		}
		return false;
	}

	private static void wearFlint(BotSettings s) {
		for (var st : s.inventory) {
			if (st.is(Items.FLINT_AND_STEEL)) {
				if (st.getDamageValue() + 1 >= st.getMaxDamage()) st.shrink(1);
				else st.setDamageValue(st.getDamageValue() + 1);
				return;
			}
		}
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
		if (blockCartCooldown > 0) {
			blockCartCooldown--;
			return false;
		}
		for (MinecartTNT c : level.getEntitiesOfClass(MinecartTNT.class, self.getBoundingBox().inflate(7.0))) {
			if (c == cart) continue;
			// 2.3: one just set down next to us, one already lit, or one rolling our way (its path over the next
			// second passes within 2 blocks): a block between takes the blast
			double cd = c.distanceTo(self);
			boolean fresh = c.tickCount <= 30 && cd < 4.0;
			boolean lit = c.isPrimed() && cd < 6.0;
			Vec3 v = c.getDeltaMovement().multiply(1, 0, 1);
			boolean coming = false;
			if (v.lengthSqr() > 0.0025) {
				for (int k = 1; k <= 20 && !coming; k++) coming = c.position().add(v.scale(k)).distanceTo(self.position()) < 2.0;
			}
			if (!fresh && !lit && !coming) continue;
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
				blockCartCooldown = 20;
				return true;
			}
		}
		return false;
	}

	/** 2.3: an arrow from the eye to the cart's edge meets no block and doesn't go through the target first. */
	private static boolean clearShot(ServerLevel level, Mannequin self, LivingEntity t, MinecartTNT cart, Vec3 edge) {
		Vec3 eye = self.getEyePosition();
		var hit = level.clip(new net.minecraft.world.level.ClipContext(eye, edge,
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
		if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS && hit.getLocation().distanceTo(edge) > 0.4) return false;
		if (t != null && t.getBoundingBox().clip(eye, edge).isPresent()) {
			// through their body: fine only when they stand on the cart (the arrow hitting them low is above it)
			return false;
		}
		return true;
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
		//#if MC >= 26.2
		MinecartTNT c = EntityTypes.TNT_MINECART.create(level, EntitySpawnReason.TRIGGERED);
		//#else
		//$$ MinecartTNT c = EntityType.TNT_MINECART.create(level, EntitySpawnReason.TRIGGERED);
		//#endif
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
