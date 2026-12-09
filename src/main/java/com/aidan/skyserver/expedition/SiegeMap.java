package com.aidan.skyserver.expedition;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.*;

/**
 * 5.28: the HOLLOWMERE SIEGE map - a village on a floating plateau, built fresh for every trip in its own world
 * (skyserver:siege, sunset sky, nothing spawns by itself).
 *
 * Layout (from the CENTRE = the Hearth; FLOOR_Y = the trench floor's first air layer):
 *  - The plateau is 129 x 129. Its top (the BANKS) is 3 blocks above the trench floor.
 *  - THE PLAZA: a sunken round square (radius PLAZA_R) at trench level. In the middle: THE HEARTH (a bell on a
 *    plinth). A raider that reaches the Hearth plunders it (Hearth health down) and runs off.
 *  - THE TOWN HALL (south of the plaza, on the banks): Wren and the Quartermaster stand here. Nothing can hurt you
 *    inside. Its open front looks down into the plaza; drop down to fight, sneak on the gold LIFT PAD in the plaza
 *    to be pulled back up.
 *  - LANES (West + East on Easy; West, North and East on the others): a 5-wide SUNKEN ROAD (trench) winding from a
 *    PILLAGER CAMP at the map's edge to the plaza. Raiders can't climb the 3-block walls, so they follow the road.
 *    Each lane picks one of two shapes per trip. Every lane has a lift pad half way.
 *  - FOUNDATIONS: 3 x 3 stone pads on the banks beside the lanes (and four round the plaza). Right-click one to
 *    build a tower on it (SiegeDefences).
 *  - Traps go on the road (trench floor). Cottages, hay and lanterns make it a village.
 */
final class SiegeMap {
    private SiegeMap() {}

    static final int FLOOR_Y = 64, HALF = 64, PLAZA_R = 11;
    /** Lanes in play by difficulty (West, East first; North from Normal). */
    static final int[] LANES = {2, 3, 3, 3};
    static final int[] FOUNDATIONS_PER_LANE = {4, 5, 5, 6};
    static final int PLAZA_FOUNDATIONS = 4;
    static final double TRENCH_HALF = 2.5;
    static final String[] LANE_NAMES = {"West", "North", "East"};
    static final String[] LANE_COLORS = {"§a", "§e", "§b"};

    /** The two shapes of each lane, {dx, dz} from the centre, camp first. */
    private static final int[][][][] SHAPES = {
            { // West
                    {{-62, -8}, {-40, -8}, {-40, 10}, {-22, 10}, {-22, 0}, {-10, 0}},
                    {{-62, 8}, {-40, 8}, {-40, -12}, {-22, -12}, {-22, 0}, {-10, 0}}},
            { // North
                    {{8, -62}, {8, -42}, {-12, -42}, {-12, -26}, {0, -26}, {0, -10}},
                    {{-8, -62}, {-8, -42}, {12, -42}, {12, -26}, {0, -26}, {0, -10}}},
            { // East
                    {{62, 12}, {44, 12}, {44, -14}, {26, -14}, {26, 0}, {10, 0}},
                    {{62, -12}, {44, -12}, {44, 14}, {26, 14}, {26, 0}, {10, 0}}}};

    static final class Lane {
        final int index;
        /** Waypoints on the trench floor (y = FLOOR_Y), camp first, the Hearth last. */
        final List<BlockPos> path = new ArrayList<>();
        /** Corners of the road (for carving and distances), {x, z}. */
        final List<int[]> corners = new ArrayList<>();
        BlockPos camp, lift;
        double[] liftTo;
        final List<BlockPos> spawns = new ArrayList<>();

        Lane(int index) {
            this.index = index;
        }

        String name() {
            return LANE_COLORS[index] + LANE_NAMES[index];
        }
    }

    static final class Foundation {
        final int index, lane;
        /** The middle block of the 3 x 3 pad (its top face is the bank surface). */
        final BlockPos center;
        /** Where this foundation's golems stand guard (on the nearest road). */
        BlockPos rally;
        // ---- run state (SiegeDefences) ----
        int type = -1, level = 0;
        double hp, maxHp;
        int spent = 0;
        final List<BlockPos> blocks = new ArrayList<>();
        long nextFire = 0, nextSpecial = 0;
        final Set<UUID> golems = new HashSet<>();
        long golemDue = 0;

        Foundation(int index, int lane, BlockPos center) {
            this.index = index;
            this.lane = lane;
            this.center = center;
        }

        boolean built() {
            return type >= 0;
        }

        /** The top of the tower, where it shoots from. */
        BlockPos top() {
            return center.above(4 + level);
        }

        /** Is this block part of the pad (3 x 3) or the tower on it? */
        boolean owns(BlockPos p) {
            if (p.getY() == center.getY() && Math.abs(p.getX() - center.getX()) <= 1 && Math.abs(p.getZ() - center.getZ()) <= 1) return true;
            return blocks.contains(p);
        }
    }

    static final class Layout {
        BlockPos center, hearth;
        double[] landing, wren, quartermaster, plazaLiftTo;
        BlockPos plazaLift;
        /** Hall interior {x0, y0, z0, x1, y1, z1}. */
        int[] hall;
        final List<Lane> lanes = new ArrayList<>();
        final List<Foundation> foundations = new ArrayList<>();
        /** Trench cells (x, z packed with BlockPos.asLong(x, 0, z)). */
        final LongOpenHashSet trench = new LongOpenHashSet();
        final Long2ObjectOpenHashMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        AncientCityMap.Builder builder;

        boolean inHall(double x, double y, double z) {
            return x >= hall[0] - 0.3 && x < hall[3] + 1.3 && y >= hall[1] - 0.5 && y < hall[4] + 1 && z >= hall[2] - 0.3 && z < hall[5] + 1.3;
        }

        boolean trenchCell(int x, int z) {
            return trench.contains(BlockPos.asLong(x, 0, z));
        }

        /** Down on the road (in a trench or the plaza). */
        boolean inTrench(double x, double y, double z) {
            return y < FLOOR_Y + 1.6 && y > FLOOR_Y - 3 && trenchCell((int) Math.floor(x), (int) Math.floor(z));
        }

        /** A road block a trap can go on: the trench floor (not the plaza's middle, not a camp). */
        boolean isRoad(BlockPos p) {
            if (p.getY() != FLOOR_Y - 1 || !trenchCell(p.getX(), p.getZ())) return false;
            if (p.equals(plazaLift)) return false;
            for (Lane l : lanes) if (p.equals(l.lift)) return false;
            double dh = Math.hypot(p.getX() - hearth.getX(), p.getZ() - hearth.getZ());
            if (dh < 5) return false;
            for (Lane l : lanes) if (Math.hypot(p.getX() - l.camp.getX(), p.getZ() - l.camp.getZ()) < 6) return false;
            return true;
        }

        boolean isMapBlock(BlockPos p) {
            BlockState s = blocks.get(p.asLong());
            return s != null && !s.isAir();
        }

        double hearthDist(double x, double z) {
            return Math.hypot(x - hearth.getX() - 0.5, z - hearth.getZ() - 0.5);
        }

        Foundation foundationAt(BlockPos p) {
            for (Foundation f : foundations) if (f.owns(p)) return f;
            return null;
        }

        /** Area to clean up at the end {x0, z0, x1, z1}. */
        int[] box() {
            return new int[]{center.getX() - HALF - 8, center.getZ() - HALF - 8, center.getX() + HALF + 8, center.getZ() + HALF + 8};
        }
    }

    static BlockState block(String id) {
        return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(id)).defaultBlockState();
    }

    private static void set(Long2ObjectOpenHashMap<BlockState> c, int x, int y, int z, BlockState s) {
        c.put(BlockPos.asLong(x, y, z), s);
    }

    /** Distance from (x, z) to the segment a-b. */
    static double segDist(double x, double z, int[] a, int[] b) {
        double vx = b[0] - a[0], vz = b[1] - a[1], wx = x - a[0], wz = z - a[1];
        double len = vx * vx + vz * vz;
        double t = len == 0 ? 0 : Math.max(0, Math.min(1, (wx * vx + wz * vz) / len));
        return Math.hypot(x - (a[0] + t * vx), z - (a[1] + t * vz));
    }

    static double laneDist(Lane lane, double x, double z) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < lane.corners.size(); i++) best = Math.min(best, segDist(x, z, lane.corners.get(i), lane.corners.get(i + 1)));
        return best;
    }

    // =====================================================================
    // Planning
    // =====================================================================

    static Layout plan(ServerLevel level, BlockPos c, int d, Random rng) {
        Layout lay = new Layout();
        lay.center = c;
        int cx = c.getX(), cz = c.getZ(), F = FLOOR_Y;
        Long2ObjectOpenHashMap<BlockState> m = lay.blocks;

        // ---- Lanes ----
        int[] which = d == 0 ? new int[]{0, 2} : new int[]{0, 1, 2};
        for (int li : which) {
            Lane lane = new Lane(li);
            int[][] shape = SHAPES[li][rng.nextInt(2)];
            for (int[] p : shape) lane.corners.add(new int[]{cx + p[0], cz + p[1]});
            lane.corners.add(new int[]{cx, cz}); // the Hearth
            // Waypoints: every corner (the camp first), then the Hearth.
            for (int[] p : lane.corners) lane.path.add(new BlockPos(p[0], F, p[1]));
            lane.camp = lane.path.get(0);
            // Spawn spots on the camp pad, nudged a little towards the map (the pad's outer edge hangs over the void).
            int[] a = lane.corners.get(0), b = lane.corners.get(1);
            int ux = Integer.signum(b[0] - a[0]), uz = Integer.signum(b[1] - a[1]);
            int[][] offs = {{0, 0}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}, {2, 0}, {0, 2}, {-2, 0}, {0, -2}};
            for (int[] o : offs) lane.spawns.add(new BlockPos(a[0] + ux * 2 + o[0], F, a[1] + uz * 2 + o[1]));
            lay.lanes.add(lane);
        }

        // ---- Which cells are trench ----
        for (int x = cx - HALF; x <= cx + HALF; x++)
            for (int z = cz - HALF; z <= cz + HALF; z++) {
                boolean t = Math.hypot(x - cx, z - cz) <= PLAZA_R + 0.3;
                for (Lane lane : lay.lanes) {
                    if (t) break;
                    // Up to the plaza's edge only (the last segment runs into the plaza anyway).
                    for (int i = 0; i + 1 < lane.corners.size() - 1 && !t; i++) if (segDist(x, z, lane.corners.get(i), lane.corners.get(i + 1)) <= TRENCH_HALF) t = true;
                    if (!t && Math.hypot(x - lane.camp.getX(), z - lane.camp.getZ()) <= 4.3) t = true;
                }
                if (t) lay.trench.add(BlockPos.asLong(x, 0, z));
            }

        // ---- The ground ----
        BlockState grass = block("grass_block"), dirt = block("dirt"), stone = block("stone"), coarse = block("coarse_dirt"), path = block("dirt_path"),
                bricks = block("stone_bricks"), mossy = block("mossy_stone_bricks"), cracked = block("cracked_stone_bricks"), cobble = block("cobblestone"),
                andesite = block("andesite"), deep = block("cobbled_deepslate");
        for (int x = cx - HALF; x <= cx + HALF; x++)
            for (int z = cz - HALF; z <= cz + HALF; z++) {
                int ax = Math.abs(x - cx), az = Math.abs(z - cz);
                if (ax + az > HALF * 2 - 10) continue; // rounded corners
                boolean t = lay.trenchCell(x, z);
                boolean plaza = Math.hypot(x - cx, z - cz) <= PLAZA_R + 0.3;
                // Underneath: dirt, then stone tapering off under the plateau.
                for (int y = F - 4; y <= F - 2; y++) set(m, x, y, z, y == F - 4 ? stone : dirt);
                int edge = HALF - Math.max(ax, az);
                int extra = Math.min(9, edge / 3 + rng.nextInt(2));
                for (int k = 1; k <= extra; k++) set(m, x, F - 4 - k, z, k > 5 ? deep : (rng.nextInt(6) == 0 ? andesite : stone));
                if (t && (ax >= HALF || az >= HALF)) {
                    // The camp end of a road stops at a wall over the void.
                    for (int y = F - 1; y <= F + 2; y++) set(m, x, y, z, y == F + 2 ? mossy : bricks);
                    continue;
                }
                if (t) {
                    BlockState road = plaza ? (((x + z) & 1) == 0 ? bricks : cobble) : rng.nextInt(3) == 0 ? coarse : path;
                    set(m, x, F - 1, z, road);
                    continue;
                }
                // A bank cell: is it on the trench's rim? Then it's a stone wall.
                boolean rim = false;
                for (int dx = -1; dx <= 1 && !rim; dx++) for (int dz = -1; dz <= 1 && !rim; dz++) if (lay.trenchCell(x + dx, z + dz)) rim = true;
                set(m, x, F - 1, z, dirt);
                if (rim) {
                    for (int y = F; y <= F + 2; y++) {
                        int r = rng.nextInt(10);
                        set(m, x, y, z, r < 6 ? bricks : r < 8 ? mossy : cracked);
                    }
                } else {
                    set(m, x, F, z, dirt);
                    set(m, x, F + 1, z, dirt);
                    set(m, x, F + 2, z, grass);
                }
            }

        // ---- The Hearth ----
        BlockState plinth = block("polished_andesite"), bell = block("bell"), lantern = block("lantern"), chiseled = block("chiseled_stone_bricks");
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) set(m, cx + dx, F, cz + dz, dx == 0 && dz == 0 ? chiseled : plinth);
        set(m, cx, F + 1, cz, bell);
        set(m, cx + 1, F + 1, cz + 1, lantern);
        set(m, cx - 1, F + 1, cz - 1, lantern);
        lay.hearth = new BlockPos(cx, F + 1, cz);

        // ---- The town hall (south of the plaza, on the banks) ----
        buildHall(m, lay, cx, cz, F);

        // ---- Lift pads (sneak on one to be pulled up to the banks) ----
        BlockState pad = block("yellow_glazed_terracotta");
        lay.plazaLift = new BlockPos(cx, F - 1, cz + PLAZA_R - 2);
        set(m, lay.plazaLift.getX(), lay.plazaLift.getY(), lay.plazaLift.getZ(), pad);
        lay.plazaLiftTo = lay.landing;
        for (Lane lane : lay.lanes) {
            int mid = Math.max(1, lane.corners.size() / 2 - 1);
            int[] a = lane.corners.get(mid), b = lane.corners.get(mid + 1);
            int px = (a[0] + b[0]) / 2, pz = (a[1] + b[1]) / 2;
            lane.lift = new BlockPos(px, F - 1, pz);
            set(m, px, F - 1, pz, pad);
            // Up to the nearest bank cell beside it.
            double best = Double.MAX_VALUE;
            for (int dx = -6; dx <= 6; dx++)
                for (int dz = -6; dz <= 6; dz++) {
                    int x = px + dx, z = pz + dz;
                    if (lay.trenchCell(x, z) || Math.abs(x - cx) > HALF - 2 || Math.abs(z - cz) > HALF - 2) continue;
                    boolean rimNear = false;
                    for (int ex = -1; ex <= 1; ex++) for (int ez = -1; ez <= 1; ez++) if (lay.trenchCell(x + ex, z + ez)) rimNear = true;
                    if (rimNear) continue;
                    double dd = dx * dx + dz * dz;
                    if (dd < best) {
                        best = dd;
                        lane.liftTo = new double[]{x + 0.5, F + 3, z + 0.5};
                    }
                }
            if (lane.liftTo == null) lane.liftTo = lay.landing;
        }

        // ---- Foundations ----
        planFoundations(lay, d, rng);
        BlockState ring = block("polished_andesite"), core = block("chiseled_stone_bricks");
        for (Foundation f : lay.foundations)
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    set(m, f.center.getX() + dx, F + 2, f.center.getZ() + dz, dx == 0 && dz == 0 ? core : ring);
                    set(m, f.center.getX() + dx, F + 1, f.center.getZ() + dz, bricks);
                }

        // ---- Camps, cottages, decoration ----
        for (Lane lane : lay.lanes) buildCamp(m, lay, lane, rng);
        decorate(m, lay, rng);

        lay.builder = new AncientCityMap.Builder(level, m);
        return lay;
    }

    private static boolean bankSpot(Layout lay, int x, int z, double laneClear) {
        int cx = lay.center.getX(), cz = lay.center.getZ();
        if (Math.abs(x - cx) > HALF - 4 || Math.abs(z - cz) > HALF - 4) return false;
        if (Math.abs(x - cx) + Math.abs(z - cz) > HALF * 2 - 16) return false;
        if (Math.hypot(x - cx, z - cz) < PLAZA_R + 3) return false;
        int[] h = lay.hall;
        if (x >= h[0] - 3 && x <= h[3] + 3 && z >= h[2] - 3 && z <= h[5] + 3) return false;
        for (Lane l : lay.lanes) {
            if (laneDist(l, x, z) < laneClear) return false;
            if (Math.hypot(x - l.camp.getX(), z - l.camp.getZ()) < 9) return false;
        }
        return true;
    }

    private static void planFoundations(Layout lay, int d, Random rng) {
        int F = FLOOR_Y;
        for (Lane lane : lay.lanes) {
            List<BlockPos> cands = new ArrayList<>();
            // Walk the road (not into the plaza), every 7 blocks, both sides.
            for (int i = 0; i + 1 < lane.corners.size() - 1; i++) {
                int[] a = lane.corners.get(i), b = lane.corners.get(i + 1);
                double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
                double ux = (b[0] - a[0]) / len, uz = (b[1] - a[1]) / len;
                for (double t = 6; t < len - 2; t += 7) {
                    double px = a[0] + ux * t, pz = a[1] + uz * t;
                    for (int side = -1; side <= 1; side += 2) {
                        int fx = (int) Math.round(px - uz * 6 * side), fz = (int) Math.round(pz + ux * 6 * side);
                        cands.add(new BlockPos(fx, F + 2, fz));
                    }
                }
            }
            Collections.shuffle(cands, rng);
            int want = FOUNDATIONS_PER_LANE[d], got = 0;
            for (BlockPos cpos : cands) {
                if (got >= want) break;
                if (!spotOk(lay, cpos)) continue;
                Foundation f = new Foundation(lay.foundations.size(), lane.index, cpos);
                f.rally = nearestPath(lane, cpos);
                lay.foundations.add(f);
                got++;
            }
        }
        // Round the plaza (not on the hall side).
        int added = 0;
        for (int k = 0; k < 12 && added < PLAZA_FOUNDATIONS; k++) {
            double a = Math.PI + k * Math.PI / 6 + Math.PI / 12;
            int fx = lay.center.getX() + (int) Math.round(Math.cos(a) * (PLAZA_R + 4)), fz = lay.center.getZ() + (int) Math.round(Math.sin(a) * (PLAZA_R + 4));
            BlockPos cpos = new BlockPos(fx, F + 2, fz);
            if (!spotOkPlaza(lay, cpos)) continue;
            Foundation f = new Foundation(lay.foundations.size(), -1, cpos);
            f.rally = new BlockPos(lay.center.getX() + (int) Math.round(Math.cos(a) * 6), F, lay.center.getZ() + (int) Math.round(Math.sin(a) * 6));
            lay.foundations.add(f);
            added++;
        }
    }

    private static boolean spotOk(Layout lay, BlockPos p) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (!bankSpot(lay, p.getX() + dx, p.getZ() + dz, 3.6)) return false;
        for (Foundation f : lay.foundations) if (Math.hypot(f.center.getX() - p.getX(), f.center.getZ() - p.getZ()) < 6.5) return false;
        return true;
    }

    private static boolean spotOkPlaza(Layout lay, BlockPos p) {
        int cx = lay.center.getX(), cz = lay.center.getZ();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                int x = p.getX() + dx, z = p.getZ() + dz;
                if (lay.trenchCell(x, z)) return false;
                for (int ex = -1; ex <= 1; ex++) for (int ez = -1; ez <= 1; ez++) if (lay.trenchCell(x + ex, z + ez)) return false;
                int[] h = lay.hall;
                if (x >= h[0] - 2 && x <= h[3] + 2 && z >= h[2] - 2 && z <= h[5] + 2) return false;
                if (Math.hypot(x - cx, z - cz) > PLAZA_R + 7) return false;
            }
        for (Lane l : lay.lanes) if (laneDist(l, p.getX(), p.getZ()) < 3.6) return false;
        for (Foundation f : lay.foundations) if (Math.hypot(f.center.getX() - p.getX(), f.center.getZ() - p.getZ()) < 6.5) return false;
        return true;
    }

    private static BlockPos nearestPath(Lane lane, BlockPos p) {
        BlockPos best = lane.path.get(0);
        double bd = Double.MAX_VALUE;
        for (int i = 0; i + 1 < lane.corners.size() - 1; i++) {
            int[] a = lane.corners.get(i), b = lane.corners.get(i + 1);
            double len = Math.max(1, Math.hypot(b[0] - a[0], b[1] - a[1]));
            for (double t = 0; t <= len; t += 1) {
                double x = a[0] + (b[0] - a[0]) * t / len, z = a[1] + (b[1] - a[1]) * t / len;
                double dd = Math.hypot(x - p.getX(), z - p.getZ());
                if (dd < bd) {
                    bd = dd;
                    best = new BlockPos((int) Math.round(x), FLOOR_Y, (int) Math.round(z));
                }
            }
        }
        return best;
    }

    // ---- The town hall ----

    private static void buildHall(Long2ObjectOpenHashMap<BlockState> m, Layout lay, int cx, int cz, int F) {
        BlockState floor = block("spruce_planks"), log = block("stripped_spruce_log"), wall = block("oak_planks"), slab = block("spruce_slab"),
                fence = block("spruce_fence"), lantern = block("lantern"), table = block("cartography_table"), barrel = block("barrel"), banner = block("red_banner"),
                glass = block("glass_pane"), air = block("air");
        int x0 = cx - 7, x1 = cx + 7, z0 = cz + PLAZA_R + 2, z1 = z0 + 10, y = F + 2;
        lay.hall = new int[]{x0 + 1, y + 1, z0, x1 - 1, y + 5, z1 - 1};
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                set(m, x, y, z, floor);
                boolean wallX = x == x0 || x == x1, wallZ = z == z1;
                boolean corner = (x == x0 || x == x1) && (z == z0 || z == z1);
                for (int k = 1; k <= 5; k++) {
                    if (corner) set(m, x, y + k, z, log);
                    else if (wallX || wallZ) set(m, x, y + k, z, k == 3 && (x + z) % 3 == 0 ? glass : wall);
                    else set(m, x, y + k, z, air);
                }
                // Roof.
                set(m, x, y + 6, z, slab);
            }
        // The open front (north) looks down on the plaza: a railing with a gap in the middle to drop through.
        for (int x = x0 + 1; x <= x1 - 1; x++) if (Math.abs(x - cx) > 1) set(m, x, y + 1, z0, fence);
        set(m, cx - 4, y + 1, z1 - 2, table);
        set(m, cx + 4, y + 1, z1 - 2, barrel);
        set(m, cx - 6, y + 4, z0 + 4, lantern);
        set(m, cx + 6, y + 4, z0 + 4, lantern);
        set(m, cx, y + 5, z0 + 5, lantern);
        set(m, cx + 3, y + 1, z1 - 1, banner);
        set(m, cx - 3, y + 1, z1 - 1, banner);
        lay.landing = new double[]{cx + 0.5, y + 1, z0 + 4.5, 180};
        lay.wren = new double[]{cx + 2.5, y + 1, z1 - 2.5, 180};
        lay.quartermaster = new double[]{cx - 1.5, y + 1, z1 - 2.5, 180};
    }

    // ---- A pillager camp at the start of a lane ----

    private static void buildCamp(Long2ObjectOpenHashMap<BlockState> m, Layout lay, Lane lane, Random rng) {
        BlockState post = block("dark_oak_fence"), log = block("dark_oak_log"), banner = block("gray_banner"), blackBanner = block("black_banner"),
                fire = block("campfire"), wool = block("white_wool"), hay = block("hay_block");
        int F = FLOOR_Y, x = lane.camp.getX(), z = lane.camp.getZ(), cx = lay.center.getX(), cz = lay.center.getZ();
        // Posts and banners on the bank round the camp pad.
        for (int k = 0; k < 14; k++) {
            double a = k * Math.PI / 7;
            int px = x + (int) Math.round(Math.cos(a) * 6), pz = z + (int) Math.round(Math.sin(a) * 6);
            if (Math.abs(px - cx) > HALF || Math.abs(pz - cz) > HALF || lay.trenchCell(px, pz)) continue;
            set(m, px, F + 3, pz, post);
            if (k % 3 == 0) set(m, px, F + 4, pz, k % 2 == 0 ? banner : blackBanner);
        }
        // A tent and a fire on the bank beside it.
        int tx = x + (Math.abs(x - cx) > Math.abs(z - cz) ? 0 : 8), tz = z + (Math.abs(x - cx) > Math.abs(z - cz) ? 8 : 0);
        if (!lay.trenchCell(tx, tz) && Math.abs(tx - cx) < HALF - 2 && Math.abs(tz - cz) < HALF - 2) {
            for (int dx = -1; dx <= 1; dx++) for (int k = 0; k < 2; k++) set(m, tx + dx, F + 3 + k, tz, k == 1 && dx != 0 ? log : wool);
            set(m, tx + 2, F + 3, tz + 2, fire);
            set(m, tx - 2, F + 3, tz + 1, hay);
        }
    }

    // ---- Village bits ----

    private static void decorate(Long2ObjectOpenHashMap<BlockState> m, Layout lay, Random rng) {
        int F = FLOOR_Y, cx = lay.center.getX(), cz = lay.center.getZ();
        BlockState shortGrass = block("short_grass"), poppy = block("poppy"), dandelion = block("dandelion"), hay = block("hay_block"), fence = block("oak_fence"),
                lantern = block("lantern"), log = block("oak_log"), planks = block("oak_planks"), slab = block("oak_slab"), glass = block("glass_pane"),
                air = block("air"), cobble = block("cobblestone");
        // Cottages (5 x 5) in clear bank spots.
        int cottages = 0;
        for (int tries = 0; tries < 200 && cottages < 6; tries++) {
            int x = cx - HALF + 6 + rng.nextInt(HALF * 2 - 12), z = cz - HALF + 6 + rng.nextInt(HALF * 2 - 12);
            boolean ok = true;
            for (int dx = -3; dx <= 3 && ok; dx++) for (int dz = -3; dz <= 3 && ok; dz++) if (!bankSpot(lay, x + dx, z + dz, 5)) ok = false;
            for (Foundation f : lay.foundations) if (Math.hypot(f.center.getX() - x, f.center.getZ() - z) < 8) ok = false;
            if (!ok) continue;
            cottages++;
            int y = F + 2;
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++) {
                    set(m, x + dx, y, z + dz, cobble);
                    boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2, corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                    for (int k = 1; k <= 3; k++) {
                        if (corner) set(m, x + dx, y + k, z + dz, log);
                        else if (edge) set(m, x + dx, y + k, z + dz, k == 2 && (dx == 0 || dz == 0) ? glass : planks);
                        else set(m, x + dx, y + k, z + dz, air);
                    }
                    set(m, x + dx, y + 4, z + dz, slab);
                }
            // A doorway.
            set(m, x, y + 1, z + 2, air);
            set(m, x, y + 2, z + 2, air);
            set(m, x + 1, y + 1, z - 1, block("crafting_table"));
        }
        // Grass tufts, flowers, hay, lantern posts along the rims.
        for (int x = cx - HALF + 2; x <= cx + HALF - 2; x++)
            for (int z = cz - HALF + 2; z <= cz + HALF - 2; z++) {
                long key = BlockPos.asLong(x, F + 2, z);
                BlockState top = m.get(key);
                if (top == null || !top.is(block("grass_block").getBlock())) continue;
                if (m.containsKey(BlockPos.asLong(x, F + 3, z))) continue;
                boolean rimNext = false;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    BlockState s = m.get(BlockPos.asLong(x + dx, F + 2, z + dz));
                    if (s != null && !s.is(top.getBlock()) && lay.trenchCell(x + dx * 2, z + dz * 2)) rimNext = true;
                }
                int r = rng.nextInt(1000);
                if (rimNext && (x * 7 + z * 13) % 11 == 0) {
                    set(m, x, F + 3, z, fence);
                    set(m, x, F + 4, z, lantern);
                } else if (r < 50) set(m, x, F + 3, z, shortGrass);
                else if (r < 58) set(m, x, F + 3, z, r < 54 ? poppy : dandelion);
                else if (r < 61 && !rimNext) {
                    set(m, x, F + 3, z, hay);
                    if (rng.nextBoolean()) set(m, x, F + 4, z, hay);
                }
            }
    }
}
