package com.aidan.skyserver.expedition;

import com.aidan.skyserver.lobby.LockedMenu;
import com.aidan.skyserver.lobby.Lobby;
import com.aidan.skyserver.lobby.Stacks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * 5.28: the Hollowmere Siege's defences - TOWERS on the foundations, TRAPS on the road, the QUARTERMASTER's shop,
 * and the golems from the Golem Barracks. Everything is paid from the crew's shared war chest (Siege.Run.emeralds).
 *
 * TOWERS (3 levels; right-click a foundation to build, a tower to upgrade / repair / sell for half what it cost):
 *  - ARCHER: shoots the nearest raider it can see. Cheap, steady, long range. Level 3 arrows set raiders alight.
 *  - CANNON: lobs a blast at the thickest crowd in range (hurts every raider in the blast). Slow but great on swarms.
 *  - FROST: slows every raider round it; level 3 also freezes the three nearest solid every 5 seconds.
 *  - GOLEM BARRACKS: keeps 1 / 2 / 2 iron golems on the road beside it (tougher at level 3). A fallen golem comes
 *    back after a while. Golems can't hurt you and you can't hurt them.
 *  - BELL TOWER: makes raiders round it glow (see them through walls), and gives players near it Speed, then
 *    Strength (level 2), then Regeneration pulses (level 3).
 *  Towers have health: sappers blow them up, ravagers ram them, evokers crack them with fangs. At 0 the tower falls
 *  and the foundation is free again. Repair from the tower's menu (1 emerald per 5 health).
 *
 * TRAPS (from the Quartermaster; right-click a road block - the floor of a sunken lane - to set one):
 *  - SPIKE TRAP: hurts and slows raiders on it (30 hits).            - TAR PIT: slows raiders a lot (lasts).
 *  - SNARE: holds a raider fast for 3 s (12 catches).                 - FIRE GRATE: sets raiders alight (lasts).
 *  - POWDER KEG: blows up the first raider to touch it (once, big).   - GUST PLATE: throws raiders back down the road (10 uses).
 *  Sappers blow up traps next to them. At most TRAP_MAX traps (+4 per extra player).
 */
final class SiegeDefences {
    private SiegeDefences() {}

    static final String GOLEM_TAG = "siege_golem";

    // ---- Towers ----
    static final int ARCHER = 0, CANNON = 1, FROST = 2, BARRACKS = 3, BELL = 4;
    static final String[] TOWER_NAMES = {"Archer Tower", "Cannon", "Frost Tower", "Golem Barracks", "Bell Tower"};
    static final String[] TOWER_COLORS = {"§a", "§c", "§b", "§f", "§6"};
    /** Cost of level 1, 2, 3 (emeralds). */
    static final int[][] COSTS = {{45, 70, 100}, {90, 120, 160}, {55, 75, 105}, {75, 95, 130}, {60, 80, 110}};
    static final double[] TOWER_HP = {100, 140, 180};
    static final double[] ARCHER_RANGE = {18, 21, 24}, ARCHER_DAMAGE = {4, 6, 8};
    static final int[] ARCHER_EVERY = {30, 22, 15};
    static final double[] CANNON_RANGE = {20, 22, 24}, CANNON_DAMAGE = {9, 13, 18}, CANNON_RADIUS = {3, 3.5, 4};
    static final int[] CANNON_EVERY = {80, 65, 50};
    static final double[] FROST_RANGE = {9, 11, 13};
    static final int[] GOLEMS = {1, 2, 2}, GOLEM_RESPAWN = {35, 28, 20};
    static final double[] GOLEM_HP = {1.0, 1.2, 1.6};
    static final double[] BELL_RANGE = {20, 26, 32};
    static final double BELL_BUFF_RANGE = 14, SELL_BACK = 0.5;

    // ---- Traps ----
    static final int SPIKES = 0, TAR = 1, SNARE = 2, FIRE = 3, KEG = 4, GUST = 5;
    static final String[] TRAP_NAMES = {"Spike Trap", "Tar Pit", "Snare", "Fire Grate", "Powder Keg", "Gust Plate"};
    static final String[] TRAP_TIPS = {"hurts and slows raiders on it (30 hits)", "slows raiders a lot (lasts the whole siege)", "holds a raider fast for 3 s (12 catches)",
            "sets raiders alight (lasts the whole siege)", "blows up the first raider to touch it (once)", "throws raiders back down the road (10 uses)"};
    static final int[] TRAP_COST = {12, 10, 14, 16, 22, 18};
    static final int[] TRAP_USES = {30, -1, 12, -1, 1, 10};
    static final String[] TRAP_BLOCKS = {"dripstone_block", "honey_block", "cobweb", "magma_block", "barrel", "waxed_copper_grate"};
    /** Traps that sit on top of the road (the rest replace the road block). */
    static final boolean[] ON_TOP = {false, false, true, false, true, false};
    static final int[] TRAP_MAX = {12, 14, 16, 18};

    static final class Trap {
        final int type;
        final BlockPos road;
        final BlockState original;
        int uses;
        long cooldown = 0;
        final Map<UUID, Long> caught = new HashMap<>();

        Trap(int type, BlockPos road, BlockState original) {
            this.type = type;
            this.road = road;
            this.original = original;
            this.uses = TRAP_USES[type];
        }

        BlockPos block() {
            return ON_TOP[type] ? road.above() : road;
        }
    }

    private static BlockState block(String id) {
        return SiegeMap.block(id);
    }

    // =====================================================================
    // Trap items and placing them
    // =====================================================================

    static ItemStack trapItem(int type) {
        Item icon = switch (type) {
            case SPIKES -> Items.POINTED_DRIPSTONE;
            case TAR -> Items.HONEY_BLOCK;
            case SNARE -> Items.COBWEB;
            case FIRE -> Items.MAGMA_BLOCK;
            case KEG -> Items.BARREL;
            default -> EndRewards.item("waxed_copper_grate");
        };
        return Stacks.tag(Stacks.named(new ItemStack(icon), "§e§l" + TRAP_NAMES[type], "§7" + TRAP_TIPS[type] + ".", "§7Right-click the §froad §7(the floor", "§7of a sunken lane) to set it.",
                "§8Stays in Hollowmere."), "siege_trap_" + type);
    }

    static int trapOf(ItemStack s) {
        if (s == null || s.isEmpty()) return -1;
        for (int i = 0; i < TRAP_NAMES.length; i++) if (Stacks.is(s, "siege_trap_" + i)) return i;
        return -1;
    }

    static boolean isTrapBlock(Siege.Run run, BlockPos p) {
        Trap t = run.traps.get(p.asLong());
        if (t != null && !ON_TOP[t.type]) return true;
        t = run.traps.get(p.below().asLong());
        return t != null && ON_TOP[t.type];
    }

    static void placeTrap(ServerPlayer p, Siege.Run run, BlockPos pos, ItemStack held, int type) {
        ServerLevel l = Siege.level();
        if (l == null) return;
        BlockPos road = pos;
        if (!run.layout.isRoad(road)) road = pos.below(); // clicked a block standing on the road?
        if (!run.layout.isRoad(road)) {
            Siege.tip(p, "§cTraps go on the road - the floor of a sunken lane (not the plaza's middle or a camp).");
            return;
        }
        if (run.traps.containsKey(road.asLong())) {
            Siege.tip(p, "§cThere's already a trap there.");
            return;
        }
        int max = TRAP_MAX[run.diff] + 4 * (run.crewSize - 1);
        if (run.traps.size() >= max) {
            Siege.tip(p, "§cThe road can't take more traps (" + max + " at most).");
            return;
        }
        if (ON_TOP[type] && !l.getBlockState(road.above()).isAir()) {
            Siege.tip(p, "§cSomething's in the way.");
            return;
        }
        Trap t = new Trap(type, road, l.getBlockState(road));
        run.traps.put(road.asLong(), t);
        l.setBlock(t.block(), block(TRAP_BLOCKS[type]), Block.UPDATE_ALL);
        held.shrink(1);
        l.playSound(null, road.getX(), road.getY() + 1, road.getZ(), SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.5f, 1.6f);
        Siege.tip(p, "§e" + TRAP_NAMES[type] + " set! §8(" + run.traps.size() + "/" + max + " traps)");
    }

    private static void removeTrap(ServerLevel l, Siege.Run run, Trap t) {
        run.traps.remove(t.road.asLong());
        if (ON_TOP[t.type]) l.setBlock(t.block(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        else l.setBlock(t.road, t.original, Block.UPDATE_ALL);
    }

    /** A sapper's blast takes the traps next to it. */
    static void trapsBlown(ServerLevel l, Siege.Run run, Vec3 at, double r) {
        for (Trap t : new ArrayList<>(run.traps.values()))
            if (t.road.distToCenterSqr(at.x, at.y - 1, at.z) <= r * r) removeTrap(l, run, t);
    }

    private static List<Mob> raidersOn(ServerLevel l, Siege.Run run, BlockPos road, double r) {
        List<Mob> out = new ArrayList<>();
        double cx = road.getX() + 0.5, cz = road.getZ() + 0.5;
        for (UUID id : run.raiders.keySet()) {
            Entity e = l.getEntity(id);
            if (!(e instanceof Mob m) || !m.isAlive()) continue;
            if (Math.abs(m.getX() - cx) <= r && Math.abs(m.getZ() - cz) <= r && m.getY() >= road.getY() + 0.5 && m.getY() <= road.getY() + 3) out.add(m);
        }
        return out;
    }

    /** Every half second. */
    static void trapTick(ServerLevel l, Siege.Run run) {
        if (run.traps.isEmpty() || run.raiders.isEmpty()) return;
        long now = Siege.now();
        for (Trap t : new ArrayList<>(run.traps.values())) {
            List<Mob> on = raidersOn(l, run, t.road, t.type == KEG ? 1.6 : 1.1);
            if (on.isEmpty()) continue;
            double cx = t.road.getX() + 0.5, cy = t.road.getY() + 1.2, cz = t.road.getZ() + 0.5;
            switch (t.type) {
                case SPIKES -> {
                    for (Mob m : on) {
                        m.hurtServer(l, l.damageSources().magic(), 1.5f);
                        m.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 20, 0, false, false));
                        t.uses--;
                    }
                    l.sendParticles(ParticleTypes.CRIT, cx, cy, cz, 6, 0.4, 0.2, 0.4, 0.05);
                }
                case TAR -> {
                    for (Mob m : on) m.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 40, 1, false, false));
                }
                case SNARE -> {
                    for (Mob m : on) {
                        Long until = t.caught.get(m.getUUID());
                        if (until != null && now < until) continue;
                        t.caught.put(m.getUUID(), now + 100);
                        m.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 60, 6, false, false));
                        t.uses--;
                        if (t.uses <= 0) break;
                    }
                }
                case FIRE -> {
                    for (Mob m : on) {
                        m.setRemainingFireTicks(80);
                        m.hurtServer(l, l.damageSources().magic(), 1f);
                    }
                    l.sendParticles(ParticleTypes.FLAME, cx, cy - 0.5, cz, 6, 0.4, 0.1, 0.4, 0.02);
                }
                case KEG -> {
                    blast(l, run, new Vec3(cx, cy, cz), 4.0, 16);
                    t.uses = 0;
                }
                case GUST -> {
                    if (now < t.cooldown) break;
                    t.cooldown = now + 60;
                    for (Mob m : on) {
                        Siege.Raider r = run.raiders.get(m.getUUID());
                        BlockPos back = r == null ? run.layout.lanes.get(0).path.get(0) : run.layout.lanes.get(r.lane).path.get(Math.max(0, r.wp - 1));
                        Vec3 dir = new Vec3(back.getX() + 0.5 - m.getX(), 0, back.getZ() + 0.5 - m.getZ());
                        dir = dir.lengthSqr() < 0.01 ? new Vec3(1, 0, 0) : dir.normalize();
                        m.setDeltaMovement(dir.x * 1.6, 0.5, dir.z * 1.6);
                        t.uses--;
                    }
                    l.sendParticles(ParticleTypes.GUST_EMITTER_LARGE, cx, cy, cz, 1, 0, 0, 0, 0);
                    l.playSound(null, cx, cy, cz, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.BLOCKS, 1f, 0.6f);
                }
                default -> {}
            }
            if (TRAP_USES[t.type] > 0 && t.uses <= 0) removeTrap(l, run, t);
        }
    }

    /** Hurts every raider in the radius (full in the middle, less at the edge). Players are never hurt. */
    private static void blast(ServerLevel l, Siege.Run run, Vec3 at, double radius, double damage) {
        l.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y, at.z, 1, 0, 0, 0, 0);
        l.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.2f, 1.1f);
        for (UUID id : new ArrayList<>(run.raiders.keySet())) {
            Entity e = l.getEntity(id);
            if (!(e instanceof Mob m) || !m.isAlive()) continue;
            double d = Math.sqrt(m.distanceToSqr(at));
            if (d > radius) continue;
            m.hurtServer(l, l.damageSources().magic(), (float) (damage * (1 - d / (radius + 0.5)) + 1));
        }
    }

    // =====================================================================
    // Towers
    // =====================================================================

    static SiegeMap.Foundation towerNear(Siege.Run run, Vec3 at, double r) {
        SiegeMap.Foundation best = null;
        double bd = r * r;
        for (SiegeMap.Foundation f : run.layout.foundations) {
            if (!f.built()) continue;
            double dx = f.center.getX() + 0.5 - at.x, dz = f.center.getZ() + 0.5 - at.z;
            double d = dx * dx + dz * dz;
            if (d <= bd) {
                bd = d;
                best = f;
            }
        }
        return best;
    }

    private static BlockState[] materials(int type) {
        return switch (type) {
            case ARCHER -> new BlockState[]{block("oak_log"), block("oak_planks"), block("target")};
            case CANNON -> {
                BlockState disp = block("dispenser");
                if (disp.hasProperty(BlockStateProperties.FACING)) disp = disp.setValue(BlockStateProperties.FACING, Direction.UP);
                yield new BlockState[]{block("stone_bricks"), block("polished_andesite"), disp};
            }
            case FROST -> new BlockState[]{block("packed_ice"), block("blue_ice"), block("snow_block")};
            case BARRACKS -> new BlockState[]{block("cobblestone"), block("iron_block"), block("carved_pumpkin")};
            default -> new BlockState[]{block("dark_oak_log"), block("spruce_planks"), block("bell")};
        };
    }

    /** (Re)builds the tower's blocks for its type and level. */
    private static void placeTower(ServerLevel l, SiegeMap.Foundation f) {
        clearTower(l, f);
        BlockState[] mat = materials(f.type);
        int y0 = f.center.getY(), h = 2 + f.level;
        List<BlockPos> list = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                boolean corner = dx != 0 && dz != 0, middle = dx == 0 && dz == 0;
                if (corner) for (int y = 1; y <= h; y++) list.add(put(l, f.center.offset(dx, y, dz), mat[0]));
                else if (middle) for (int y = 1; y <= h + 1; y++) list.add(put(l, f.center.offset(0, y, 0), mat[1]));
                else if (f.level >= 2) list.add(put(l, f.center.offset(dx, h, dz), mat[1]));
            }
        list.add(put(l, new BlockPos(f.center.getX(), y0 + h + 2, f.center.getZ()), mat[2]));
        f.blocks.addAll(list);
        l.sendParticles(ParticleTypes.CLOUD, f.center.getX() + 0.5, y0 + 2, f.center.getZ() + 0.5, 20, 1, 1, 1, 0.05);
        l.playSound(null, f.center.getX(), y0 + 1, f.center.getZ(), SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1.2f, 0.8f);
    }

    private static BlockPos put(ServerLevel l, BlockPos p, BlockState s) {
        l.setBlock(p, s, Block.UPDATE_ALL);
        return p;
    }

    private static void clearTower(ServerLevel l, SiegeMap.Foundation f) {
        for (int i = f.blocks.size() - 1; i >= 0; i--) l.setBlock(f.blocks.get(i), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        f.blocks.clear();
    }

    static void build(ServerPlayer p, Siege.Run run, SiegeMap.Foundation f, int type) {
        ServerLevel l = Siege.level();
        if (l == null || f.built()) return;
        int cost = COSTS[type][0];
        if (run.emeralds < cost) {
            Siege.tip(p, "§cThe war chest has " + run.emeralds + " emeralds - a " + TOWER_NAMES[type] + " costs " + cost + ".");
            return;
        }
        run.emeralds -= cost;
        f.type = type;
        f.level = 1;
        f.spent = cost;
        f.maxHp = f.hp = TOWER_HP[0];
        f.nextFire = Siege.now() + 20;
        f.golemDue = Siege.now() + 20;
        placeTower(l, f);
        for (ServerPlayer m : Siege.inside(run)) Siege.tip(m, "§a" + p.getName().getString() + " built a " + TOWER_COLORS[type] + TOWER_NAMES[type] + " §8| §a◆ " + run.emeralds);
    }

    static void upgrade(ServerPlayer p, Siege.Run run, SiegeMap.Foundation f) {
        ServerLevel l = Siege.level();
        if (l == null || !f.built() || f.level >= 3) return;
        int cost = COSTS[f.type][f.level];
        if (run.emeralds < cost) {
            Siege.tip(p, "§cThe war chest has " + run.emeralds + " emeralds - the upgrade costs " + cost + ".");
            return;
        }
        run.emeralds -= cost;
        f.spent += cost;
        f.level++;
        double was = f.maxHp;
        f.maxHp = TOWER_HP[f.level - 1];
        f.hp = Math.min(f.maxHp, f.hp + (f.maxHp - was));
        placeTower(l, f);
        Siege.tip(p, TOWER_COLORS[f.type] + TOWER_NAMES[f.type] + " §7is now level §f" + f.level + " §8| §a◆ " + run.emeralds);
    }

    static int repairCost(SiegeMap.Foundation f) {
        return (int) Math.ceil(Math.max(0, f.maxHp - f.hp) / 5.0);
    }

    static void repair(ServerPlayer p, Siege.Run run, SiegeMap.Foundation f) {
        int cost = repairCost(f);
        if (!f.built() || cost <= 0) return;
        if (run.emeralds < cost) {
            Siege.tip(p, "§cRepairs cost " + cost + " emeralds - the war chest has " + run.emeralds + ".");
            return;
        }
        run.emeralds -= cost;
        f.hp = f.maxHp;
        Siege.tip(p, "§aRepaired! §8| §a◆ " + run.emeralds);
    }

    static void sell(ServerPlayer p, Siege.Run run, SiegeMap.Foundation f) {
        ServerLevel l = Siege.level();
        if (l == null || !f.built()) return;
        int back = (int) Math.floor(f.spent * SELL_BACK);
        run.emeralds += back;
        knockDown(l, run, f);
        Siege.tip(p, "§7Sold for §a" + back + " emeralds §8| §a◆ " + run.emeralds);
    }

    private static void knockDown(ServerLevel l, Siege.Run run, SiegeMap.Foundation f) {
        clearTower(l, f);
        for (UUID g : new ArrayList<>(f.golems)) {
            Entity e = l.getEntity(g);
            if (e != null) e.discard();
            run.golems.remove(g);
        }
        f.golems.clear();
        f.type = -1;
        f.level = 0;
        f.spent = 0;
        f.hp = f.maxHp = 0;
    }

    static void damageTower(ServerLevel l, Siege.Run run, SiegeMap.Foundation f, double amount, String by) {
        if (!f.built()) return;
        f.hp -= amount;
        BlockPos t = f.top();
        l.sendParticles(ParticleTypes.LARGE_SMOKE, t.getX() + 0.5, t.getY(), t.getZ() + 0.5, 6, 0.6, 0.6, 0.6, 0.02);
        if (f.hp <= 0) {
            String name = TOWER_NAMES[f.type];
            l.sendParticles(ParticleTypes.EXPLOSION, f.center.getX() + 0.5, f.center.getY() + 2, f.center.getZ() + 0.5, 6, 1, 1, 1, 0);
            l.playSound(null, f.center.getX(), f.center.getY() + 2, f.center.getZ(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.2f, 0.8f);
            knockDown(l, run, f);
            for (ServerPlayer m : Siege.inside(run)) Lobby.msg(m, "§c§lA " + name + " fell! §7(" + by + ") §8The foundation is free again.");
            return;
        }
        if (f.hp < f.maxHp * 0.3)
            for (ServerPlayer m : Siege.inside(run))
                if (m.distanceToSqr(f.center.getX(), f.center.getY(), f.center.getZ()) < 40 * 40)
                    Siege.tip(m, "§c" + TOWER_NAMES[f.type] + " is badly hurt §7(" + Math.max(0, Math.round(f.hp)) + "/" + Math.round(f.maxHp) + ") - repair it!");
    }

    /** An evoker's fangs walk up to the tower. */
    static void fangs(ServerLevel l, Mob caster, SiegeMap.Foundation f) {
        Vec3 from = caster.position(), to = new Vec3(f.center.getX() + 0.5, f.center.getY() + 1, f.center.getZ() + 0.5);
        for (int k = 0; k <= 8; k++) {
            Vec3 p = from.lerp(to, k / 8.0);
            l.sendParticles(ParticleTypes.WITCH, p.x, p.y + 0.3, p.z, 4, 0.2, 0.2, 0.2, 0.01);
        }
        l.playSound(null, to.x, to.y, to.z, SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 0.5f, 1.4f);
    }

    private static List<Mob> raiders(ServerLevel l, Siege.Run run) {
        List<Mob> out = new ArrayList<>();
        for (UUID id : run.raiders.keySet()) {
            Entity e = l.getEntity(id);
            if (e instanceof Mob m && m.isAlive()) out.add(m);
        }
        return out;
    }

    private static boolean sees(ServerLevel l, Vec3 from, Mob m) {
        HitResult hit = l.clip(new ClipContext(from, m.getEyePosition(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, m));
        return hit.getType() != HitResult.Type.BLOCK;
    }

    /** Every 5 ticks: towers that are ready fire. */
    static void towers(ServerLevel l, Siege.Run run) {
        if (run.raiders.isEmpty() && run.phase != Siege.WAVE) {
            bellBuffs(l, run);
            return;
        }
        long now = Siege.now();
        List<Mob> all = raiders(l, run);
        for (SiegeMap.Foundation f : run.layout.foundations) {
            if (!f.built() || now < f.nextFire) continue;
            int lv = f.level - 1;
            BlockPos top = f.top();
            Vec3 from = new Vec3(top.getX() + 0.5, top.getY() + 1.3, top.getZ() + 0.5);
            switch (f.type) {
                case ARCHER -> {
                    Mob best = null;
                    double bd = ARCHER_RANGE[lv] * ARCHER_RANGE[lv];
                    for (Mob m : all) {
                        double d = m.distanceToSqr(from);
                        if (d < bd && sees(l, from, m)) {
                            bd = d;
                            best = m;
                        }
                    }
                    if (best == null) break;
                    f.nextFire = now + ARCHER_EVERY[lv];
                    Vec3 to = best.getEyePosition();
                    for (int k = 1; k <= 8; k++) {
                        Vec3 p = from.lerp(to, k / 8.0);
                        l.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                    }
                    l.playSound(null, from.x, from.y, from.z, SoundEvents.ARROW_SHOOT, SoundSource.BLOCKS, 0.8f, 1.2f);
                    best.hurtServer(l, l.damageSources().magic(), (float) ARCHER_DAMAGE[lv]);
                    if (f.level >= 3) best.setRemainingFireTicks(60);
                }
                case CANNON -> {
                    Mob best = null;
                    int bestCount = 0;
                    double r2 = CANNON_RANGE[lv] * CANNON_RANGE[lv], rad = CANNON_RADIUS[lv];
                    for (Mob m : all) {
                        if (m.distanceToSqr(from) > r2) continue;
                        int c = 0;
                        for (Mob o : all) if (o.distanceToSqr(m) <= rad * rad) c++;
                        if (c > bestCount) {
                            bestCount = c;
                            best = m;
                        }
                    }
                    if (best == null) break;
                    f.nextFire = now + CANNON_EVERY[lv];
                    Vec3 to = best.position();
                    for (int k = 1; k <= 10; k++) {
                        Vec3 p = from.lerp(to, k / 10.0).add(0, Math.sin(Math.PI * k / 10.0) * 4, 0);
                        l.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 2, 0.05, 0.05, 0.05, 0);
                    }
                    l.playSound(null, from.x, from.y, from.z, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.BLOCKS, 1f, 0.5f);
                    blast(l, run, to.add(0, 0.5, 0), rad, CANNON_DAMAGE[lv]);
                }
                case FROST -> {
                    f.nextFire = now + 20;
                    double r2 = FROST_RANGE[lv] * FROST_RANGE[lv];
                    List<Mob> near = new ArrayList<>();
                    for (Mob m : all) if (m.distanceToSqr(f.center.getX() + 0.5, f.center.getY() + 1, f.center.getZ() + 0.5) <= r2) near.add(m);
                    for (Mob m : near) {
                        m.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 30, f.level >= 2 ? 1 : 0, false, false));
                        l.sendParticles(ParticleTypes.SNOWFLAKE, m.getX(), m.getY() + 1, m.getZ(), 3, 0.3, 0.4, 0.3, 0.01);
                    }
                    if (f.level >= 3 && now >= f.nextSpecial && !near.isEmpty()) {
                        f.nextSpecial = now + 100;
                        near.sort(Comparator.comparingDouble(m -> m.distanceToSqr(from)));
                        for (int i = 0; i < Math.min(3, near.size()); i++) {
                            Mob m = near.get(i);
                            m.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 40, 6, false, false));
                            l.sendParticles(ParticleTypes.SNOWFLAKE, m.getX(), m.getY() + 1, m.getZ(), 20, 0.4, 0.6, 0.4, 0.05);
                        }
                        l.playSound(null, from.x, from.y, from.z, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 0.8f, 1.6f);
                    }
                }
                case BELL -> {
                    f.nextFire = now + 20;
                    double r2 = BELL_RANGE[lv] * BELL_RANGE[lv];
                    for (Mob m : all) if (m.distanceToSqr(from) <= r2) m.addEffect(new MobEffectInstance(MobEffects.GLOWING, 30, 0, false, false));
                }
                default -> f.nextFire = now + 20;
            }
        }
        bellBuffs(l, run);
    }

    /** Bell towers: players near one get Speed (and Strength from level 2, Regeneration pulses at level 3). */
    private static void bellBuffs(ServerLevel l, Siege.Run run) {
        long now = Siege.now();
        if (now % 20 != 0) return;
        for (SiegeMap.Foundation f : run.layout.foundations) {
            if (!f.built() || f.type != BELL) continue;
            for (ServerPlayer p : Siege.inside(run)) {
                if (p.distanceToSqr(f.center.getX() + 0.5, f.center.getY() + 1, f.center.getZ() + 0.5) > BELL_BUFF_RANGE * BELL_BUFF_RANGE) continue;
                p.addEffect(new MobEffectInstance(MobEffects.SPEED, 40, 0, false, true));
                if (f.level >= 2) p.addEffect(new MobEffectInstance(MobEffects.STRENGTH, 40, 0, false, true));
                if (f.level >= 3 && now % 200 == 0) p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 60, 0, false, true));
            }
        }
    }

    // =====================================================================
    // Golem Barracks
    // =====================================================================

    /** Every second: keep each barracks' golems up, on their road, and fighting. */
    static void golems(ServerLevel l, Siege.Run run) {
        long now = Siege.now();
        List<Mob> all = null;
        for (SiegeMap.Foundation f : run.layout.foundations) {
            if (!f.built() || f.type != BARRACKS) continue;
            f.golems.removeIf(g -> {
                Entity e = l.getEntity(g);
                if (e == null || !e.isAlive()) {
                    run.golems.remove(g);
                    return true;
                }
                return false;
            });
            int want = GOLEMS[f.level - 1];
            if (f.golems.size() < want && now >= f.golemDue) {
                Mob g = EntityTypes.IRON_GOLEM.create(l, EntitySpawnReason.EVENT);
                if (g != null) {
                    BlockPos at = f.rally;
                    g.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, Siege.RNG.nextFloat() * 360f, 0f);
                    AttributeInstance hp = g.getAttribute(Attributes.MAX_HEALTH);
                    if (hp != null) hp.setBaseValue(100 * GOLEM_HP[f.level - 1]);
                    g.setHealth(g.getMaxHealth());
                    g.setPersistenceRequired();
                    g.addTag(GOLEM_TAG);
                    g.setCustomName(net.minecraft.network.chat.Component.literal("§fHollowmere Guard"));
                    if (f.level >= 3) g.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 20 * 3600, 0, false, false));
                    l.addFreshEntity(g);
                    f.golems.add(g.getUUID());
                    run.golems.put(g.getUUID(), f);
                    Siege.trackMob(g.getUUID(), run);
                    l.sendParticles(ParticleTypes.CLOUD, at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5, 15, 0.5, 0.8, 0.5, 0.05);
                }
                f.golemDue = now + 40; // one at a time
            }
            for (UUID gid : f.golems) {
                Entity e = l.getEntity(gid);
                if (!(e instanceof Mob g)) continue;
                double dx = g.getX() - f.rally.getX() - 0.5, dz = g.getZ() - f.rally.getZ() - 0.5;
                if (dx * dx + dz * dz > 14 * 14 || g.getY() > Siege.F + 2 || g.getY() < Siege.F - 6) {
                    g.teleportTo(f.rally.getX() + 0.5, f.rally.getY(), f.rally.getZ() + 0.5);
                    g.setTarget(null);
                    continue;
                }
                if (g.getTarget() == null || !g.getTarget().isAlive() || !run.raiders.containsKey(g.getTarget().getUUID())) {
                    if (all == null) all = raiders(l, run);
                    Mob best = null;
                    double bd = 10 * 10;
                    for (Mob m : all) {
                        double d = m.distanceToSqr(f.rally.getX() + 0.5, f.rally.getY(), f.rally.getZ() + 0.5);
                        if (d < bd) {
                            bd = d;
                            best = m;
                        }
                    }
                    if (best != null) g.setTarget(best);
                    else {
                        g.setTarget(null);
                        if (dx * dx + dz * dz > 9) g.getNavigation().moveTo(f.rally.getX() + 0.5, f.rally.getY(), f.rally.getZ() + 0.5, 0.8);
                    }
                }
            }
        }
    }

    static void golemDied(Siege.Run run, UUID id) {
        SiegeMap.Foundation f = run.golems.remove(id);
        if (f == null) return;
        f.golems.remove(id);
        if (f.built()) f.golemDue = Siege.now() + GOLEM_RESPAWN[Math.max(0, f.level - 1)] * 20L;
    }

    // =====================================================================
    // Menus: build, tower, the Quartermaster
    // =====================================================================

    static void openFoundation(ServerPlayer p, Siege.Run run, SiegeMap.Foundation f) {
        if (f.built()) LockedMenu.open(p, "§8" + TOWER_NAMES[f.type] + " (level " + f.level + ")", 3, (id, inv, box, v) -> new TowerMenu(id, inv, box, v, run, f));
        else LockedMenu.open(p, "§8Build a tower", 3, (id, inv, box, v) -> new BuildMenu(id, inv, box, v, run, f));
    }

    private static Item towerIcon(int type) {
        return switch (type) {
            case ARCHER -> Items.BOW;
            case CANNON -> Items.TNT;
            case FROST -> Items.SNOWBALL;
            case BARRACKS -> Items.IRON_BLOCK;
            default -> Items.BELL;
        };
    }

    static String[] towerLines(int type, int level) {
        int lv = level - 1;
        return switch (type) {
            case ARCHER -> new String[]{"§7Shoots the nearest raider it can see.", "§7Range §f" + (int) ARCHER_RANGE[lv] + "§7, §f" + ARCHER_DAMAGE[lv] + " §7damage every §f"
                    + String.format(Locale.ROOT, "%.2f", ARCHER_EVERY[lv] / 20.0) + "s" + (level >= 3 ? "§7, §cflaming arrows" : "")};
            case CANNON -> new String[]{"§7Blasts the thickest crowd in range.", "§7Range §f" + (int) CANNON_RANGE[lv] + "§7, §f" + CANNON_DAMAGE[lv] + " §7damage in §f" + CANNON_RADIUS[lv]
                    + " §7blocks, every §f" + (CANNON_EVERY[lv] / 20.0) + "s"};
            case FROST -> new String[]{"§7Slows every raider round it.", "§7Range §f" + (int) FROST_RANGE[lv] + "§7, Slowness §f" + (level >= 2 ? "II" : "I") + (level >= 3 ? "§7, freezes 3 every 5s" : "")};
            case BARRACKS -> new String[]{"§7Keeps iron golems on the road beside it.", "§f" + GOLEMS[lv] + " §7golem" + (GOLEMS[lv] > 1 ? "s" : "") + ", health x§f" + GOLEM_HP[lv]
                    + "§7, back after §f" + GOLEM_RESPAWN[lv] + "s"};
            default -> new String[]{"§7Raiders round it glow; you get buffs near it.", "§7Glow range §f" + (int) BELL_RANGE[lv] + "§7, Speed" + (level >= 2 ? " + Strength" : "") + (level >= 3 ? " + Regeneration" : "")};
        };
    }

    static final class BuildMenu extends LockedMenu {
        private static final int[] SLOTS = {10, 11, 12, 14, 15};
        private static final int CHEST = 16;
        private final Siege.Run run;
        private final SiegeMap.Foundation f;

        BuildMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer, Siege.Run run, SiegeMap.Foundation f) {
            super(id, inv, box, 3, viewer);
            this.run = run;
            this.f = f;
            for (int t = 0; t < 5; t++) {
                List<String> lore = new ArrayList<>(Arrays.asList(towerLines(t, 1)));
                lore.add("§7Upgrades: §a" + COSTS[t][1] + " §7then §a" + COSTS[t][2]);
                lore.add(run.emeralds >= COSTS[t][0] ? "§eClick to build for §a" + COSTS[t][0] + " emeralds" : "§cNeeds " + COSTS[t][0] + " emeralds");
                box.setItem(SLOTS[t], Stacks.named(new ItemStack(towerIcon(t)), TOWER_COLORS[t] + "§l" + TOWER_NAMES[t], lore.toArray(new String[0])));
            }
            box.setItem(CHEST, Stacks.named(new ItemStack(Items.EMERALD), "§a§lWar chest: " + run.emeralds, "§7Shared by the whole crew.", "§7Raiders pay bounties when they fall."));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.BROWN)), " "));
            broadcastChanges();
        }

        @Override
        protected void onClick(int slot, int button, boolean shift) {
            for (int t = 0; t < 5; t++) if (slot == SLOTS[t]) {
                final int tt = t;
                viewer.closeContainer();
                Lobby.later(viewer, () -> build(viewer, run, f, tt));
            }
        }
    }

    static final class TowerMenu extends LockedMenu {
        private static final int UPGRADE = 11, INFO = 13, REPAIR = 15, SELL = 22;
        private final Siege.Run run;
        private final SiegeMap.Foundation f;

        TowerMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer, Siege.Run run, SiegeMap.Foundation f) {
            super(id, inv, box, 3, viewer);
            this.run = run;
            this.f = f;
            if (f.level < 3) {
                List<String> lore = new ArrayList<>(List.of("§7Next level:"));
                lore.addAll(Arrays.asList(towerLines(f.type, f.level + 1)));
                lore.add("§7Health §f" + Math.round(TOWER_HP[f.level]));
                int cost = COSTS[f.type][f.level];
                lore.add(run.emeralds >= cost ? "§eClick to upgrade for §a" + cost + " emeralds" : "§cNeeds " + cost + " emeralds");
                box.setItem(UPGRADE, Stacks.named(new ItemStack(Items.EXPERIENCE_BOTTLE), "§a§lUpgrade to level " + (f.level + 1), lore.toArray(new String[0])));
            } else box.setItem(UPGRADE, Stacks.named(new ItemStack(Items.NETHER_STAR), "§6§lFully upgraded"));
            List<String> info = new ArrayList<>(Arrays.asList(towerLines(f.type, f.level)));
            info.add("§7Health: §f" + Math.max(0, Math.round(f.hp)) + "/" + Math.round(f.maxHp));
            info.add("§7War chest: §a" + run.emeralds);
            box.setItem(INFO, Stacks.named(new ItemStack(towerIcon(f.type)), TOWER_COLORS[f.type] + "§l" + TOWER_NAMES[f.type] + " §7(level " + f.level + ")", info.toArray(new String[0])));
            int rc = repairCost(f);
            box.setItem(REPAIR, Stacks.named(new ItemStack(Items.ANVIL), "§b§lRepair", rc <= 0 ? "§7It's in one piece." : "§7Back to full health for §a" + rc + " emeralds"));
            box.setItem(SELL, Stacks.named(new ItemStack(Items.GOLD_NUGGET), "§c§lSell", "§7Pull it down for §a" + (int) Math.floor(f.spent * SELL_BACK) + " emeralds", "§8(half of what it cost)"));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.BROWN)), " "));
            broadcastChanges();
        }

        @Override
        protected void onClick(int slot, int button, boolean shift) {
            Runnable r = switch (slot) {
                case UPGRADE -> () -> upgrade(viewer, run, f);
                case REPAIR -> () -> repair(viewer, run, f);
                case SELL -> () -> sell(viewer, run, f);
                default -> null;
            };
            if (r == null) return;
            viewer.closeContainer();
            Lobby.later(viewer, r);
        }
    }

    static void openShop(ServerPlayer p, Siege.Run run) {
        LockedMenu.open(p, "§8Quartermaster", 3, (id, inv, box, v) -> new ShopMenu(id, inv, box, v, run));
    }

    static final class ShopMenu extends LockedMenu {
        private static final int[] TRAPS = {10, 11, 12, 14, 15, 16};
        private static final int HEARTH = 20, GUIDE = 22, CHEST = 24;
        private final Siege.Run run;

        ShopMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer, Siege.Run run) {
            super(id, inv, box, 3, viewer);
            this.run = run;
            int max = TRAP_MAX[run.diff] + 4 * (run.crewSize - 1);
            for (int t = 0; t < TRAP_NAMES.length; t++) {
                ItemStack icon = trapItem(t);
                Stacks.named(icon, "§e§l" + TRAP_NAMES[t], "§7" + TRAP_TIPS[t] + ".", "§7Traps on the road: §f" + run.traps.size() + "/" + max,
                        run.emeralds >= TRAP_COST[t] ? "§eClick to buy for §a" + TRAP_COST[t] + " emeralds" : "§cNeeds " + TRAP_COST[t] + " emeralds");
                box.setItem(TRAPS[t], icon);
            }
            int left = Siege.HEARTH_REPAIRS - run.hearthRepairs;
            box.setItem(HEARTH, Stacks.named(new ItemStack(Items.BELL), "§6§lMend the Hearth", "§7+" + Siege.HEARTH_REPAIR + " Hearth health for §a" + Siege.HEARTH_REPAIR_COST + " emeralds",
                    "§7Hearth: §f" + Math.round(run.hearth) + "/" + Math.round(run.hearthMax), left > 0 ? "§7" + left + " left this siege" : "§cNo more this siege"));
            box.setItem(GUIDE, Stacks.named(new ItemStack(Items.BOOK), "§f§lTower guide",
                    "§aArcher §7- steady single shots, long range", "§cCannon §7- blasts crowds, slow", "§bFrost §7- slows (and freezes at level 3)",
                    "§fGolem Barracks §7- golems hold the road", "§6Bell Tower §7- raiders glow, you get buffs",
                    "§7Right-click a §fstone pad §7to build;", "§7right-click a tower to upgrade / repair / sell."));
            box.setItem(CHEST, Stacks.named(new ItemStack(Items.EMERALD), "§a§lWar chest: " + run.emeralds, "§7Raiders pay bounties when they fall,", "§7and every wave held pays a bonus.",
                    "§7Ring the Hearth's bell early for more."));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.GREEN)), " "));
            broadcastChanges();
        }

        @Override
        protected void onClick(int slot, int button, boolean shift) {
            for (int t = 0; t < TRAP_NAMES.length; t++) if (slot == TRAPS[t]) {
                if (run.emeralds < TRAP_COST[t]) {
                    Siege.tip(viewer, "§cThe war chest has " + run.emeralds + " emeralds.");
                    return;
                }
                run.emeralds -= TRAP_COST[t];
                EndRewards.give(viewer, trapItem(t));
                viewer.closeContainer();
                final ServerPlayer v = viewer;
                Lobby.later(viewer, () -> openShop(v, run));
                return;
            }
            if (slot == HEARTH) {
                viewer.closeContainer();
                if (run.hearthRepairs >= Siege.HEARTH_REPAIRS) {
                    Siege.tip(viewer, "§cThe Hearth can't be mended again this siege.");
                    return;
                }
                if (run.hearth >= run.hearthMax) {
                    Siege.tip(viewer, "§7The Hearth is whole.");
                    return;
                }
                if (run.emeralds < Siege.HEARTH_REPAIR_COST) {
                    Siege.tip(viewer, "§cMending costs " + Siege.HEARTH_REPAIR_COST + " emeralds.");
                    return;
                }
                run.emeralds -= Siege.HEARTH_REPAIR_COST;
                run.hearthRepairs++;
                run.hearth = Math.min(run.hearthMax, run.hearth + Siege.HEARTH_REPAIR);
                for (ServerPlayer m : Siege.inside(run)) Lobby.msg(m, "§6" + viewer.getName().getString() + " §7mended the Hearth §8(+" + Siege.HEARTH_REPAIR + ")");
            }
        }
    }
}
