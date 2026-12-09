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
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Unit;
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
import net.minecraft.world.entity.LightningBolt;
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
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * 5.28: STORMREACH - the flight expedition. A sky archipelago inside a thunderstorm (StormMap).
 *
 * HOW A TRIP GOES
 *  - Talk to Captain Wren in his ship room -> Stormreach, pick a difficulty. The fare is CASH (a bit less than the
 *    Nether: $4,000 / $8,000 / $16,000 / $30,000) or a free Stormreach ticket, AND you bring your own firework
 *    rockets - at most ROCKET_CAP (24 / 20 / 16 / 12). Wren holds any extra and gives them back at home. Up to 3
 *    (island and faction mates) sail; everyone pays for their own place and gets their own loot and rewards.
 *  - Land on WREN'S SKY-DECK (nothing can hit you there). Wren RIGS YOUR CHESTPLATE with storm sails: it glides
 *    like an elytra for the whole trip (and can't wear out); no chestplate = a loaner glider. Both are taken back
 *    at the end. Step on the LAUNCH PLATE (copper, the bow of the deck) to be flung out; press jump in the air to
 *    open your glider.
 *  - VAULT ISLES: land on an isle and its STORM VAULT wakes - 2 / 2 / 3 / 3 waves of storm guards (zombies,
 *    strays, bogged, spiders, BREEZES - who blow you off the edge). Beat every wave: the vault chest opens (your
 *    own chest - take your loot out). Every vault isle must be opened before the Eye unseals.
 *  - SUPPLY BUOYS: touch the barrel once per trip for a few rockets.
 *  - THE STORM: LIGHTNING strikes where you WILL be (a crackle marks the spot 1.5 s first - keep moving, or stand
 *    near an isle's lightning rod, or under cover). GUST WALLS shove you sideways between some isles. UPDRAFTS
 *    beside every isle lift you for free. PHANTOM FLOCKS hunt players in the air.
 *  - FALLING into the void doesn't kill you: Wren's crew fishes you back to the last isle you stood on - but it
 *    costs a chunk of health and time off the clock.
 *  - Placed blocks are torn away by the storm after BLOCK_LIFE seconds, and each player can place only a few.
 *  - THE EYE OF THE STORM: once every vault is open the wind round the Eye drops. Land on a platform and the
 *    TEMPEST WARDEN (a giant breeze) wakes on the spire: GALE SLAM (crouch to hold on), LIGHTNING CROWN, SQUALLS
 *    of breezes, and platforms TORN LOOSE (they grow back). Enrages after a while.
 *  - Beat it: a little cash (15% of the fare), keys, shards, pass XP, a Wren's Charts stamp - and CHANCES at the
 *    big prizes: ELYTRA (the only place to get one; guaranteed on Nightmare), HEAVY CORE (+2% Storm Favor for
 *    every clear without one), the FLOW and BOLT trims, and a Wind Burst / Density / Breach book.
 *  - Dying drops what you carry where you fell (into the void = gone; a Recovery Charm saves it). Downed first if a
 *    teammate can pick you up (once per team) or you can pay the revive (once per player). No player-vs-player.
 */
public final class Stormreach {
    private Stormreach() {}

    public static final ResourceKey<Level> DIM = ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath(Skyserver.MOD_ID, "stormreach"));
    public static final String[] DIFF_NAMES = Tokens.DIFF_NAMES;
    public static final String[] DIFF_COLORS = {"§a", "§e", "§c", "§4"};

    // ---- Every number (index 0 Easy .. 3 Nightmare) ----
    /** The fare (cash; a free ticket works instead). A bit under the Nether's: fewer rewards, only chances at big ones. */
    static final long[] PRICES = {4_000, 8_000, 16_000, 30_000};
    /** Cash back on a clear: this share of the fare. */
    static final double CLEAR_CASH = 0.15;
    /** Most firework rockets a player may bring (Wren holds the rest until you're home). */
    static final int[] ROCKET_CAP = {24, 20, 16, 12};
    /** Rockets from a supply buoy (once per player per buoy). */
    static final int[] BUOY_ROCKETS = {4, 3, 3, 2};
    /** Time limits (seconds), longer with a crew. */
    static final int[] TIME_LIMITS = {25 * 60, 30 * 60, 35 * 60, 40 * 60};
    static final double[] TIME_MULT = {1.0, 1.2, 1.35};
    static final int CREW_MAX = 3, MUSTER_SECONDS = 30, MAX_RUNS = 4;
    /** Vault waves per isle, guards per wave (+1 per extra player), most guards alive on one isle. */
    static final int[] ISLE_WAVES = {2, 2, 3, 3}, WAVE_SIZE = {3, 4, 5, 6};
    static final int ISLE_CAP = 12, WAVE_SECONDS = 35, NEXT_WAVE_DELAY = 60;
    static final double[] HEALTH = {0.2, 0.4, 0.75, 1.3}, DAMAGE = {0.1, 0.3, 0.6, 1.0};
    static final double CREW_HEALTH = 0.70, CREW_DAMAGE = 0.10;
    /** Lightning: seconds between strikes at each player, damage, blast radius, warning ticks, safe distance from a rod. */
    static final int[] LIGHTNING_EVERY = {14, 11, 9, 7};
    static final float[] LIGHTNING_DAMAGE = {5, 7, 9, 11};
    static final double LIGHTNING_RADIUS = 2.6, LIGHTNING_ROD_SAFE = 6.0;
    static final int LIGHTNING_WARN = 30;
    /** Phantom flocks: seconds between flocks, phantoms per flier, most alive (+2 per extra player). */
    static final int[] PHANTOM_EVERY = {90, 50, 40, 32}, PHANTOMS = {1, 1, 2, 3}, PHANTOM_CAP = {2, 3, 5, 7};
    /** Updraft lift per 2 ticks, top speed. */
    static final double UPDRAFT_LIFT = 0.16, UPDRAFT_MAX = 1.0;
    /** Void rescue: share of max health taken, seconds taken off the clock. */
    static final double[] RESCUE_HP = {0.25, 0.30, 0.35, 0.40};
    static final int[] RESCUE_TIME = {20, 30, 40, 50};
    /** Blocks each player may place on the whole trip; how long a placed block lasts (seconds). */
    static final int[] BLOCKS_PER_TRIP = {32, 24, 16, 12};
    static final int BLOCK_LIFE = 20;
    // ---- The Tempest Warden ----
    static final double[] BOSS_HP = {300, 450, 650, 900};
    static final double[] BOSS_CREW = {1.0, 1.75, 2.3};
    static final int[] GALE_EVERY = {20, 17, 14, 12}, CROWN_EVERY = {16, 14, 12, 10}, TEAR_EVERY = {40, 35, 30, 25};
    static final int SQUALL_EVERY = 30, TEAR_WARN = 60, TEAR_REGROW = 25, GALE_WARN = 30;
    static final int[] SQUALL_CAP = {1, 2, 2, 3};
    static final int[] ENRAGE = {390, 510, 660, 840};
    static final double GALE_RANGE = 14, GALE_PUSH = 1.3, GALE_UP = 0.45;
    /** Revives: the team's one free pick-up, and a paid revive (once per player). */
    static final double REVIVE_SHARE = 0.20, TEAM_REVIVE_HEALTH = 0.5, TEAM_REVIVE_RANGE = 2.5;
    static final int TEAM_REVIVE_SECONDS = 30, REVIVE_SECONDS = 30, TEAM_REVIVE_HOLD_TICKS = 100, REVIVE_PROTECT_TICKS = 60;
    // ---- Rewards ----
    /** Elytra % on a clear (Nightmare = always). The ONLY place an elytra comes from. */
    static final int[] ELYTRA_CHANCE = {1, 4, 12, 100};
    /** Heavy core %, +FAVOR_STEP for every clear without one (Storm Favor), up to FAVOR_MAX extra. */
    static final int[] CORE_CHANCE = {3, 6, 10, 15};
    static final int FAVOR_STEP = 2, FAVOR_MAX = 30;
    static final int[] FLOW_CHANCE = {5, 10, 20, 35}, BOLT_CHANCE = {5, 10, 20, 35}, BOOK_CHANCE = {20, 30, 40, 55};
    static final int[] BREEZE_RODS = {2, 3, 4, 6};
    static final int[] KEY_TIER = {1, 2, 3, 3}, SHARDS = {4, 9, 18, 36}, PASS_XP = {280, 470, 750, 1_120}, XP = {140, 235, 375, 560};
    static final String GUARD_TAG = "storm_guard", WREN_TAG = "skyserver_storm_wren", GLIDER_TAG = "storm_glider", FAVOR = "storm_favor",
            TITLE = "title_stormbreaker", RIG = "ss_storm_rig", RIG_UNB = "ss_storm_unb";

    static final class Strike {
        final double x, y, z;
        final long at;
        final float damage;

        Strike(double x, double y, double z, long at, float damage) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.at = at;
            this.damage = damage;
        }
    }

    static final class Run {
        final int id, diff, islandId;
        final UUID leader;
        final List<UUID> crew = new ArrayList<>();
        final Set<UUID> inside = new LinkedHashSet<>();
        final Set<UUID> revived = new HashSet<>();
        /** Player-placed block -> the tick the storm tears it away. */
        final Map<Long, Long> placed = new HashMap<>();
        final Map<UUID, Integer> placedCount = new HashMap<>();
        /** Crew who came on a free ticket; crew who paid cash. */
        final Set<UUID> ticket = new HashSet<>();
        /** Rockets over the cap that Wren holds until you're home. */
        final Map<UUID, List<ItemStack>> held = new HashMap<>();
        StormMap.Layout layout;
        boolean building = true, over = false, teamReviveUsed = false, won = false;
        long startTick;
        int timeLimit, warned = 0, crewSize = 1;
        UUID wren, boss;
        /** Last isle each player stood on (for void rescues). */
        final Map<UUID, Integer> lastIsle = new HashMap<>();
        final Map<UUID, Long> nextStrike = new HashMap<>();
        final Map<UUID, Long> launched = new HashMap<>();
        final List<Strike> strikes = new ArrayList<>();
        final Set<UUID> phantoms = new HashSet<>();
        final Set<UUID> squall = new HashSet<>();
        long nextFlock, nextAmbient;
        boolean eyeOpen = false, bossUp = false, enraged = false;
        long bossSince, nextGale, galeAt = -1, nextCrown, nextSquall, nextTear, tearAt = -1;
        int tearing = -1;
        /** Torn platform -> tick it grows back. */
        final Map<Integer, Long> torn = new HashMap<>();
        ServerBossEvent bar;
        int rescues = 0;
        /** An op's test trip: no fare, no rewards, the test commands work. */
        boolean test = false, god = false;

        Run(int id, int diff, int islandId, UUID leader) {
            this.id = id;
            this.diff = diff;
            this.islandId = islandId;
            this.leader = leader;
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
    /** guard -> {run, isle or null} */
    private static final Map<UUID, Object[]> GUARD_OF = new HashMap<>();
    private static final Random RNG = new Random();
    private static long ticks = 0;
    private static int runCounter = 0;

    public static boolean isStorm(Level l) {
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

    // =====================================================================
    // Setup (from Expedition.init, before Lobby)
    // =====================================================================

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTING.register(s -> Safe.run("storm wipe", () -> {
            try {
                wipe(s);
            } catch (IOException e) {
                Skyserver.LOGGER.warn("Couldn't wipe the Stormreach world: {}", e.toString());
            }
        }));
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            if (s.getLevel(DIM) == null) Skyserver.LOGGER.error("Stormreach dimension skyserver:stormreach is missing (resources/data/skyserver/dimension/stormreach.json).");
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> Safe.run("storm stop", Stormreach::shutdown));
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            ticks++;
            if (MUSTERS.isEmpty() && RUNS.isEmpty() && DOWNED.isEmpty()) return;
            Safe.run("storm fast tick", Stormreach::fastTick);
            if (ticks % 20 == 0) for (Run r : new ArrayList<>(RUNS)) Safe.run("storm tick", () -> tick(r));
        });

        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer p) || p instanceof BotPlayer || !isStorm(p.level()) || runOf(p.getUUID()) == null) return true;
            if (p.getMainHandItem().is(Items.TOTEM_OF_UNDYING) || p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return true;
            if (DOWNED.containsKey(p.getUUID())) {
                p.setHealth(1f);
                return false;
            }
            Safe.run("storm death", () -> {
                if (!goDown(p)) died(p, "died");
            });
            return false;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!isStorm(entity.level())) return;
            Safe.run("storm mob death", () -> mobDied(entity));
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!isStorm(entity.level())) return true;
            if (entity.entityTags().contains(WREN_TAG)) return false;
            if (entity instanceof ServerPlayer p) {
                if (DOWNED.containsKey(p.getUUID())) return false;
                Long safe = PROTECTED.get(p.getUUID());
                if (safe != null) {
                    if (ticks < safe) return false;
                    PROTECTED.remove(p.getUUID());
                }
                if (source.getEntity() instanceof Player) return false; // no player-vs-player
                Run run = runOf(p.getUUID());
                if (run != null && run.test && run.god) return false;
                // The deck is safe from everything that hits you.
                return run == null || run.layout == null || source.getEntity() == null || !run.layout.inDeck(p.getX(), p.getY(), p.getZ());
            }
            return true;
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || !isStorm(level) || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            Run run = runOf(sp.getUUID());
            if (run == null || run.layout == null || sp.isCreative()) return InteractionResult.PASS;
            BlockPos pos = hit.getBlockPos();
            boolean main = hand == net.minecraft.world.InteractionHand.MAIN_HAND;
            for (StormMap.Isle isle : run.layout.isles) {
                if (isle.vault && pos.equals(isle.chest)) {
                    if (main) Safe.run("storm chest", () -> openChest(sp, run, isle));
                    return InteractionResult.SUCCESS;
                }
                if (!isle.vault && pos.equals(isle.barrel)) {
                    if (main) Safe.run("storm buoy", () -> buoy(sp, run, isle));
                    return InteractionResult.SUCCESS;
                }
            }
            ItemStack held = player.getItemInHand(hand);
            if (held.getItem() instanceof BlockItem) {
                int used = run.placedCount.getOrDefault(sp.getUUID(), 0);
                if (used >= BLOCKS_PER_TRIP[run.diff]) {
                    tip(sp, "§cThe storm won't let you build any more (" + BLOCKS_PER_TRIP[run.diff] + " blocks a trip).");
                    return InteractionResult.FAIL;
                }
                BlockPos target = level.getBlockState(pos).canBeReplaced() ? pos : pos.relative(hit.getDirection());
                if (run.layout.isMapBlock(target) || run.layout.inDeck(target.getX() + 0.5, target.getY(), target.getZ() + 0.5)) return InteractionResult.FAIL;
                Lobby.runLaterTicks(1, () -> Safe.run("storm place", () -> {
                    if (run.over) return;
                    if (!level.getBlockState(target).canBeReplaced()) {
                        run.placed.put(target.asLong(), ticks + BLOCK_LIFE * 20L);
                        int n = run.placedCount.merge(sp.getUUID(), 1, Integer::sum);
                        tip(sp, "§7Placed blocks blow away after " + BLOCK_LIFE + " s §8(" + n + "/" + BLOCKS_PER_TRIP[run.diff] + " this trip)");
                    }
                }));
            }
            return InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!isStorm(level) || !entity.entityTags().contains(WREN_TAG)) return InteractionResult.PASS;
            if (hand == net.minecraft.world.InteractionHand.MAIN_HAND && player instanceof ServerPlayer sp) Safe.run("storm wren", () -> talk(sp));
            return InteractionResult.SUCCESS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                isStorm(level) && entity.entityTags().contains(WREN_TAG) ? InteractionResult.FAIL : InteractionResult.PASS);
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, be) -> {
            if (!isStorm(level) || !(player instanceof ServerPlayer sp) || sp.isCreative()) return true;
            Run run = runOf(sp.getUUID());
            if (run == null || run.layout == null) return true;
            if (run.placed.remove(pos.asLong()) != null) return true;
            if (run.layout.isMapBlock(pos)) {
                tip(sp, "§7The storm-stone won't budge.");
                return false;
            }
            return true;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> Safe.run("storm logout", () -> loggedOut(handler.player)));
        // A rigged chestplate or a loaner glider that somehow got home (crash, odd logout) is put right on join.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> Safe.run("storm join", () -> {
            ServerPlayer p = handler.getPlayer();
            if (!isStorm(p.level()) || runOf(p.getUUID()) == null) unrigAll(p);
        }));

        CommandRegistrationCallback.EVENT.register((d, r, e) -> d.register(Commands.literal("storm")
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
                        .then(Commands.literal("eye").executes(c -> { testEye(c.getSource().getPlayerOrException(), false); return 1; }))
                        .then(Commands.literal("boss").executes(c -> { testEye(c.getSource().getPlayerOrException(), true); return 1; }))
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
                            c.getSource().sendSuccess(() -> Component.literal("Ended " + n + " Stormreach trip(s)."), true);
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
        Skyserver.LOGGER.info("Stormreach world wiped (a new storm is built for every trip).");
    }

    // =====================================================================
    // Wren's menu button, the difficulty menu, the muster
    // =====================================================================

    public static ItemStack islandButton(ServerPlayer p) {
        Run mine = runOf(p.getUUID());
        String state = mine != null ? "§eYou're in the storm" : MUSTERS.size() + RUNS.size() >= MAX_RUNS ? "§cWren's sky-crew is busy - try soon" : "§eClick to choose a difficulty";
        int favor = Math.min(FAVOR_MAX, Tokens.count(p.getUUID(), FAVOR) * FAVOR_STEP);
        return Stacks.named(new ItemStack(Items.ELYTRA), "§f§lStormreach Expedition",
                "§7Fly a broken sky through a thunderstorm!", "§7Open every Storm Vault, then beat the", "§7§lTempest Warden §7in the Eye of the Storm.",
                "§7Fare: " + DIFF_COLORS[0] + k(PRICES[0]) + " " + DIFF_COLORS[1] + k(PRICES[1]) + " " + DIFF_COLORS[2] + k(PRICES[2]) + " " + DIFF_COLORS[3] + k(PRICES[3])
                        + " §7+ your own rockets",
                "§7Prizes: §dElytra §7(only here!), §8heavy core§7,", "§7Flow / Bolt trims, wind books.",
                favor > 0 ? "§bStorm Favor: +" + favor + "% heavy core chance" : "§8Storm Favor: +2% heavy core per clear without one",
                "§7Up to " + CREW_MAX + " sail (island or faction mates).", "§c§lDying loses everything you carry!", state);
    }

    private static String k(long v) {
        return v % 1000 == 0 ? "$" + (v / 1000) + "k" : "$" + (v / 100) / 10.0 + "k";
    }

    public static void openMenu(ServerPlayer p) {
        Islands.Island is = Islands.islandOf(p.getUUID());
        if (is == null) {
            Lobby.msg(p, "§cYou need a Sky Island first.");
            return;
        }
        LockedMenu.open(p, "§8Stormreach Expedition", 3, (id, inv, box, v) -> new DiffMenu(id, inv, box, v));
    }

    static final class DiffMenu extends LockedMenu {
        private static final int[] DIFFS = {10, 12, 14, 16};
        private static final int HELP = 22;

        DiffMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
            super(id, inv, box, 3, viewer);
            net.minecraft.world.item.Item[] icons = {Items.FEATHER, Items.PHANTOM_MEMBRANE, Items.BREEZE_ROD, Items.ELYTRA};
            int favor = Math.min(FAVOR_MAX, Tokens.count(viewer.getUUID(), FAVOR) * FAVOR_STEP);
            for (int d = 0; d < 4; d++) {
                List<String> lore = new ArrayList<>();
                lore.add("§7Fare: §6" + Economy.format(PRICES[d]) + " §7+ up to §f" + ROCKET_CAP[d] + " §7of your own rockets");
                lore.add("§7Vault isles: §f" + StormMap.VAULTS[d] + " §7(" + ISLE_WAVES[d] + " waves each), buoys: §f" + StormMap.BUOYS[d]);
                lore.add("§7Lightning every §f" + LIGHTNING_EVERY[d] + "s§7, gust walls: §f" + StormMap.GUSTS[d]);
                lore.add("§7Time: §f" + (TIME_LIMITS[d] / 60) + " minutes §8(more with a crew)");
                lore.add("§7Fall into the void: §fback to your last isle, §c-" + Math.round(RESCUE_HP[d] * 100) + "% health, -" + RESCUE_TIME[d] + "s");
                lore.add("§7On a clear: §6" + Economy.format(Math.round(PRICES[d] * CLEAR_CASH)) + "§7, keys, shards, pass XP, and chances at:");
                lore.add(" §dElytra " + (ELYTRA_CHANCE[d] >= 100 ? "§lGUARANTEED" : ELYTRA_CHANCE[d] + "%") + " §8| §7heavy core §f" + (CORE_CHANCE[d] + favor) + "%"
                        + (favor > 0 ? " §8(incl. +" + favor + "% favor)" : ""));
                lore.add(" §7Flow trim §f" + FLOW_CHANCE[d] + "% §8| §7Bolt trim §f" + BOLT_CHANCE[d] + "% §8| §7wind book §f" + BOOK_CHANCE[d] + "%");
                int tk = Tokens.count(viewer.getUUID(), Tokens.STORM_TICKET[d]);
                lore.add(tk > 0 ? "§bFree ticket x" + tk + " §7- used instead of the fare. Click to set sail!" : "§eClick to set sail");
                box.setItem(DIFFS[d], Stacks.named(new ItemStack(icons[d]), DIFF_COLORS[d] + "§l" + DIFF_NAMES[d], lore.toArray(new String[0])));
            }
            box.setItem(HELP, Stacks.named(new ItemStack(Items.BOOK), "§fHow it works", "§7Click for the rules in chat."));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.LIGHT_GRAY)), " "));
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
            Lobby.msg(p, "§7You're already on a Stormreach crew.");
            return true;
        }
        if (MUSTERS.size() + RUNS.size() >= MAX_RUNS) {
            Lobby.msg(p, "§cWren's sky-crew is busy (" + MAX_RUNS + " trips at once). §7Try again soon.");
            return true;
        }
        return false;
    }

    private static int rockets(ServerPlayer p) {
        int n = 0;
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) n += inv.getItem(i).getCount();
        return n;
    }

    /** Can this player pay (ticket or wallet)? Says why not. Nothing is taken here. */
    private static boolean canPay(ServerPlayer p, int d) {
        if (Tokens.count(p.getUUID(), Tokens.STORM_TICKET[d]) > 0) return true;
        if (Economy.balance(server, p.getUUID()) >= PRICES[d]) return true;
        Lobby.msg(p, "§cA " + DIFF_NAMES[d] + " place on Stormreach costs " + Economy.format(PRICES[d]) + " §7(from your wallet).");
        return false;
    }

    private static void rocketTip(ServerPlayer p, int d) {
        int n = rockets(p);
        if (n == 0) Lobby.msg(p, "§e⚠ You're not carrying any firework rockets! §7You can still glide (and buoys give a few), but bring some.");
        else if (n > ROCKET_CAP[d]) Lobby.msg(p, "§7You carry §f" + n + " §7rockets - Wren will hold §f" + (n - ROCKET_CAP[d]) + " §7(the cap is " + ROCKET_CAP[d] + ") and give them back at home.");
    }

    static void call(ServerPlayer p, int d) {
        Islands.Island is = Islands.islandOf(p.getUUID());
        if (is == null || !Islands.isIsland(p.level())) {
            Lobby.msg(p, "§cTalk to Captain Wren on your own island to start a Stormreach trip.");
            return;
        }
        if (!WrenRoom.inStaging(is, p.getX(), p.getY(), p.getZ())) {
            Lobby.msg(p, "§cStand in Captain Wren's ship room to set sail. §7(/is shiproom)");
            return;
        }
        if (busy(p) || !canPay(p, d)) return;
        rocketTip(p, d);
        Muster mu = new Muster(p.getUUID(), is.id, d);
        mu.deadline = ticks + MUSTER_SECONDS * 20L;
        MUSTERS.add(mu);
        Lobby.msg(p, "§6[Captain Wren] §fInto the storm - " + DIFF_COLORS[d] + DIFF_NAMES[d] + "§f! §7Your crew has §f" + MUSTER_SECONDS
                + " seconds §7to join (up to " + (CREW_MAX - 1) + ") - they pay their own fare and must stand in your ship room.");
        p.sendSystemMessage(Component.literal("§7").append(Expedition.button("§a[Sail now]", "/storm go", "Leave without waiting")));
        for (ServerPlayer m : eligible(p)) {
            MutableComponent line = Component.literal("§f" + p.getName().getString() + " §7is flying into the " + DIFF_COLORS[d] + DIFF_NAMES[d] + " §f§lStormreach§7! Join in " + MUSTER_SECONDS + "s: ");
            line.append(Expedition.button("§a[Join]", "/storm join", "You pay " + Economy.format(PRICES[d]) + " (or a ticket); stand in their ship room"));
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
            Lobby.msg(p, "§7No crew of your island or faction is flying into Stormreach right now.");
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
        rocketTip(p, mu.diff);
        mu.joined.add(p.getUUID());
        for (UUID id : crewOf(mu)) {
            ServerPlayer m = server.getPlayerList().getPlayer(id);
            if (m != null) Lobby.msg(m, "§a" + p.getName().getString() + " joined the Stormreach crew §7(" + (mu.joined.size() + 1) + "/" + CREW_MAX + ").");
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

    /** Everyone still in the host's ship room pays (ticket first, else cash) and goes. */
    private static void depart(Muster mu) {
        if (!MUSTERS.remove(mu)) return;
        ServerLevel l = level();
        Islands.Island host = Expedition.islandById(mu.islandId);
        if (l == null || host == null) {
            for (UUID id : crewOf(mu)) {
                ServerPlayer m = server.getPlayerList().getPlayer(id);
                if (m != null) Lobby.msg(m, "§cThe Stormreach world didn't load - tell an admin. §7Nothing was taken.");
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
            if (Tokens.take(id, Tokens.STORM_TICKET[mu.diff], 1)) {
                run.ticket.add(id);
                TripSafety.token(id, "storm", mu.islandId, Tokens.STORM_TICKET[mu.diff], 1);
                Lobby.msg(m, "§fUsed your free " + DIFF_NAMES[mu.diff] + " Stormreach ticket §7(nothing else was taken).");
            } else if (Economy.take(server, id, PRICES[mu.diff])) {
                TripSafety.money(id, "storm", mu.islandId, PRICES[mu.diff]);
            } else {
                Lobby.msg(m, "§cYou couldn't pay the " + Economy.format(PRICES[mu.diff]) + " fare - you stay behind.");
                continue;
            }
            run.crew.add(id);
        }
        if (run.crew.isEmpty()) return;
        run.crewSize = Math.min(CREW_MAX, run.crew.size());
        BlockPos center = new BlockPos(3_000 + (run.id % 12) * 400, StormMap.EYE_Y, 3_000 + (run.id / 12) * 400);
        run.layout = StormMap.plan(l, center, run.diff, RNG);
        run.timeLimit = (int) Math.round(TIME_LIMITS[run.diff] * TIME_MULT[run.crewSize - 1]);
        RUNS.add(run);
        Skyserver.LOGGER.info("[Storm] trip #{} ({}, crew of {}): {} blocks to build", run.id, DIFF_NAMES[run.diff], run.crew.size(), run.layout.builder.order.length);
        for (UUID id : run.crew) {
            ServerPlayer m = server.getPlayerList().getPlayer(id);
            if (m != null) Announce.title(m, "§f§lSTORMREACH", "§7Wren is raising the storm sails...", 5, 60, 10);
        }
    }

    /** Gives back what this player paid (they didn't make it aboard). */
    private static void refund(Run run, UUID id, ServerPlayer p) {
        TripSafety.clear(id, "storm");
        if (run.test) return;
        if (run.ticket.remove(id)) {
            Tokens.add(id, Tokens.STORM_TICKET[run.diff], 1);
            if (p != null) Lobby.msg(p, "§7You weren't on your island when the crew flew - your free ticket was given back.");
        } else {
            Economy.add(server, id, p == null ? "?" : p.getName().getString(), PRICES[run.diff]);
            if (p != null) Lobby.msg(p, "§7You weren't on your island when the crew flew - your " + Economy.format(PRICES[run.diff]) + " was given back.");
        }
    }

    /** The storm is built: the crew lands on Wren's deck. */
    private static void arrive(Run run) {
        ServerLevel l = level();
        run.building = false;
        run.startTick = ticks;
        run.nextFlock = ticks + PHANTOM_EVERY[run.diff] * 20L;
        run.nextAmbient = ticks + 100;
        double[] w = run.layout.wren;
        Villager v = EntityTypes.VILLAGER.create(l, EntitySpawnReason.COMMAND);
        if (v != null) {
            v.snapTo(w[0], w[1], w[2], (float) w[3], 0f);
            v.setYHeadRot((float) w[3]);
            v.setNoAi(true);
            v.setPermanentlyInvulnerable(true);
            v.setSilent(true);
            v.setPersistenceRequired();
            v.setCustomName(Component.literal("§6Captain Wren §7(right-click)"));
            v.setCustomNameVisible(true);
            v.addTag(WREN_TAG);
            run.wren = v.getUUID();
            l.addFreshEntity(v);
        }
        double[] at = run.layout.landing;
        for (UUID id : run.crew) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null || (!run.test && !Islands.isIsland(p.level()))) {
                refund(run, id, p);
                continue;
            }
            // Rockets over the cap stay with Wren until you're home.
            holdExtraRockets(run, p);
            p.teleportTo(l, at[0], at[1], at[2], Set.of(), (float) at[3], 0f, true);
            p.resetFallDistance();
            rig(p);
            run.inside.add(id);
            run.nextStrike.put(id, ticks + (LIGHTNING_EVERY[run.diff] + 10 + RNG.nextInt(6)) * 20L);
            storm(p, true);
            Announce.title(p, "§f§lSTORMREACH", "§7Step on the copper launch plate - jump in the air to glide", 10, 70, 20);
        }
        if (run.inside.isEmpty()) {
            endRun(run, "nobody boarded");
            return;
        }
        run.crewSize = Math.max(1, Math.min(CREW_MAX, run.inside.size()));
        if (run.test) for (ServerPlayer p : inside(run)) testHelp(p);
        for (ServerPlayer p : inside(run)) help(p);
        Skyserver.LOGGER.info("[Storm] trip #{} started with {} player(s)", run.id, run.inside.size());
    }

    private static void holdExtraRockets(Run run, ServerPlayer p) {
        int cap = ROCKET_CAP[run.diff], have = 0;
        Inventory inv = p.getInventory();
        List<ItemStack> held = new ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.is(Items.FIREWORK_ROCKET)) continue;
            int keep = Math.max(0, Math.min(s.getCount(), cap - have));
            have += keep;
            int extra = s.getCount() - keep;
            if (extra > 0) {
                held.add(s.copyWithCount(extra));
                s.shrink(extra);
            }
        }
        if (!held.isEmpty()) {
            run.held.put(p.getUUID(), held);
            int n = 0;
            for (ItemStack s : held) n += s.getCount();
            Lobby.msg(p, "§6[Captain Wren] §fI'll hold §e" + n + " §frockets for you, captain - " + cap + " is all the storm sails can take. §7You get them back at home.");
        }
    }

    /** Sends the client the storm (rain + thunder) - or clears it. Only their screen, the server's weather doesn't change. */
    private static void storm(ServerPlayer p, boolean on) {
        if (p instanceof BotPlayer) return;
        try {
            if (on) {
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.START_RAINING, 0f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, 1f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 1f));
            } else {
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.STOP_RAINING, 0f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, 0f));
                p.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 0f));
            }
        } catch (RuntimeException ignored) {
        }
    }

    static void help(ServerPlayer p) {
        Lobby.msg(p, "§f§lSTORMREACH §7- open every §bStorm Vault §7(land on a vault isle: beat its waves, then open its chest), then beat the §f§lTempest Warden §7in the Eye of the Storm.");
        Lobby.msg(p, "§7§lFlying: §7your chestplate is rigged as a glider for this trip (or Wren lends you one). Step on the §6copper launch plate§7, then press §fjump §7in the air. §eUpdrafts §7beside every isle lift you; rockets and wind charges boost you.");
        Lobby.msg(p, "§7§lThe storm: §7a crackle marks where §elightning §7will strike - keep moving, hide under cover, or stay near an isle's §6lightning rod§7. §fGust walls §7shove you sideways. §8Phantoms §7hunt fliers.");
        Lobby.msg(p, "§7§lFalling: §7Wren's crew fishes you back to the last isle you stood on - it costs health and time. §7Placed blocks blow away after " + BLOCK_LIFE + " s. §fSupply buoys §7(a barrel on a raft) give rockets once.");
        Lobby.msg(p, "§7§lThe Warden: §7crouch to hold on through its §fGale Slam§7, dodge the §eLightning Crown§7, watch for platforms tearing loose. §c§lDying loses everything you carry §7(a §bRecovery Charm §7saves it).");
    }

    static void status(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null) {
            Lobby.msg(p, "§f§lSTORMREACH EXPEDITIONS §7- the flight expedition. Talk to Captain Wren in his ship room to start one.");
            Lobby.msg(p, "§7Fares: " + DIFF_COLORS[0] + "Easy " + Economy.format(PRICES[0]) + "§7, " + DIFF_COLORS[1] + "Normal " + Economy.format(PRICES[1]) + "§7, "
                    + DIFF_COLORS[2] + "Hard " + Economy.format(PRICES[2]) + "§7, " + DIFF_COLORS[3] + "Nightmare " + Economy.format(PRICES[3]) + " §7+ your own rockets.");
            return;
        }
        long left = Math.max(0, run.timeLimit - (ticks - run.startTick) / 20);
        Lobby.msg(p, "§f" + DIFF_NAMES[run.diff] + " Stormreach §7- vaults " + vaultsOpen(run) + "/" + run.layout.vaults().size()
                + (run.eyeOpen ? ", §bthe Eye is open" : "") + " §7(" + (left / 60) + ":" + String.format("%02d", left % 60) + " left) §8| §7rockets " + rockets(p));
    }

    private static int vaultsOpen(Run run) {
        int n = 0;
        for (StormMap.Isle i : run.layout.isles) if (i.vault && i.cleared) n++;
        return n;
    }

    /** Right-clicking Wren on the deck: go home / how we're doing / keep flying. */
    static void talk(ServerPlayer p) {
        if (runOf(p.getUUID()) == null) return;
        LockedMenu.open(p, "§8Captain Wren", 3, (id, inv, box, v) -> new HomeMenu(id, inv, box, v));
    }

    static final class HomeMenu extends LockedMenu {
        private static final int HOME = 11, INFO = 13, STAY = 15;

        HomeMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
            super(id, inv, box, 3, viewer);
            Run run = runOf(viewer.getUUID());
            box.setItem(HOME, Stacks.named(new ItemStack(Items.OAK_BOAT), "§c§lGo home now", "§7Keep everything you carry,", "§7but no clear reward."));
            box.setItem(INFO, Stacks.named(new ItemStack(Items.MAP), "§f§lHow we're doing",
                    "§7Vaults open: §f" + (run == null ? 0 : vaultsOpen(run)) + "/" + (run == null ? 0 : run.layout.vaults().size()),
                    run != null && run.eyeOpen ? "§bThe Eye is open - land on a platform!" : "§7Open every vault to unseal the Eye.",
                    "§7Void rescues so far: §f" + (run == null ? 0 : run.rescues)));
            box.setItem(STAY, Stacks.named(new ItemStack(Items.FEATHER), "§a§lKeep flying", "§7Back to it, captain!"));
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.LIGHT_GRAY)), " "));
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
    // Rigging: the chestplate glides for the trip, or a loaner glider
    // =====================================================================

    static ItemStack loanerGlider() {
        ItemStack s = new ItemStack(Items.ELYTRA);
        s.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        return Stacks.tag(Stacks.named(s, "§f§lWren's Storm Glider", "§7Lent for this trip only.", "§8Wren takes it back when you leave."), GLIDER_TAG);
    }

    private static boolean rigged(ItemStack s) {
        CustomData cd = s.get(DataComponents.CUSTOM_DATA);
        return cd != null && cd.copyTag().getBooleanOr(RIG, false);
    }

    static void rig(ServerPlayer p) {
        ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.isEmpty()) {
            p.setItemSlot(EquipmentSlot.CHEST, loanerGlider());
            Lobby.msg(p, "§6[Captain Wren] §fNo chestplate? Take my spare glider - §7I'll want it back.");
            return;
        }
        if (chest.is(Items.ELYTRA)) return;
        String id = BuiltInRegistries.ITEM.getKey(chest.getItem()).getPath();
        if (!id.endsWith("_chestplate")) {
            // Something else in the chest slot: move it to the bag (or the floor) and lend a glider.
            ItemStack moved = chest.copy();
            p.setItemSlot(EquipmentSlot.CHEST, loanerGlider());
            EndRewards.give(p, moved);
            return;
        }
        if (rigged(chest)) return;
        CustomData cd = chest.get(DataComponents.CUSTOM_DATA);
        CompoundTag t = cd == null ? new CompoundTag() : cd.copyTag();
        t.putBoolean(RIG, true);
        t.putBoolean(RIG_UNB, chest.has(DataComponents.UNBREAKABLE));
        chest.set(DataComponents.CUSTOM_DATA, CustomData.of(t));
        chest.set(DataComponents.GLIDER, Unit.INSTANCE);
        chest.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        Lobby.msg(p, "§6[Captain Wren] §fYour chestplate's rigged with storm sails - §7it glides like an elytra (and won't wear out) until you're home.");
    }

    /** Takes the storm sails off one stack (true if it was rigged). */
    private static boolean unrig(ItemStack s) {
        if (s.isEmpty() || !rigged(s)) return false;
        CompoundTag t = s.get(DataComponents.CUSTOM_DATA).copyTag();
        boolean hadUnb = t.getBooleanOr(RIG_UNB, false);
        t.remove(RIG);
        t.remove(RIG_UNB);
        s.remove(DataComponents.GLIDER);
        if (!hadUnb) s.remove(DataComponents.UNBREAKABLE);
        if (t.isEmpty()) s.remove(DataComponents.CUSTOM_DATA);
        else s.set(DataComponents.CUSTOM_DATA, CustomData.of(t));
        return true;
    }

    /** Every rigged chestplate goes back to normal, every loaner glider goes back to Wren. */
    static void unrigAll(ServerPlayer p) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (Stacks.is(s, GLIDER_TAG)) inv.setItem(i, ItemStack.EMPTY);
            else unrig(s);
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack s = p.getItemBySlot(slot);
            if (Stacks.is(s, GLIDER_TAG)) p.setItemSlot(slot, ItemStack.EMPTY);
            else unrig(s);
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
                    if (m != null) Announce.actionBar(m, "§fRaising the storm sails... §f" + Math.round(run.layout.builder.progress() * 100) + "%");
                }
                continue;
            }
            if (run.over) continue;
            ServerLevel l = level();
            if (l == null) continue;
            if (ticks % 2 == 0) winds(l, run);
            players(l, run);
            strikes(l, run);
            if (run.galeAt > 0 && ticks >= run.galeAt) gale(l, run);
            if (run.tearAt > 0 && ticks >= run.tearAt) tear(l, run);
        }
        tickDowned();
    }

    private static void tick(Run run) {
        if (run.over || run.building) return;
        ServerLevel l = level();
        if (l == null) return;
        long left = run.timeLimit - (ticks - run.startTick) / 20;
        if (left <= 0) {
            for (ServerPlayer p : inside(run)) extract(p, "§6[Captain Wren] §fTime's up! The storm's closing - I'm hauling everyone aboard. No clear this time.");
            endRun(run, "time ran out");
            return;
        }
        if (left <= 300 && run.warned < 1 || left <= 60 && run.warned < 2) {
            run.warned = left <= 60 ? 2 : 1;
            for (ServerPlayer m : inside(run)) Lobby.msg(m, "§e§l" + (left <= 60 ? "1 MINUTE" : "5 MINUTES") + " LEFT! §7Wren hauls everyone aboard when time runs out (you keep what you carry).");
        }
        isles(l, run);
        lightning(l, run);
        phantoms(l, run);
        placedBlocks(l, run);
        regrow(l, run);
        if (run.bossUp) bossTick(l, run);
        // Thunder in the distance (visual-only bolts far out in the storm).
        if (ticks >= run.nextAmbient) {
            run.nextAmbient = ticks + (120 + RNG.nextInt(160));
            double a = RNG.nextDouble() * Math.PI * 2, rr = 95 + RNG.nextInt(30);
            bolt(l, run.layout.center.getX() + Math.cos(a) * rr, StormMap.EYE_Y - 40 + RNG.nextInt(30), run.layout.center.getZ() + Math.sin(a) * rr);
        }
        if (ticks % 100 == 0) for (ServerPlayer m : inside(run)) {
            if (run.bossUp && run.layout.inEye(m.getX(), m.getY(), m.getZ())) continue;
            Announce.actionBar(m, "§fStormreach §8| §f" + (left / 60) + ":" + String.format("%02d", left % 60) + " §8| §7vaults " + vaultsOpen(run) + "/" + run.layout.vaults().size()
                    + " §8| §7rockets " + rockets(m));
        }
        // Keep the screen stormy (a dimension change or a respawn clears it).
        if (ticks % 200 == 0) for (ServerPlayer m : inside(run)) storm(m, true);
    }

    private static boolean active(ServerPlayer p) {
        return !DOWNED.containsKey(p.getUUID()) && !p.isSpectator() && !p.isCreative() && p.isAlive();
    }

    /** Sends a player's new speed to their game (26.3: no hurtMarked). */
    private static void push(ServerPlayer p) {
        p.syncVelocity = true;
        if (!(p instanceof BotPlayer)) p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p));
    }

    /** Gust walls and updrafts (every 2 ticks). */
    private static void winds(ServerLevel l, Run run) {
        for (ServerPlayer p : inside(run)) {
            if (!active(p) || run.layout.inDeck(p.getX(), p.getY(), p.getZ())) continue;
            boolean moved = false;
            Vec3 v = p.getDeltaMovement();
            for (StormMap.Gust g : run.layout.gusts) {
                if (!g.inside(p.getX(), p.getY(), p.getZ())) continue;
                double f = p.isShiftKeyDown() && p.onGround() ? 0.3 : 1.0;
                v = v.add(g.vx * 2 * f, 0, g.vz * 2 * f);
                moved = true;
                if (ticks % 10 == 0) l.sendParticles(ParticleTypes.GUST, p.getX() - g.vx * 40, p.getY() + 1, p.getZ() - g.vz * 40, 1, 0.5, 0.5, 0.5, 0);
            }
            for (StormMap.Updraft u : run.layout.updrafts) {
                if (!u.inside(p.getX(), p.getY(), p.getZ())) continue;
                if (v.y < UPDRAFT_MAX) v = new Vec3(v.x, Math.min(UPDRAFT_MAX, v.y + UPDRAFT_LIFT), v.z);
                moved = true;
                p.resetFallDistance();
                if (ticks % 20 == 0) tip(p, "§eUpdraft!");
            }
            if (moved) {
                p.setDeltaMovement(v);
                push(p);
            }
        }
        // Updraft and gust particles (only where someone can see them).
        if (ticks % 10 == 0) {
            for (StormMap.Updraft u : run.layout.updrafts) {
                if (!anyNear(run, u.x, (u.y0 + u.y1) / 2.0, u.z, 64)) continue;
                for (int k = 0; k < 4; k++)
                    l.sendParticles(ParticleTypes.CLOUD, u.x + (RNG.nextDouble() - 0.5) * u.r * 1.6, u.y0 + RNG.nextDouble() * (u.y1 - u.y0), u.z + (RNG.nextDouble() - 0.5) * u.r * 1.6, 1, 0, 0.4, 0, 0.05);
            }
            for (StormMap.Gust g : run.layout.gusts) {
                double gx = (g.box[0] + g.box[3]) / 2.0, gy = (g.box[1] + g.box[4]) / 2.0, gz = (g.box[2] + g.box[5]) / 2.0;
                if (!anyNear(run, gx, gy, gz, 64)) continue;
                l.sendParticles(ParticleTypes.GUST, gx + (RNG.nextDouble() - 0.5) * 12, gy + (RNG.nextDouble() - 0.5) * 14, gz + (RNG.nextDouble() - 0.5) * 12, 1, 0, 0, 0, 0);
            }
        }
    }

    private static boolean anyNear(Run run, double x, double y, double z, double r) {
        for (ServerPlayer p : inside(run)) if (p.distanceToSqr(x, y, z) <= r * r) return true;
        return false;
    }

    /** Every tick: the launch plate, the void, which isle you're on, the sealed Eye, the boss trigger. */
    private static void players(ServerLevel l, Run run) {
        for (ServerPlayer p : inside(run)) {
            if (!active(p)) continue;
            UUID id = p.getUUID();
            double x = p.getX(), y = p.getY(), z = p.getZ();
            // Launch plate: fling them north, towards the Eye.
            if (run.layout.onLaunch(x, y, z) && ticks >= run.launched.getOrDefault(id, 0L)) {
                run.launched.put(id, ticks + 60);
                p.setDeltaMovement(new Vec3(0, 0.95, -1.7));
                push(p);
                l.sendParticles(ParticleTypes.GUST_EMITTER_LARGE, x, y + 0.5, z, 1, 0, 0, 0, 0);
                l.playSound(null, x, y, z, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.PLAYERS, 1f, 0.8f);
                Announce.title(p, "", "§e§lPRESS JUMP §7to open your glider!", 0, 40, 10);
                continue;
            }
            // The void: Wren's crew fishes you out.
            if (y < run.layout.voidY) {
                rescue(l, run, p);
                continue;
            }
            if (p.onGround()) {
                StormMap.Isle isle = run.layout.isleAt(x, y, z);
                if (isle != null) run.lastIsle.put(id, run.layout.isles.indexOf(isle));
                else if (run.layout.platformAt(x, y, z) >= 0) run.lastIsle.put(id, -2); // the Eye's entry
            }
            // The sealed Eye: the wind throws you back out.
            double ed = run.layout.eyeDist(x, z);
            if (!run.eyeOpen && ed < StormMap.EYE_R + 2 && y > StormMap.EYE_Y - 30 && y < StormMap.EYE_Y + 30) {
                Vec3 out = new Vec3(x - run.layout.center.getX() - 0.5, 0, z - run.layout.center.getZ() - 0.5);
                out = out.lengthSqr() < 0.01 ? new Vec3(0, 0, 1) : out.normalize();
                p.setDeltaMovement(out.x * 1.2, 0.35, out.z * 1.2);
                push(p);
                if (ticks % 10 == 0) {
                    l.sendParticles(ParticleTypes.GUST_EMITTER_LARGE, x, y + 1, z, 1, 0, 0, 0, 0);
                    Announce.title(p, "", "§7The Eye is sealed - open every §bStorm Vault §7first (" + vaultsOpen(run) + "/" + run.layout.vaults().size() + ")", 0, 40, 10);
                }
                continue;
            }
            // Landing in the open Eye wakes the Warden.
            if (run.eyeOpen && !run.bossUp && !run.won && run.layout.platformAt(x, y, z) >= 0 && p.onGround()) bossWakes(l, run);
        }
        // Wren's crew, the deck: keep fall damage off anyone who lands back on it.
        for (ServerPlayer p : inside(run)) if (run.layout.inDeck(p.getX(), p.getY(), p.getZ())) p.resetFallDistance();
    }

    /** Back to the last isle stood on (or the deck), minus health and time. */
    private static void rescue(ServerLevel l, Run run, ServerPlayer p) {
        Integer last = run.lastIsle.get(p.getUUID());
        double[] at;
        if (last != null && last >= 0 && last < run.layout.isles.size()) at = run.layout.isles.get(last).landing;
        else if (last != null && last == -2) at = run.layout.eyeEntry;
        else at = run.layout.landing;
        p.teleportTo(l, at[0], at[1] + 0.2, at[2], Set.of(), p.getYRot(), 0f, true);
        p.setDeltaMovement(Vec3.ZERO);
        push(p);
        p.resetFallDistance();
        p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false));
        float lose = (float) (p.getMaxHealth() * RESCUE_HP[run.diff]);
        p.setHealth(Math.max(2f, p.getHealth() - lose));
        run.timeLimit -= RESCUE_TIME[run.diff];
        run.rescues++;
        Announce.title(p, "§b§lFISHED OUT!", "§7Wren's crew caught you §c-" + Math.round(RESCUE_HP[run.diff] * 100) + "% health, -" + RESCUE_TIME[run.diff] + "s", 5, 50, 10);
        l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.FISHING_BOBBER_RETRIEVE, SoundSource.PLAYERS, 1f, 0.8f);
        for (ServerPlayer m : inside(run)) if (m != p) Lobby.msg(m, "§b" + p.getName().getString() + " §7fell and was fished out §8(-" + RESCUE_TIME[run.diff] + "s on the clock)");
    }

    // ---- Vault isles ----

    private static void isles(ServerLevel l, Run run) {
        for (StormMap.Isle isle : run.layout.isles) {
            if (!isle.vault) continue;
            // Clean out guards that died or fell.
            isle.guards.removeIf(g -> {
                Entity e = l.getEntity(g);
                if (e == null || !e.isAlive()) {
                    GUARD_OF.remove(g);
                    return true;
                }
                if (e.getY() < run.layout.voidY) {
                    e.discard();
                    GUARD_OF.remove(g);
                    return true;
                }
                return false;
            });
            if (isle.cleared) continue;
            if (!isle.active) {
                for (ServerPlayer p : inside(run)) {
                    if (!active(p) || !p.onGround() || !isle.on(p.getX(), p.getY(), p.getZ())) continue;
                    isle.active = true;
                    isle.nextWave = ticks + 40;
                    for (ServerPlayer m : inside(run))
                        if (isle.near(m.getX(), m.getY(), m.getZ(), 8)) Announce.title(m, "§b§lSTORM VAULT", "§7" + isle.label() + " wakes - " + ISLE_WAVES[run.diff] + " waves", 5, 40, 10);
                    l.playSound(null, isle.pad.getX(), isle.pad.getY(), isle.pad.getZ(), SoundEvents.BEACON_ACTIVATE, SoundSource.HOSTILE, 1.5f, 0.6f);
                    break;
                }
                continue;
            }
            // Keep guards on their isle (breezes love to leap off).
            for (UUID g : isle.guards) {
                Entity e = l.getEntity(g);
                if (e == null || isle.near(e.getX(), e.getY(), e.getZ(), 6)) continue;
                BlockPos sp = isle.spawns.get(RNG.nextInt(isle.spawns.size()));
                e.teleportTo(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5);
                e.setDeltaMovement(Vec3.ZERO);
            }
            boolean empty = isle.guards.isEmpty();
            if (isle.wave < ISLE_WAVES[run.diff]) {
                if (empty) {
                    // A short breather after each wave (the first one is set when the vault wakes).
                    if (isle.nextWave == 0) isle.nextWave = ticks + NEXT_WAVE_DELAY;
                    if (ticks >= isle.nextWave) spawnWave(l, run, isle);
                } else if (ticks >= isle.lastSpawn + WAVE_SECONDS * 20L) spawnWave(l, run, isle); // too slow: the next wave joins in
            } else if (empty) {
                isleCleared(l, run, isle);
            }
        }
    }

    private static void spawnWave(ServerLevel l, Run run, StormMap.Isle isle) {
        int n = Math.min(ISLE_CAP - isle.guards.size(), WAVE_SIZE[run.diff] + (run.crewSize - 1));
        for (int i = 0; i < n; i++) {
            BlockPos at = isle.spawns.get(RNG.nextInt(isle.spawns.size()));
            l.sendParticles(ParticleTypes.SMOKE, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, 12, 0.3, 0.4, 0.3, 0.02);
            l.sendParticles(ParticleTypes.FLAME, at.getX() + 0.5, at.getY() + 0.2, at.getZ() + 0.5, 6, 0.2, 0.1, 0.2, 0.01);
            Mob m = spawnGuard(l, run, pickGuard(run.diff), at, isle);
            if (m != null) isle.guards.add(m.getUUID());
        }
        isle.wave++;
        isle.nextWave = 0;
        isle.lastSpawn = ticks;
        for (ServerPlayer p : inside(run))
            if (isle.near(p.getX(), p.getY(), p.getZ(), 6)) Announce.actionBar(p, "§bStorm Vault §8| §7wave §f" + isle.wave + "/" + ISLE_WAVES[run.diff]);
    }

    private static EntityType<? extends Mob> pickGuard(int d) {
        int r = RNG.nextInt(100);
        return switch (d) {
            case 0 -> r < 30 ? EntityTypes.ZOMBIE : r < 55 ? EntityTypes.SKELETON : r < 75 ? EntityTypes.SPIDER : r < 90 ? EntityTypes.STRAY : EntityTypes.BREEZE;
            case 1 -> r < 20 ? EntityTypes.ZOMBIE : r < 35 ? EntityTypes.SKELETON : r < 50 ? EntityTypes.STRAY : r < 65 ? EntityTypes.BOGGED : r < 75 ? EntityTypes.SPIDER : EntityTypes.BREEZE;
            case 2 -> r < 15 ? EntityTypes.HUSK : r < 35 ? EntityTypes.STRAY : r < 55 ? EntityTypes.BOGGED : r < 65 ? EntityTypes.CAVE_SPIDER : EntityTypes.BREEZE;
            default -> r < 10 ? EntityTypes.HUSK : r < 30 ? EntityTypes.STRAY : r < 50 ? EntityTypes.BOGGED : r < 60 ? EntityTypes.CAVE_SPIDER : EntityTypes.BREEZE;
        };
    }

    private static Mob spawnGuard(ServerLevel l, Run run, EntityType<? extends Mob> type, BlockPos at, StormMap.Isle isle) {
        Mob m = type.create(l, EntitySpawnReason.EVENT);
        if (m == null) return null;
        m.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, RNG.nextFloat() * 360f, 0f);
        m.finalizeSpawn(l, l.getCurrentDifficultyAt(at), EntitySpawnReason.EVENT, null);
        double hp = HEALTH[run.diff] + CREW_HEALTH * (run.crewSize - 1), dmg = DAMAGE[run.diff] + CREW_DAMAGE * (run.crewSize - 1);
        boost(m.getAttribute(Attributes.MAX_HEALTH), "storm_health", hp);
        boost(m.getAttribute(Attributes.ATTACK_DAMAGE), "storm_damage", dmg);
        m.setHealth(m.getMaxHealth());
        m.setPersistenceRequired();
        for (EquipmentSlot s : EquipmentSlot.values()) m.setDropChance(s, 0f);
        // Nightmare: some guards are storm-touched (fast and tough).
        if (run.diff == 3 && RNG.nextInt(100) < 30) {
            m.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 600, 0));
            m.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 20 * 600, 0));
            m.setCustomName(Component.literal("§bStorm-touched"));
        }
        m.addTag(GUARD_TAG);
        GUARD_OF.put(m.getUUID(), new Object[]{run, isle});
        ServerPlayer target = nearest(run, at);
        if (target != null) m.setTarget(target);
        l.addFreshEntity(m);
        return m;
    }

    private static void boost(AttributeInstance a, String id, double amount) {
        if (a == null || amount <= 0) return;
        a.addPermanentModifier(new AttributeModifier(Identifier.fromNamespaceAndPath(Skyserver.MOD_ID, id), amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
    }

    private static ServerPlayer nearest(Run run, BlockPos at) {
        ServerPlayer best = null;
        double bd = Double.MAX_VALUE;
        for (ServerPlayer p : inside(run)) {
            if (!active(p)) continue;
            double d = p.distanceToSqr(at.getX(), at.getY(), at.getZ());
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    private static void isleCleared(ServerLevel l, Run run, StormMap.Isle isle) {
        isle.cleared = true;
        l.playSound(null, isle.chest.getX(), isle.chest.getY(), isle.chest.getZ(), SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 1f, 1f);
        l.sendParticles(ParticleTypes.END_ROD, isle.chest.getX() + 0.5, isle.chest.getY() + 1.2, isle.chest.getZ() + 0.5, 30, 0.3, 0.6, 0.3, 0.05);
        int open = vaultsOpen(run), all = run.layout.vaults().size();
        for (ServerPlayer p : inside(run)) {
            if (isle.near(p.getX(), p.getY(), p.getZ(), 6)) Announce.title(p, "§b§lVAULT OPEN", "§7Open the chest - " + open + "/" + all + " vaults", 5, 40, 10);
            else Lobby.msg(p, "§b" + isle.label() + " §7was opened! §8(" + open + "/" + all + ")");
        }
        if (open >= all && !run.eyeOpen) openEye(l, run);
    }

    private static void openEye(ServerLevel l, Run run) {
        run.eyeOpen = true;
        BlockPos c = run.layout.center;
        bolt(l, c.getX() + 0.5, StormMap.EYE_Y + StormMap.SPIRE_TOP, c.getZ() + 0.5);
        for (ServerPlayer p : inside(run)) {
            Announce.title(p, "§f§lTHE EYE OPENS", "§7The wind round the spire has dropped - land on a platform", 10, 70, 20);
            Lobby.msg(p, "§6[Captain Wren] §fEvery vault's open, captain! §7The wind round the §fEye of the Storm §7has dropped. Land on one of its copper platforms - and mind the big one on the spire.");
            p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 0.6f, 1.6f);
        }
    }

    /** Like the Nether: the chest opens a chest of your own; take out what you want (leftovers are lost). */
    private static void openChest(ServerPlayer p, Run run, StormMap.Isle isle) {
        if (DOWNED.containsKey(p.getUUID())) return;
        if (!isle.cleared) {
            tip(p, isle.active ? "§cBeat every wave of this vault first." : "§cLand on the isle to wake its Storm Vault first.");
            return;
        }
        ExpeditionChests.open(p, isle, "§3Storm Vault §8(yours)", () -> vaultLoot((ServerLevel) p.level(), run.diff));
    }

    private static boolean roll(int pct) {
        return RNG.nextInt(100) < pct;
    }

    /** What ONE player finds in ONE storm vault. */
    static List<ItemStack> vaultLoot(ServerLevel level, int d) {
        List<ItemStack> out = new ArrayList<>();
        out.add(new ItemStack(Items.WIND_CHARGE, 2 + RNG.nextInt(3) + d));
        out.add(new ItemStack(Items.COPPER_INGOT, 4 + RNG.nextInt(8)));
        if (roll(new int[]{20, 30, 40, 50}[d])) out.add(new ItemStack(Items.BREEZE_ROD, 1));
        if (roll(new int[]{40, 50, 60, 70}[d])) out.add(new ItemStack(Items.GOLD_INGOT, 1 + RNG.nextInt(3)));
        if (roll(new int[]{15, 25, 35, 45}[d])) out.add(new ItemStack(Items.DIAMOND, 1 + RNG.nextInt(2)));
        if (roll(new int[]{30, 35, 45, 55}[d])) out.add(new ItemStack(Items.GOLDEN_APPLE, 1));
        if (roll(new int[]{50, 60, 70, 80}[d])) out.add(new ItemStack(Items.EXPERIENCE_BOTTLE, 2 + RNG.nextInt(4)));
        if (roll(new int[]{25, 25, 20, 15}[d])) out.add(new ItemStack(Items.FIREWORK_ROCKET, 1 + RNG.nextInt(2)));
        if (roll(30)) out.add(new ItemStack(Items.ARROW, 8 + RNG.nextInt(9)));
        if (roll(new int[]{4, 6, 8, 10}[d])) out.add(new ItemStack(EndRewards.item(RNG.nextBoolean() ? "flow_banner_pattern" : "guster_banner_pattern")));
        if (roll(new int[]{4, 6, 8, 10}[d])) out.add(new ItemStack(EndRewards.item(RNG.nextBoolean() ? "flow_pottery_sherd" : "guster_pottery_sherd")));
        if (roll(new int[]{6, 9, 12, 16}[d])) out.add(EndRewards.book(level.getServer(), Enchantments.FEATHER_FALLING, Math.min(4, 2 + d / 2 + RNG.nextInt(2))));
        return out;
    }

    private static void buoy(ServerPlayer p, Run run, StormMap.Isle isle) {
        if (DOWNED.containsKey(p.getUUID())) return;
        if (!isle.buoyUsed.add(p.getUUID())) {
            tip(p, "§7You already took this buoy's rockets.");
            return;
        }
        ItemStack r = new ItemStack(Items.FIREWORK_ROCKET, BUOY_ROCKETS[run.diff]);
        EndRewards.give(p, r);
        p.level().playSound(null, isle.barrel.getX(), isle.barrel.getY(), isle.barrel.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 1f, 1.2f);
        Lobby.msg(p, "§eSupply buoy: §f+" + BUOY_ROCKETS[run.diff] + " rockets §8(once per buoy)");
    }

    // ---- The storm: lightning, phantoms, placed blocks ----

    private static void lightning(ServerLevel l, Run run) {
        for (ServerPlayer p : inside(run)) {
            if (!active(p)) continue;
            UUID id = p.getUUID();
            if (ticks < run.nextStrike.getOrDefault(id, 0L)) continue;
            run.nextStrike.put(id, ticks + (LIGHTNING_EVERY[run.diff] + RNG.nextInt(4) - 1) * 20L);
            if (run.layout.inDeck(p.getX(), p.getY(), p.getZ()) || (run.bossUp && run.layout.inEye(p.getX(), p.getY(), p.getZ()))) continue;
            // Where they'll be in 1.5 s (capped), so standing still is the mistake.
            Vec3 v = p.getDeltaMovement();
            double lead = LIGHTNING_WARN;
            double lx = Math.max(-12, Math.min(12, v.x * lead)), lz = Math.max(-12, Math.min(12, v.z * lead));
            double tx = p.getX() + lx, tz = p.getZ() + lz, ty = p.getY() + Math.max(-4, Math.min(4, v.y * lead * 0.5));
            warnStrike(l, run, tx, ty, tz, LIGHTNING_DAMAGE[run.diff]);
        }
    }

    private static void warnStrike(ServerLevel l, Run run, double x, double y, double z, float damage) {
        run.strikes.add(new Strike(x, y, z, ticks + LIGHTNING_WARN, damage));
        for (int k = 0; k < 12; k++) l.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, y + k, z, 3, 0.3, 0.2, 0.3, 0.02);
        l.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, y + 0.2, z, 25, 1.4, 0.1, 1.4, 0.05);
        l.playSound(null, x, y, z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.WEATHER, 1.5f, 0.5f);
    }

    /** Due strikes land. A rod within LIGHTNING_ROD_SAFE takes it instead; a roof over you keeps you safe. */
    private static void strikes(ServerLevel l, Run run) {
        if (run.strikes.isEmpty()) return;
        for (Strike s : new ArrayList<>(run.strikes)) {
            if (ticks < s.at) {
                if ((s.at - ticks) % 6 == 0) l.sendParticles(ParticleTypes.ELECTRIC_SPARK, s.x, s.y + 0.3, s.z, 8, 1.2, 0.1, 1.2, 0.03);
                continue;
            }
            run.strikes.remove(s);
            BlockPos rod = null;
            for (StormMap.Isle i : run.layout.isles)
                if (i.rod != null && i.rod.distToCenterSqr(s.x, s.y, s.z) <= LIGHTNING_ROD_SAFE * LIGHTNING_ROD_SAFE) rod = i.rod;
            if (rod != null) {
                bolt(l, rod.getX() + 0.5, rod.getY() + 1, rod.getZ() + 0.5);
                continue;
            }
            bolt(l, s.x, s.y, s.z);
            for (ServerPlayer p : inside(run)) {
                if (!active(p) || p.distanceToSqr(s.x, p.getY(), s.z) > LIGHTNING_RADIUS * LIGHTNING_RADIUS || Math.abs(p.getY() - s.y) > 4) continue;
                HitResult hit = l.clip(new ClipContext(p.getEyePosition(), p.getEyePosition().add(0, 24, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                if (hit.getType() == HitResult.Type.BLOCK) {
                    tip(p, "§aThe roof took the lightning!");
                    continue;
                }
                p.hurtServer(l, l.damageSources().lightningBolt(), s.damage);
            }
            // Lightning hurts guards too (fun to lure them).
            for (Mob m : l.getEntitiesOfClass(Mob.class, new AABB(s.x - LIGHTNING_RADIUS, s.y - 3, s.z - LIGHTNING_RADIUS, s.x + LIGHTNING_RADIUS, s.y + 4, s.z + LIGHTNING_RADIUS),
                    m -> m.entityTags().contains(GUARD_TAG) && !m.getUUID().equals(run.boss)))
                m.hurtServer(l, l.damageSources().lightningBolt(), s.damage);
        }
    }

    private static void bolt(ServerLevel l, double x, double y, double z) {
        LightningBolt b = EntityTypes.LIGHTNING_BOLT.create(l, EntitySpawnReason.TRIGGERED);
        if (b == null) return;
        b.snapTo(x, y, z, 0, 0);
        b.setVisualOnly(true);
        l.addFreshEntity(b);
    }

    private static void phantoms(ServerLevel l, Run run) {
        run.phantoms.removeIf(id -> {
            Entity e = l.getEntity(id);
            if (e == null || !e.isAlive()) return true;
            if (e.getY() < run.layout.voidY || !anyNear(run, e.getX(), e.getY(), e.getZ(), 64)) {
                e.discard();
                GUARD_OF.remove(id);
                return true;
            }
            return false;
        });
        if (ticks < run.nextFlock || run.bossUp) return;
        run.nextFlock = ticks + PHANTOM_EVERY[run.diff] * 20L;
        int cap = PHANTOM_CAP[run.diff] + 2 * (run.crewSize - 1);
        for (ServerPlayer p : inside(run)) {
            if (!active(p) || !p.isFallFlying()) continue;
            for (int k = 0; k < PHANTOMS[run.diff] && run.phantoms.size() < cap; k++) {
                Vec3 look = p.getLookAngle();
                BlockPos at = BlockPos.containing(p.getX() + look.x * 14 + (RNG.nextDouble() - 0.5) * 8, p.getY() + 6 + RNG.nextInt(5), p.getZ() + look.z * 14 + (RNG.nextDouble() - 0.5) * 8);
                Mob m = spawnGuard(l, run, EntityTypes.PHANTOM, at, null);
                if (m == null) continue;
                ItemStack helmet = new ItemStack(Items.LEATHER_HELMET);
                helmet.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
                m.setItemSlot(EquipmentSlot.HEAD, helmet);
                m.setTarget(p);
                run.phantoms.add(m.getUUID());
            }
            if (PHANTOMS[run.diff] > 0) tip(p, "§8A flock of phantoms dives out of the clouds!");
        }
    }

    /** The storm tears placed blocks away. */
    private static void placedBlocks(ServerLevel l, Run run) {
        if (run.placed.isEmpty()) return;
        for (Map.Entry<Long, Long> e : new ArrayList<>(run.placed.entrySet())) {
            if (ticks < e.getValue()) continue;
            run.placed.remove(e.getKey());
            BlockPos pos = BlockPos.of(e.getKey());
            if (l.getBlockState(pos).isAir()) continue;
            l.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 6, 0.3, 0.3, 0.3, 0.05);
            l.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    // =====================================================================
    // The Tempest Warden
    // =====================================================================

    private static void bossWakes(ServerLevel l, Run run) {
        if (run.bossUp) return;
        Mob boss = EntityTypes.BREEZE.create(l, EntitySpawnReason.EVENT);
        if (boss == null) return;
        run.bossUp = true;
        run.bossSince = ticks;
        BlockPos at = run.layout.bossSpot;
        boss.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 180f, 0f);
        boss.finalizeSpawn(l, l.getCurrentDifficultyAt(at), EntitySpawnReason.EVENT, null);
        double hp = Math.min(1024, BOSS_HP[run.diff] * BOSS_CREW[run.crewSize - 1]);
        AttributeInstance a = boss.getAttribute(Attributes.MAX_HEALTH);
        if (a != null) a.setBaseValue(hp);
        AttributeInstance sc = boss.getAttribute(Attributes.SCALE);
        if (sc != null) sc.setBaseValue(2.6);
        AttributeInstance kb = boss.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (kb != null) kb.setBaseValue(1.0);
        boss.setHealth((float) hp);
        boss.setPersistenceRequired();
        boss.setCustomName(Component.literal("§f§lThe Tempest Warden"));
        boss.setCustomNameVisible(true);
        boss.addTag(GUARD_TAG);
        GUARD_OF.put(boss.getUUID(), new Object[]{run, null});
        run.boss = boss.getUUID();
        l.addFreshEntity(boss);
        run.nextGale = ticks + GALE_EVERY[run.diff] * 20L;
        run.nextCrown = ticks + 8 * 20L;
        run.nextSquall = ticks + 15 * 20L;
        run.nextTear = ticks + TEAR_EVERY[run.diff] * 20L;
        run.bar = new ServerBossEvent(UUID.randomUUID(), Component.literal("§f§lThe Tempest Warden"), BossEvent.BossBarColor.WHITE, BossEvent.BossBarOverlay.NOTCHED_10);
        for (ServerPlayer p : inside(run)) {
            run.bar.addPlayer(p);
            Announce.title(p, "§f§lTHE TEMPEST WARDEN", "§7Crouch to hold on through its Gale Slam", 10, 70, 20);
            p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 0.7f, 1.4f);
        }
        bolt(l, at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
    }

    private static double interval(Run run, int seconds) {
        return seconds * 20.0 * (run.enraged ? 0.6 : 1.0);
    }

    private static void bossTick(ServerLevel l, Run run) {
        Entity e = run.boss == null ? null : l.getEntity(run.boss);
        if (!(e instanceof Mob boss) || !boss.isAlive()) return;
        if (run.bar != null) run.bar.setProgress(Math.max(0f, Math.min(1f, boss.getHealth() / boss.getMaxHealth())));
        // Leash: back to the spire if it strays out of the Eye or drops.
        if (run.layout.eyeDist(boss.getX(), boss.getZ()) > StormMap.EYE_R + 4 || boss.getY() < StormMap.EYE_Y - 6) {
            BlockPos at = run.layout.bossSpot;
            boss.teleportTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            boss.setDeltaMovement(Vec3.ZERO);
        }
        // Target the nearest fighter in the Eye.
        if (boss.getTarget() == null || !boss.getTarget().isAlive()) {
            ServerPlayer t = nearest(run, boss.blockPosition());
            if (t != null) boss.setTarget(t);
        }
        if (!run.enraged && ticks - run.bossSince >= ENRAGE[run.diff] * 20L) {
            run.enraged = true;
            for (ServerPlayer p : inside(run)) Announce.title(p, "§c§lTHE STORM RAGES", "§7The Warden is enraged - everything comes faster", 5, 50, 10);
            boss.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 3600, 0));
        }
        if (ticks >= run.nextGale && run.galeAt < 0) {
            run.nextGale = ticks + (long) interval(run, GALE_EVERY[run.diff]);
            run.galeAt = ticks + GALE_WARN;
            l.sendParticles(ParticleTypes.GUST_EMITTER_LARGE, boss.getX(), boss.getY() + 2, boss.getZ(), 3, 1, 1, 1, 0);
            for (ServerPlayer p : inside(run)) if (run.layout.inEye(p.getX(), p.getY(), p.getZ()))
                Announce.title(p, "", "§f§lGALE SLAM! §7Crouch to hold on", 0, 30, 5);
        }
        if (ticks >= run.nextCrown) {
            run.nextCrown = ticks + (long) interval(run, CROWN_EVERY[run.diff]);
            int n = 3 + run.diff + (run.enraged ? 2 : 0);
            for (int k = 0; k < n; k++) {
                BlockPos pl = run.layout.platforms.get(RNG.nextInt(run.layout.platforms.size()));
                warnStrike(l, run, pl.getX() + 0.5 + (RNG.nextDouble() - 0.5) * 4, StormMap.EYE_Y, pl.getZ() + 0.5 + (RNG.nextDouble() - 0.5) * 4, LIGHTNING_DAMAGE[run.diff] + 2);
            }
            for (ServerPlayer p : inside(run)) {
                if (!active(p) || !run.layout.inEye(p.getX(), p.getY(), p.getZ())) continue;
                Vec3 v = p.getDeltaMovement();
                warnStrike(l, run, p.getX() + v.x * 20, p.getY(), p.getZ() + v.z * 20, LIGHTNING_DAMAGE[run.diff] + 2);
            }
        }
        if (ticks >= run.nextSquall) {
            run.nextSquall = ticks + (long) interval(run, SQUALL_EVERY);
            run.squall.removeIf(id -> {
                Entity s = l.getEntity(id);
                return s == null || !s.isAlive();
            });
            int cap = SQUALL_CAP[run.diff] + (run.crewSize - 1);
            for (int k = run.squall.size(); k < cap; k++) {
                BlockPos pl = run.layout.platforms.get(1 + RNG.nextInt(run.layout.platforms.size() - 1));
                if (run.torn.containsKey(run.layout.platforms.indexOf(pl))) continue;
                Mob m = spawnGuard(l, run, EntityTypes.BREEZE, pl, null);
                if (m != null) run.squall.add(m.getUUID());
            }
        }
        if (ticks >= run.nextTear && run.tearAt < 0) {
            run.nextTear = ticks + (long) interval(run, TEAR_EVERY[run.diff]);
            List<Integer> can = new ArrayList<>();
            for (int i = 1; i < run.layout.platforms.size(); i++) if (!run.torn.containsKey(i)) can.add(i);
            if (!can.isEmpty()) {
                run.tearing = can.get(RNG.nextInt(can.size()));
                run.tearAt = ticks + TEAR_WARN;
                for (ServerPlayer p : inside(run)) if (run.layout.platformAt(p.getX(), p.getY(), p.getZ()) == run.tearing)
                    Announce.title(p, "", "§c§lTHIS PLATFORM IS TEARING LOOSE!", 0, 40, 5);
            }
        }
        if (run.tearAt > 0 && run.tearing > 0 && ticks % 5 == 0) {
            BlockPos pl = run.layout.platforms.get(run.tearing);
            l.sendParticles(ParticleTypes.LARGE_SMOKE, pl.getX() + 0.5, StormMap.EYE_Y, pl.getZ() + 0.5, 10, 2, 0.2, 2, 0.02);
            l.sendParticles(ParticleTypes.CRIT, pl.getX() + 0.5, StormMap.EYE_Y, pl.getZ() + 0.5, 10, 2, 0.2, 2, 0.1);
        }
    }

    /** Gale Slam lands: everyone near the Warden is thrown outward (half as far if crouching). */
    private static void gale(ServerLevel l, Run run) {
        run.galeAt = -1;
        Entity boss = run.boss == null ? null : l.getEntity(run.boss);
        if (boss == null || !boss.isAlive()) return;
        l.sendParticles(ParticleTypes.GUST_EMITTER_LARGE, boss.getX(), boss.getY() + 1, boss.getZ(), 6, 3, 1, 3, 0);
        l.playSound(null, boss.getX(), boss.getY(), boss.getZ(), SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.HOSTILE, 2f, 0.5f);
        for (ServerPlayer p : inside(run)) {
            if (!active(p) || p.distanceToSqr(boss) > GALE_RANGE * GALE_RANGE) continue;
            Vec3 away = new Vec3(p.getX() - boss.getX(), 0, p.getZ() - boss.getZ());
            away = away.lengthSqr() < 0.01 ? new Vec3(1, 0, 0) : away.normalize();
            double f = p.isShiftKeyDown() ? 0.45 : 1.0;
            p.setDeltaMovement(away.x * GALE_PUSH * f, GALE_UP * f, away.z * GALE_PUSH * f);
            push(p);
            p.hurtServer(l, l.damageSources().mobAttack((Mob) boss), 2f + run.diff);
        }
    }

    /** A platform crumbles (it grows back after TEAR_REGROW seconds). */
    private static void tear(ServerLevel l, Run run) {
        run.tearAt = -1;
        int i = run.tearing;
        run.tearing = -1;
        if (i <= 0 || i >= run.layout.platformBlocks.size()) return;
        for (Long key : run.layout.platformBlocks.get(i).keySet()) {
            BlockPos pos = BlockPos.of(key);
            l.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        BlockPos pl = run.layout.platforms.get(i);
        l.sendParticles(ParticleTypes.CLOUD, pl.getX() + 0.5, StormMap.EYE_Y - 1, pl.getZ() + 0.5, 40, 2, 0.5, 2, 0.1);
        l.playSound(null, pl.getX(), StormMap.EYE_Y, pl.getZ(), SoundEvents.GRAVEL_BREAK, SoundSource.BLOCKS, 2f, 0.5f);
        run.torn.put(i, ticks + TEAR_REGROW * 20L);
    }

    private static void regrow(ServerLevel l, Run run) {
        if (run.torn.isEmpty()) return;
        for (Map.Entry<Integer, Long> e : new ArrayList<>(run.torn.entrySet())) {
            if (ticks < e.getValue()) continue;
            run.torn.remove(e.getKey());
            for (Map.Entry<Long, BlockState> b : run.layout.platformBlocks.get(e.getKey()).entrySet())
                l.setBlock(BlockPos.of(b.getKey()), b.getValue(), Block.UPDATE_CLIENTS);
            BlockPos pl = run.layout.platforms.get(e.getKey());
            l.sendParticles(ParticleTypes.WAX_ON, pl.getX() + 0.5, StormMap.EYE_Y, pl.getZ() + 0.5, 20, 2, 0.2, 2, 0.05);
        }
    }

    private static void mobDied(Entity e) {
        Object[] o = GUARD_OF.remove(e.getUUID());
        if (o == null) return;
        Run run = (Run) o[0];
        if (run.over) return;
        if (o[1] instanceof StormMap.Isle isle) isle.guards.remove(e.getUUID());
        run.phantoms.remove(e.getUUID());
        run.squall.remove(e.getUUID());
        if (e.getUUID().equals(run.boss)) win(run);
    }

    // =====================================================================
    // Op test mode (ExpeditionTest, /ss test storm)
    // =====================================================================

    static String startTest(List<ServerPlayer> crew, int d) {
        for (ServerPlayer p : crew)
            if (runOf(p.getUUID()) != null || musterOf(p.getUUID()) != null) return p.getName().getString() + " is already on a Stormreach trip.";
        ServerLevel l = level();
        if (l == null) return "The Stormreach world isn't loaded.";
        if (RUNS.size() >= MAX_RUNS + 2) return "Too many Stormreach trips at once - try again soon.";
        ServerPlayer lead = crew.get(0);
        Islands.Island is = Islands.islandOf(lead.getUUID());
        Run run = new Run(runCounter++, d, is == null ? -1 : is.id, lead.getUUID());
        run.test = true;
        for (ServerPlayer p : crew) run.crew.add(p.getUUID());
        run.crewSize = Math.min(CREW_MAX, crew.size());
        BlockPos center = new BlockPos(3_000 + (run.id % 12) * 400, StormMap.EYE_Y, 3_000 + (run.id / 12) * 400);
        run.layout = StormMap.plan(l, center, run.diff, RNG);
        run.timeLimit = (int) Math.round(TIME_LIMITS[run.diff] * TIME_MULT[run.crewSize - 1]);
        RUNS.add(run);
        Skyserver.LOGGER.info("[Storm] TEST trip #{} ({}, crew of {})", run.id, DIFF_NAMES[d], run.crewSize);
        return null;
    }

    private static void testHelp(ServerPlayer p) {
        Lobby.msg(p, "§f§l[TEST TRIP] §7No fare taken, no rewards. Op commands: §e/storm admin skip §7(open the vault isle you're on or nearest), §e/storm admin eye §7(open every vault), "
                + "§e/storm admin boss §7(the Warden now, takes you to the Eye), §e/storm admin god§7, §e/storm admin time <min>§7, §e/storm admin end§7.");
    }

    private static Run testRun(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null || !run.test || run.building || run.over) {
            Lobby.msg(p, "§7That only works on a test trip (§e/ss test storm <difficulty> [players]§7).");
            return null;
        }
        return run;
    }

    private static void forceClear(ServerLevel l, Run run, StormMap.Isle isle) {
        for (UUID g : isle.guards) {
            Entity e = l.getEntity(g);
            if (e != null) e.discard();
            GUARD_OF.remove(g);
        }
        isle.guards.clear();
        isle.active = true;
        isle.wave = ISLE_WAVES[run.diff];
        if (!isle.cleared) isleCleared(l, run, isle);
    }

    static void testSkip(ServerPlayer p) {
        Run run = testRun(p);
        if (run == null) return;
        ServerLevel l = level();
        StormMap.Isle best = null;
        double bd = Double.MAX_VALUE;
        for (StormMap.Isle i : run.layout.isles) {
            if (!i.vault || i.cleared) continue;
            double d = p.distanceToSqr(i.top.getX(), i.top.getY(), i.top.getZ());
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        if (best == null) {
            Lobby.msg(p, "§7Every vault is already open.");
            return;
        }
        forceClear(l, run, best);
        Lobby.msg(p, "§f[Test] §7Opened " + best.label() + ".");
    }

    static void testEye(ServerPlayer p, boolean boss) {
        Run run = testRun(p);
        if (run == null) return;
        ServerLevel l = level();
        for (StormMap.Isle i : run.layout.isles) if (i.vault && !i.cleared) forceClear(l, run, i);
        if (boss) {
            double[] at = run.layout.eyeEntry;
            p.teleportTo(l, at[0], at[1], at[2], Set.of(), 0f, 0f, true);
            p.resetFallDistance();
            if (!run.bossUp) bossWakes(l, run);
        }
        Lobby.msg(p, "§f[Test] §7" + (boss ? "The Warden is up." : "The Eye is open."));
    }

    static void testGod(ServerPlayer p) {
        Run run = testRun(p);
        if (run == null) return;
        run.god = !run.god;
        Lobby.msg(p, "§f[Test] §7God mode " + (run.god ? "§aON" : "§cOFF") + "§7.");
    }

    static void testTime(ServerPlayer p, int minutes) {
        Run run = testRun(p);
        if (run == null) return;
        run.timeLimit = (int) ((ticks - run.startTick) / 20) + minutes * 60;
        run.warned = 0;
        Lobby.msg(p, "§f[Test] §7" + minutes + " minutes left.");
    }

    // =====================================================================
    // Winning
    // =====================================================================

    private static void win(Run run) {
        if (run.over || run.won) return;
        run.won = true;
        int d = run.diff;
        if (run.bar != null) run.bar.removeAllPlayers();
        if (run.test) {
            for (ServerPlayer m : inside(run))
                Lobby.msg(m, "§f§lTEST CLEAR! §7(" + DIFF_NAMES[d] + ", crew of " + run.crewSize + ", " + run.rescues + " rescues, " + ((ticks - run.startTick) / 20 / 60) + " min) §8No rewards on a test trip.");
            Lobby.runLaterTicks(5 * 20, () -> Safe.run("storm test home", () -> {
                for (ServerPlayer m : inside(run)) if (!DOWNED.containsKey(m.getUUID())) extract(m, "§6[Captain Wren] §fTest over, captain.");
                endRun(run, "test clear");
            }));
            return;
        }
        for (ServerPlayer m : inside(run)) {
            if (DOWNED.containsKey(m.getUUID())) continue;
            UUID id = m.getUUID();
            long cash = Math.round(PRICES[d] * CLEAR_CASH);
            Economy.add(server, id, m.getName().getString(), cash);
            StringBuilder got = new StringBuilder("§f§lTHE STORM BREAKS! §7You got §6" + Economy.format(cash));
            int kt = KEY_TIER[d];
            Keys.reward(server, id, kt, 1, "(Stormreach)");
            got.append("§7, ").append(Keys.COLORS[kt]).append(Keys.NAMES[kt]).append(" Key");
            Tokens.add(id, Tokens.SHARDS, SHARDS[d]);
            got.append("§7, §d").append(SHARDS[d]).append(" shards");
            BattlePass.addPassXp(m, PASS_XP[d]);
            Levels.addXp(server, m, XP[d]);
            got.append("§7, §b").append(PASS_XP[d]).append(" pass XP");
            EndRewards.give(m, new ItemStack(Items.BREEZE_ROD, BREEZE_RODS[d]));
            EndRewards.give(m, new ItemStack(Items.WIND_CHARGE, 8 + RNG.nextInt(9)));
            got.append("§7, ").append(BREEZE_RODS[d]).append(" breeze rods, wind charges");
            // The big chances.
            if (roll(ELYTRA_CHANCE[d])) {
                EndRewards.give(m, new ItemStack(Items.ELYTRA));
                got.append("§7, §d§lAN ELYTRA!");
                server.getPlayerList().broadcastSystemMessage(Component.literal("§d§l✦ §e" + m.getName().getString() + " §7won an §d§lELYTRA §7from the " + DIFF_COLORS[d] + DIFF_NAMES[d] + " §fStormreach§7!"), false);
            }
            int favor = Math.min(FAVOR_MAX, Tokens.count(id, FAVOR) * FAVOR_STEP);
            if (roll(CORE_CHANCE[d] + favor)) {
                EndRewards.give(m, new ItemStack(EndRewards.item("heavy_core")));
                Tokens.add(id, FAVOR, -Tokens.count(id, FAVOR));
                got.append("§7, §8§lA HEAVY CORE!");
                server.getPlayerList().broadcastSystemMessage(Component.literal("§8§l✦ §e" + m.getName().getString() + " §7pulled a §8§lHEAVY CORE §7out of the Eye of the Storm!"), false);
            } else {
                Tokens.add(id, FAVOR, 1);
                got.append(" §8(Storm Favor +" + FAVOR_STEP + "% heavy core: now +" + Math.min(FAVOR_MAX, (Tokens.count(id, FAVOR)) * FAVOR_STEP) + "%)");
            }
            if (roll(FLOW_CHANCE[d])) {
                EndRewards.give(m, EndRewards.trim("flow"));
                got.append("§7, §bthe Flow trim!");
            }
            if (roll(BOLT_CHANCE[d])) {
                EndRewards.give(m, EndRewards.trim("bolt"));
                got.append("§7, §6the Bolt trim!");
            }
            if (roll(BOOK_CHANCE[d])) {
                int which = RNG.nextInt(3);
                ItemStack book = switch (which) {
                    case 0 -> EndRewards.book(server, Enchantments.WIND_BURST, Math.min(3, 1 + d / 2 + RNG.nextInt(2)));
                    case 1 -> EndRewards.book(server, Enchantments.DENSITY, Math.min(5, 2 + d + RNG.nextInt(2)));
                    default -> EndRewards.book(server, Enchantments.BREACH, Math.min(4, 1 + d + RNG.nextInt(2)));
                };
                EndRewards.give(m, book);
                got.append("§7, §ba ").append(which == 0 ? "Wind Burst" : which == 1 ? "Density" : "Breach").append(" book");
            }
            if (d == 3) {
                PlayerProfile prof = PlayerCache.get(m);
                if (prof.owned.add(TITLE)) {
                    prof.touch();
                    got.append("§7, §f§lthe title ").append(Progression.cosmeticName(TITLE));
                }
            }
            PlayerStats.add(m, "storm_win", 1);
            Charts.stamp(m, "storm_" + d);
            Lobby.msg(m, got.toString());
        }
        server.getPlayerList().broadcastSystemMessage(Component.literal("§f§l✦ §e" + names(run) + " §7beat the Tempest Warden in a " + DIFF_COLORS[d] + DIFF_NAMES[d] + " §fStormreach§7!"), false);
        Lobby.runLaterTicks(10 * 20, () -> Safe.run("storm win home", () -> {
            for (ServerPlayer m : inside(run)) if (!DOWNED.containsKey(m.getUUID())) extract(m, "§6[Captain Wren] §fAboard, all of you - what a flight!");
            endRun(run, "the Tempest Warden was beaten");
        }));
        for (ServerPlayer m : inside(run)) Lobby.msg(m, "§7Wren brings everyone aboard in 10 seconds.");
    }

    // =====================================================================
    // Going home, dying, revives
    // =====================================================================

    private static void sendHome(ServerPlayer p, Run run) {
        unrigAll(p);
        storm(p, false);
        if (run != null) {
            List<ItemStack> held = run.held.remove(p.getUUID());
            if (held != null) for (ItemStack s : held) EndRewards.give(p, s);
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
            Lobby.msg(p, "§7You're not in Stormreach.");
            return;
        }
        if (!run.layout.inDeck(p.getX(), p.getY(), p.getZ())) {
            Lobby.msg(p, "§7Fly back to §6Wren's deck §7first.");
            return;
        }
        extract(p, "§6[Captain Wren] §fHome early? Fair enough, captain.");
    }

    static void extract(ServerPlayer p, String msg) {
        Run run = runOf(p.getUUID());
        UUID id = p.getUUID();
        DOWNED.remove(id);
        PROTECTED.remove(id);
        if (run != null) {
            run.inside.remove(id);
            if (run.bar != null) run.bar.removePlayer(p);
        }
        p.removeEffect(MobEffects.SLOW_FALLING);
        p.setDeltaMovement(Vec3.ZERO);
        sendHome(p, run);
        p.resetFallDistance();
        p.clearFire();
        Lobby.msg(p, msg + " §7Everything you're carrying is yours.");
        if (run != null && !run.over && run.inside.isEmpty()) endRun(run, "everyone went home");
    }

    private static void dropAll(ServerPlayer p, ServerLevel level, Vec3 at) {
        unrigAll(p);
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
        // Over the void, your things are gone for good; on solid ground they wait where you fell.
        boolean overVoid = level.getBlockState(BlockPos.containing(at.x, at.y - 1, at.z)).isAir() && level.clip(new ClipContext(at, at.add(0, -40, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() != HitResult.Type.BLOCK;
        if (overVoid) return;
        for (ItemStack s : drops) {
            ItemEntity e = new ItemEntity(level, at.x, at.y + 0.5, at.z, s);
            e.setDefaultPickUpDelay();
            e.setUnlimitedLifetime();
            e.setDeltaMovement((RNG.nextDouble() - 0.5) * 0.15, 0.15, (RNG.nextDouble() - 0.5) * 0.15);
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
            if (run.bar != null) run.bar.removePlayer(p);
            for (ServerPlayer m : inside(run))
                Lobby.msg(m, "§c" + p.getName().getString() + " " + why + "! §7" + (saved ? "Their Recovery Charm saved their things." : "Their things are where they fell."));
        }
        Lobby.runLater(() -> Safe.run("storm send home", () -> {
            if (p.hasDisconnected()) return;
            sendHome(p, run);
            Lobby.msg(p, saved ? "§b§lYour Recovery Charm broke §7- you " + why + " but kept everything you carried."
                    : "§c§lYou " + why + " in Stormreach §7and lost everything you were carrying.");
        }));
        if (run != null && !run.over && run.inside.isEmpty()) endRun(run, "nobody is left");
    }

    private static void loggedOut(ServerPlayer p) {
        Run run = runOf(p.getUUID());
        if (run == null || !isStorm(p.level())) {
            Muster mu = musterOf(p.getUUID());
            if (mu != null) {
                if (mu.leader.equals(p.getUUID())) MUSTERS.remove(mu);
                else mu.joined.remove(p.getUUID());
            }
            return;
        }
        DOWNED.remove(p.getUUID());
        PROTECTED.remove(p.getUUID());
        boolean safe = run.layout != null && run.layout.inDeck(p.getX(), p.getY(), p.getZ());
        if (!safe && !EndRewards.useCharm(p)) {
            dropAll(p, (ServerLevel) p.level(), p.position());
            for (ServerPlayer m : inside(run)) if (m != p) Lobby.msg(m, "§c" + p.getName().getString() + " left the storm - their things are where they were.");
        }
        run.inside.remove(p.getUUID());
        if (run.bar != null) run.bar.removePlayer(p);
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
            if (paid) line.append(Expedition.button("§a[Revive now for " + Economy.format(reviveCost(run)) + "]", "/storm revive", "Pay and get up at full health")).append(Component.literal(" "));
            line.append(Expedition.button("§c[Give up]", "/storm giveup", "Die: drop everything you carry and go home"));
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
                .append(Expedition.button("§a§l[Revive for " + Economy.format(cost) + "]", "/storm revive", "Pay " + Economy.format(cost) + " and get back up"))
                .append(Component.literal(" "))
                .append(Expedition.button("§c§l[Give up]", "/storm giveup", "Die: drop everything you carry and go home")));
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
        if (!run.test) TripSafety.money(p.getUUID(), "storm", run.islandId, reviveCost(run));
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
            if (p == null || run == null || !isStorm(p.level())) {
                DOWNED.remove(e.getKey());
                continue;
            }
            p.clearFire();
            p.resetFallDistance();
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
                            Lobby.msg(m, "§f" + helper.getName().getString() + " §apicked §f" + p.getName().getString() + " §aup! §7(The team's one pick-up this trip; paid revives still work.)");
                        continue;
                    }
                    if (d.hold % 5 == 0) {
                        String bar = "§fPicking up... §f" + (d.hold * 100 / TEAM_REVIVE_HOLD_TICKS) + "%";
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
        TripSafety.clearAll("storm", run.crew);
        ServerLevel l = level();
        for (UUID id : new ArrayList<>(run.inside)) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && isStorm(p.level())) sendHome(p, run);
        }
        // Rockets Wren held for anyone who isn't inside any more (died earlier, logged out) - give them back now.
        for (Map.Entry<UUID, List<ItemStack>> e : new ArrayList<>(run.held.entrySet())) {
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p != null) for (ItemStack s : e.getValue()) EndRewards.give(p, s);
        }
        run.held.clear();
        if (run.layout != null) for (StormMap.Isle i : run.layout.isles) ExpeditionChests.forget(i);
        for (UUID id : run.crew) DOWNED.remove(id);
        if (run.bar != null) run.bar.removeAllPlayers();
        GUARD_OF.entrySet().removeIf(en -> en.getValue()[0] == run);
        if (run.layout != null && run.layout.builder != null) run.layout.builder.release();
        if (l != null && run.layout != null) {
            int[] b = run.layout.box();
            AABB box = new AABB(b[0], 0, b[1], b[2], 320, b[3]);
            for (Entity e : l.getEntities((Entity) null, box, e -> !(e instanceof Player))) e.discard();
        }
        Skyserver.LOGGER.info("[Storm] trip #{} over ({})", run.id, why);
    }

    private static void shutdown() {
        MUSTERS.clear();
        for (Run run : new ArrayList<>(RUNS)) {
            for (ServerPlayer p : inside(run)) extract(p, "§6[Captain Wren] §fThe server is going down - everyone aboard!");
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
            if (p != null && isStorm(p.level())) out.add(p);
        }
        return out;
    }

    private static String names(Run run) {
        List<String> n = new ArrayList<>();
        for (ServerPlayer p : inside(run)) n.add(p.getName().getString());
        return n.isEmpty() ? "A crew" : String.join(", ", n);
    }

    private static void tip(ServerPlayer p, String text) {
        Announce.actionBar(p, text);
    }
}
