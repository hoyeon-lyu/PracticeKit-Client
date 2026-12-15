package kr.hoyeon.practicekit.item;

//#if MC >= 26.1
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
//#else
//$$ import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
//#endif
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
//#if MC >= 26.1
import net.minecraft.world.item.CreativeModeTabs;
//#else
//#endif
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public final class ModItems {
	public static final ResourceKey<Item> PLAYER_TRACKER_KEY =
		ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("practicekit", "player_tracker"));
	public static final Item PLAYER_TRACKER = Registry.register(BuiltInRegistries.ITEM, PLAYER_TRACKER_KEY,
		new PlayerTrackerItem(new Item.Properties().setId(PLAYER_TRACKER_KEY).stacksTo(1)));

	public static final ResourceKey<Item> GOLDEN_HEAD_KEY =
		ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("practicekit", "golden_head"));
	public static final Item GOLDEN_HEAD = Registry.register(BuiltInRegistries.ITEM, GOLDEN_HEAD_KEY,
		new GoldenHeadItem(new Item.Properties().setId(GOLDEN_HEAD_KEY).stacksTo(64).rarity(net.minecraft.world.item.Rarity.RARE)
			.component(net.minecraft.core.component.DataComponents.PROFILE, goldenHeadProfile())));

	/**
	 * The golden head is drawn by the vanilla player-head renderer (items/golden_head.json) with this profile: no
	 * player, only a skin patch pointing at the mod's own texture (assets/practicekit/textures/entity/golden_head.png),
	 * so it looks the same offline.
	 */
	private static net.minecraft.world.item.component.ResolvableProfile goldenHeadProfile() {
		return net.minecraft.world.item.component.ResolvableProfile.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE,
			com.google.gson.JsonParser.parseString("{\"texture\":\"practicekit:entity/golden_head\"}")).getOrThrow();
	}

	private ModItems() {
	}

	public static void init() {
	//#if MC >= 26.1
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
			.register(out -> out.insertAfter(Items.RECOVERY_COMPASS, PLAYER_TRACKER));
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FOOD_AND_DRINKS)
			.register(out -> out.insertAfter(Items.ENCHANTED_GOLDEN_APPLE, GOLDEN_HEAD));
	//#else
	//$$ 	ItemGroupEvents.modifyEntriesEvent(tab("tools_and_utilities"))
	//$$ 		.register(entries -> entries.addAfter(Items.RECOVERY_COMPASS, PLAYER_TRACKER));
	//$$ 	ItemGroupEvents.modifyEntriesEvent(tab("food_and_drinks"))
	//$$ 		.register(entries -> entries.addAfter(Items.ENCHANTED_GOLDEN_APPLE, GOLDEN_HEAD));
	//$$ }

	//$$ private static ResourceKey<net.minecraft.world.item.CreativeModeTab> tab(String path) {
	//$$ 	return ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.fromNamespaceAndPath("minecraft", path));
	//#endif
	}
}
