package com.aidan.skyserver.expedition;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.*;

/**
 * 5.28: the STORMREACH map - a broken sky archipelago inside a thunderstorm, built fresh for every trip in its
 * own world (skyserver:stormreach, an empty void with a dark storm sky).
 *
 * Layout (from the CENTRE, the middle of the Eye of the Storm):
 *  - WREN'S SKY-DECK (south, DECK_DIST blocks out, at DECK_Y): a long spruce deck with a mast and a sail. Crew
 *    lands here; nothing can hit you on the deck. The LAUNCH PLATE (chiseled copper) is the deck's north end:
 *    step on it and Wren's crew flings you out into the storm.
 *  - The VAULT ISLES (4 / 5 / 6 / 7 by difficulty) on a ring around the Eye (radius 58-90, heights -18 to +22).
 *    Each is a floating tuff island (radius 9-11) with a VAULT PAD in the middle (land on it to start its fight),
 *    a LIGHTNING ROD on a pillar (lightning never strikes within LIGHTNING_ROD_SAFE blocks of it), 2-3 cover
 *    pillars, a broken low wall round part of the rim, and the vault chest (everyone's own chest, like the Nether).
 *  - SUPPLY BUOYS (2 / 2 / 2 / 1): small spruce rafts with a barrel. Touch the barrel once per trip for rockets.
 *  - UPDRAFTS: a column beside every isle (and one between some pairs) that lifts you - free height.
 *  - GUST WALLS (1 / 2 / 3 / 4): boxes of wind between isle pairs that shove you sideways.
 *  - THE EYE OF THE STORM (centre, EYE_Y): a tall tuff and copper spire with eight copper platforms in a ring
 *    round it (radius 13). The south platform (the one facing the deck) is the ENTRY platform and never crumbles.
 *    The boss stands on the spire top. The Eye stays sealed (the wind throws you back) until every vault is open.
 */
final class StormMap {
    private StormMap() {}

    static final int EYE_Y = 140, DECK_Y = 152, DECK_DIST = 118;
    /** Vault isles and supply buoys by difficulty. */
    static final int[] VAULTS = {4, 5, 6, 7}, BUOYS = {2, 2, 2, 1};
    /** Gust walls by difficulty. */
    static final int[] GUSTS = {1, 2, 3, 4};
    /** The Eye: platform ring radius, platform radius, how far out counts as "the Eye". */
    static final int EYE_RING = 13, EYE_PLATFORM_R = 3, EYE_R = 22, PLATFORMS = 8;
    /** Height of the spire top (where the boss stands) above EYE_Y. */
    static final int SPIRE_TOP = 8;

    static final class Isle {
        final int index;
        final boolean vault;
        /** Centre of the top surface (the first air block above it). */
        final BlockPos top;
        final int r;
        BlockPos chest, pad, rod, barrel;
        final List<BlockPos> spawns = new ArrayList<>();
        /** Where a void rescue (or a test teleport) puts you: {x, y, z}. */
        double[] landing;
        // ---- run state ----
        boolean active = false, cleared = false;
        int wave = 0;
        /** When the next wave comes once the isle is empty (0 = not counting yet); when the last wave came. */
        long nextWave = 0, lastSpawn = 0;
        final Set<UUID> guards = new HashSet<>();
        final Set<UUID> buoyUsed = new HashSet<>();

        Isle(int index, boolean vault, BlockPos top, int r) {
            this.index = index;
            this.vault = vault;
            this.top = top;
            this.r = r;
        }

        /** Standing on (or just above) this isle. */
        boolean on(double x, double y, double z) {
            double dx = x - top.getX() - 0.5, dz = z - top.getZ() - 0.5;
            return dx * dx + dz * dz <= (r + 0.8) * (r + 0.8) && y >= top.getY() - 1.5 && y <= top.getY() + 7;
        }

        /** Within pad blocks of the isle (any height near it). */
        boolean near(double x, double y, double z, double pad) {
            double dx = x - top.getX() - 0.5, dz = z - top.getZ() - 0.5;
            return dx * dx + dz * dz <= (r + pad) * (r + pad) && y >= top.getY() - 12 && y <= top.getY() + 14;
        }

        String label() {
            return (vault ? "Vault Isle " : "Supply Buoy ") + (index + 1);
        }
    }

    /** A box of wind that pushes you sideways (vx, vz blocks per tick added). */
    static final class Gust {
        final int[] box;
        final double vx, vz;

        Gust(int[] box, double vx, double vz) {
            this.box = box;
            this.vx = vx;
            this.vz = vz;
        }

        boolean inside(double x, double y, double z) {
            return x >= box[0] && x < box[3] + 1 && y >= box[1] && y < box[4] + 1 && z >= box[2] && z < box[5] + 1;
        }
    }

    /** A rising column of air. */
    static final class Updraft {
        final double x, z, r;
        final int y0, y1;

        Updraft(double x, double z, double r, int y0, int y1) {
            this.x = x;
            this.z = z;
            this.r = r;
            this.y0 = y0;
            this.y1 = y1;
        }

        boolean inside(double px, double py, double pz) {
            double dx = px - x, dz = pz - z;
            return dx * dx + dz * dz <= r * r && py >= y0 && py <= y1;
        }
    }

    static final class Layout {
        BlockPos center, bossSpot;
        double[] landing, wren, eyeEntry;
        /** Deck box {x0, y0, z0, x1, y1, z1} and the launch plate box. */
        int[] deck, launch;
        final List<Isle> isles = new ArrayList<>();
        final List<Gust> gusts = new ArrayList<>();
        final List<Updraft> updrafts = new ArrayList<>();
        /** Eye platform centres (index 0 = entry) and each platform's blocks (for crumbling and regrowing). */
        final List<BlockPos> platforms = new ArrayList<>();
        final List<Map<Long, BlockState>> platformBlocks = new ArrayList<>();
        final Long2ObjectOpenHashMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        AncientCityMap.Builder builder;
        int voidY;

        boolean inDeck(double x, double y, double z) {
            return in(deck, x, y, z, 0.5);
        }

        boolean onLaunch(double x, double y, double z) {
            return in(launch, x, y, z, 0.2);
        }

        /** Inside the Eye of the Storm (the boss arena). */
        boolean inEye(double x, double y, double z) {
            double dx = x - center.getX() - 0.5, dz = z - center.getZ() - 0.5;
            return dx * dx + dz * dz <= EYE_R * EYE_R && y >= EYE_Y - 16 && y <= EYE_Y + 24;
        }

        double eyeDist(double x, double z) {
            return Math.hypot(x - center.getX() - 0.5, z - center.getZ() - 0.5);
        }

        /** On one of the eye platforms (or the spire top): its index, -1 = none, 99 = spire. */
        int platformAt(double x, double y, double z) {
            if (Math.abs(y - EYE_Y) <= 2.5)
                for (int i = 0; i < platforms.size(); i++) {
                    BlockPos p = platforms.get(i);
                    double r = i == 0 ? EYE_PLATFORM_R + 1 : EYE_PLATFORM_R;
                    if (Math.hypot(x - p.getX() - 0.5, z - p.getZ() - 0.5) <= r + 0.6) return i;
                }
            if (Math.abs(y - (EYE_Y + SPIRE_TOP)) <= 2.5 && eyeDist(x, z) <= 3.6) return 99;
            return -1;
        }

        boolean isMapBlock(BlockPos p) {
            BlockState s = blocks.get(p.asLong());
            return s != null && !s.isAir();
        }

        List<Isle> vaults() {
            List<Isle> out = new ArrayList<>();
            for (Isle i : isles) if (i.vault) out.add(i);
            return out;
        }

        /** The isle you're standing on (null = none). */
        Isle isleAt(double x, double y, double z) {
            for (Isle i : isles) if (i.on(x, y, z)) return i;
            return null;
        }

        /** Area to clean up at the end {x0, z0, x1, z1}. */
        int[] box() {
            return new int[]{center.getX() - 110, center.getZ() - 110, center.getX() + 110, center.getZ() + DECK_DIST + 20};
        }
    }

    static boolean in(int[] b, double x, double y, double z, double pad) {
        return b != null && x >= b[0] - pad && x < b[3] + 1 + pad && y >= b[1] - pad && y < b[4] + 1 + pad && z >= b[2] - pad && z < b[5] + 1 + pad;
    }

    static BlockState block(String id) {
        return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)).defaultBlockState();
    }

    private static void set(Long2ObjectOpenHashMap<BlockState> c, int x, int y, int z, BlockState s) {
        c.put(BlockPos.asLong(x, y, z), s);
    }

    private static void set(Long2ObjectOpenHashMap<BlockState> c, BlockPos p, BlockState s) {
        c.put(p.asLong(), s);
    }

    // =====================================================================
    // Planning
    // =====================================================================

    static Layout plan(ServerLevel level, BlockPos c, int d, Random rng) {
        Layout lay = new Layout();
        lay.center = c;
        Long2ObjectOpenHashMap<BlockState> m = lay.blocks;

        // ---- The isles: evenly round the ring (with a wobble), vaults and buoys mixed; the first one nearest the deck ----
        int vaults = VAULTS[d], buoys = BUOYS[d], n = vaults + buoys;
        // Which ring slots are buoys: spread between vaults.
        boolean[] isBuoy = new boolean[n];
        for (int b = 0; b < buoys; b++) isBuoy[(int) Math.round((b + 0.5) * n / (double) buoys) % n] = true;
        int fixed = 0;
        for (boolean x : isBuoy) if (x) fixed++;
        for (int i = 0; fixed < buoys && i < n; i++) if (!isBuoy[i]) { isBuoy[i] = true; fixed++; }
        double start = Math.PI / 2 + Math.PI / n; // just off the deck's direction (+z), going round
        int minTop = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double a = start + i * 2 * Math.PI / n + (rng.nextDouble() - 0.5) * (Math.PI / n) * 0.6;
            boolean vault = !isBuoy[i];
            double rad = vault ? 62 + rng.nextInt(26) : 54 + rng.nextInt(18);
            int x = c.getX() + (int) Math.round(Math.cos(a) * rad);
            int z = c.getZ() + (int) Math.round(Math.sin(a) * rad);
            int y = EYE_Y - 18 + rng.nextInt(41);
            int r = vault ? 9 + rng.nextInt(3) : 5;
            Isle isle = new Isle(i, vault, new BlockPos(x, y, z), r);
            if (vault) buildVaultIsle(m, isle, rng);
            else buildBuoy(m, isle);
            lay.isles.add(isle);
            minTop = Math.min(minTop, y);
            // An updraft just outside the isle (outward side), from well below to a bit above it.
            double ux = x + 0.5 + Math.cos(a) * (r + 4), uz = z + 0.5 + Math.sin(a) * (r + 4);
            lay.updrafts.add(new Updraft(ux, uz, 2.5, y - 30, y + 10));
        }
        // Number the vaults 1..n in order round the ring (buoys keep their own numbers in the same order).
        int vi = 0, bi = 0;
        List<Isle> renumbered = new ArrayList<>();
        for (Isle i : lay.isles) {
            Isle copy = new Isle(i.vault ? vi++ : bi++, i.vault, i.top, i.r);
            copy.chest = i.chest;
            copy.pad = i.pad;
            copy.rod = i.rod;
            copy.barrel = i.barrel;
            copy.landing = i.landing;
            copy.spawns.addAll(i.spawns);
            renumbered.add(copy);
        }
        lay.isles.clear();
        lay.isles.addAll(renumbered);

        // ---- Gust walls between neighbouring isles (pushing across the line between them) ----
        List<Integer> pairs = new ArrayList<>();
        for (int i = 0; i < n; i++) pairs.add(i);
        Collections.shuffle(pairs, rng);
        double push = new double[]{0.05, 0.07, 0.085, 0.1}[d];
        for (int g = 0; g < Math.min(GUSTS[d], n); g++) {
            Isle a = lay.isles.get(pairs.get(g)), b = lay.isles.get((pairs.get(g) + 1) % n);
            int mx = (a.top.getX() + b.top.getX()) / 2, my = (a.top.getY() + b.top.getY()) / 2, mz = (a.top.getZ() + b.top.getZ()) / 2;
            double lx = b.top.getX() - a.top.getX(), lz = b.top.getZ() - a.top.getZ(), len = Math.max(1, Math.hypot(lx, lz));
            double side = rng.nextBoolean() ? 1 : -1;
            lay.gusts.add(new Gust(new int[]{mx - 7, my - 8, mz - 7, mx + 7, my + 10, mz + 7}, -lz / len * push * side, lx / len * push * side));
            // An updraft in the middle of some gaps too (a reward for flying the long way).
            if (g % 2 == 1) lay.updrafts.add(new Updraft(mx + 0.5 + lx / len * 9, mz + 0.5 + lz / len * 9, 2.5, my - 30, my + 12));
        }

        // ---- The Eye of the Storm ----
        buildEye(m, lay, c, rng);
        minTop = Math.min(minTop, EYE_Y);

        // ---- Wren's sky-deck (south) ----
        buildDeck(m, lay, c);

        lay.voidY = minTop - 30;
        lay.builder = new AncientCityMap.Builder(level, m);
        return lay;
    }

    // ---- A vault isle ----

    private static void buildVaultIsle(Long2ObjectOpenHashMap<BlockState> m, Isle isle, Random rng) {
        BlockState tuff = block("tuff"), tuffBricks = block("tuff_bricks"), polished = block("polished_tuff"), stone = block("stone"),
                deep = block("deepslate"), moss = block("moss_block"), calcite = block("calcite"), chiseled = block("chiseled_tuff"),
                copperCore = block("waxed_chiseled_copper"), grate = block("waxed_oxidized_copper_grate"), wall = block("tuff_brick_wall"),
                bulb = block("waxed_copper_bulb"), cobbled = block("cobbled_deepslate");
        int cx = isle.top.getX(), cz = isle.top.getZ(), sy = isle.top.getY() - 1, r = isle.r;
        double[] wobble = new double[16];
        for (int i = 0; i < 16; i++) wobble[i] = rng.nextDouble() * 1.4;
        for (int dx = -r - 1; dx <= r + 1; dx++)
            for (int dz = -r - 1; dz <= r + 1; dz++) {
                double dist = Math.hypot(dx, dz);
                int sector = (int) ((Math.atan2(dz, dx) + Math.PI) / (2 * Math.PI) * 16) & 15;
                double edge = r + 0.4 - wobble[sector] * 0.6;
                if (dist > edge) continue;
                int x = cx + dx, z = cz + dz;
                BlockState top;
                if (dist <= 3.2) top = dist <= 1.2 ? copperCore : chiseled;
                else if (dist <= 5.2) top = rng.nextInt(5) == 0 ? polished : tuffBricks;
                else top = rng.nextInt(3) == 0 ? moss : rng.nextInt(4) == 0 ? calcite : tuff;
                set(m, x, sy, z, top);
                int depth = 2 + (int) Math.round((edge - dist) * 1.35) + rng.nextInt(2);
                for (int k = 1; k <= depth; k++) {
                    BlockState s = k <= 2 ? tuff : k <= 5 ? (rng.nextInt(4) == 0 ? cobbled : stone) : deep;
                    set(m, x, sy - k, z, s);
                }
            }
        // The vault pad ring (copper grate dots round the chiseled middle).
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            set(m, cx + (int) Math.round(Math.cos(a) * 3), sy, cz + (int) Math.round(Math.sin(a) * 3), grate);
        }
        isle.pad = new BlockPos(cx, sy + 1, cz);
        // Lightning rod on a pillar at one side.
        double ra = rng.nextDouble() * Math.PI * 2;
        int rx = cx + (int) Math.round(Math.cos(ra) * (r - 3)), rz = cz + (int) Math.round(Math.sin(ra) * (r - 3));
        for (int k = 1; k <= 3; k++) set(m, rx, sy + k, rz, tuffBricks);
        BlockState rod = block("waxed_lightning_rod");
        set(m, rx, sy + 4, rz, rod.hasProperty(BlockStateProperties.FACING) ? rod.setValue(BlockStateProperties.FACING, Direction.UP) : rod);
        isle.rod = new BlockPos(rx, sy + 4, rz);
        // Two or three cover pillars (a copper bulb on top).
        int pillars = 2 + rng.nextInt(2);
        for (int p = 0; p < pillars; p++) {
            double a = ra + (p + 1) * 2 * Math.PI / (pillars + 1);
            int px = cx + (int) Math.round(Math.cos(a) * (r - 4)), pz = cz + (int) Math.round(Math.sin(a) * (r - 4));
            int h = 2 + rng.nextInt(2);
            for (int k = 1; k <= h; k++) {
                set(m, px, sy + k, pz, tuffBricks);
                set(m, px + 1, sy + k, pz, k == h ? polished : tuffBricks);
            }
            set(m, px, sy + h + 1, pz, bulb);
        }
        // A broken low wall round part of the rim (gaps let you fly in).
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist < r - 1.4 || dist > r - 0.4) continue;
                int sector = (int) ((Math.atan2(dz, dx) + Math.PI) / (2 * Math.PI) * 16) & 15;
                if (sector % 3 != 0) continue; // about a third of the rim
                BlockPos under = new BlockPos(cx + dx, sy, cz + dz);
                if (!m.containsKey(under.asLong())) continue;
                set(m, cx + dx, sy + 1, cz + dz, wall);
            }
        // The vault chest, a few blocks off the pad.
        double ca = ra + Math.PI;
        int chx = cx + (int) Math.round(Math.cos(ca) * 4.5), chz = cz + (int) Math.round(Math.sin(ca) * 4.5);
        isle.chest = new BlockPos(chx, sy + 1, chz);
        set(m, isle.chest, Blocks.CHEST.defaultBlockState());
        set(m, chx, sy, chz, polished);
        // Guard spawn spots round the pad.
        for (int k = 0; k < 6; k++) {
            double a = ra + k * Math.PI / 3 + 0.3;
            isle.spawns.add(new BlockPos(cx + (int) Math.round(Math.cos(a) * (r - 3)), sy + 1, cz + (int) Math.round(Math.sin(a) * (r - 3))));
        }
        // Clear the air over the walk area of anything we put on it by accident (rod/pillars stay).
        isle.landing = new double[]{cx + 2.5, sy + 1, cz + 0.5};
    }

    // ---- A supply buoy ----

    private static void buildBuoy(Long2ObjectOpenHashMap<BlockState> m, Isle isle) {
        BlockState planks = block("spruce_planks"), log = block("spruce_log"), slab = block("spruce_slab"), fence = block("spruce_fence"),
                yellow = block("yellow_wool"), lantern = block("lantern"), barrel = block("barrel");
        int cx = isle.top.getX(), cz = isle.top.getZ(), sy = isle.top.getY() - 1, r = isle.r;
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > r + 0.3) continue;
                set(m, cx + dx, sy, cz + dz, Math.abs(dx) == r || Math.abs(dz) == r ? log : planks);
                if (dist <= r - 1.5) set(m, cx + dx, sy - 1, cz + dz, yellow);
                if (dist > r - 0.7) set(m, cx + dx, sy + 1, cz + dz, fence);
            }
        // Gaps in the fence on four sides to land through.
        for (Direction dir : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST})
            for (int k = -1; k <= 1; k++) {
                int x = cx + dir.getStepX() * r + (dir.getStepX() == 0 ? k : 0), z = cz + dir.getStepZ() * r + (dir.getStepZ() == 0 ? k : 0);
                m.remove(BlockPos.asLong(x, sy + 1, z));
            }
        set(m, cx, sy + 1, cz, barrel);
        set(m, cx, sy + 2, cz, slab);
        set(m, cx + 1, sy + 1, cz + 1, lantern);
        isle.barrel = new BlockPos(cx, sy + 1, cz);
        isle.landing = new double[]{cx + 2.5, sy + 1, cz + 0.5};
        isle.pad = isle.barrel;
    }

    // ---- The Eye of the Storm ----

    private static void buildEye(Long2ObjectOpenHashMap<BlockState> m, Layout lay, BlockPos c, Random rng) {
        BlockState tuff = block("tuff"), tuffBricks = block("tuff_bricks"), chiseled = block("chiseled_tuff_bricks"), oxidized = block("waxed_oxidized_copper"),
                cut = block("waxed_oxidized_cut_copper"), weathered = block("waxed_weathered_cut_copper"), grate = block("waxed_oxidized_copper_grate"),
                deep = block("deepslate_tiles"), bulb = block("waxed_oxidized_copper_bulb");
        int cx = c.getX(), cz = c.getZ();
        // The spire: radius 3 from EYE_Y - 14 up to the top, copper bands every 4 blocks.
        for (int y = EYE_Y - 14; y <= EYE_Y + SPIRE_TOP - 1; y++)
            for (int dx = -3; dx <= 3; dx++)
                for (int dz = -3; dz <= 3; dz++) {
                    double dist = Math.hypot(dx, dz);
                    double rr = y < EYE_Y - 8 ? 2.4 + (y - (EYE_Y - 14)) * 0.12 : 3.3;
                    if (dist > rr) continue;
                    BlockState s = (y - EYE_Y) % 4 == 0 ? oxidized : dist > 2.5 ? tuffBricks : tuff;
                    set(m, cx + dx, y, cz + dz, s);
                }
        // Spire top (the boss's perch): chiseled ring and a grate floor.
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > 3.3) continue;
                set(m, cx + dx, EYE_Y + SPIRE_TOP - 1, cz + dz, dist > 2.4 ? chiseled : grate);
            }
        lay.bossSpot = new BlockPos(cx, EYE_Y + SPIRE_TOP, cz);
        // Eight platforms round it; index 0 = south (facing the deck) = the entry.
        for (int i = 0; i < PLATFORMS; i++) {
            double a = Math.PI / 2 + i * 2 * Math.PI / PLATFORMS;
            int px = cx + (int) Math.round(Math.cos(a) * EYE_RING), pz = cz + (int) Math.round(Math.sin(a) * EYE_RING);
            BlockPos centre = new BlockPos(px, EYE_Y, pz);
            lay.platforms.add(centre);
            Map<Long, BlockState> mine = new LinkedHashMap<>();
            int pr = i == 0 ? EYE_PLATFORM_R + 1 : EYE_PLATFORM_R;
            for (int dx = -pr; dx <= pr; dx++)
                for (int dz = -pr; dz <= pr; dz++) {
                    double dist = Math.hypot(dx, dz);
                    if (dist > pr + 0.3) continue;
                    BlockState top = dist <= 1.1 ? (i == 0 ? block("waxed_chiseled_copper") : bulb) : (rng.nextInt(3) == 0 ? weathered : cut);
                    long k0 = BlockPos.asLong(px + dx, EYE_Y - 1, pz + dz);
                    mine.put(k0, top);
                    int depth = 1 + (int) Math.round((pr - dist) * 0.8);
                    for (int k = 1; k <= depth; k++) mine.put(BlockPos.asLong(px + dx, EYE_Y - 1 - k, pz + dz), k == 1 ? tuff : deep);
                }
            for (Map.Entry<Long, BlockState> e : mine.entrySet()) m.put(e.getKey().longValue(), e.getValue());
            lay.platformBlocks.add(mine);
        }
        BlockPos entry = lay.platforms.get(0);
        lay.eyeEntry = new double[]{entry.getX() + 0.5, EYE_Y, entry.getZ() + 0.5};
    }

    // ---- Wren's sky-deck ----

    private static void buildDeck(Long2ObjectOpenHashMap<BlockState> m, Layout lay, BlockPos c) {
        BlockState planks = block("spruce_planks"), dark = block("dark_oak_planks"), log = block("spruce_log"), fence = block("spruce_fence"),
                sail = block("white_wool"), launch = block("waxed_chiseled_copper"), lantern = block("lantern"), stairs = block("dark_oak_stairs");
        int x0 = c.getX() - 3, x1 = c.getX() + 3, zc = c.getZ() + DECK_DIST, z0 = zc - 12, z1 = zc + 12, y = DECK_Y - 1;
        for (int x = x0 - 1; x <= x1 + 1; x++)
            for (int z = z0; z <= z1; z++) {
                boolean edge = x < x0 || x > x1;
                set(m, x, y, z, edge ? log : planks);
                set(m, x, y - 1, z, dark);
                if (Math.abs(x - c.getX()) <= 2 && z > z0 + 3) set(m, x, y - 2, z, dark); // the hull
                if (edge && z > z0 + 2) set(m, x, y + 1, z, fence);
            }
        // Stern rail.
        for (int x = x0 - 1; x <= x1 + 1; x++) set(m, x, y + 1, z1, fence);
        // The bow (north end) is the launch plate: no rail there.
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z0 + 2; z++) set(m, x, y, z, launch);
        lay.launch = new int[]{x0, y + 1, z0, x1, y + 2, z0 + 2};
        // Mast and sail.
        int mz = zc + 2;
        for (int k = 1; k <= 12; k++) set(m, c.getX(), y + k, mz, log);
        for (int k = 5; k <= 11; k++)
            for (int dx = -3; dx <= 3; dx++) if (dx != 0) set(m, c.getX() + dx, y + k, mz, sail);
        set(m, c.getX() + 2, y + 1, zc + 8, lantern);
        set(m, c.getX() - 2, y + 1, zc + 8, lantern);
        BlockState st = stairs.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? stairs.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH) : stairs;
        set(m, c.getX(), y + 1, zc + 9, st);
        lay.deck = new int[]{x0 - 1, y + 1, z0, x1 + 1, y + 6, z1};
        lay.landing = new double[]{c.getX() + 0.5, y + 1, zc + 6.5, 180};
        lay.wren = new double[]{c.getX() + 1.5, y + 1, zc + 4.5, 180};
    }
}
