package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Pearl, wind charge and cobweb techniques for every kit that carries those items (1.9). Collected from PvP
 * technique guides (Minecraft Wiki PvP tutorial terms, mace and UHC guides, crystal guides) and checked against
 * what the bot already did; these are the ones it lacked:
 * <ul>
 * <li>Wind charge knock-up: a wind charge at the enemy's feet throws them into the air while our hit recharges,
 * so the next hit lands on a falling target (and they can't strafe meanwhile).</li>
 * <li>Wind charge escape: low and being hit, a burst between us and the enemy throws us up and away to heal.</li>
 * <li>Wind charge / pearl landing: falling far with no smash to land, a wind burst under the feet (or a pearl
 * thrown straight down) cancels the fall damage, as it does for players.</li>
 * <li>Pearl out after a pop ("pop, pearl out, rebuff, reset"): right after a totem pops, pearl away to heal.</li>
 * <li>Pearl in / flank pearl: from 8 blocks (12 before), and at higher levels landing beside or behind the enemy
 * instead of in front of them.</li>
 * <li>Double-handing (crystal): about to die twice in a row, a second totem goes into the main hand.</li>
 * <li>Basic web: an enemy sprinting in gets a cobweb on the floor in front of them (UHC, SMP, cart, creeper).</li>
 * <li>Web bubbling: cobwebs between us and the enemy before eating or drinking.</li>
 * </ul>
 * Level gates and rates (0-400): everything is on by level 220; rates grow with the level's utility value.
 * 1.9 study: a cobweb on our own head against a diving mace/elytra attacker (mace guide: "cobwebs are the
 * number one counter"), from level 200.
 */
final class Mobility {
	private int windCooldown, webCooldown, dHandTicks, fallSaveTicks;
	private int hurtCount, hurtWindow, lastHurtTime;
	private int webEscapeCooldown;
	//#if MC >= 26.2
	//#else
	//$$ private double windImpulseY = Double.NaN;
	//#endif

	/** Runs before the kit tactic. Returns true when it used the tick. */
	boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (webCooldown > 0) webCooldown--;
		// hits taken in the last two seconds (being comboed)
		if (self.hurtTime > lastHurtTime) {
			hurtCount++;
			hurtWindow = 40;
		}
		lastHurtTime = self.hurtTime;
		if (hurtWindow > 0 && --hurtWindow == 0) hurtCount = 0;

		if (dHand(b, self, s, t, dist)) return true;
		if (pearlAfterPop(b, level, self, s, t, dist)) return true;
		if (windEscape(b, level, self, s, t, dist)) return true;
		if (windKnockup(b, level, self, s, t, dist)) return true;
		if (webCounter(b, level, self, s, t)) return true;
		if (basicWeb(b, level, self, s, t, dist)) return true;
		// 2.2: a creeper bot with the TNT cannon ready fires that from 6-16 blocks instead of pearling in
		if (dist >= 6 && dist <= 16 && b.tactic() instanceof CreeperTactic c && c.cannonReady(self, s)) return false;
		// 2.0: the cart kit pearls in its own way (to cart range, the cart right after) - CartTactic
		if ("tnt_cart".equals(s.style) && BotInventory.has(s.inventory, Items.TNT_MINECART)) return false;
		return pearlIn(b, level, self, s, t, dist);
	}

	private boolean busyInAir(BotBrain b) {
		return b.tactic().inAir();
	}

	// ------------------------------------------------------------------ falling

	/**
	 * Wind charge landing (BotBrain#landing decides when): a burst at the ground just below cancels the fall, as it
	 * does for players. Returns true when it threw one.
	 */
	boolean windLanding(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, int groundTop) {
		if (windCooldown > 0 || !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.EMERGENCY)) return false;
		selfBurst(level, self, s, new Vec3(self.getX(), Math.max(groundTop + 0.3, self.getY() - 0.4), self.getZ()), new Vec3(0, -1, 0));
		fallSaveTicks = 6;
		windCooldown = 10;
		b.stats.inc("wind_fall_save");
		return true;
	}

	/** A wind charge at our own feet (climbing after the enemy, 1.9): the burst throws us 6-7 blocks up. */
	boolean windJump(BotBrain b, ServerLevel level, Mannequin self, BotSettings s) {
		if (windCooldown > 0 || !self.onGround() || !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.CONVENIENCE)) return false;
		self.setJumping(true);
		selfBurst(level, self, s, self.position().add(0, 0.3, 0), new Vec3(0, -1, 0));
		fallSaveTicks = 40;
		windCooldown = 20;
		b.stats.inc("climb_wind");
		return true;
	}

	/** Every tick, in a fight or not: counters, and the fall reset after our own wind burst. */
	void tickAlways(Mannequin self) {
		if (windCooldown > 0) windCooldown--;
		//#if MC >= 26.2
		//#else
		//$$ if (self.onGround()) windImpulseY = Double.NaN;
		//#endif
		if (fallSaveTicks > 0) {
			fallSaveTicks--;
			if (self.getDeltaMovement().y > 0) {
				self.resetFallDistance();
				fallSaveTicks = 0;
			}
		}
	//#if MC >= 26.2
	//#else
	//$$ }

	//$$ double fallHeight(Mannequin self, double groundTop, double fallbackHeight) {
	//$$ 	return Double.isFinite(windImpulseY) ? windImpulseY - groundTop : self.fallDistance + fallbackHeight;
	//#endif
	}

	// ------------------------------------------------------------------ totems

	/** Crystal: very low with crystals or anchors going off, a second totem in the main hand for a few ticks. */
	private boolean dHand(BotBrain b, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!"crystal".equals(s.style) || !BotSettings.knows(self, s, "d_hand", 540, false)) return false;
		if (dHandTicks > 0) {
			dHandTicks--;
			if (self.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return true;
		}
		float hp = self.getHealth() + self.getAbsorptionAmount();
		boolean pressure = dist < 6 && b.popTicks() < 60; // a pop just now, and they're still on us
		if (hp > 6F || !pressure || BotInventory.count(s.inventory, st -> st.is(Items.TOTEM_OF_UNDYING)) < 1) return false;
		if (!self.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return false; // the offhand one comes first
		if (BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.TOTEM_OF_UNDYING))) {
			dHandTicks = 12;
			b.stats.inc("d_hand");
			return true;
		}
		return false;
	}

	/** "Pop, pearl out, rebuff, reset": right after a totem pops with the enemy close, pearl away to heal. */
	private boolean pearlAfterPop(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!BotSettings.knows(self, s, "pearl_after_pop", 340, true) || b.popTicks() > 4 || dist > 6 || !s.usePearls) return false;
		if (!BotSettings.tech(level.getRandom(), 0.3F + 0.6F * s.utility)) return false;
		if (b.pearlAway(level, self, s, t)) {
			b.stats.inc("pearl_after_pop");
			return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ wind charges

	/** Low or being comboed: a burst between us and the enemy throws us up and away. */
	private boolean windEscape(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!BotSettings.knows(self, s, "wind_escape", 380, true) || windCooldown > 0 || dist > 4 || !self.onGround() || !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.NEEDED)) return false;
		boolean low = self.getHealth() <= self.getMaxHealth() * 0.4F;
		boolean comboed = hurtCount >= 3 && self.getHealth() <= self.getMaxHealth() * 0.6F;
		if (!low && !comboed) return false;
		if (!BotSettings.tech(level.getRandom(), 0.2F + 0.6F * s.utility)) {
			windCooldown = 20;
			return false;
		}
		Vec3 toward = t.position().subtract(self.position());
		toward = new Vec3(toward.x, 0, toward.z).normalize();
		// the burst goes off just in front of our feet, toward the enemy: it pushes us back and up
		selfBurst(level, self, s, self.position().add(toward.scale(0.7)).add(0, 0.6, 0), new Vec3(0, -1, 0));
		fallSaveTicks = 30;
		windCooldown = 80;
		hurtCount = 0;
		b.stats.inc("wind_escape");
		return true;
	}

	/**
	 * Getting out of a fight to heal (BotBrain#disengage): a burst at our feet on the enemy's side throws us up and
	 * away. Same move as the wind escape, but asked for, not triggered by being comboed.
	 */
	boolean escapeBurst(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		if (!BotSettings.knows(self, s, "escape_burst", 380, true) || windCooldown > 0 || !self.onGround() || !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.NEEDED)) return false;
		Vec3 toward = t.position().subtract(self.position());
		toward = new Vec3(toward.x, 0, toward.z).normalize();
		selfBurst(level, self, s, self.position().add(toward.scale(0.7)).add(0, 0.6, 0), new Vec3(0, -1, 0));
		fallSaveTicks = 30;
		windCooldown = 80;
		b.stats.inc("wind_escape");
		return true;
	}

	/** Our hit is recharging and they stand close: a wind charge at their feet throws them up. */
	private boolean windKnockup(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!BotSettings.knows(self, s, "wind_knockup", 340, true) || windCooldown > 0 || dist < 2.0 || dist > 4.5 || !t.onGround() || busyInAir(b)) return false;
		if (!Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.COMBAT)) return false;
		int cooldown = BotBrain.cooldownTicks(self);
		if (b.ticksSinceAttack >= cooldown * 0.6F || !self.hasLineOfSight(t)) return false;
		if (!BotSettings.tech(level.getRandom(), 0.04F + 0.1F * s.utility)) return false;
		burst(level, self, s, t.position().add(0, 0.5, 0), new Vec3(0, -1, 0));
		windCooldown = 70 + level.getRandom().nextInt(40);
		b.stats.inc("wind_knockup");
		return true;
	}

	/** A thrown wind charge that bursts at `at` (spawned right above it, flying in `dir`). */
	/**
	 * A burst that throws the bot itself. A player caught by a wind charge only takes fall damage for the height
	 * fallen below where the burst caught it (ServerPlayer#onExplosionHit); a mannequin doesn't get that from the
	 * game, so it is set here the same way.
	 */
	//#if MC >= 26.2
	private static void selfBurst(ServerLevel level, Mannequin self, BotSettings s, Vec3 at, Vec3 dir) {
	//#else
	//$$ private void selfBurst(ServerLevel level, Mannequin self, BotSettings s, Vec3 at, Vec3 dir) {
	//#endif
		if (!BotInventory.has(s.inventory, Items.WIND_CHARGE)) return;
		burst(level, self, s, at, dir);
		//#if MC >= 26.2
		self.setIgnoreFallDamageFromCurrentImpulse(true, self.position());
		//#else
		//$$ windImpulseY = self.getY();
		//#endif
	}

	static void burst(ServerLevel level, Mannequin self, BotSettings s, Vec3 at, Vec3 dir) {
		if (BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) != 1) return;
		WindCharge w = new WindCharge(level, at.x, at.y, at.z, dir.scale(0.6));
		w.setOwner(self);
		level.addFreshEntity(w);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.WIND_CHARGE_THROW, SoundSource.NEUTRAL, 0.5F, 0.6F);
	}

	// ------------------------------------------------------------------ cobwebs

	/** The enemy sprints in on the ground: a cobweb on the floor in front of them sets up a crit trade we win. */
	private boolean basicWeb(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!BotSettings.knows(self, s, "basic_web", 420, true) || webCooldown > 0 || dist < 2.2 || dist > 4.5 || !t.onGround() || !t.isSprinting()) return false;
		if (!Supplies.spare(self, s, Items.COBWEB, Supplies.Use.COMBAT)) return false;
		Vec3 v = t.getDeltaMovement();
		Vec3 toUs = self.position().subtract(t.position());
		if (v.x * toUs.x + v.z * toUs.z <= 0) return false; // not coming at us
		if (!BotSettings.tech(level.getRandom(), 0.05F + 0.15F * s.utility)) return false;
		Vec3 dir = new Vec3(toUs.x, 0, toUs.z).normalize();
		BlockPos spot = BlockPos.containing(t.position().add(dir.scale(1.0)));
		if (spot.closerThan(self.blockPosition(), 1.2) || !Nav.solid(level, spot.below())) return false;
		if (BotBrain.place(level, self, spot, Blocks.COBWEB.defaultBlockState())) {
			BotInventory.remove(s.inventory, Items.COBWEB, 1);
			webCooldown = 160;
			b.stats.inc("basic_web");
			return true;
		}
		return false;
	}

	/**
	 * 1.18 out of a cobweb (UHC/SMP guides), with the enemy close: water on the web (it washes away) and the water
	 * back in the bucket; no water: a pearl away; no pearl: a chorus fruit.
	 */
	/** In a cobweb (feet or head)? */
	static boolean inWeb(ServerLevel level, Mannequin self) {
		BlockPos feet = self.blockPosition();
		return level.getBlockState(feet).is(Blocks.COBWEB) || level.getBlockState(feet.above()).is(Blocks.COBWEB);
	}

	/**
	 * Out of a cobweb (UHC/SMP guides), with an enemy about - checked before almost anything else (2.2: before
	 * healing too; a webbed bot takes the hits). In this order (2.2):
	 * <ol>
	 * <li>water on the web (it washes away) and the water back in the bucket;</li>
	 * <li>a chorus fruit (a random hop up to 8 blocks away);</li>
	 * <li>an ender pearl away from them - spared only when the pearls are running out (Supplies NEEDED).</li>
	 * </ol>
	 */
	boolean webEscape(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (webEscapeCooldown > 0) webEscapeCooldown--;
		if (!BotSettings.knows(self, s, "web_escape", 300, true) || t == null || dist > 12 || webEscapeCooldown > 0) return false;
		BlockPos feet = self.blockPosition();
		BlockPos web = level.getBlockState(feet).is(Blocks.COBWEB) ? feet : level.getBlockState(feet.above()).is(Blocks.COBWEB) ? feet.above() : null;
		if (web == null) return false;
		// 1. water
		if (BotInventory.has(s.inventory, Items.WATER_BUCKET) && BotInventory.remove(s.inventory, Items.WATER_BUCKET, 1) == 1) {
			BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
			level.setBlockAndUpdate(web, Blocks.WATER.defaultBlockState());
			// a web at the head as well as the feet: the water flows down through both
			BlockPos other = web.equals(feet) ? feet.above() : feet;
			if (level.getBlockState(other).is(Blocks.COBWEB)) level.destroyBlock(other, true);
			level.playSound(null, web, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1F, 1F);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			b.liquids.later(level, web, false, 4, "web_water"); // (2.3: a moment to wash the web away, then back into the bucket)
			webEscapeCooldown = 10;
			b.stats.inc("web_water");
			return true;
		}
		// 2. chorus fruit: the fruit's own teleport, a random spot up to 8 blocks away
		if (BotInventory.has(s.inventory, Items.CHORUS_FRUIT)) {
			for (int i = 0; i < 16; i++) {
				double x = self.getX() + (self.getRandom().nextDouble() - 0.5) * 16;
				double y = Compat.clamp(self.getY() + (self.getRandom().nextInt(16) - 8), level.getMinY(), level.getMaxY());
				double z = self.getZ() + (self.getRandom().nextDouble() - 0.5) * 16;
				Vec3 from = self.position();
				if (Compat.randomTeleport(self, x, y, z)) {
					b.ins.teleported("chorus_fruit"); // 2.8.9 measurement only
					BotInventory.remove(s.inventory, Items.CHORUS_FRUIT, 1);
					level.playSound(null, from.x, from.y, from.z, SoundEvents.CHORUS_FRUIT_TELEPORT, SoundSource.PLAYERS, 1F, 1F);
					webEscapeCooldown = 10;
					b.stats.inc("web_chorus");
					return true;
				}
			}
		}
		// 3. ender pearl (in the web it doesn't need to stand on the ground)
		boolean knowsPearl = BotSettings.knows(self, s, "web_pearl", 360, true);
		if (knowsPearl && b.pearlAway(level, self, s, t)) {
			webEscapeCooldown = 10;
			b.stats.inc("web_pearl");
			return true;
		}
		webEscapeCooldown = 5;
		return false;
	}


	/**
	 * An enemy diving down at us from high up (mace smash, elytra dive, pearl catch): a cobweb in the block above
	 * our head. They land in it, can't swing and sit in the web; we step out of it ourselves.
	 */
	private boolean webCounter(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		if (!BotSettings.knows(self, s, "web_counter", 500, false) || webCooldown > 0 || !BotInventory.has(s.inventory, Items.COBWEB) || !self.onGround()) return false;
		double dy = t.getY() - self.getY();
		if (dy < 3.5 || dy > 14 || t.getKnownMovement().y > -0.35 || horiz(self, t) > 2.5) return false;
		if (!BotSettings.tech(level.getRandom(), 0.3F + 0.6F * s.utility)) {
			webCooldown = 20;
			return false;
		}
		BlockPos head = self.blockPosition().above(2);
		if (!level.getBlockState(head).isAir() || !BotBrain.place(level, self, head, Blocks.COBWEB.defaultBlockState())) return false;
		BotInventory.remove(s.inventory, Items.COBWEB, 1);
		webCooldown = 80;
		b.stats.inc("web_counter");
		return true;
	}

	/** Before eating or drinking with the enemy close: cobwebs between us (web bubbling). */
	boolean bubble(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		if (!BotSettings.knows(self, s, "web_bubble", 420, true) || t == null || self.distanceTo(t) > 4.5 || !BotInventory.has(s.inventory, Items.COBWEB)) return false;
		Vec3 toward = t.position().subtract(self.position());
		toward = new Vec3(toward.x, 0, toward.z).normalize();
		Vec3 side = new Vec3(-toward.z, 0, toward.x);
		boolean placed = false;
		for (Vec3 off : new Vec3[]{toward, toward.add(side.scale(0.8)), toward.add(side.scale(-0.8))}) {
			if (!BotInventory.has(s.inventory, Items.COBWEB)) break;
			BlockPos spot = BlockPos.containing(self.position().add(off.scale(1.2)));
			if (spot.equals(self.blockPosition()) || !Nav.solid(level, spot.below())) continue;
			if (BotBrain.place(level, self, spot, Blocks.COBWEB.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.COBWEB, 1);
				placed = true;
			}
		}
		if (placed) b.stats.inc("web_bubble");
		return placed;
	}

	// ------------------------------------------------------------------ pearls

	/** Pearl in from 8 blocks (12 before 1.9); from level 160 often beside or behind them rather than in front. */
	private boolean pearlIn(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		double min = BotSettings.knows(self, s, "pearl_flank", 420, true) ? 8 : 12;
		if (dist <= min || dist > 45 || !s.usePearls || !t.onGround()) return false;
		// 2.3 spear mace: inside 14 blocks a wind charge and an air spear dash get there (MaceTactic), no pearl
		if ("spear_mace".equals(s.style) && dist < 14 && MaceTactic.canAirDash(self, s) && BotInventory.has(s.inventory, Items.WIND_CHARGE)) return false;
		Vec3 to = t.position();
		if (BotSettings.knows(self, s, "pearl_flank", 420, true) && level.getRandom().nextFloat() < 0.5F) {
			// beside or behind: they have to turn round before they can hit
			Vec3 look = t.getLookAngle();
			Vec3 back = new Vec3(-look.x, 0, -look.z).normalize();
			Vec3 side = new Vec3(-back.z, 0, back.x).scale(level.getRandom().nextBoolean() ? 1 : -1);
			Vec3 flank = to.add(back.scale(2.2)).add(side.scale(1.5));
			BlockPos p = BlockPos.containing(flank);
			if (Nav.solid(level, p.below()) && !Nav.solid(level, p) && !Nav.solid(level, p.above())) {
				if (b.pearl(level, self, s, flank, dist, Supplies.Use.CONVENIENCE)) {
					b.stats.inc("pearl_flank");
					return true;
				}
			}
		}
		return b.pearl(level, self, s, to, dist);
	}

	private static double horiz(Mannequin self, LivingEntity t) {
		double dx = t.getX() - self.getX(), dz = t.getZ() - self.getZ();
		return Math.sqrt(dx * dx + dz * dz);
	}
}
