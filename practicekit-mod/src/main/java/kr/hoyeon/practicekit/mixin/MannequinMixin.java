package kr.hoyeon.practicekit.mixin;

import kr.hoyeon.practicekit.bot.BotBrain;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Turns any mannequin that carries a "PracticeBot" compound into a fighting bot.
 * Because the data rides on the vanilla mannequin's own save data, /data get|merge|modify work on it,
 * and /summon minecraft:mannequin ~ ~ ~ {PracticeBot:{Level:7,Kit:"sword"}} also creates a bot (with an empty kit).
 */
@Mixin(Mannequin.class)
public abstract class MannequinMixin extends Avatar implements PracticeBotHolder {
	@Unique
	private BotSettings practicekit$settings;
	@Unique
	private final BotBrain practicekit$brain = new BotBrain();

	protected MannequinMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	@Shadow
	private void setHideDescription(boolean hideDescription) {
	}

	@Override
	public BotSettings practicekit$getSettings() {
		return practicekit$settings;
	}

	@Override
	public BotBrain practicekit$getBrain() {
		return practicekit$brain;
	}

	@Override
	public void practicekit$setGliding(boolean on) {
		this.setSharedFlag(7, on);
	}

	@Override
	public void practicekit$setSettings(BotSettings settings) {
		practicekit$settings = settings;
		if (settings != null) setHideDescription(true);
	}

	@Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
	private void practicekit$save(ValueOutput output, CallbackInfo ci) {
		if (practicekit$settings != null) practicekit$settings.write(output);
	}

	@Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
	private void practicekit$load(ValueInput input, CallbackInfo ci) {
		BotSettings read = BotSettings.read(input);
		if (read != null) {
			practicekit$settings = read;
			setHideDescription(true);
		} else {
			practicekit$settings = null;
		}
	}

	/**
	 * 1.10: a practice bot's armor wears like a player's (vanilla only does this for players): the damage of every hit
	 * is spread over the four pieces, and a helmet takes falling blocks. Public, as in 26.3 (26.2 has it protected).
	 */
	@Override
	public void hurtArmor(net.minecraft.world.damagesource.DamageSource source, float damage) {
		if (practicekit$settings != null) {
			this.doHurtEquipment(source, damage, net.minecraft.world.entity.EquipmentSlot.FEET, net.minecraft.world.entity.EquipmentSlot.LEGS,
				net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.HEAD);
		} else {
			super.hurtArmor(source, damage);
		}
	}

	@Override
	public void hurtHelmet(net.minecraft.world.damagesource.DamageSource source, float damage) {
		if (practicekit$settings != null) this.doHurtEquipment(source, damage, net.minecraft.world.entity.EquipmentSlot.HEAD);
		else super.hurtHelmet(source, damage);
	}

	/** 2.8.0: the bot's learning layers end their options when it dies (it never ticks dead: isImmobile). */
	@Override
	public void die(net.minecraft.world.damagesource.DamageSource source) {
		if (practicekit$settings != null && !this.isRemoved() && !this.dead) {
			practicekit$brain.onDeath((Mannequin) (Object) this, practicekit$settings);
		}
		super.die(source);
	}

	/** LivingEntity#serverAiStep is empty; mannequins never override it, so this adds the bot brain. */
	@Override
	protected void serverAiStep() {
		super.serverAiStep();
		if (practicekit$settings != null) {
			try {
				practicekit$brain.tick((Mannequin) (Object) this, practicekit$settings);
			} catch (RuntimeException e) {
				// a bug in the bot must not take the world down with it: this bot stops (Enabled:0b), the rest go on
				if (practicekit$settings.enabled) {
					practicekit$settings.enabled = false;
					kr.hoyeon.practicekit.PracticeKit.LOGGER.error("Practice bot {} stopped after an error "
						+ "(/data merge entity {} {PracticeBot:{Enabled:1b}} restarts it)", this.getStringUUID(), this.getStringUUID(), e);
				}
			}
			// walking speed like a player's: base 0.1, sprint and speed effects through the attribute
			this.setSpeed((float) this.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED));
		}
	}
}
