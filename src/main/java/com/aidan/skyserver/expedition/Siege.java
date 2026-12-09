package com.aidan.skyserver.expedition;

import com.aidan.skyserver.Safe;
import com.aidan.skyserver.Skyserver;
import com.aidan.skyserver.bots.BotPlayer;
import com.aidan.skyserver.island.Islands;
import com.aidan.skyserver.island.WrenRoom;
import com.aidan.skyserver.lobby.*;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * 5.28: THE HOLLOWMERE SIEGE - the tower-defence expedition. Hold a village against wave after wave of
 * pillagers (SiegeMap for the map, SiegeDefences for towers, traps and the Quartermaster).
 *
 * HOW A TRIP GOES
 *  - Talk to Captain Wren in his ship room -> Hollowmere Siege, pick a difficulty. Fare: CASH ($7,500 / $15,000 /
 *    $30,000 / $55,000) or a free Siege ticket. Up to 3 (island and faction mates); everyone pays their own place
 *    and gets their own rewards.
 *  - Land in the TOWN HALL (nothing can hurt you inside). The crew shares one WAR CHEST of emeralds (they're a
 *    counter, not items): START_EMERALDS, +BOUNTY for every raider that dies (whoever or whatever killed it),
 *    +a bonus for every wave beaten.
 *  - BUILD: right-click a FOUNDATION (3 x 3 stone pad on the banks) to build a tower - Archer, Cannon, Frost,
 *    Golem Barracks, Bell Tower - and right-click a tower to upgrade (3 levels), repair or sell it. Buy TRAPS from
 *    the QUARTERMASTER (right-click him in the hall) and put them on the road. You can also place your own blocks
 *    to block the road (BLOCKS_PER_WAVE each per wave) - raiders that get stuck smash them; ravagers flatten them.
 *  - WAVES: 8 / 10 / 12 / 15. 90 seconds to build before the first, a short build phase between the others.
 *    RING THE HEARTH'S BELL (the plaza) to call the next wave early for bonus emeralds.
 *  - RAIDERS walk the sunken roads from their camps to the Hearth: pillagers, vindicators, witches (heal raiders),
 *    SAPPERS (TNT on their heads - they blow up towers and blocks), BANNER CAPTAINS (speed up raiders round them),
 *    evokers (fangs crack towers), RAVAGERS (ram towers), illusioners (Hard+). Every raider that reaches the Hearth
 *    takes Hearth health and runs off. Hearth at 0 = the siege is lost.
 *  - Half way: HEXMOTHER VAEL (a great evoker). Last wave: WARLORD GRIMBALD and his war-beast IRONHIDE. War horn
 *    (raiders speed up), rally (more raiders), Ironhide rams towers; when Ironhide falls the Warlord goes into a fury.
 *    If the Warlord reaches the Hearth, the siege is lost.
 *  - Win: cash (20% of the fare), keys, shards, pass XP, a Wren's Charts stamp, and the main prize: a TOTEM OF
 *    UNDYING (25% / 45% / 75% / 100% + a 25% second on Nightmare). Every win without one gives a Totem Mark;
 *    3 marks = the next win always gives one. Also the Sentry and Vex trims, crossbow books, emeralds, a saddle.
 *  - Lose after at least half the waves: Wren pays back 25% of the fare (war pay). Dying works like the other
 *    expeditions (downed, team pick-up, paid revive, Recovery Charm).
 */
public final class Siege {
    private Siege() {}

    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath(Skyserver.MOD_ID, "siege"));
    public static final String[] DIFF_NAMES = Tokens.DIFF_NAMES;
    public static final String[] DIFF_COLORS = {"§a", "§e", "§c", "§4"};
    static final int F = SiegeMap.FLOOR_Y;

    // ---- Every number (index 0 Easy .. 3 Nightmare) ----
    static final long[] PRICES = {7_500, 15_000, 30_000, 55_000};
    static final double CLEAR_CASH = 0.20, WAR_PAY = 0.25;
    static final int[] WAVES = {8, 10, 12, 15};
    static final int[] TIME_LIMITS = {35 * 60, 40 * 60, 50 * 60, 60 * 60};
    static final double[] TIME_MULT = {1.0, 1.15, 1.3};
    static final int CREW_MAX = 3, MUSTER_SECONDS = 30, MAX_RUNS = 3;
    static final int PREP_SECONDS = 90;
    static final int[] BUILD_SECONDS = {35, 30, 30, 25};
    static final int[] START_EMERALDS = {120, 110, 100, 90};
    static final int CREW_EMERALDS = 50;
    static final int[] HEARTH = {120, 100, 90, 80};
    static final int HEARTH_REPAIR = 15, HEARTH_REPAIR_COST = 40, HEARTH_REPAIRS = 3;
    /** Raiders alive at once (+6 per extra player); how many a lane sends a second. */
    static final int[] ALIVE_CAP = {30, 38, 46, 54};
    static final int[] SPAWN_PER_SECOND = {1, 1, 2, 2};
    /** Wave budget = BASE + wave x GROW (x 1 + 0.45 per extra player). */
    static final double[] BUDGET_BASE = {6, 8, 10, 12}, BUDGET_GROW = {2.0, 2.6, 3.2, 3.8};
    static final double CREW_BUDGET = 0.45, CREW_HEALTH = 0.20;
    static final double[] HEALTH = {0, 0.2, 0.45, 0.8}, DAMAGE = {0, 0.15, 0.3, 0.5};
    /** Your own blocks per player per wave; hits a placed block takes from a stuck raider. */
    static final int[] BLOCKS_PER_WAVE = {48, 48, 40, 32};
    static final int BLOCK_HITS = 3;
    static final int VEX_CAP = 6;
    // ---- Raiders ----
    static final int PILLAGER = 0, VINDICATOR = 1, WITCH = 2, SAPPER = 3, CAPTAIN = 4, EVOKER = 5, RAVAGER = 6, ILLUSIONER = 7,
            HEXMOTHER = 8, WARLORD = 9, IRONHIDE = 10;
    static final String[] KIND_NAMES = {"Pillager", "Vindicator", "Witch", "Sapper", "Banner Captain", "Evoker", "Ravager", "Illusioner",
            "Hexmother Vael", "Warlord Grimbald", "Ironhide"};
    static final double[] COST = {1, 1.5, 2, 2, 3, 4, 5, 4, 0, 0, 0};
    static final int[] BOUNTY = {3, 4, 5, 5, 10, 12, 15, 12, 40, 0, 30};
    static final int[] LEAK = {4, 6, 4, 10, 8, 10, 20, 10, 25, 9999, 30};
    /** First wave each kind can come (index = kind). */
    static final int[] UNLOCK = {1, 2, 3, 4, 3, 5, 6, 7};
    static final int[] WEIGHT = {40, 30, 8, 8, 0, 5, 4, 5};
    // ---- Bosses ----
    static final double[] HEX_HP = {80, 120, 170, 240}, WARLORD_HP = {180, 260, 380, 520}, IRONHIDE_HP = {160, 240, 340, 460};
    static final double[] BOSS_CREW = {1.0, 1.5, 1.9};
    static final int[] HORN_EVERY = {30, 26, 22, 18};
    static final int RALLY_EVERY = 35, HEX_EVERY = 8;
    // ---- Revives ----
    static final double REVIVE_SHARE = 0.20, TEAM_REVIVE_HEALTH = 0.5, TEAM_REVIVE_RANGE = 2.5;
    static final int TEAM_REVIVE_SECONDS = 30, REVIVE_SECONDS = 30, TEAM_REVIVE_HOLD_TICKS = 100, REVIVE_PROTECT_TICKS = 60;
    // ---- Rewards ----
    static final int[] TOTEM_CHANCE = {25, 45, 75, 100};
    static final int NIGHTMARE_SECOND_TOTEM = 25, MARKS_FOR_TOTEM = 3;
    static final int[] SENTRY_CHANCE = {10, 20, 35, 50}, VEX_CHANCE = {0, 5, 15, 30}, BOOK_CHANCE = {25, 35, 45, 60};
    static final int[] EMERALD_ITEMS = {8, 14, 20, 28};
    static final int SADDLE_CHANCE = 20;
    static final int[] KEY_TIER = {1, 2, 3, 3}, SHARDS = {5, 11, 21, 42}, PASS_XP = {330, 550, 880, 1_320}, XP = {165, 275, 440, 660};
    static final String RAIDER_TAG = "siege_raider", WREN_TAG = "skyserver_siege_wren", QM_TAG = "skyserver_siege_qm", MARK = "siege_mark",
            TITLE = "title_warbreaker";

    static final int PREP = 0, BUILD = 1, WAVE = 2;

    static final class Raider {
        final int kind, lane;
        int wp = 1;
        double lastX, lastZ;
        int still = 0, stuck = 0;
        long nextAbility = 0, nextRally = 0;

        Raider(int kind, int lane) {
            this.kind = kind;
            this.lane = lane;
        }
    }

    static final class Run {
        final int id, diff, islandId;
        final UUID leader;
        final List<UUID> crew = new ArrayList<>();
        final Set<UUID> inside = new LinkedHashSet<>();
        final Set<UUID> revived = new HashSet<>();
        final Set<UUID> ticket = new HashSet<>();
        SiegeMap.Layout layout;
        boolean building = true, over = false, teamReviveUsed = false, won = false, lost = false;
        long startTick, phaseEnd;
        int timeLimit, warned = 0, crewSize = 1;
        UUID wren, quartermaster;
        // ---- the siege ----
        int phase = PREP, wave = 0, emeralds, hearthRepairs = 0;
        double hearth, hearthMax;
        /** Raiders still to send this wave: {kind, lane}. */
        final List<int[]> queue = new ArrayList<>();
        int waveTotal = 0;
        final Map<UUID, Raider> raiders = new HashMap<>();
        UUID warlord, ironhide, hexmother;
        boolean fury = false;
        long nextHorn = 0;
        // ---- your blocks: position -> hits left; per player this wave ----
        final Map<Long, Integer> placed = new HashMap<>();
        final Map<UUID, Integer> placedCount = new HashMap<>();
        // ---- defences (SiegeDefences) ----
        final Map<Long, SiegeDefences.Trap> traps = new HashMap<>();
        final Map<UUID, SiegeMap.Foundation> golems = new HashMap<>();
        ServerBossEvent bar, bossBar;
        boolean test = false, god = false, forced = false;

        Run(int id, int diff, int islandId, UUID leader) {
            this.id = id;
            this.diff = diff;
            this.islandId = islandId;
            this.leader = leader;
        }

        int waves() {
            return WAVES[diff];
        }
    }

    private static final class Muster {
        final UUID leader;
        final int islandId, diff;
        final LinkedHashSet<UUID> joined = new LinkedHashSet<>();
        long deadline;

        Muster(UUID leader, int islandId, int diff) {
            this.leader = leader;
            this.islandId = islandId;
            this.diff = diff;
        }
    }

    private static final class Downed {
        final double x, y, z;
        long deadline;
        int phase, hold = 0;

        Downed(double x, double y, double z, int phase, long deadline) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.phase = phase;
            this.deadline = deadline;
        }
    }

    private static MinecraftServer server;
    private static final List<Run> RUNS = new ArrayList<>();
    private static final List<Muster> MUSTERS = new ArrayList<>();
    private static final Map<UUID, Downed> DOWNED = new HashMap<>();
    private static final Map<UUID, Long> PROTECTED = new HashMap<>();
    /** raider or golem -> its run */
    private static final Map<UUID, Run> MOB_RUN = new HashMap<>();
    static final Random RNG = new Random();
    private static long ticks = 0;
    private static int runCounter = 0;

    static long now() {
        return ticks;
    }

    static MinecraftServer server() {
        return server;
    }

    public static boolean isSiege(Level l) {
        return l != null && l.dimension() == DIM;
    }

    static ServerLevel level() {
        return server == null ? null : server.getLevel(DIM);
    }

    static Run runOf(UUID id) {
        for (Run r : RUNS) if (r.inside.contains(id)) return r;
        return null;
    }

    static boolean onTrip(UUID id) {
        for (Run r : RUNS) if (!r.over && r.crew.contains(id)) return true;
        return false;
    }

    private static Muster musterOf(UUID id) {
        for (Muster m : MUSTERS) if (m.leader.equals(id) || m.joined.contains(id)) return m;
        return null;
    }

    static void trackMob(UUID id, Run run) {
        MOB_RUN.put(id, run);
    }

    // =====================================================================
    // Setup (from Expedition.init, before Lobby)
    // =====================================================================

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTING.register(s -> Safe.run("siege wipe", () -> {
            try {
                wipe(s);
            } catch (IOException e) {
                Skyserver.LOGGER.warn("Couldn't wipe the Siege world: {}", e.toString());
            }
        }));
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            if (s.getLevel(DIM) == null) Skyserver.LOGGER.error("Siege dimension skyserver:siege is missing (resources/data/skyserver/dimension/siege.json).");
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> Safe.run("siege stop", Siege::shutdown));
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            ticks++;
            if (MUSTERS.isEmpty() && RUNS.isEmpty() && DOWNED.isEmpty()) return;
            Safe.run("siege fast tick", Siege::fastTick);
            if (ticks % 20 == 0) for (Run r : new ArrayList<>(RUNS)) Safe.run("siege tick", () -> tick(r));
        });

        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer p) || p instanceof BotPlayer || !isSiege(p.level()) || runOf(p.getUUID()) == null) return true;
            if (p.getMainHandItem().is(Items.TOTEM_OF_UNDYING) || p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return true;
            if (DOWNED.containsKey(p.getUUID())) {
                p.setHealth(1f);
                return false;
            }
            Safe.run("siege death", () -> {
                if (!goDown(p)) died(p, "died");
            });
            return false;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!isSiege(entity.level())) return;
            Safe.run("siege mob death", () -> mobDied(entity));
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!isSiege(entity.level())) return true;
            if (entity.entityTags().contains(WREN_TAG) || entity.entityTags().contains(QM_TAG)) return false;
            if (entity.entityTags().contains(SiegeDefences.GOLEM_TAG)) return !(source.getEntity() instanceof Player);
            if (entity instanceof ServerPlayer p) {
                if (DOWNED.containsKey(p.getUUID())) return false;
                Long safe = PROTECTED.get(p.getUUID());
                if (safe != null) {
                    if (ticks < safe) return false;
                    PROTECTED.remove(p.getUUID());
                }
                if (source.getEntity() instanceof Player) return false;
                if (source.getEntity() != null && source.getEntity().entityTags().contains(SiegeDefences.GOLEM_TAG)) return false;
                Run run = runOf(p.getUUID());
                if (run != null && run.test && run.god) return false;
                // The hall is safe from everything that hits you.
                return run == null || run.layout == null || source.getEntity() == null || !run.layout.inHall(p.getX(), p.getY(), p.getZ());
            }
            return true;
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || !isSiege(level) || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            Run run = runOf(sp.getUUID());
            if (run == null || run.layout == null || sp.isCreative() || run.building) return InteractionResult.PASS;
            BlockPos pos = hit.getBlockPos();
            boolean main = hand == net.minecraft.world.InteractionHand.MAIN_HAND;
            ItemStack held = player.getItemInHand(hand);
            // A trap in hand: onto the road.
            int trap = SiegeDefences.trapOf(held);
            if (trap >= 0) {
                if (main) Safe.run("siege trap", () -> SiegeDefences.placeTrap(sp, run, pos, held, trap));
                return InteractionResult.SUCCESS;
            }
            // The Hearth's bell: call the next wave early.
            if (pos.equals(run.layout.hearth)) {
                if (main) Safe.run("siege bell", () -> ringBell(sp, run));
                return InteractionResult.SUCCESS;
            }
            // A foundation or a tower: its menu.
            SiegeMap.Foundation f = run.layout.foundationAt(pos);
            if (f != null) {
                if (main) Safe.run("siege foundation", () -> SiegeDefences.openFoundation(sp, run, f));
                return InteractionResult.SUCCESS;
            }
            if (SiegeDefences.isTrapBlock(run, pos)) return InteractionResult.FAIL;
            if (held.getItem() instanceof BlockItem) {
                BlockPos target = level.getBlockState(pos).canBeReplaced() ? pos : pos.relative(hit.getDirection());
                if (run.layout.isMapBlock(target) && !level.getBlockState(target).canBeReplaced()) return InteractionResult.FAIL;
                if (run.layout.inHall(target.getX() + 0.5, target.getY(), target.getZ() + 0.5) || run.layout.foundationAt(target.below()) != null
                        || run.layout.hearthDist(target.getX() + 0.5, target.getZ() + 0.5) < 4) {
                    tip(sp, "§cYou can't build there.");
                    return InteractionResult.FAIL;
                }
                int used = run.placedCount.getOrDefault(sp.getUUID(), 0);
                if (used >= BLOCKS_PER_WAVE[run.diff]) {
                    tip(sp, "§cYou've placed your " + BLOCKS_PER_WAVE[run.diff] + " blocks for this wave.");
                    return InteractionResult.FAIL;
                }
                Lobby.runLaterTicks(1, () -> Safe.run("siege place", () -> {
                    if (run.over) return;
                    if (!level.getBlockState(target).canBeReplaced()) {
                        run.placed.put(target.asLong(), BLOCK_HITS);
                        int n = run.placedCount.merge(sp.getUUID(), 1, Integer::sum);
                        if (n % 8 == 0 || n == BLOCKS_PER_WAVE[run.diff]) tip(sp, "§7Blocks this wave: §f" + n + "/" + BLOCKS_PER_WAVE[run.diff]);
                    }
                }));
            }
            return InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide() || !isSiege(level)) return InteractionResult.PASS;
            if (SiegeDefences.trapOf(player.getItemInHand(hand)) >= 0 && player instanceof ServerPlayer sp) {
                tip(sp, "§7Right-click the §froad §7(the floor of a sunken lane) to set this trap.");
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!isSiege(level)) return InteractionResult.PASS;
            boolean wren = entity.entityTags().contains(WREN_TAG), qm = entity.entityTags().contains(QM_TAG);
            if (!wren && !qm) return InteractionResult.PASS;
            if (hand == net.minecraft.world.InteractionHand.MAIN_HAND && player instanceof ServerPlayer sp) {
                Run run = runOf(sp.getUUID());
                if (run != null) Safe.run("siege npc", () -> {
                    if (wren) talk(sp);
                    else SiegeDefences.openShop(sp, run);
                });
            }
            return InteractionResult.SUCCESS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                isSiege(level) && (entity.entityTags().contains(WREN_TAG) || entity.entityTags().contains(QM_TAG) || entity.entityTags().contains(SiegeDefences.GOLEM_TAG))
                        ? InteractionResult.FAIL : InteractionResult.PASS);
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) -> {
            if (!isSiege(level) || !(player instanceof ServerPlayer sp) || sp.isCreative()) return true;
            Run run = runOf(sp.getUUID());
            if (run == null || run.layout == null) return true;
            if (run.placed.remove(pos.asLong()) != null) return true;
            if (run.layout.isMapBlock(pos) || run.layout.foundationAt(pos) != null || SiegeDefences.isTrapBlock(run, pos)) {
                tip(sp, "§7That's part of the village - sell a tower from its menu instead.");
                return false;
            }
            return true;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> Safe.run("siege logout", () -> loggedOut(handler.player)));

        CommandRegistrationCallback.EVENT.register((d, r, e) -> d.register(Commands.literal("siege")
                .executes(c -> { status(c.getSource().getPlayerOrException()); return 1; })
                .then(Commands.literal("call").then(Commands.argument("difficulty", IntegerArgumentType.integer(0, 3))
                        .executes(c -> { call(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "difficulty")); return 1; })))
                .then(Commands.literal("join").executes(c -> { join(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("go").executes(c -> { goNow(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("home").executes(c -> { goHome(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("revive").executes(c -> { revive(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("giveup").executes(c -> { giveUp(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("help").executes(c -> { help(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("admin").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("skip").executes(c -> { testSkip(c.getSource().getPlayerOrException()); return 1; }))
                        .then(Commands.literal("wave").then(Commands.argument("wave", IntegerArgumentType.integer(1, 15))
                                .executes(c -> { testWave(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "wave")); return 1; })))
                        .then(Commands.literal("emeralds").then(Commands.argument("amount", IntegerArgumentType.integer(0, 100000))
                                .executes(c -> { testEmeralds(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "amount")); return 1; })))
                        .then(Commands.literal("god").executes(c -> { testGod(c.getSource().getPlayerOrException()); return 1; }))
                        .then(Commands.literal("time").then(Commands.argument("minutes", IntegerArgumentType.integer(1, 120))
                                .executes(c -> { testTime(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "minutes")); return 1; })))
                        .then(Commands.literal("end").executes(c -> {
                            int n = RUNS.size() + MUSTERS.size();
                            for (Run rn : new ArrayList<>(RUNS)) {
                                for (ServerPlayer p : inside(rn)) extract(p, "§6[Captain Wren] §fAn admin called us home!");
                                endRun(rn, "ended by an admin");
                            }
                            MUSTERS.clear();
                            c.getSource().sendSuccess(() -> Component.literal("Ended " + n + " Siege trip(s)."), true);
                            return 1;
                        })))));
    }

    private static void wipe(MinecraftServer s) throws IOException {
        Path dir = s.getWorldPath(LevelResource.ROOT).resolve("dimensions").resolve(Skyserver.MOD_ID).resolve(DIM.identifier().getPath());
        if (!Files.isDirectory(dir)) return;
        try (var walk = Files.walk(dir)) {
            List<Path> all = new ArrayList<>(walk.toList());
            all.sort(Comparator.reverseOrder());
            for (Path p : all) Files.deleteIfExists(p);
        }
        Skyserver.LOGGER.info("Siege world wiped (a new village is built for every trip).");
    }

    // =====================================================================
    // Wren's menu button, the difficulty menu, the muster
    // =====================================================================

    public static ItemStack islandButton(ServerPlayer p) {
        Run mine = runOf(p.getUUID());
        String state = mine != null ? "§eYou're holding Hollowmere" : MUSTERS.size() + RUNS.size() >= MAX_RUNS ? "§cWren's war-crew is busy - try soon" : "§eClick to choose a difficulty";
        int marks = Tokens.count(p.getUUID(), MARK);
        return Stacks.named(new ItemStack(Items.CROSSBOW), "§6§lHollowmere Siege",
                "§7Hold a village against waves of pillagers!", "§7Build towers, set traps, ring the bell,", "§7then break §6§lWarlord Grimbald§7.",
                "§7Fare: " + DIFF_COLORS[0] + k(PRICES[0]) + " " + DIFF_COLORS[1] + k(PRICES[1]) + " " + DIFF_COLORS[2] + k(PRICES[2]) + " " + DIFF_COLORS[3] + k(PRICES[3]),
                "§7Main prize: §e§lTotem of Undying §7(" + TOTEM_CHANCE[0] + "-" + TOTEM_CHANCE[3] + "%)",
                marks > 0 ? "§eTotem Marks: " + marks + "/" + MARKS_FOR_TOTEM + (marks >= MARKS_FOR_TOTEM ? " §a- next win gives a totem!" : "")
                        : "§8Every win without a totem = a Totem Mark (3 = a sure totem)",
                "§7Up to " + CREW_MAX + " (island or faction mates).", "§c§lDying loses everything you carry!", state);
    }

    private static String k(long v) {
        return v % 1000 == 0 ? "$" + (v / 1000) + "k" : "$" + (v / 100) / 10.0 + "k";
    }

    public static void openMenu(ServerPlayer p) {
        if (Islands.islandOf(p.getUUID()) == null) {
            Lobby.msg(p, "§cYou need a Sky Island first.");
            return;
        }
        LockedMenu.open(p, "§8Hollowmere Siege", 3, (id, inv, box, v) -> new DiffMenu(id, inv, box, v));
    }

    static final class DiffMenu extends LockedMenu {
        private static final int[] DIFFS = {10, 12, 14, 16};
        private static final int HELP = 22;

        DiffMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
            super(id, inv, box, 3, viewer);
            net.minecraft.world.item.Item[] icons = {Items.WOODEN_SWORD, Items.IRON_AXE, Items.CROSSBOW, Items.TOTEM_OF_UNDYING};
            int marks = Tokens.count(viewer.getUUID(), MARK);
            for (int d = 0; d < 4; d++) {
                List<String> lore = new ArrayList<>();
                lore.add("§7Fare: §6" + Economy.format(PRICES[d]));
                lore.add("§7Waves: §f" + WAVES[d] + " §7on §f" + SiegeMap.LANES[d] + " §7roads, Hearth §c" + HEARTH[d] + "❤");
                lore.add("§7Start with §a" + START_EMERALDS[d] + " emeralds §8(+" + CREW_EMERALDS + " per extra player)");
                lore.add("§7Time: §f" + (TIME_LIMITS[d] / 60) + " minutes §8(more with a crew)");
                lore.add("§7On a win: §6" + Economy.format(Math.round(PRICES[d] * CLEAR_CASH)) + "§7, keys, shards, pass XP and:");
                lore.add(" §e§lTotem " + (TOTEM_CHANCE[d] >= 100 ? "GUARANTEED" + (d == 3 ? " §7(+" + NIGHTMARE_SECOND_TOTEM + "% a second)" : "") : TOTEM_CHANCE[d] + "%")
                        + (marks >= MARKS_FOR_TOTEM ? " §a(your marks make it sure)" : ""));
                lore.add(" §7Sentry trim §f" + SENTRY_CHANCE[d] + "%" + (VEX_CHANCE[d] > 0 ? " §8| §7Vex trim §f" + VEX_CHANCE[d] + "%" : "") + " §8| §7crossbow book §f" + BOOK_CHANCE[d] + "%");
                lore.add("§7Lose after " + ((WAVES[d] + 1) / 2) + "+ waves: §f" + Math.round(WAR_PAY * 100) + "% of the fare back");
                int tk = Tokens.count(viewer.getUUID(), Tokens.SIEGE_TICKET[d]);
                lore.add(tk > 0 ? "§6Free ticket x" + tk + " §7- used instead of the fare. Click to march!" : "§eClick to march");
                box.setItem(DIFFS[d], Stacks.named(new ItemStack(icons[d]), DIFF_COLORS[d] + "§l" + DIFF_NAMES[d], lore.toArray(new String[0])));
            }
            box.setItem(HELP, Stacks.named(new ItemStack(Items.BOOK), "§fHow it works", "§7Click for the rules in chat."));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.ORANGE)), " "));
            broadcastChanges();
        }

        @Override
        protected void onClick(int slot, int button, boolean shift) {
            if (slot == HELP) {
                viewer.closeContainer();
                Lobby.later(viewer, () -> help(viewer));
                return;
            }
            for (int d = 0; d < 4; d++) if (slot == DIFFS[d]) {
                final int dd = d;
                viewer.closeContainer();
                Lobby.later(viewer, () -> call(viewer, dd));
            }
        }
    }

    private static boolean busy(ServerPlayer p) {
        if (runOf(p.getUUID()) != null || musterOf(p.getUUID()) != null) {
            Lobby.msg(p, "§7You're already on a Siege crew.");
            return true;
        }
        if (MUSTERS.size() + RUNS.size() >= MAX_RUNS) {
            Lobby.msg(p, "§cWren's war-crew is busy (" + MAX_RUNS + " sieges at once). §7Try again soon.");
            return true;
        }
        return false;
    }

    private static boolean canPay(ServerPlayer p, int d) {
        if (Tokens.count(p.getUUID(), Tokens.SIEGE_TICKET[d]) > 0) return true;
        if (Economy.balance(server, p.getUUID()) >= PRICES[d]) return true;
        Lobby.msg(p, "§cA " + DIFF_NAMES[d] + " place in the Siege costs " + Economy.format(PRICES[d]) + " §7(from your wallet).");
        return false;
    }

    static void call(ServerPlayer p, int d) {
        Islands.Island is = Islands.islandOf(p.getUUID());
        if (is == null || !Islands.isIsland(p.level())) {
            Lobby.msg(p, "§cTalk to Captain Wren on your own island to start a Siege.");
            return;
        }
        if (!WrenRoom.inStaging(is, p.getX(), p.getY(), p.getZ())) {
            Lobby.msg(p, "§cStand in Captain Wren's ship room to set sail. §7(/is shiproom)");
            return;
        }
        if (busy(p) || !canPay(p, d)) return;
        Muster mu = new Muster(p.getUUID(), is.id, d);
        mu.deadline = ticks + MUSTER_SECONDS * 20L;
        MUSTERS.add(mu);
        Lobby.msg(p, "§6[Captain Wren] §fHollowmere's calling for help - " + DIFF_COLORS[d] + DIFF_NAMES[d] + "§f! §7Your crew has §f" + MUSTER_SECONDS
                + " seconds §7to join (up to " + (CREW_MAX - 1) + ") - they pay their own fare and must stand in your ship room.");
        p.sendSystemMessage(Component.literal("§7").append(Expedition.button("§a[Sail now]", "/siege go", "Leave without waiting")));
        for (ServerPlayer m : eligible(p)) {
            MutableComponent line = Component.literal("§6" + p.getName().getString() + " §7is marching to the " + DIFF_COLORS[d] + DIFF_NAMES[d] + " §6§lHollowmere Siege§7! Join in " + MUSTER_SECONDS + "s: ");
            line.append(Expedition.button("§a[Join]", "/siege join", "You pay " + Economy.format(PRICES[d]) + " (or a ticket); stand in their ship room"));
            if (!is.isMember(m.getUUID()))
                line.append(Component.literal(" ")).append(Expedition.button("§e[Go to their ship room]", "/is shiproom visit " + is.ownerName, "To their ship room"));
            m.sendSystemMessage(line);
        }
    }

    private static List<ServerPlayer> eligible(ServerPlayer leader) {
        List<ServerPlayer> out = new ArrayList<>();
        Islands.Island is = Islands.islandOf(leader.getUUID());
        for (ServerPlayer m : server.getPlayerList().getPlayers()) {
            if (m == leader || m instanceof BotPlayer || !Islands.isIsland(m.level())) continue;
            Islands.Island mi = Islands.islandOf(m.getUUID());
            if ((is != null && mi != null && mi.id == is.id) || Expedition.sameFaction(leader.getUUID(), m.getUUID())) out.add(m);
        }
        return out;
    }

    static void join(ServerPlayer p) {
        if (musterOf(p.getUUID()) != null || runOf(p.getUUID()) != null) {
            Lobby.msg(p, "§7You're already in a crew.");
            return;
        }
        Muster mu = null;
        for (Muster m : MUSTERS) {
            ServerPlayer leader = server.getPlayerList().getPlayer(m.leader);
            if (leader != null && eligible(leader).contains(p)) {
                mu = m;
                break;
            }
        }
        if (mu == null) {
            Lobby.msg(p, "§7No crew of your island or faction is marching to Hollowmere right now.");
            return;
        }
        Islands.Island host = Expedition.islandById(mu.islandId);
        if (host == null || !WrenRoom.inStaging(host, p.getX(), p.getY(), p.getZ())) {
            p.sendSystemMessage(Component.literal("§cStand in the captain's ship room to join. ")
                    .append(Expedition.button("§e[Go there]", "/is shiproom visit " + (host == null ? "" : host.ownerName), "To their ship room")));
            return;
        }
        if (mu.joined.size() + 1 >= CREW_MAX) {
            Lobby.msg(p, "§cThe crew is full (" + CREW_MAX + " at most).");
            return;
        }
        if (!canPay(p, mu.diff)) return;
        mu.joined.add(p.getUUID());
        for (UUID id : crewOf(mu)) {
            ServerPlayer m = server.getPlayerList().getPlayer(id);
            if (m != null) Lobby.msg(m, "§a" + p.getName().getString() + " joined the Siege crew §7(" + (mu.joined.size() + 1) + "/" + CREW_MAX + ").");
        }
        if (mu.joined.size() + 1 >= CREW_MAX) depart(mu);
    }

    private static List<UUID> crewOf(Muster mu) {
        List<UUID> out = new ArrayList<>();
        out.add(mu.leader);
        out.addAll(mu.joined);
        return out;
    }

    static void goNow(ServerPlayer p) {
        Muster mu = musterOf(p.getUUID());
        if (mu == null || !mu.leader.equals(p.getUUID())) {
            Lobby.msg(p, "§7Only the captain who started the trip can set sail early.");
            return;
        }
        depart(mu);
    }

    private static void depart(Muster mu) {
        if (!MUSTERS.remove(mu)) return;
        ServerLevel l = level();
        Islands.Island host = Expedition.islandById(mu.islandId);
        if (l == null || host == null) {
            for (UUID id : crewOf(mu)) {
                ServerPlayer m = server.getPlayerList().getPlayer(id);
                if (m != null) Lobby.msg(m, "§cThe Siege world didn't load - tell an admin. §7Nothing was taken.");
            }
            return;
        }
        Run run = new Run(runCounter++, mu.diff, mu.islandId, mu.leader);
        for (UUID id : crewOf(mu)) {
            ServerPlayer m = server.getPlayerList().getPlayer(id);
            if (m == null || !Islands.isIsland(m.level()) || !WrenRoom.inStaging(host, m.getX(), m.getY(), m.getZ())) {
                if (m != null) Lobby.msg(m, "§7You weren't in the ship room when the crew left - you stay behind (nothing was taken).");
                continue;
            }
            if (Tokens.take(id, Tokens.SIEGE_TICKET[mu.diff], 1)) {
                run.ticket.add(id);
                TripSafety.token(id, "siege", mu.islandId, Tokens.SIEGE_TICKET[mu.diff], 1);
                Lobby.msg(m, "§6Used your free " + DIFF_NAMES[mu.diff] + " Siege ticket §7(nothing else was taken).");
            } else if (Economy.take(server, id, PRICES[mu.diff])) {
                TripSafety.money(id, "siege", mu.islandId, PRICES[mu.diff]);
            } else {
                Lobby.msg(m, "§cYou couldn't pay the " + Economy.format(PRICES[mu.diff]) + " fare - you stay behind.");
                continue;
            }
            run.crew.add(id);
        }
        if (run.crew.isEmpty()) return;
        startLayout(l, run);
        for (UUID id : run.crew) {
            ServerPlayer m = server.getPlayerList().getPlayer(id);
            if (m != null) Announce.title(m, "§6§lHOLLOWMERE", "§7Wren is charting a course to the village...", 5, 60, 10);
        }
    }

    private static void startLayout(ServerLevel l, Run run) {
        run.crewSize = Math.min(CREW_MAX, run.crew.size());
        BlockPos center = new BlockPos(4_000 + (run.id % 10) * 300, F, 4_000 + (run.id / 10) * 300);
        run.layout = SiegeMap.plan(l, center, run.diff, RNG);
        run.timeLimit = (int) Math.round(TIME_LIMITS[run.diff] * TIME_MULT[run.crewSize - 1]);
        RUNS.add(run);
        Skyserver.LOGGER.info("[Siege] trip #{} ({}, crew of {}){}: {} blocks to build", run.id, DIFF_NAMES[run.diff], run.crew.size(), run.test ? " TEST" : "", run.layout.builder.order.length);
    }

    private static void refund(Run run, UUID id, ServerPlayer p) {
        TripSafety.clear(id, "siege");
        if (run.test) return;
        if (run.ticket.remove(id)) {
            Tokens.add(id, Tokens.SIEGE_TICKET[run.diff], 1);
            if (p != null) Lobby.msg(p, "§7You weren't on your island when the crew left - your free ticket was given back.");
        } else {
            Economy.add(server, id, p == null ? "?" : p.getName().getString(), PRICES[run.diff]);
            if (p != null) Lobby.msg(p, "§7You weren't on your island when the crew left - your " + Economy.format(PRICES[run.diff]) + " was given back.");
        }
    }

    private static Villager npc(ServerLevel l, double[] w, String name, String tag) {
        Villager v = EntityTypes.VILLAGER.create(l, EntitySpawnReason.COMMAND);
        if (v == null) return null;
        v.snapTo(w[0], w[1], w[2], (float) w[3], 0f);
        v.setYHeadRot((float) w[3]);
        v.setNoAi(true);
        v.setPermanentlyInvulnerable(true);
        v.setSilent(true);
        v.setPersistenceRequired();
        v.setCustomName(Component.literal(name));
        v.setCustomNameVisible(true);
        v.addTag(tag);
        l.addFreshEntity(v);
        return v;
    }

    /** The village is built: the crew lands in the town hall. */
    private static void arrive(Run run) {
        ServerLevel l = level();
        run.building = false;
        run.startTick = ticks;
        Villager w = npc(l, run.layout.wren, "§6Captain Wren §7(right-click)", WREN_TAG);
        if (w != null) run.wren = w.getUUID();
        Villager q = npc(l, run.layout.quartermaster, "§a§lQuartermaster §7(traps, repairs)", QM_TAG);
        if (q != null) run.quartermaster = q.getUUID();
        double[] at = run.layout.landing;
        for (UUID id : run.crew) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null || (!run.test && !Islands.isIsland(p.level()))) {
                refund(run, id, p);
                continue;
            }
            p.teleportTo(l, at[0], at[1], at[2], Set.of(), (float) at[3], 0f, true);
            p.resetFallDistance();
            run.inside.add(id);
            Announce.title(p, "§6§lHOLLOWMERE", "§7Build towers on the stone pads - the horns sound in " + PREP_SECONDS + "s", 10, 70, 20);
        }
        if (run.inside.isEmpty()) {
            endRun(run, "nobody boarded");
            return;
        }
        run.crewSize = Math.max(1, Math.min(CREW_MAX, run.inside.size()));
        run.emeralds = START_EMERALDS[run.diff] + CREW_EMERALDS * (run.crewSize - 1);
        run.hearthMax = run.hearth = HEARTH[run.diff];
        run.phase = PREP;
        run.phaseEnd = ticks + PREP_SECONDS * 20L;
        forceChunks(l, run, true); // camps are ~60 blocks out: keep the whole village ticking while the crew is in the hall
        run.bar = new ServerBossEvent(UUID.randomUUID(), Component.literal("§6The Hearth of Hollowmere"), BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.NOTCHED_10);
        for (ServerPlayer p : inside(run)) run.bar.addPlayer(p);
        if (run.test) for (ServerPlayer p : inside(run)) testHelp(p);
        for (ServerPlayer p : inside(run)) help(p);
        Skyserver.LOGGER.info("[Siege] trip #{} started with {} player(s)", run.id, run.inside.size());
    }

    static void help(ServerPlayer p) {
        Lobby.msg(p, "§6§lHOLLOWMERE SIEGE §7- keep raiders off the §6Hearth §7(the bell in the plaza) for every wave. Raiders walk the §fsunken roads §7from their camps.");
        Lobby.msg(p, "§7§lBuild: §7right-click a §fstone pad §7on the banks for a tower (Archer, Cannon, Frost, Golem Barracks, Bell). Right-click a tower to upgrade, repair or sell. "
                + "The §aQuartermaster §7in the hall sells §ftraps §7- right-click the road to set one. You share one §awar chest §7of emeralds.");
        Lobby.msg(p, "§7§lFight: §7drop into the roads to fight; sneak on a §egold lift pad §7to get back up. Your own blocks can block a road (raiders smash them). "
                + "§fRing the Hearth's bell §7to start the next wave early for bonus emeralds.");
        Lobby.msg(p, "§7§lWatch for: §cSappers §7(TNT heads - they blow up towers), §6Banner Captains §7(speed up raiders), §5evokers §7and §8ravagers §7(they crack towers). "
                + "Half way: §5Hexmother Vael§7. Last wave: §6Warlord Grimbald §7- if he reaches the Hearth, it's over. §c§lDying loses everything you carry.");
    }

    static void status(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null) {
            Lobby.msg(p, "§6§lHOLLOWMERE SIEGE §7- the tower-defence expedition. Talk to Captain Wren in his ship room to start one.");
            return;
        }
        long left = Math.max(0, run.timeLimit - (ticks - run.startTick) / 20);
        Lobby.msg(p, "§6" + DIFF_NAMES[run.diff] + " Siege §7- wave " + run.wave + "/" + run.waves() + ", Hearth §c" + Math.round(run.hearth) + "/" + Math.round(run.hearthMax)
                + "§7, §a" + run.emeralds + " emeralds §7(" + (left / 60) + ":" + String.format("%02d", left % 60) + " left)");
    }

    static void talk(ServerPlayer p) {
        if (runOf(p.getUUID()) == null) return;
        LockedMenu.open(p, "§8Captain Wren", 3, (id, inv, box, v) -> new HomeMenu(id, inv, box, v));
    }

    static final class HomeMenu extends LockedMenu {
        private static final int HOME = 11, INFO = 13, STAY = 15;

        HomeMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
            super(id, inv, box, 3, viewer);
            Run run = runOf(viewer.getUUID());
            box.setItem(HOME, Stacks.named(new ItemStack(Items.OAK_BOAT), "§c§lGo home now", "§7Keep everything you carry,", "§7but no reward."));
            box.setItem(INFO, Stacks.named(new ItemStack(Items.MAP), "§6§lHow we're doing",
                    "§7Wave: §f" + (run == null ? 0 : run.wave) + "/" + (run == null ? 0 : run.waves()),
                    "§7Hearth: §c" + (run == null ? 0 : Math.round(run.hearth)) + "/" + (run == null ? 0 : Math.round(run.hearthMax)),
                    "§7War chest: §a" + (run == null ? 0 : run.emeralds) + " emeralds"));
            box.setItem(STAY, Stacks.named(new ItemStack(Items.CROSSBOW), "§a§lHold the line", "§7Back to it, captain!"));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.ORANGE)), " "));
            broadcastChanges();
        }

        @Override
        protected void onClick(int slot, int button, boolean shift) {
            if (slot == HOME) {
                viewer.closeContainer();
                Lobby.later(viewer, () -> goHome(viewer));
            } else if (slot == STAY) viewer.closeContainer();
        }
    }

    // =====================================================================
    // Ticking
    // =====================================================================

    private static void fastTick() {
        for (Muster m : new ArrayList<>(MUSTERS)) if (ticks >= m.deadline) depart(m);
        for (Run run : new ArrayList<>(RUNS)) {
            if (run.building) {
                if (run.layout.builder.tick()) arrive(run);
                else if (ticks % 20 == 0) for (UUID id : run.crew) {
                    ServerPlayer m = server.getPlayerList().getPlayer(id);
                    if (m != null) Announce.actionBar(m, "§6Charting the course... §f" + Math.round(run.layout.builder.progress() * 100) + "%");
                }
                continue;
            }
            if (run.over) continue;
            ServerLevel l = level();
            if (l == null) continue;
            lifts(l, run);
            if (ticks % 5 == 0) SiegeDefences.towers(l, run);
            if (ticks % 10 == 0) SiegeDefences.trapTick(l, run);
        }
        tickDowned();
    }

    private static void tick(Run run) {
        if (run.over || run.building) return;
        ServerLevel l = level();
        if (l == null) return;
        long left = run.timeLimit - (ticks - run.startTick) / 20;
        if (left <= 0) {
            lose(run, "§6[Captain Wren] §fWe're out of time - the raiders will hold the roads tonight. Everyone back to the ship!");
            return;
        }
        if (left <= 300 && run.warned < 1 || left <= 60 && run.warned < 2) {
            run.warned = left <= 60 ? 2 : 1;
            for (ServerPlayer m : inside(run)) Lobby.msg(m, "§e§l" + (left <= 60 ? "1 MINUTE" : "5 MINUTES") + " LEFT! §7When time runs out the siege is lost.");
        }
        // Phases.
        if ((run.phase == PREP || run.phase == BUILD) && ticks >= run.phaseEnd) startWave(l, run);
        if (run.phase == WAVE) {
            spawnFromQueue(l, run);
            raiders(l, run);
            if (run.queue.isEmpty() && run.raiders.isEmpty()) waveCleared(l, run);
        }
        SiegeDefences.golems(l, run);
        vexCap(l, run);
        if (run.bar != null) {
            run.bar.setProgress((float) Math.max(0, Math.min(1, run.hearth / run.hearthMax)));
            run.bar.setColor(run.hearth / run.hearthMax > 0.5 ? BossEvent.BossBarColor.GREEN : run.hearth / run.hearthMax > 0.25 ? BossEvent.BossBarColor.YELLOW : BossEvent.BossBarColor.RED);
            run.bar.setName(Component.literal("§6The Hearth §8| §f" + Math.round(run.hearth) + "/" + Math.round(run.hearthMax) + " §8| §7wave " + run.wave + "/" + run.waves()));
        }
        if (ticks % 40 == 0) hud(run, left);
    }

    private static void hud(Run run, long left) {
        String t = (left / 60) + ":" + String.format("%02d", left % 60);
        String s;
        if (run.phase == WAVE) {
            s = "§cWave " + run.wave + "/" + run.waves() + " §8| §7raiders §f" + run.raiders.size() + (run.queue.isEmpty() ? "" : " §8(+" + run.queue.size() + " coming)")
                    + " §8| §a◆ " + run.emeralds + " §8| §7" + t;
        } else {
            long b = Math.max(0, (run.phaseEnd - ticks) / 20);
            s = "§6Build §f" + b + "s §8| §7next: wave " + (run.wave + 1) + " §8| §a◆ " + run.emeralds + " §8| §7ring the bell to start early";
        }
        for (ServerPlayer m : inside(run)) Announce.actionBar(m, s);
    }

    private static boolean active(ServerPlayer p) {
        return !DOWNED.containsKey(p.getUUID()) && !p.isSpectator() && !p.isCreative() && p.isAlive();
    }

    /** Sneak on a gold lift pad: up to the banks (the plaza's pad goes to the hall). */
    private static void lifts(ServerLevel l, Run run) {
        for (ServerPlayer p : inside(run)) {
            if (!active(p) || !p.isShiftKeyDown() || !p.onGround()) continue;
            BlockPos under = BlockPos.containing(p.getX(), p.getY() - 0.2, p.getZ());
            double[] to = null;
            if (under.equals(run.layout.plazaLift)) to = run.layout.plazaLiftTo;
            else for (SiegeMap.Lane lane : run.layout.lanes) if (under.equals(lane.lift)) to = lane.liftTo;
            if (to == null) continue;
            p.teleportTo(l, to[0], to[1], to[2], Set.of(), p.getYRot(), p.getXRot(), true);
            p.resetFallDistance();
            l.sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.5, p.getZ(), 12, 0.3, 0.5, 0.3, 0.05);
            l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.PISTON_EXTEND, SoundSource.PLAYERS, 0.8f, 1.4f);
        }
    }

    // ---- Waves ----

    /** What the next wave holds (for the preview and for the queue). */
    private static List<int[]> plan(Run run, int wave) {
        List<int[]> out = new ArrayList<>();
        int lanes = run.layout.lanes.size();
        double budget = (BUDGET_BASE[run.diff] + wave * BUDGET_GROW[run.diff]) * (1 + CREW_BUDGET * (run.crewSize - 1));
        if (wave % 3 == 0) {
            out.add(new int[]{CAPTAIN, RNG.nextInt(lanes)});
            budget -= COST[CAPTAIN];
        }
        List<Integer> kinds = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        for (int k = 0; k < UNLOCK.length; k++) {
            if (WEIGHT[k] == 0 || wave < UNLOCK[k]) continue;
            if (k == ILLUSIONER && run.diff < 2) continue;
            kinds.add(k);
            // Heavy raiders get more common as the waves go on.
            weights.add(k >= SAPPER ? (int) Math.round(WEIGHT[k] * (1 + wave / 6.0)) : WEIGHT[k]);
        }
        int total = 0;
        for (int w : weights) total += w;
        int lane = RNG.nextInt(lanes);
        while (budget >= 1 && total > 0) {
            int r = RNG.nextInt(total), k = kinds.get(0);
            for (int i = 0; i < kinds.size(); i++) {
                r -= weights.get(i);
                if (r < 0) {
                    k = kinds.get(i);
                    break;
                }
            }
            if (COST[k] > budget) k = PILLAGER;
            out.add(new int[]{k, lane});
            budget -= COST[k];
            lane = (lane + 1 + (RNG.nextInt(3) == 0 ? 1 : 0)) % lanes;
        }
        Collections.shuffle(out, RNG);
        // Cheap raiders lead, heavies come behind them (a stable sort keeps the shuffle inside each kind).
        out.sort(Comparator.comparingDouble(a -> COST[a[0]]));
        return out;
    }

    private static void startWave(ServerLevel l, Run run) {
        run.wave++;
        run.phase = WAVE;
        run.placedCount.clear();
        run.queue.clear();
        run.queue.addAll(plan(run, run.wave));
        int mid = (run.waves() + 1) / 2;
        if (run.wave == mid) run.queue.add(Math.min(run.queue.size(), run.queue.size() * 2 / 3), new int[]{HEXMOTHER, RNG.nextInt(run.layout.lanes.size())});
        if (run.wave == run.waves()) {
            int lane = RNG.nextInt(run.layout.lanes.size());
            int at = Math.min(run.queue.size(), run.queue.size() / 3);
            run.queue.add(at, new int[]{IRONHIDE, lane});
            run.queue.add(at, new int[]{WARLORD, lane});
        }
        run.waveTotal = run.queue.size();
        // Preview by lane.
        int[] per = new int[3];
        for (int[] q : run.queue) per[run.layout.lanes.get(q[1]).index]++;
        StringBuilder sb = new StringBuilder();
        for (SiegeMap.Lane ln : run.layout.lanes) {
            if (sb.length() > 0) sb.append("§7, ");
            sb.append(ln.name()).append(" §f").append(per[ln.index]);
        }
        for (ServerPlayer p : inside(run)) {
            Announce.title(p, run.wave == run.waves() ? "§4§lTHE LAST WAVE" : "§c§lWAVE " + run.wave, "§7" + sb, 5, 50, 10);
            Lobby.msg(p, "§c§lWave " + run.wave + "/" + run.waves() + " §7- " + sb + (run.wave == mid ? " §5(Hexmother Vael is with them!)" : "")
                    + (run.wave == run.waves() ? " §6(Warlord Grimbald leads them!)" : ""));
            p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 0.8f, 0.6f);
        }
        if (run.wave == run.waves() && run.bossBar == null) {
            run.bossBar = new ServerBossEvent(UUID.randomUUID(), Component.literal("§6§lWarlord Grimbald"), BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10);
            run.bossBar.setVisible(false);
            for (ServerPlayer p : inside(run)) run.bossBar.addPlayer(p);
        }
    }

    private static void spawnFromQueue(ServerLevel l, Run run) {
        int cap = ALIVE_CAP[run.diff] + 6 * (run.crewSize - 1);
        int[] perLane = new int[run.layout.lanes.size()];
        // Late in a long wave the camps empty faster.
        int rate = SPAWN_PER_SECOND[run.diff] + (ticks - run.phaseEnd > 20 * 180 ? 1 : 0);
        Iterator<int[]> it = run.queue.iterator();
        while (it.hasNext() && run.raiders.size() < cap) {
            int[] q = it.next();
            if (perLane[q[1]] >= rate) continue;
            perLane[q[1]]++;
            it.remove();
            spawnRaider(l, run, q[0], q[1]);
        }
    }

    static Mob spawnRaider(ServerLevel l, Run run, int kind, int laneIdx) {
        SiegeMap.Lane lane = run.layout.lanes.get(laneIdx);
        BlockPos at = lane.spawns.get(RNG.nextInt(lane.spawns.size()));
        return spawnRaiderAt(l, run, kind, laneIdx, at, 1);
    }

    static Mob spawnRaiderAt(ServerLevel l, Run run, int kind, int laneIdx, BlockPos at, int wp) {
        EntityType<? extends Mob> type = switch (kind) {
            case VINDICATOR, SAPPER, WARLORD -> EntityTypes.VINDICATOR;
            case WITCH -> EntityTypes.WITCH;
            case EVOKER, HEXMOTHER -> EntityTypes.EVOKER;
            case RAVAGER, IRONHIDE -> EntityTypes.RAVAGER;
            case ILLUSIONER -> EntityTypes.ILLUSIONER;
            default -> EntityTypes.PILLAGER;
        };
        Mob m = type.create(l, EntitySpawnReason.EVENT);
        if (m == null) return null;
        m.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, RNG.nextFloat() * 360f, 0f);
        m.finalizeSpawn(l, l.getCurrentDifficultyAt(at), EntitySpawnReason.EVENT, null);
        double hp = HEALTH[run.diff] + CREW_HEALTH * (run.crewSize - 1);
        boost(m.getAttribute(Attributes.MAX_HEALTH), "siege_health", hp);
        boost(m.getAttribute(Attributes.ATTACK_DAMAGE), "siege_damage", DAMAGE[run.diff]);
        AttributeInstance follow = m.getAttribute(Attributes.FOLLOW_RANGE);
        if (follow != null) follow.setBaseValue(40);
        for (EquipmentSlot s : EquipmentSlot.values()) m.setDropChance(s, 0f);
        switch (kind) {
            case SAPPER -> {
                m.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.TNT));
                m.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 3600, 0));
                m.setCustomName(Component.literal("§cSapper"));
            }
            case CAPTAIN -> {
                m.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.BANNER.pick(DyeColor.GRAY)));
                m.setCustomName(Component.literal("§6Banner Captain"));
                m.setCustomNameVisible(true);
            }
            case HEXMOTHER -> bossStats(m, HEX_HP[run.diff] * BOSS_CREW[run.crewSize - 1], 1.3, "§5§lHexmother Vael");
            case WARLORD -> {
                bossStats(m, WARLORD_HP[run.diff] * BOSS_CREW[run.crewSize - 1], 1.6, "§6§lWarlord Grimbald");
                m.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_AXE));
                m.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 20 * 3600, 0));
            }
            case IRONHIDE -> bossStats(m, IRONHIDE_HP[run.diff] * BOSS_CREW[run.crewSize - 1], 1.35, "§8§lIronhide");
            default -> {}
        }
        m.setHealth(m.getMaxHealth());
        m.setPersistenceRequired();
        m.addTag(RAIDER_TAG);
        Raider r = new Raider(kind, laneIdx);
        r.wp = wp;
        r.lastX = m.getX();
        r.lastZ = m.getZ();
        r.nextAbility = ticks + 20L * (kind == HEXMOTHER ? HEX_EVERY : 5);
        r.nextRally = ticks + 20L * RALLY_EVERY;
        run.raiders.put(m.getUUID(), r);
        MOB_RUN.put(m.getUUID(), run);
        l.addFreshEntity(m);
        if (kind == WARLORD) {
            run.warlord = m.getUUID();
            run.nextHorn = ticks + HORN_EVERY[run.diff] * 20L;
            if (run.bossBar != null) run.bossBar.setVisible(true);
            for (ServerPlayer p : inside(run)) {
                Announce.title(p, "§6§lWARLORD GRIMBALD", "§7from the " + run.layout.lanes.get(laneIdx).name() + " §7road - don't let him reach the Hearth!", 10, 70, 20);
                p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 0.7f, 0.6f);
            }
        } else if (kind == IRONHIDE) run.ironhide = m.getUUID();
        else if (kind == HEXMOTHER) {
            run.hexmother = m.getUUID();
            for (ServerPlayer p : inside(run)) Announce.title(p, "§5§lHEXMOTHER VAEL", "§7on the " + run.layout.lanes.get(laneIdx).name() + " §7road - she cracks towers", 10, 60, 15);
        }
        return m;
    }

    private static void bossStats(Mob m, double hp, double scale, String name) {
        AttributeInstance a = m.getAttribute(Attributes.MAX_HEALTH);
        if (a != null) a.setBaseValue(Math.min(1024, hp));
        AttributeInstance sc = m.getAttribute(Attributes.SCALE);
        if (sc != null) sc.setBaseValue(scale);
        AttributeInstance kb = m.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (kb != null) kb.setBaseValue(0.8);
        m.setCustomName(Component.literal(name));
        m.setCustomNameVisible(true);
    }

    private static void boost(AttributeInstance a, String id, double amount) {
        if (a == null || amount <= 0) return;
        a.addPermanentModifier(new AttributeModifier(Identifier.fromNamespaceAndPath(Skyserver.MOD_ID, id), amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
    }

    /** Every second: walk the road, plunder the Hearth, abilities, smash blocks in the way. */
    private static void raiders(ServerLevel l, Run run) {
        for (Map.Entry<UUID, Raider> e : new ArrayList<>(run.raiders.entrySet())) {
            UUID id = e.getKey();
            Raider r = e.getValue();
            Entity ent = l.getEntity(id);
            if (!(ent instanceof Mob m) || !m.isAlive()) {
                run.raiders.remove(id);
                MOB_RUN.remove(id);
                continue;
            }
            if (m.getY() < F - 12) { // fell off the plateau
                m.discard();
                run.raiders.remove(id);
                MOB_RUN.remove(id);
                continue;
            }
            SiegeMap.Lane lane = run.layout.lanes.get(r.lane);
            // The Hearth.
            if (run.layout.hearthDist(m.getX(), m.getZ()) <= 3.2 && m.getY() < F + 2.5) {
                if (r.kind == SAPPER) sapperBlast(l, run, m);
                else plunder(l, run, m, r);
                if (run.over) return;
                continue;
            }
            // Kind abilities.
            switch (r.kind) {
                case SAPPER -> {
                    if (SiegeDefences.towerNear(run, m.position(), 2.8) != null || placedNear(run, m.blockPosition(), 2) != null) {
                        sapperBlast(l, run, m);
                        continue;
                    }
                }
                case WITCH -> {
                    if (ticks >= r.nextAbility) {
                        r.nextAbility = ticks + 100;
                        for (Mob o : raidersNear(l, run, m.position(), 6))
                            if (o != m && o.getHealth() < o.getMaxHealth()) {
                                o.heal(4f);
                                l.sendParticles(ParticleTypes.HAPPY_VILLAGER, o.getX(), o.getY() + 1.5, o.getZ(), 4, 0.3, 0.3, 0.3, 0);
                            }
                    }
                }
                case CAPTAIN -> {
                    for (Mob o : raidersNear(l, run, m.position(), 8)) {
                        o.addEffect(new MobEffectInstance(MobEffects.SPEED, 30, 0, false, false));
                        o.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 30, 0, false, false));
                    }
                }
                case EVOKER, HEXMOTHER -> {
                    if (ticks >= r.nextAbility) {
                        SiegeMap.Foundation f = SiegeDefences.towerNear(run, m.position(), r.kind == HEXMOTHER ? 14 : 10);
                        if (f != null) {
                            r.nextAbility = ticks + 20L * (r.kind == HEXMOTHER ? HEX_EVERY : 10);
                            SiegeDefences.fangs(l, m, f);
                            SiegeDefences.damageTower(l, run, f, r.kind == HEXMOTHER ? 15 : 8, KIND_NAMES[r.kind]);
                        }
                    }
                }
                case RAVAGER, IRONHIDE -> {
                    SiegeMap.Foundation f = SiegeDefences.towerNear(run, m.position(), 4.2);
                    if (f != null) {
                        SiegeDefences.damageTower(l, run, f, r.kind == IRONHIDE ? 18 : 10, KIND_NAMES[r.kind]);
                        l.playSound(null, m.getX(), m.getY(), m.getZ(), SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 0.6f, 0.6f);
                    }
                }
                case WARLORD -> warlordTick(l, run, m, r);
                default -> {}
            }
            // Movement: follow the road (melee raiders may fight what's down on the road with them).
            LivingEntity tgt = m.getTarget();
            boolean melee = r.kind == VINDICATOR || r.kind == SAPPER || r.kind == RAVAGER || r.kind == WARLORD || r.kind == IRONHIDE;
            if (tgt != null && (!tgt.isAlive() || melee && tgt.getY() > F + 1.5)) {
                m.setTarget(null);
                tgt = null;
            }
            boolean fighting = tgt != null && melee && m.distanceToSqr(tgt) < 16;
            // Ironhide hunts towers.
            BlockPos goal;
            if (r.kind == IRONHIDE) {
                SiegeMap.Foundation f = SiegeDefences.towerNear(run, m.position(), 14);
                goal = f != null ? f.rally : null;
            } else goal = null;
            if (goal == null) {
                if (r.wp >= lane.path.size()) r.wp = lane.path.size() - 1;
                BlockPos w = lane.path.get(r.wp);
                if (Math.hypot(m.getX() - w.getX() - 0.5, m.getZ() - w.getZ() - 0.5) < 2.5 && r.wp < lane.path.size() - 1) {
                    r.wp++;
                    w = lane.path.get(r.wp);
                }
                goal = w;
            }
            if (!fighting) m.getNavigation().moveTo(goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5, r.kind == RAVAGER || r.kind == IRONHIDE ? 0.9 : 1.0);
            // Stuck? Smash your blocks; or after a while, hop ahead.
            double moved = Math.hypot(m.getX() - r.lastX, m.getZ() - r.lastZ);
            r.lastX = m.getX();
            r.lastZ = m.getZ();
            if (moved < 0.4 && !fighting) r.still++;
            else r.still = 0;
            if (r.still >= 3) {
                BlockPos block = placedNear(run, m.blockPosition(), 2);
                if (block != null) {
                    smash(l, run, block, r.kind == RAVAGER || r.kind == IRONHIDE || r.kind == WARLORD ? BLOCK_HITS : 1);
                    r.still = 2;
                } else if (r.still >= 12) {
                    BlockPos w = lane.path.get(Math.min(lane.path.size() - 1, r.wp));
                    m.teleportTo(w.getX() + 0.5, w.getY(), w.getZ() + 0.5);
                    r.still = 0;
                }
            }
        }
    }

    private static List<Mob> raidersNear(ServerLevel l, Run run, Vec3 at, double r) {
        return l.getEntitiesOfClass(Mob.class, new AABB(at.x - r, at.y - 4, at.z - r, at.x + r, at.y + 4, at.z + r), o -> run.raiders.containsKey(o.getUUID()));
    }

    static BlockPos placedNear(Run run, BlockPos at, int r) {
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (long k : run.placed.keySet()) {
            BlockPos p = BlockPos.of(k);
            if (Math.abs(p.getX() - at.getX()) > r || Math.abs(p.getZ() - at.getZ()) > r || Math.abs(p.getY() - at.getY()) > 2) continue;
            double d = p.distSqr(at);
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    static void smash(ServerLevel l, Run run, BlockPos p, int hits) {
        Integer left = run.placed.get(p.asLong());
        if (left == null) return;
        left -= hits;
        l.sendParticles(ParticleTypes.CRIT, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 8, 0.3, 0.3, 0.3, 0.1);
        l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.GRAVEL_BREAK, SoundSource.BLOCKS, 1f, 0.7f);
        if (left <= 0) {
            run.placed.remove(p.asLong());
            l.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        } else run.placed.put(p.asLong(), left);
    }

    /** A raider reached the Hearth: it takes LEAK health and runs off (it's gone, no bounty). */
    private static void plunder(ServerLevel l, Run run, Mob m, Raider r) {
        double leak = LEAK[r.kind];
        m.discard();
        run.raiders.remove(m.getUUID());
        MOB_RUN.remove(m.getUUID());
        l.sendParticles(ParticleTypes.SMOKE, m.getX(), m.getY() + 1, m.getZ(), 15, 0.4, 0.6, 0.4, 0.03);
        hurtHearth(l, run, leak, KIND_NAMES[r.kind] + (r.kind == WARLORD ? "" : " plundered the Hearth"));
    }

    static void hurtHearth(ServerLevel l, Run run, double amount, String why) {
        run.hearth -= amount;
        BlockPos h = run.layout.hearth;
        l.playSound(null, h.getX(), h.getY(), h.getZ(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2f, 0.5f);
        l.sendParticles(ParticleTypes.LARGE_SMOKE, h.getX() + 0.5, h.getY() + 1, h.getZ() + 0.5, 15, 0.6, 0.6, 0.6, 0.02);
        for (ServerPlayer p : inside(run)) Announce.actionBar(p, "§c§l-" + Math.round(amount) + " Hearth §7(" + why + ") §8| §f" + Math.max(0, Math.round(run.hearth)) + " left");
        if (run.hearth <= 0) lose(run, "§6[Captain Wren] §fThe Hearth's fallen - Hollowmere is lost. Back to the ship, all of you!");
    }

    /** A sapper's TNT: towers, your blocks, traps and players nearby take it. */
    static void sapperBlast(ServerLevel l, Run run, Mob m) {
        Vec3 at = m.position();
        m.discard();
        run.raiders.remove(m.getUUID());
        MOB_RUN.remove(m.getUUID());
        l.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y + 1, at.z, 1, 0, 0, 0, 0);
        l.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1.4f, 1f);
        for (SiegeMap.Foundation f : run.layout.foundations)
            if (f.built() && Math.hypot(f.center.getX() + 0.5 - at.x, f.center.getZ() + 0.5 - at.z) <= 4.5) SiegeDefences.damageTower(l, run, f, 35, "a Sapper");
        for (long k : new ArrayList<>(run.placed.keySet())) {
            BlockPos p = BlockPos.of(k);
            if (p.distToCenterSqr(at.x, at.y, at.z) <= 2.8 * 2.8) smash(l, run, p, BLOCK_HITS);
        }
        SiegeDefences.trapsBlown(l, run, at, 2.5);
        for (ServerPlayer p : inside(run)) {
            if (!active(p) || run.layout.inHall(p.getX(), p.getY(), p.getZ())) continue;
            double d = p.distanceToSqr(at);
            if (d > 16) continue;
            p.hurtServer(l, l.damageSources().magic(), (float) (8 * (1 - Math.sqrt(d) / 4.5)) + 1);
        }
        if (run.layout.hearthDist(at.x, at.z) <= 3.5) hurtHearth(l, run, LEAK[SAPPER], "a Sapper blew up at the Hearth");
    }

    private static void warlordTick(ServerLevel l, Run run, Mob m, Raider r) {
        if (run.bossBar != null) run.bossBar.setProgress(Math.max(0f, Math.min(1f, m.getHealth() / m.getMaxHealth())));
        if (ticks >= run.nextHorn) {
            run.nextHorn = ticks + HORN_EVERY[run.diff] * 20L * (run.fury ? 2 : 3) / 3;
            for (Mob o : raidersNear(l, run, m.position(), 24)) {
                o.addEffect(new MobEffectInstance(MobEffects.SPEED, 160, 0));
                o.addEffect(new MobEffectInstance(MobEffects.STRENGTH, 160, 0));
            }
            l.playSound(null, m.getX(), m.getY(), m.getZ(), SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 3f, 0.5f);
            for (ServerPlayer p : inside(run)) Announce.title(p, "", "§6§lWAR HORN! §7The raiders surge forward", 0, 30, 5);
        }
        if (ticks >= r.nextRally) {
            r.nextRally = ticks + RALLY_EVERY * 20L;
            BlockPos at = m.blockPosition();
            for (int k = 0; k < 3; k++) spawnRaiderAt(l, run, k < 2 ? VINDICATOR : PILLAGER, r.lane, at, r.wp);
            l.sendParticles(ParticleTypes.LARGE_SMOKE, m.getX(), m.getY() + 1, m.getZ(), 20, 1, 0.5, 1, 0.02);
        }
    }

    private static void vexCap(ServerLevel l, Run run) {
        int[] b = run.layout.box();
        List<Entity> vexes = l.getEntities((Entity) null, new AABB(b[0], F - 10, b[1], b[2], F + 40, b[3]), e -> e.getType() == EntityTypes.VEX);
        int cap = VEX_CAP + 2 * (run.crewSize - 1);
        for (int i = cap; i < vexes.size(); i++) vexes.get(i).discard();
    }

    private static void waveCleared(ServerLevel l, Run run) {
        int bonus = 25 + 5 * run.wave;
        run.emeralds += bonus;
        if (run.wave >= run.waves()) {
            win(run);
            return;
        }
        run.phase = BUILD;
        run.phaseEnd = ticks + BUILD_SECONDS[run.diff] * 20L;
        List<int[]> next = plan(run, run.wave + 1);
        Map<Integer, Integer> kinds = new TreeMap<>();
        for (int[] q : next) kinds.merge(q[0], 1, Integer::sum);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : kinds.entrySet()) {
            if (sb.length() > 0) sb.append("§7, ");
            sb.append("§f").append(e.getValue()).append(" ").append(KIND_NAMES[e.getKey()]).append(e.getValue() > 1 ? "s" : "");
        }
        for (ServerPlayer p : inside(run)) {
            Announce.title(p, "§a§lWAVE " + run.wave + " HELD", "§7+" + bonus + " emeralds §8| §7" + BUILD_SECONDS[run.diff] + "s to build", 5, 50, 10);
            Lobby.msg(p, "§a§lWave " + run.wave + " held! §7+§a" + bonus + " emeralds §7(war chest §a" + run.emeralds + "§7). Scouts report about: " + sb + "§7.");
        }
    }

    /** Ringing the Hearth's bell in a build phase starts the next wave now (+1 emerald per 2 seconds skipped). */
    private static void ringBell(ServerPlayer p, Run run) {
        ServerLevel l = level();
        BlockPos h = run.layout.hearth;
        l.playSound(null, h.getX(), h.getY(), h.getZ(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 2f, 1f);
        if (run.phase == WAVE) {
            tip(p, "§7The raiders are already here!");
            return;
        }
        long left = Math.max(0, (run.phaseEnd - ticks) / 20);
        int bonus = (int) (left / 2);
        run.emeralds += bonus;
        for (ServerPlayer m : inside(run)) Lobby.msg(m, "§6" + p.getName().getString() + " §7rang the Hearth bell - the raiders come now! §a+" + bonus + " emeralds §7for the early call.");
        startWave(l, run);
    }

    private static void mobDied(Entity e) {
        Run run = MOB_RUN.remove(e.getUUID());
        if (run == null || run.over) return;
        if (run.golems.containsKey(e.getUUID())) {
            SiegeDefences.golemDied(run, e.getUUID());
            return;
        }
        Raider r = run.raiders.remove(e.getUUID());
        if (r == null) return;
        int bounty = BOUNTY[r.kind];
        run.emeralds += bounty;
        if (bounty > 0) {
            ServerLevel l = (ServerLevel) e.level();
            l.sendParticles(ParticleTypes.HAPPY_VILLAGER, e.getX(), e.getY() + 1, e.getZ(), 6, 0.3, 0.4, 0.3, 0);
            for (ServerPlayer p : inside(run)) if (p.distanceToSqr(e) < 32 * 32) Announce.actionBar(p, "§a+" + bounty + " ◆ §7(" + KIND_NAMES[r.kind] + ") §8| §a" + run.emeralds);
        }
        if (r.kind == IRONHIDE) {
            run.ironhide = null;
            Entity w = run.warlord == null ? null : e.level() instanceof ServerLevel sl ? sl.getEntity(run.warlord) : null;
            if (w instanceof Mob wm && wm.isAlive()) {
                run.fury = true;
                wm.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 3600, 0));
                wm.addEffect(new MobEffectInstance(MobEffects.STRENGTH, 20 * 3600, 0));
                for (ServerPlayer p : inside(run)) Announce.title(p, "§6§lFURY", "§7Ironhide fell - the Warlord is enraged!", 5, 50, 10);
            }
        }
        if (r.kind == WARLORD) {
            run.warlord = null;
            if (run.bossBar != null) run.bossBar.setVisible(false);
            for (ServerPlayer p : inside(run)) Announce.title(p, "§6§lTHE WARLORD FALLS", "§7Clear the rest of the wave!", 5, 50, 10);
        }
        if (r.kind == HEXMOTHER) {
            run.hexmother = null;
            for (ServerPlayer p : inside(run)) Lobby.msg(p, "§5Hexmother Vael is beaten! §a+" + bounty + " emeralds.");
        }
    }

    // =====================================================================
    // Op test mode (ExpeditionTest, /ss test siege)
    // =====================================================================

    static String startTest(List<ServerPlayer> crew, int d) {
        for (ServerPlayer p : crew)
            if (runOf(p.getUUID()) != null || musterOf(p.getUUID()) != null) return p.getName().getString() + " is already on a Siege trip.";
        ServerLevel l = level();
        if (l == null) return "The Siege world isn't loaded.";
        if (RUNS.size() >= MAX_RUNS + 2) return "Too many sieges at once - try again soon.";
        ServerPlayer lead = crew.get(0);
        Islands.Island is = Islands.islandOf(lead.getUUID());
        Run run = new Run(runCounter++, d, is == null ? -1 : is.id, lead.getUUID());
        run.test = true;
        for (ServerPlayer p : crew) run.crew.add(p.getUUID());
        startLayout(l, run);
        return null;
    }

    private static void testHelp(ServerPlayer p) {
        Lobby.msg(p, "§6§l[TEST TRIP] §7No fare taken, no rewards. Op commands: §e/siege admin skip §7(end this wave / the build phase), §e/siege admin wave <n> §7(jump to a wave), "
                + "§e/siege admin emeralds <n>§7, §e/siege admin god§7, §e/siege admin time <min>§7, §e/siege admin end§7.");
    }

    private static Run testRun(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null || !run.test || run.building || run.over) {
            Lobby.msg(p, "§7That only works on a test trip (§e/ss test siege <difficulty> [players]§7).");
            return null;
        }
        return run;
    }

    private static void clearRaiders(ServerLevel l, Run run) {
        for (UUID id : new ArrayList<>(run.raiders.keySet())) {
            Entity e = l.getEntity(id);
            if (e != null) e.discard();
            MOB_RUN.remove(id);
        }
        run.raiders.clear();
        run.queue.clear();
        run.warlord = run.ironhide = run.hexmother = null;
    }

    static void testSkip(ServerPlayer p) {
        Run run = testRun(p);
        if (run == null) return;
        ServerLevel l = level();
        if (run.phase == WAVE) {
            clearRaiders(l, run);
            Lobby.msg(p, "§6[Test] §7Wave " + run.wave + " cleared.");
            waveCleared(l, run);
        } else {
            run.phaseEnd = ticks;
            Lobby.msg(p, "§6[Test] §7Build phase over.");
        }
    }

    static void testWave(ServerPlayer p, int wave) {
        Run run = testRun(p);
        if (run == null) return;
        ServerLevel l = level();
        clearRaiders(l, run);
        run.wave = Math.max(0, Math.min(run.waves(), wave) - 1);
        run.phase = BUILD;
        run.phaseEnd = ticks + 100;
        Lobby.msg(p, "§6[Test] §7Wave " + (run.wave + 1) + " starts in 5 seconds.");
    }

    static void testEmeralds(ServerPlayer p, int n) {
        Run run = testRun(p);
        if (run == null) return;
        run.emeralds = n;
        Lobby.msg(p, "§6[Test] §7War chest set to " + n + " emeralds.");
    }

    static void testGod(ServerPlayer p) {
        Run run = testRun(p);
        if (run == null) return;
        run.god = !run.god;
        Lobby.msg(p, "§6[Test] §7God mode " + (run.god ? "§aON" : "§cOFF") + "§7.");
    }

    static void testTime(ServerPlayer p, int minutes) {
        Run run = testRun(p);
        if (run == null) return;
        run.timeLimit = (int) ((ticks - run.startTick) / 20) + minutes * 60;
        run.warned = 0;
        Lobby.msg(p, "§6[Test] §7" + minutes + " minutes left.");
    }

    // =====================================================================
    // Winning and losing
    // =====================================================================

    private static boolean roll(int pct) {
        return RNG.nextInt(100) < pct;
    }

    private static void win(Run run) {
        if (run.over || run.won) return;
        run.won = true;
        int d = run.diff;
        if (run.test) {
            for (ServerPlayer m : inside(run))
                Lobby.msg(m, "§6§lTEST WIN! §7(" + DIFF_NAMES[d] + ", crew of " + run.crewSize + ", Hearth " + Math.round(run.hearth) + "/" + Math.round(run.hearthMax) + ", "
                        + ((ticks - run.startTick) / 20 / 60) + " min) §8No rewards on a test trip.");
            Lobby.runLaterTicks(5 * 20, () -> Safe.run("siege test home", () -> {
                for (ServerPlayer m : inside(run)) if (!DOWNED.containsKey(m.getUUID())) extract(m, "§6[Captain Wren] §fTest over, captain.");
                endRun(run, "test win");
            }));
            return;
        }
        for (ServerPlayer m : inside(run)) {
            if (DOWNED.containsKey(m.getUUID())) continue;
            UUID id = m.getUUID();
            long cash = Math.round(PRICES[d] * CLEAR_CASH);
            Economy.add(server, id, m.getName().getString(), cash);
            StringBuilder got = new StringBuilder("§6§lHOLLOWMERE HOLDS! §7You got §6" + Economy.format(cash));
            int kt = KEY_TIER[d];
            Keys.reward(server, id, kt, 1, "(Hollowmere Siege)");
            got.append("§7, ").append(Keys.COLORS[kt]).append(Keys.NAMES[kt]).append(" Key");
            Tokens.add(id, Tokens.SHARDS, SHARDS[d]);
            got.append("§7, §d").append(SHARDS[d]).append(" shards");
            BattlePass.addPassXp(m, PASS_XP[d]);
            Levels.addXp(server, m, XP[d]);
            got.append("§7, §b").append(PASS_XP[d]).append(" pass XP");
            // The totem (with Totem Marks as a safety net).
            int marks = Tokens.count(id, MARK);
            boolean totem = marks >= MARKS_FOR_TOTEM || roll(TOTEM_CHANCE[d]);
            if (totem) {
                EndRewards.give(m, new ItemStack(Items.TOTEM_OF_UNDYING));
                if (marks > 0) Tokens.add(id, MARK, -marks);
                got.append("§7, §e§la TOTEM OF UNDYING!").append(marks >= MARKS_FOR_TOTEM ? " §8(Totem Marks)" : "");
                if (d == 3 && roll(NIGHTMARE_SECOND_TOTEM)) {
                    EndRewards.give(m, new ItemStack(Items.TOTEM_OF_UNDYING));
                    got.append(" §e§land a second one!");
                }
            } else {
                Tokens.add(id, MARK, 1);
                got.append(" §8(no totem - Totem Mark " + Math.min(MARKS_FOR_TOTEM, marks + 1) + "/" + MARKS_FOR_TOTEM + ")");
            }
            if (roll(SENTRY_CHANCE[d])) {
                EndRewards.give(m, EndRewards.trim("sentry"));
                got.append("§7, §fthe Sentry trim!");
            }
            if (roll(VEX_CHANCE[d])) {
                EndRewards.give(m, EndRewards.trim("vex"));
                got.append("§7, §bthe Vex trim!");
            }
            if (roll(BOOK_CHANCE[d])) {
                int which = RNG.nextInt(3);
                ItemStack book = switch (which) {
                    case 0 -> EndRewards.book(server, Enchantments.MULTISHOT, 1);
                    case 1 -> EndRewards.book(server, Enchantments.PIERCING, Math.min(4, 2 + d / 2 + RNG.nextInt(2)));
                    default -> EndRewards.book(server, Enchantments.QUICK_CHARGE, Math.min(3, 1 + d / 2 + RNG.nextInt(2)));
                };
                EndRewards.give(m, book);
                got.append("§7, §ba ").append(which == 0 ? "Multishot" : which == 1 ? "Piercing" : "Quick Charge").append(" book");
            }
            EndRewards.give(m, new ItemStack(Items.EMERALD, EMERALD_ITEMS[d] + RNG.nextInt(5)));
            got.append("§7, emeralds");
            if (roll(SADDLE_CHANCE)) {
                EndRewards.give(m, new ItemStack(Items.SADDLE));
                got.append("§7, a saddle");
            }
            if (d == 3) {
                PlayerProfile prof = PlayerCache.get(m);
                if (prof.owned.add(TITLE)) {
                    prof.touch();
                    got.append("§7, §6§lthe title ").append(Progression.cosmeticName(TITLE));
                }
            }
            PlayerStats.add(m, "siege_win", 1);
            Charts.stamp(m, "siege_" + d);
            Lobby.msg(m, got.toString());
        }
        server.getPlayerList().broadcastSystemMessage(Component.literal("§6§l✦ §e" + names(run) + " §7held Hollowmere against a " + DIFF_COLORS[d] + DIFF_NAMES[d]
                + " §7siege and broke Warlord Grimbald!"), false);
        for (ServerPlayer m : inside(run)) Lobby.msg(m, "§7Wren brings everyone home in 10 seconds.");
        Lobby.runLaterTicks(10 * 20, () -> Safe.run("siege win home", () -> {
            for (ServerPlayer m : inside(run)) if (!DOWNED.containsKey(m.getUUID())) extract(m, "§6[Captain Wren] §fHollowmere won't forget this - home we go!");
            endRun(run, "the siege was won");
        }));
    }

    private static void lose(Run run, String msg) {
        if (run.over || run.lost || run.won) return;
        run.lost = true;
        boolean pay = !run.test && run.wave >= (run.waves() + 1) / 2;
        for (ServerPlayer m : inside(run)) {
            Announce.title(m, "§4§lHOLLOWMERE FALLS", "§7Wave " + run.wave + "/" + run.waves(), 10, 60, 20);
            if (pay && !run.ticket.contains(m.getUUID())) {
                long back = Math.round(PRICES[run.diff] * WAR_PAY);
                Economy.add(server, m.getUUID(), m.getName().getString(), back);
                Lobby.msg(m, "§6[Captain Wren] §fYou held past half way - here's §6" + Economy.format(back) + " §fwar pay for your trouble.");
            }
        }
        for (ServerPlayer m : inside(run)) extract(m, msg);
        endRun(run, "the siege was lost (wave " + run.wave + ")");
    }

    // =====================================================================
    // Going home, dying, revives
    // =====================================================================

    /** Siege-only items (traps) stay in Hollowmere. */
    private static void stripSiegeItems(ServerPlayer p) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (SiegeDefences.trapOf(inv.getItem(i)) >= 0) inv.setItem(i, ItemStack.EMPTY);
    }

    private static void sendHome(ServerPlayer p, Run run) {
        stripSiegeItems(p);
        if (run != null) {
            if (run.bar != null) run.bar.removePlayer(p);
            if (run.bossBar != null) run.bossBar.removePlayer(p);
        }
        Islands.Island own = Islands.islandOf(p.getUUID());
        Islands.Island is = own != null ? own : run == null ? null : Expedition.islandById(run.islandId);
        if (is == null) {
            Lobby.goToLobby(p);
            return;
        }
        Islands.Island host = run == null ? null : Expedition.islandById(run.islandId);
        if (host != null && host == own && WrenRoom.hasRoom(host)) {
            double[] l = WrenRoom.landing(host);
            p.teleportTo(Islands.level(), l[0], l[1], l[2], Set.of(), (float) l[3], 0f, true);
            Islands.sendBorder(p, host);
        } else Islands.teleportHome(p, is);
    }

    static void goHome(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null || run.layout == null) {
            Lobby.msg(p, "§7You're not in Hollowmere.");
            return;
        }
        if (!run.layout.inHall(p.getX(), p.getY(), p.getZ())) {
            Lobby.msg(p, "§7Go back to the §6town hall §7first.");
            return;
        }
        extract(p, "§6[Captain Wren] §fHome early? Fair enough, captain.");
    }

    static void extract(ServerPlayer p, String msg) {
        Run run = runOf(p.getUUID());
        UUID id = p.getUUID();
        DOWNED.remove(id);
        PROTECTED.remove(id);
        if (run != null) run.inside.remove(id);
        sendHome(p, run);
        p.resetFallDistance();
        p.clearFire();
        Lobby.msg(p, msg + " §7Everything you're carrying is yours.");
        if (run != null && !run.over && run.inside.isEmpty()) endRun(run, "everyone went home");
    }

    private static void dropAll(ServerPlayer p, ServerLevel level, Vec3 at) {
        stripSiegeItems(p);
        Inventory inv = p.getInventory();
        List<ItemStack> drops = new ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty()) drops.add(s.copy());
        }
        inv.clearContent();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() == EquipmentSlot.Type.HAND && slot != EquipmentSlot.OFFHAND) continue;
            ItemStack s = p.getItemBySlot(slot);
            if (s.isEmpty()) continue;
            drops.add(s.copy());
            p.setItemSlot(slot, ItemStack.EMPTY);
        }
        for (ItemStack s : drops) {
            ItemEntity e = new ItemEntity(level, at.x, at.y + 0.5, at.z, s);
            e.setDefaultPickUpDelay();
            e.setUnlimitedLifetime();
            e.setDeltaMovement((RNG.nextDouble() - 0.5) * 0.2, 0.2, (RNG.nextDouble() - 0.5) * 0.2);
            level.addFreshEntity(e);
        }
    }

    static void died(ServerPlayer p, String why) {
        Run run = runOf(p.getUUID());
        UUID id = p.getUUID();
        DOWNED.remove(id);
        PROTECTED.remove(id);
        ServerLevel level = (ServerLevel) p.level();
        boolean saved = EndRewards.useCharm(p);
        if (!saved) dropAll(p, level, p.position());
        p.setHealth(p.getMaxHealth());
        p.clearFire();
        p.removeAllEffects();
        p.getFoodData().setFoodLevel(20);
        p.resetFallDistance();
        p.setDeltaMovement(0, 0, 0);
        if (run != null) {
            run.inside.remove(id);
            for (ServerPlayer m : inside(run))
                Lobby.msg(m, "§c" + p.getName().getString() + " " + why + "! §7" + (saved ? "Their Recovery Charm saved their things." : "Their things are where they fell."));
        }
        Lobby.runLater(() -> Safe.run("siege send home", () -> {
            if (p.hasDisconnected()) return;
            sendHome(p, run);
            Lobby.msg(p, saved ? "§b§lYour Recovery Charm broke §7- you " + why + " but kept everything you carried."
                    : "§c§lYou " + why + " in Hollowmere §7and lost everything you were carrying.");
        }));
        if (run != null && !run.over && run.inside.isEmpty()) endRun(run, "nobody is left");
    }

    private static void loggedOut(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null || !isSiege(p.level())) {
            Muster mu = musterOf(p.getUUID());
            if (mu != null) {
                if (mu.leader.equals(p.getUUID())) MUSTERS.remove(mu);
                else mu.joined.remove(p.getUUID());
            }
            return;
        }
        DOWNED.remove(p.getUUID());
        PROTECTED.remove(p.getUUID());
        boolean safe = run.layout != null && run.layout.inHall(p.getX(), p.getY(), p.getZ());
        if (!safe && !EndRewards.useCharm(p)) {
            dropAll(p, (ServerLevel) p.level(), p.position());
            for (ServerPlayer m : inside(run)) if (m != p) Lobby.msg(m, "§c" + p.getName().getString() + " left the siege - their things are where they were.");
        }
        run.inside.remove(p.getUUID());
        sendHome(p, run);
        if (!run.over && run.inside.isEmpty()) endRun(run, "nobody is left");
    }

    private static long reviveCost(Run run) {
        return Math.round(PRICES[run.diff] * REVIVE_SHARE);
    }

    private static boolean canPayRevive(Run run, UUID id) {
        return !run.revived.contains(id) && Bank.spendable(server, id) >= reviveCost(run);
    }

    private static boolean teammateUp(Run run, UUID id) {
        for (ServerPlayer m : inside(run)) if (!m.getUUID().equals(id) && !DOWNED.containsKey(m.getUUID())) return true;
        return false;
    }

    private static boolean goDown(ServerPlayer p) {
        UUID id = p.getUUID();
        Run run = runOf(id);
        if (run == null) return false;
        boolean team = !run.teamReviveUsed && teammateUp(run, id);
        boolean paid = canPayRevive(run, id);
        if (!team && !paid) {
            if (!run.revived.contains(id)) Lobby.msg(p, "§7(A revive costs " + Economy.format(reviveCost(run)) + " - you didn't have enough.)");
            return false;
        }
        Downed d = new Downed(p.getX(), p.getY(), p.getZ(), team ? 0 : 1, ticks + (team ? TEAM_REVIVE_SECONDS : REVIVE_SECONDS) * 20L);
        DOWNED.put(id, d);
        p.setHealth(1f);
        p.clearFire();
        p.setDeltaMovement(0, 0, 0);
        p.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, (TEAM_REVIVE_SECONDS + REVIVE_SECONDS) * 20, 9, false, false));
        if (team) {
            Announce.title(p, "§c§lYOU'RE DOWN", "§7A teammate can pick you up (" + TEAM_REVIVE_SECONDS + "s)", 5, 80, 10);
            MutableComponent line = Component.literal("§c§lYou're down! §7A teammate has §f" + TEAM_REVIVE_SECONDS + " seconds §7to crouch next to you for "
                    + (TEAM_REVIVE_HOLD_TICKS / 20) + " seconds (the team's one pick-up this trip). ");
            if (paid) line.append(Expedition.button("§a[Revive now for " + Economy.format(reviveCost(run)) + "]", "/siege revive", "Pay and get up at full health")).append(Component.literal(" "));
            line.append(Expedition.button("§c[Give up]", "/siege giveup", "Die: drop everything you carry and go home"));
            p.sendSystemMessage(line);
            for (ServerPlayer m : inside(run)) {
                if (m == p) continue;
                Announce.title(m, "§c§l" + p.getName().getString() + " IS DOWN", "§7Crouch next to them for " + (TEAM_REVIVE_HOLD_TICKS / 20) + " seconds!", 5, 60, 10);
            }
        } else {
            offerPaid(p, run);
            for (ServerPlayer m : inside(run)) if (m != p) Lobby.msg(m, "§c" + p.getName().getString() + " is down! §7They have " + REVIVE_SECONDS + " seconds to revive.");
        }
        return true;
    }

    private static void offerPaid(ServerPlayer p, Run run) {
        long cost = reviveCost(run);
        Announce.title(p, "§c§lYOU'RE DOWN", "§7Revive for §6" + Economy.format(cost) + "§7? Click in chat (" + REVIVE_SECONDS + "s)", 5, 80, 10);
        p.sendSystemMessage(Component.literal("§7Once per trip you can pay to revive: full health, right here, nothing lost. ")
                .append(Expedition.button("§a§l[Revive for " + Economy.format(cost) + "]", "/siege revive", "Pay " + Economy.format(cost) + " and get back up"))
                .append(Component.literal(" "))
                .append(Expedition.button("§c§l[Give up]", "/siege giveup", "Die: drop everything you carry and go home")));
    }

    private static void standUp(ServerPlayer p, double share) {
        UUID id = p.getUUID();
        DOWNED.remove(id);
        p.removeEffect(MobEffects.SLOWNESS);
        p.clearFire();
        p.setHealth((float) Math.max(1.0, p.getMaxHealth() * share));
        p.getFoodData().setFoodLevel(20);
        p.resetFallDistance();
        PROTECTED.put(id, ticks + REVIVE_PROTECT_TICKS);
        p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 1f, 1f);
        ((ServerLevel) p.level()).sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1, p.getZ(), 40, 0.5, 0.8, 0.5, 0.3);
    }

    static void revive(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        Downed d = DOWNED.get(p.getUUID());
        if (run == null || d == null) {
            Lobby.msg(p, "§7You're not down.");
            return;
        }
        if (run.revived.contains(p.getUUID())) {
            Lobby.msg(p, "§cYou've already used your paid revive on this trip.");
            return;
        }
        long fromBank = Bank.takeWithBank(server, p.getUUID(), reviveCost(run));
        if (fromBank < 0) {
            Lobby.msg(p, "§cYou don't have " + Economy.format(reviveCost(run)) + " for the revive §7(wallet + bank).");
            if (d.phase == 1) died(p, "died");
            return;
        }
        if (fromBank > 0) Lobby.msg(p, "§7Revive paid: " + Economy.format(fromBank) + " of it came from your bank.");
        if (!run.test) TripSafety.money(p.getUUID(), "siege", run.islandId, reviveCost(run));
        run.revived.add(p.getUUID());
        standUp(p, 1.0);
        Announce.title(p, "§a§lREVIVED!", "§7Nothing can hurt you for " + (REVIVE_PROTECT_TICKS / 20) + " seconds", 5, 40, 10);
        for (ServerPlayer m : inside(run)) if (m != p) Lobby.msg(m, "§a" + p.getName().getString() + " is back up!");
    }

    static void giveUp(ServerPlayer p) {
        if (DOWNED.remove(p.getUUID()) == null) {
            Lobby.msg(p, "§7You're not down.");
            return;
        }
        died(p, "died");
    }

    private static void tickDowned() {
        if (DOWNED.isEmpty()) return;
        for (Map.Entry<UUID, Downed> e : new ArrayList<>(DOWNED.entrySet())) {
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            Downed d = e.getValue();
            Run run = runOf(e.getKey());
            if (p == null || run == null || !isSiege(p.level())) {
                DOWNED.remove(e.getKey());
                continue;
            }
            p.clearFire();
            if (Math.abs(p.getX() - d.x) > 0.3 || Math.abs(p.getZ() - d.z) > 0.3 || Math.abs(p.getY() - d.y) > 1.5) p.teleportTo(d.x, d.y, d.z);
            long left = Math.max(0, (d.deadline - ticks) / 20);
            if (d.phase == 0) {
                ServerPlayer helper = null;
                for (ServerPlayer m : inside(run)) {
                    if (m == p || DOWNED.containsKey(m.getUUID()) || !m.isShiftKeyDown()) continue;
                    if (m.distanceToSqr(p) <= TEAM_REVIVE_RANGE * TEAM_REVIVE_RANGE) {
                        helper = m;
                        break;
                    }
                }
                if (helper != null && !run.teamReviveUsed) {
                    d.hold++;
                    if (d.hold >= TEAM_REVIVE_HOLD_TICKS) {
                        run.teamReviveUsed = true;
                        standUp(p, TEAM_REVIVE_HEALTH);
                        for (ServerPlayer m : inside(run))
                            Lobby.msg(m, "§6" + helper.getName().getString() + " §apicked §6" + p.getName().getString() + " §aup! §7(The team's one pick-up this trip; paid revives still work.)");
                        continue;
                    }
                    if (d.hold % 5 == 0) {
                        String bar = "§6Picking up... §f" + (d.hold * 100 / TEAM_REVIVE_HOLD_TICKS) + "%";
                        Announce.actionBar(helper, bar + " §7(keep crouching)");
                        Announce.actionBar(p, bar);
                    }
                } else {
                    d.hold = 0;
                    if (ticks % 20 == 0) Announce.actionBar(p, "§c§lDOWN §7- a teammate can crouch next to you §f" + left + "s");
                }
                if (ticks >= d.deadline || run.teamReviveUsed) {
                    if (canPayRevive(run, e.getKey())) {
                        d.phase = 1;
                        d.hold = 0;
                        d.deadline = ticks + REVIVE_SECONDS * 20L;
                        offerPaid(p, run);
                    } else {
                        DOWNED.remove(e.getKey());
                        died(p, "died");
                    }
                }
                continue;
            }
            if (ticks >= d.deadline) {
                DOWNED.remove(e.getKey());
                died(p, "died");
                continue;
            }
            if (ticks % 20 == 0) Announce.actionBar(p, "§c§lDOWN §7- revive or give up in chat §f" + left + "s");
        }
    }

    // =====================================================================
    // Ending a trip
    // =====================================================================

    static void endRun(Run run, String why) {
        if (run == null || run.over) return;
        run.over = true;
        RUNS.remove(run);
        TripSafety.clearAll("siege", run.crew);
        ServerLevel l = level();
        for (UUID id : new ArrayList<>(run.inside)) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && isSiege(p.level())) sendHome(p, run);
        }
        for (UUID id : run.crew) DOWNED.remove(id);
        if (run.bar != null) run.bar.removeAllPlayers();
        if (run.bossBar != null) run.bossBar.removeAllPlayers();
        MOB_RUN.entrySet().removeIf(en -> en.getValue() == run);
        if (run.layout != null && run.layout.builder != null) run.layout.builder.release();
        if (l != null && run.layout != null) forceChunks(l, run, false);
        if (l != null && run.layout != null) {
            int[] b = run.layout.box();
            AABB box = new AABB(b[0], 0, b[1], b[2], 320, b[3]);
            for (Entity e : l.getEntities((Entity) null, box, e -> !(e instanceof Player))) e.discard();
        }
        Skyserver.LOGGER.info("[Siege] trip #{} over ({})", run.id, why);
    }

    private static void shutdown() {
        MUSTERS.clear();
        for (Run run : new ArrayList<>(RUNS)) {
            for (ServerPlayer p : inside(run)) extract(p, "§6[Captain Wren] §fThe server is going down - everyone home!");
            endRun(run, "server stopping");
        }
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    static List<ServerPlayer> inside(Run run) {
        List<ServerPlayer> out = new ArrayList<>();
        if (server == null) return out;
        for (UUID id : run.inside) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && isSiege(p.level())) out.add(p);
        }
        return out;
    }

    /** Keeps every chunk of the village loaded (or lets them go). */
    private static void forceChunks(ServerLevel l, Run run, boolean on) {
        if (run.forced == on) return;
        run.forced = on;
        int[] b = run.layout.box();
        for (int cx = b[0] >> 4; cx <= b[2] >> 4; cx++)
            for (int cz = b[1] >> 4; cz <= b[3] >> 4; cz++) l.setChunkForced(cx, cz, on);
    }

    private static String names(Run run) {
        List<String> n = new ArrayList<>();
        for (ServerPlayer p : inside(run)) n.add(p.getName().getString());
        return n.isEmpty() ? "A crew" : String.join(", ", n);
    }

    static void tip(ServerPlayer p, String text) {
        Announce.actionBar(p, text);
    }
}
