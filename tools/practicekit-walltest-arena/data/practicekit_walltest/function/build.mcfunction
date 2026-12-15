# Re-runnable 100x100 arena build centered on the floored player position.
# Clear y=0..12 in slabs of no more than 30,000 blocks each (below 32,768).
fill ~-50 ~ ~-50 ~49 ~2 ~49 minecraft:air
fill ~-50 ~3 ~-50 ~49 ~5 ~49 minecraft:air
fill ~-50 ~6 ~-50 ~49 ~8 ~49 minecraft:air
fill ~-50 ~9 ~-50 ~49 ~11 ~49 minecraft:air
fill ~-50 ~12 ~-50 ~49 ~12 ~49 minecraft:air

# Continuous stone floor over the exact 100x100 footprint.
fill ~-50 ~-1 ~-50 ~49 ~-1 ~49 minecraft:stone

# Distinct boundary marking for EvalRunner's 49x49 core [-24,+24].
fill ~-24 ~-1 ~-24 ~24 ~-1 ~-24 minecraft:gold_block
fill ~-24 ~-1 ~24 ~24 ~-1 ~24 minecraft:gold_block
fill ~-24 ~-1 ~-24 ~-24 ~-1 ~24 minecraft:gold_block
fill ~24 ~-1 ~-24 ~24 ~-1 ~24 minecraft:gold_block

# Outer boundary walls: seven blocks high, on the 100x100 footprint edge.
fill ~-50 ~ ~-50 ~49 ~6 ~-50 minecraft:stone_bricks
fill ~-50 ~ ~49 ~49 ~6 ~49 minecraft:stone_bricks
fill ~-50 ~ ~-50 ~-50 ~6 ~49 minecraft:stone_bricks
fill ~49 ~ ~-50 ~49 ~6 ~49 minecraft:stone_bricks

# Central open court: centerline and symmetric A/B spawn marks.
fill ~ ~-1 ~-22 ~ ~-1 ~22 minecraft:yellow_concrete
setblock ~-3 ~-1 ~ minecraft:red_concrete
setblock ~3 ~-1 ~ minecraft:blue_concrete

# Broad supported safe candidate pads, clear of spawn marks and panels.
fill ~-2 ~-1 ~-3 ~-2 ~-1 ~3 minecraft:lime_concrete
fill ~2 ~-1 ~-3 ~2 ~-1 ~3 minecraft:light_blue_concrete

# Central collision panels, three blocks high, leaving open court around them.
fill ~-1 ~ ~-1 ~-1 ~2 ~1 minecraft:stone_bricks
fill ~1 ~ ~-1 ~1 ~2 ~1 minecraft:stone_bricks

# Mirrored L-corner collision fixtures inside the evaluator core.
fill ~-18 ~ ~-12 ~-15 ~2 ~-12 minecraft:stone
fill ~-18 ~ ~-15 ~-18 ~2 ~-12 minecraft:stone
fill ~15 ~ ~-12 ~18 ~2 ~-12 minecraft:stone
fill ~18 ~ ~-15 ~18 ~2 ~-12 minecraft:stone
fill ~-18 ~ ~12 ~-15 ~2 ~12 minecraft:stone
fill ~-18 ~ ~12 ~-18 ~2 ~15 minecraft:stone
fill ~15 ~ ~12 ~18 ~2 ~12 minecraft:stone
fill ~18 ~ ~12 ~18 ~2 ~15 minecraft:stone

# Mirrored one-block-wide, three-high corridors with open entrances and
# capped dead ends. These remain inside the evaluator core.
fill ~-20 ~ ~-19 ~-14 ~2 ~-19 minecraft:stone_bricks
fill ~-20 ~ ~-17 ~-14 ~2 ~-17 minecraft:stone_bricks
fill ~-14 ~ ~-18 ~-14 ~2 ~-18 minecraft:stone_bricks
fill ~14 ~ ~17 ~20 ~2 ~17 minecraft:stone_bricks
fill ~14 ~ ~19 ~20 ~2 ~19 minecraft:stone_bricks
fill ~14 ~ ~18 ~14 ~2 ~18 minecraft:stone_bricks

# Mirrored straight collision walls, away from spawn and recovery pads.
fill ~-12 ~ ~-8 ~-12 ~3 ~8 minecraft:stone
fill ~12 ~ ~-8 ~12 ~3 ~8 minecraft:stone
