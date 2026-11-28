package kr.hoyeon.practicekit.bot;

import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;

/**
 * Per-bot fighting logic. Runs on the server once per tick from Mannequin#serverAiStep, then vanilla
 * LivingEntity#aiStep turns xxa/zza/jumping into real movement with normal physics and knockback.
 * Attacks copy the player melee rules: weapon damage, enchantments, 1.5x crits while falling,
 * sprint knockback, attack cooldown from the weapon's attack speed.
 */
public final class BotBrain {
	private Player target;
	private int reactionLeft;
	private int ticksSinceAttack = 100;
	private int strafeTimer;
	private float strafeDir = 1F;
	private boolean eating;
	private ItemStack weaponWhileEating = ItemStack.EMPTY;
	private boolean sprintResetPending;

	public void tick(Mannequin self, BotSettings s) {
		if (!(self.level() instanceof ServerLevel level)) return;
		ticksSinceAttack++;
		self.xxa = 0F;
		self.zza = 0F;
		self.setJumping(false);
		if (!s.enabled || !self.isAlive()) {
			stopShield(self);
			self.setSprinting(false);
			return;
		}

		RandomSource random = self.getRandom();
		if (eating) {
			tickEating(self, s);
		}

		// keep / pick a target
		if (target == null || !validTarget(self, target, s)) {
			Player found = findTarget(level, self, s);
			if (found != target) reactionLeft = s.reactionTicks;
			target = found;
		}
		if (target == null) {
			stopShield(self);
			self.setSprinting(false);
			self.setSpeed(0.1F);
			return;
		}

		// look at the target, limited by turn speed
		Vec3 eye = self.getEyePosition();
		Vec3 aim = target.getEyePosition().subtract(0, 0.25, 0);
		double dx = aim.x - eye.x, dy = aim.y - eye.y, dz = aim.z - eye.z;
		double horiz = Math.sqrt(dx * dx + dz * dz);
		float wantYaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90F;
		float wantPitch = (float) (-(Mth.atan2(dy, horiz) * Mth.RAD_TO_DEG));
		float yaw = Mth.approachDegrees(self.getYRot(), wantYaw, s.turnSpeed);
		float pitch = Mth.approachDegrees(self.getXRot(), wantPitch, s.turnSpeed);
		self.setYRot(yaw);
		self.setXRot(pitch);
		self.setYHeadRot(yaw);
		self.setYBodyRot(Mth.approachDegrees(self.yBodyRot, yaw, 30F));

		if (reactionLeft > 0) {
			reactionLeft--;
			return;
		}

		double dist = self.distanceTo(target);
		float yawError = Math.abs(Mth.wrapDegrees(wantYaw - yaw));
		ItemStack weapon = self.getMainHandItem();
		int cooldown = attackCooldownTicks(weapon);
		boolean ready = ticksSinceAttack >= cooldown;

		if (eating) {
			// back off while eating
			self.zza = -0.6F;
			self.xxa = strafeDir * 0.6F;
			self.setSprinting(false);
			self.setSpeed(0.1F);
			return;
		}

		// eat when low
		if (s.eatBelow > 0 && s.goldenApples > 0 && self.getHealth() <= s.eatBelow && !self.isUsingItem()) {
			startEating(self);
			return;
		}

		// movement
		boolean wantSprint = s.sprint && dist > 2.0 && !sprintResetPending;
		if (dist > s.reach - 0.3) {
			self.zza = 1F;
		} else if (dist < 1.6) {
			self.zza = -0.5F;
		} else {
			self.zza = 0.35F;
		}
		if (s.strafe && dist < s.reach + 2.5) {
			if (--strafeTimer <= 0) {
				strafeDir = random.nextBoolean() ? 1F : -1F;
				strafeTimer = 15 + random.nextInt(25);
			}
			self.xxa = strafeDir * 0.8F;
		}
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		if (s.jumpCrits && dist < s.reach + 0.8 && self.onGround() && cooldown - ticksSinceAttack <= 6 && cooldown - ticksSinceAttack >= 4) {
			self.setJumping(true);
			wantSprint = false; // sprinting cancels crits
		}
		self.setSprinting(wantSprint);
		self.setSpeed(wantSprint ? 0.13F : 0.1F);
		sprintResetPending = false;

		// shield between swings
		boolean hasShield = self.getOffhandItem().is(Items.SHIELD);
		if (s.useShield && hasShield && dist < 4.5 && !ready && cooldown - ticksSinceAttack > 3) {
			if (!self.isUsingItem()) self.startUsingItem(InteractionHand.OFF_HAND);
		} else {
			stopShield(self);
		}

		// attack
		if (ready && dist <= s.reach && yawError < 30F && self.hasLineOfSight(target)) {
			boolean critWindow = !s.jumpCrits || !self.onGround() || dist > s.reach - 0.2 || ticksSinceAttack > cooldown + 6;
			boolean falling = self.fallDistance > 0 && !self.onGround();
			if (critWindow || falling) {
				stopShield(self);
				self.swing(InteractionHand.MAIN_HAND);
				ticksSinceAttack = 0;
				if (random.nextFloat() < s.hitChance) {
					attack(level, self, target, weapon, falling);
				}
				if (s.wTap && self.isSprinting()) sprintResetPending = true;
			}
		}
	}

	private static boolean validTarget(Mannequin self, Player p, BotSettings s) {
		return p.isAlive() && !p.isSpectator() && p.level() == self.level()
			&& (s.targetCreative || !p.isCreative())
			&& self.distanceTo(p) <= s.followRange;
	}

	private static Player findTarget(ServerLevel level, Mannequin self, BotSettings s) {
		Player best = null;
		double bestD = Double.MAX_VALUE;
		for (Player p : level.players()) {
			if (!validTarget(self, p, s)) continue;
			double d = self.distanceToSqr(p);
			if (d < bestD) {
				bestD = d;
				best = p;
			}
		}
		return best;
	}

	/** Same formula the player uses: 20 / attack speed, where speed = 4 + weapon modifier. */
	static int attackCooldownTicks(ItemStack weapon) {
		double speed = Attributes.ATTACK_SPEED.value().getDefaultValue();
		double[] add = {0};
		weapon.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
			if (attr.value() == Attributes.ATTACK_SPEED.value() && mod.operation() == AttributeModifier.Operation.ADD_VALUE) add[0] += mod.amount();
		});
		speed = Math.max(0.1, speed + add[0]);
		return Math.max(1, (int) Math.round(20.0 / speed));
	}

	static float weaponDamage(ItemStack weapon) {
		double[] dmg = {1.0};
		weapon.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
			if (attr.value() == Attributes.ATTACK_DAMAGE.value() && mod.operation() == AttributeModifier.Operation.ADD_VALUE) dmg[0] += mod.amount();
		});
		return (float) dmg[0];
	}

	private void attack(ServerLevel level, Mannequin self, Player target, ItemStack weapon, boolean crit) {
		DamageSource source = weapon.isEmpty() ? self.damageSources().mobAttack(self) : weapon.getDamageSource(self);
		float base = weaponDamage(weapon);
		if (self.hasEffect(MobEffects.STRENGTH)) base += 3F * (self.getEffect(MobEffects.STRENGTH).getAmplifier() + 1);
		if (self.hasEffect(MobEffects.WEAKNESS)) base -= 4F * (self.getEffect(MobEffects.WEAKNESS).getAmplifier() + 1);
		base = Math.max(0F, base);
		float magic = EnchantmentHelper.modifyDamage(level, weapon, target, source, base) - base;
		if (crit) base *= 1.5F;
		boolean sprintHit = self.isSprinting();
		Vec3 before = target.getDeltaMovement();
		boolean hurt = target.hurtServer(level, source, base + magic);
		if (!hurt) return;
		if (sprintHit) {
			float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
			target.knockback(0.5, Mth.sin(yawRad), -Mth.cos(yawRad), source, base + magic);
			self.setDeltaMovement(self.getDeltaMovement().multiply(0.6, 1.0, 0.6));
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.PLAYER_ATTACK_KNOCKBACK, self.getSoundSource(), 1F, 1F);
		}
		if (crit) {
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.PLAYER_ATTACK_CRIT, self.getSoundSource(), 1F, 1F);
			level.getChunkSource().sendToTrackingPlayersAndSelf(target, new ClientboundAnimatePacket(target, ClientboundAnimatePacket.CRITICAL_HIT));
		} else if (!sprintHit) {
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.PLAYER_ATTACK_STRONG, self.getSoundSource(), 1F, 1F);
		}
		if (magic > 0) {
			level.getChunkSource().sendToTrackingPlayersAndSelf(target, new ClientboundAnimatePacket(target, ClientboundAnimatePacket.MAGIC_CRITICAL_HIT));
		}
		EnchantmentHelper.doPostAttackEffectsWithItemSource(level, target, source, weapon);
		self.setLastHurtMob(target);
	}

	private void startEating(Mannequin self) {
		stopShield(self);
		weaponWhileEating = self.getMainHandItem().copy();
		self.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.GOLDEN_APPLE));
		self.startUsingItem(InteractionHand.MAIN_HAND);
		eating = true;
	}

	private void tickEating(Mannequin self, BotSettings s) {
		if (self.isUsingItem()) return;
		// finished (stack used up) or interrupted
		if (self.getMainHandItem().isEmpty() || !self.getMainHandItem().is(Items.GOLDEN_APPLE)) {
			s.goldenApples = Math.max(0, s.goldenApples - 1);
		}
		self.setItemSlot(EquipmentSlot.MAINHAND, weaponWhileEating);
		weaponWhileEating = ItemStack.EMPTY;
		eating = false;
	}

	private static void stopShield(Mannequin self) {
		if (self.isUsingItem() && self.getUsedItemHand() == InteractionHand.OFF_HAND) self.stopUsingItem();
	}

	/** Restore the weapon if the bot is saved mid-meal. */
	public ItemStack pendingWeapon() {
		return eating ? weaponWhileEating : ItemStack.EMPTY;
	}
}
