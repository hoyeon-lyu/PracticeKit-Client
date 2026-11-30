package kr.hoyeon.practicekit.mixin;

import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** How many orbs a merged experience orb stands for (1.10: practice bots mend with bottle XP like players). */
@Mixin(ExperienceOrb.class)
public interface ExperienceOrbAccessor {
	@Accessor("count")
	int practicekit$getCount();

	@Accessor("count")
	void practicekit$setCount(int count);
}
