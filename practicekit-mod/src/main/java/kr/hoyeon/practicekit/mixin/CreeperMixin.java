package kr.hoyeon.practicekit.mixin;

import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla creepers only hunt players (NearestAttackableTargetGoal&lt;Player&gt;), and a practice bot is a mannequin,
 * so creepers walked past bots. This adds a second target goal at the same priority for practice bots (the vanilla
 * player goal is left alone): a creeper goes for a bot like for a player, swells next to it and blows up.
 * A creeper a bot spawned from its own egg never goes for that bot (the owner tag, {@link PracticeBotHolder#CREEPER_OWNER_TAG}).
 */
@Mixin(Creeper.class)
public abstract class CreeperMixin extends Monster {
	protected CreeperMixin(EntityType<? extends Monster> type, Level level) {
		super(type, level);
	}

	@Inject(method = "registerGoals", at = @At("TAIL"))
	private void practicekit$targetBots(CallbackInfo ci) {
		this.targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, Mannequin.class, true,
			(LivingEntity target, net.minecraft.server.level.ServerLevel level) -> target instanceof PracticeBotHolder bot
				&& bot.practicekit$isBot() && !this.entityTags().contains(PracticeBotHolder.CREEPER_OWNER_TAG + target.getStringUUID())));
	}
}
