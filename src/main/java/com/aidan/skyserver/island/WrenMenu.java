package com.aidan.skyserver.island;

import com.aidan.skyserver.expedition.AncientCity;
import com.aidan.skyserver.expedition.CityMarket;
import com.aidan.skyserver.expedition.EndExpedition;
import com.aidan.skyserver.expedition.ExpeditionMenu;
import com.aidan.skyserver.expedition.Siege;
import com.aidan.skyserver.expedition.Stormreach;
import com.aidan.skyserver.expedition.SunkenMonument;
import com.aidan.skyserver.lobby.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 5.20: what Captain Wren offers when you talk to him in his ship room: his quests, and the start of every
 * expedition (Nether, End, Ancient City, Sunken Monument, 5.28 Stormreach and the Hollowmere Siege). The island menu's expedition buttons are gone.
 */
public final class WrenMenu extends LockedMenu {
    /** 5.28: two more expeditions - Charts moved down a row. */
    private static final int QUESTS = 10, NETHER = 11, END = 12, CITY = 13, SUNKEN = 14, STORM = 15, SIEGE = 16, CHARTS = 20, ROOM = 22, VES = 24;
    /** 5.27: ops only - start a test trip (same as /ss test, for yourself). */
    private static final int TEST = 26;

    private WrenMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
        super(id, inv, box, 3, viewer);
        Islands.Island is = Islands.islandOf(viewer.getUUID());
        box.setItem(QUESTS, Stacks.named(new ItemStack(Items.WRITABLE_BOOK), "§6§lCaptain Wren's Quests",
                "§7Now: §f" + (is == null ? "-" : IslandQuests.progressShort(viewer.getUUID())), "§eClick to talk about quests"));
        box.setItem(NETHER, ExpeditionMenu.islandButton(viewer));
        box.setItem(END, EndExpedition.islandButton(viewer));
        box.setItem(CITY, AncientCity.islandButton(viewer));
        box.setItem(SUNKEN, SunkenMonument.islandButton(viewer));
        box.setItem(STORM, Stormreach.islandButton(viewer));
        box.setItem(SIEGE, Siege.islandButton(viewer));
        box.setItem(CHARTS, Stacks.named(new ItemStack(Items.FILLED_MAP), "§6§lWren's Charts", "§7Every expedition, every difficulty.", "§eClick to see yours"));
        boolean room = is != null && is.wrenRoom != null;
        // 5.21: Old Ves's City Cash market.
        box.setItem(VES, Stacks.named(new ItemStack(Items.ECHO_SHARD), "§3§lOld Ves's Stall", "§7Spend City Cash from the Ancient City:",
                "§7gear, books, discs, trims, cosmetics.", "§7City Cash: §b" + CityMarket.fmt(CityMarket.balance(viewer.getUUID())) + " CC",
                room ? "§eClick to trade" : "§8He moves in when the ship room is built"));
        box.setItem(ROOM, Stacks.named(new ItemStack(Items.DARK_OAK_BOAT), room ? "§6§lThe Ship Room" : "§e§lA Ship Room for Wren",
                room ? new String[]{"§7Your crew gathers here before a trip.", "§7Tribute Chests: the Sunken Monument fare.", "§7Lectern: island menu and Charts.",
                        "§8Move it: /is shiproom place (owner)"}
                        : new String[]{"§7Wren wants a proper cabin!", "§7Stand where the door should go,", "§7face where the ship should be, then:", "§e/is shiproom place"}));
        if (Mods.isOp(viewer)) box.setItem(TEST, Stacks.named(new ItemStack(Items.SPYGLASS), "§b§lTest trip §7(op)",
                "§7Any expedition, any difficulty, for you.", "§7Your inventory is set aside and given back;", "§7trip gear on landing, no rewards.", "§eClick to choose"));
        frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.BLUE)), " "));
        broadcastChanges();
    }

    public static void open(ServerPlayer p) {
        LockedMenu.open(p, "§8Captain Wren", 3, WrenMenu::new);
    }

    @Override
    protected void onClick(int slot, int button, boolean shift) {
        Islands.Island is = Islands.islandOf(viewer.getUUID());
        switch (slot) {
            case QUESTS -> {
                viewer.closeContainer();
                Lobby.later(viewer, () -> IslandQuests.questTalk(viewer, is));
            }
            case NETHER -> Lobby.later(viewer, () -> ExpeditionMenu.openSummon(viewer));
            case END -> Lobby.later(viewer, () -> EndExpedition.offer(viewer));
            case CITY -> Lobby.later(viewer, () -> AncientCity.offer(viewer));
            case SUNKEN -> Lobby.later(viewer, () -> SunkenMonument.openMenu(viewer));
            case STORM -> Lobby.later(viewer, () -> Stormreach.openMenu(viewer));
            case SIEGE -> Lobby.later(viewer, () -> Siege.openMenu(viewer));
            case VES -> {
                if (is != null && is.wrenRoom != null) Lobby.later(viewer, () -> com.aidan.skyserver.lobby.LockedMenu.openWithBack(viewer, () -> open(viewer), () -> CityMarket.openStall(viewer)));
                else {
                    viewer.closeContainer();
                    Lobby.msg(viewer, "§7Old Ves moves in once Captain Wren has his ship room: §e/is shiproom place§7.");
                }
            }
            case CHARTS -> {
                viewer.closeContainer();
                Lobby.later(viewer, () -> Charts.show(viewer));
            }
            case TEST -> {
                if (Mods.isOp(viewer)) Lobby.later(viewer, () -> LockedMenu.openWithBack(viewer, () -> open(viewer), () -> TestMenu.openFor(viewer)));
            }
            case ROOM -> {
                if (is != null && is.wrenRoom == null) {
                    viewer.closeContainer();
                    Lobby.msg(viewer, "§6[Captain Wren] §fStand where the door should be, face where the ship should go, and type §e/is shiproom place§f.");
                }
            }
            default -> {}
        }
    }

    /** 5.27: the op's test trip picker: one row per expedition, one button per difficulty (the End has no difficulty). */
    static final class TestMenu extends LockedMenu {
        private static final String[] KINDS = {"nether", "end", "city", "sunken", "storm", "siege"};
        private static final String[] NAMES = {"§cNether Expedition", "§5End Expedition", "§3Ancient City", "§bSunken Monument", "§fStormreach", "§6Hollowmere Siege"};
        private static final String[] DIFF = {"§aEasy", "§eNormal", "§cHard", "§4Nightmare"};
        private static final net.minecraft.world.item.Item[] ICONS = {Items.NETHERRACK, Items.END_STONE, Items.SCULK, Items.PRISMARINE_SHARD, Items.FEATHER, Items.CROSSBOW};
        private static final DyeColor[] DIFF_DYES = {DyeColor.LIME, DyeColor.YELLOW, DyeColor.RED, DyeColor.BLACK};

        private TestMenu(int id, Inventory inv, SimpleContainer box, ServerPlayer viewer) {
            super(id, inv, box, 6, viewer);
            for (int k = 0; k < KINDS.length; k++) {
                box.setItem(k * 9 + 1, Stacks.named(new ItemStack(ICONS[k]), NAMES[k] + " §7(test)"));
                int diffs = k == 1 ? 1 : 4;
                for (int d = 0; d < diffs; d++)
                    box.setItem(k * 9 + 3 + d, Stacks.named(new ItemStack(Items.CONCRETE.pick(DIFF_DYES[d])), k == 1 ? "§5§lTest the End" : DIFF[d] + " §7test",
                            "§7Just you. Your inventory comes back", "§7when you're home on your island.", "§eClick to start"));
            }
            frame(Stacks.named(new ItemStack(Items.STAINED_GLASS_PANE.pick(DyeColor.LIGHT_BLUE)), " "));
            broadcastChanges();
        }

        static void openFor(ServerPlayer p) {
            LockedMenu.open(p, "§8Test trip (op)", 6, TestMenu::new);
        }

        @Override
        protected void onClick(int slot, int button, boolean shift) {
            if (slot < 0 || slot >= KINDS.length * 9 || !Mods.isOp(viewer)) return;
            int k = slot / 9, d = slot % 9 - 3;
            if (d < 0 || d > 3 || (k == 1 && d > 0)) return;
            viewer.closeContainer();
            Lobby.later(viewer, () -> {
                String err = com.aidan.skyserver.expedition.ExpeditionTest.startFor(java.util.List.of(viewer), KINDS[k], d);
                if (err != null) Lobby.msg(viewer, "§c" + err);
            });
        }
    }
}
