package kr.hoyeon.practicekit.battlefield;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** A map the mod builds itself in an empty world: the square themed arenas (Arena) or the round PvP-server maps (Ring, 1.18). */
interface Layout {
	Vec3 spawn(int i);

	float spawnYaw(int i);

	void forceLoad(ServerLevel level, boolean on);

	/** Builds the map, or puts back what the last round changed. Returns how many blocks were set. */
	int build(ServerLevel level);

	/** Still on the map (not through the wall, not under the floor). */
	boolean inside(Entity e);
}
