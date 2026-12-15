# PracticeKit wall test arena

Standalone Minecraft Java 26.3 datapack that builds a wall recovery test arena
around the floored position of the player running the function. Install and run
it only in a **disposable world**: construction clears and replaces a defined
100×100 footprint.

## Install and run

Copy this datapack directory into the `datapacks` folder of a disposable test
world. Stand at the desired arena center, with your feet at the intended floor
level. Coordinates are relative to the floored player position; the function's
`~` offsets resolve to the corresponding block coordinates.

Reload the world, then run this once as and at the player:

```mcfunction
/execute as @s at @s run function practicekit_walltest:build
```

The function path is `data/practicekit_walltest/function/build.mcfunction`
(`function` is singular for 26.3). The pack metadata uses min/max format 121.

## Footprint and layout

The exact horizontal footprint is 100×100: x offsets [-50,+49] and z offsets
[-50,+49], relative to the floored player position. The flat floor is at y
offset -1. The build volume above the floor is y offsets [0,+12]. Outer
perimeter walls occupy y offsets [0,+6] and are seven blocks high.

The central EvalRunner core is 49×49: x and z offsets [-24,+24]. A distinct
gold floor border marks the four edges of this core. The surrounding apron is
not uniform in width because the footprint uses inclusive offset bounds:
26 blocks on each negative side ([-50,-25]) and 25 blocks on each positive
side ([+25,+49]). The outer apron, boundary walls, and any stands or other
structures built there are static surroundings outside EvalRunner's reset
bounds.

Inside the core:

- Red and blue spawn marks are symmetric at x=-3 and x=+3, z=0. A yellow
  centerline marks x=0.
- Supported lime and light-blue recovery pads are at x=-2 and x=+2 across z
  offsets [-3,+3], with open headroom. They sit clear of the spawn marks.
- Paired stone-brick collision panels occupy x=-1 and x=+1, z offsets [-1,+1],
  and y offsets [0,+2].
- Mirrored L walls, side corridors, capped dead ends, and straight collision
  walls provide recovery surfaces while leaving broad open central PvP space.

All panels, spawns, recovery pads, corridors, L walls, and test traps are kept
inside the central 49×49 core. The function uses full solid blocks and creates
no entities, block entities, fluids, slabs, or fences.

## Exact overwrite and EvalRunner reset bounds

The function clears exactly x offsets [-50,+49], z offsets [-50,+49], and y
offsets [0,+12]. The clear uses vertical slabs y=[0,2], [3,5], [6,8], [9,11],
and [12,12]; each fill covers at most 30,000 blocks, below Minecraft's 32,768
fill limit. It then places the floor at y=-1 over the same x/z footprint and
rebuilds the arena. No commands modify blocks outside x/z [-50,+49] and y
[-1,+12]. The only writes at y=-1 are floor and floor markings.

EvalRunner capture, restore, and recovery bounds cover only the central core:
x and z offsets [-24,+24]. Outer apron blocks, perimeter walls, and all other
blocks outside that core are not captured or restored by eval resets. Changes
made outside the core can persist after an evaluation; rebuild the disposable
arena if needed. Build the arena before evaluation so its core is present in the
initial snapshot.

## Recovery limitations

The pads provide supported, open candidate locations near the center, but there
is no guaranteed recovery. Recovery also depends on `lastClear`, candidate-side
and headroom/support checks, candidate search ordering, loaded chunks, and the
bot's collision box. A recovery attempt can fail when no candidate passes those
checks.
