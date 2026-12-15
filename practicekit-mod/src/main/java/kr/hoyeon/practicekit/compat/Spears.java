package kr.hoyeon.practicekit.compat;

//#if MC < 1.21.11
//$$ import com.mojang.serialization.Codec;
//$$ import net.minecraft.network.codec.StreamCodec;
//#endif
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Spears (and with them Lunge, the piercing and kinetic weapon components and attack_range) came in Minecraft 1.21.11.
 * On older versions the build (tools/mcver/swaps.tsv) points the spear names at the stand-ins here, which no item
 * ever has: the spear items are null (ItemStack.is(null) is false), Lunge is an enchantment nobody has, and the
 * components are types no stack carries, so every spear branch of the bot is simply never taken there. The spear
 * kit itself is left out of the kit list on those versions (see {@link #AVAILABLE}).
 */
public final class Spears {
	private Spears() {
	}

	/** Whether this Minecraft version has spears. */
	public static final boolean AVAILABLE =
		//#if MC >= 1.21.11
		true;
		//#else
		//$$ false;
		//#endif

	public static final Item NETHERITE = null;
	public static final Item DIAMOND = null;
	public static final ResourceKey<Enchantment> LUNGE =
		ResourceKey.create(Registries.ENCHANTMENT, Identifier.fromNamespaceAndPath("practicekit", "no_lunge"));

	// component types no stack carries (only used before 1.21.11, where the build swaps them in)
	public static final DataComponentType<PiercingWeapon> PIERCING_WEAPON = none(new PiercingWeapon());
	public static final DataComponentType<KineticWeapon> KINETIC_WEAPON = none(new KineticWeapon());
	public static final DataComponentType<AttackRange> ATTACK_RANGE = none(AttackRange.DEFAULT);

	private static <T> DataComponentType<T> none(T value) {
		//#if MC < 1.21.11
		//$$ return DataComponentType.<T>builder().persistent(Codec.unit(value)).networkSynchronized(StreamCodec.unit(value)).build();
		//#else
		return null;
		//#endif
	}

	/** Stand-in for the spear's piercing component (never on a stack). */
	public static final class PiercingWeapon {
		public void attack(LivingEntity self, EquipmentSlot slot) {
		}
	}

	/** Stand-in for the spear's charge component (never on a stack). */
	public static final class KineticWeapon {
		public int computeDamageUseDuration() {
			return 0;
		}
	}

	/** Stand-in for attack_range: the plain 0-3 block melee reach. */
	public static final class AttackRange {
		public static final AttackRange DEFAULT = new AttackRange();

		public float effectiveMinRange(LivingEntity e) {
			return 0F;
		}

		public float effectiveMaxRange(LivingEntity e) {
			return 3F;
		}
	}
}
