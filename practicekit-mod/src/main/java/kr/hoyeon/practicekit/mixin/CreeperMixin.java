package kr.hoyeon.practicekit.mixin;

import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla creepers only hunt players (NearestAttackableTargetGoal&lt;Player&gt;), and a practice bot is a mannequin.
 * 1.7 added a second goal for bots at the same priority, but with two goals the one that started first keeps the
 * creeper: with a player anywhere in range it went for the player even when a bot stood right next to it, so
 * creepers still seemed blind to bots now and then. Since 1.9 the vanilla player goal is replaced by one goal that
 * takes the nearest of players and bots alike, with the same rules (line of sight, range, no creative or spectator
 * players). A creeper a bot spawned from its own egg never goes for that bot (the owner tag,
 * {@link PracticeBotHolder#CREEPER_OWNER_TAG}).
 */
@Mixin(Creeper.class)
public abstract class CreeperMixin extends Monster {
	protected CreeperMixin(EntityType<? extends Monster> type, Level level) {
		super(type, level);
	}

	@Inject(method = "registerGoals", at = @At("TAIL"))
	private void practicekit$targetBots(CallbackInfo ci) {
		this.targetSelector.removeAllGoals(g -> g instanceof NearestAttackableTargetGoal<?>);
		this.targetSelector.addGoal(1, new NearestAttackableTargetGoal<>(this, LivingEntity.class, true,
			(LivingEntity target, net.minecraft.server.level.ServerLevel level) -> target instanceof Player
				|| target instanceof PracticeBotHolder bot && bot.practicekit$isBot()
				//#if MC >= 26.1
				&& !this.entityTags().contains(PracticeBotHolder.CREEPER_OWNER_TAG + target.getStringUUID())));
				//#else
				//$$ && !this.getTags().contains(PracticeBotHolder.CREEPER_OWNER_TAG + target.getStringUUID())));
				//#endif
	}
}
