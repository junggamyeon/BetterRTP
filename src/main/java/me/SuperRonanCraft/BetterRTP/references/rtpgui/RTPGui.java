package me.SuperRonanCraft.BetterRTP.references.rtpgui;

import lombok.Getter;
import me.SuperRonanCraft.BetterRTP.BetterRTP;
import me.SuperRonanCraft.BetterRTP.player.commands.types.CmdTeleport;
import me.SuperRonanCraft.BetterRTP.references.file.FileOther;
import me.SuperRonanCraft.BetterRTP.versions.AsyncHandler;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RTPGui implements Listener {

    @Getter private boolean enabled = false;
    private String title = "&8&lRandom Teleport";
    private int size = 27;
    private final Map<Integer, GuiItem> items = new HashMap<>();
    private boolean fillerEnabled = false;
    private Material fillerMaterial = Material.matchMaterial("BLACK_STAINED_GLASS_PANE") != null
            ? Material.matchMaterial("BLACK_STAINED_GLASS_PANE") : Material.GLASS;
    private String fillerName = " ";

    public void load() {
        items.clear();
        YamlConfiguration config = BetterRTP.getInstance().getFiles().getType(FileOther.FILETYPE.GUI).getConfig();

        enabled = config.getBoolean("GUI.Enabled", true);
        title = config.getString("GUI.Title", "&8&lRandom Teleport");
        size = config.getInt("GUI.Size", 27);

        // Load filler
        fillerEnabled = config.getBoolean("Filler.Enabled", true);
        String fillerMat = config.getString("Filler.Material", "BLACK_STAINED_GLASS_PANE");
        Material parsedFiller = Material.matchMaterial(fillerMat.toUpperCase());
        fillerMaterial = parsedFiller != null ? parsedFiller : Material.GLASS;
        fillerName = config.getString("Filler.Name", " ");

        // Load items
        ConfigurationSection itemsSection = config.getConfigurationSection("Items");
        if (itemsSection == null) return;

        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemSection = itemsSection.getConfigurationSection(key);
            if (itemSection == null) continue;

            GuiItem item = new GuiItem();
            item.slot = itemSection.getInt("Slot", 0);
            String mat = itemSection.getString("Material", "STONE");
            Material parsedMat = Material.matchMaterial(mat.toUpperCase());
            item.material = parsedMat != null ? parsedMat : Material.STONE;
            item.name = itemSection.getString("Name", "&f" + key);
            item.lore = itemSection.getStringList("Lore");
            item.world = itemSection.getString("World", "world");
            item.requireVisited = itemSection.getBoolean("RequireVisited", false);
            item.visitedDeniedLore = itemSection.getStringList("VisitedDeniedLore");

            items.put(item.slot, item);
        }
    }

    public void open(Player player) {
        if (!enabled) return;

        Inventory inv = Bukkit.createInventory(null, size, colorize(title));

        // Fill with filler
        if (fillerEnabled && fillerMaterial != Material.AIR) {
            ItemStack filler = new ItemStack(fillerMaterial);
            ItemMeta meta = filler.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(colorize(fillerName));
                filler.setItemMeta(meta);
            }
            for (int i = 0; i < size; i++) {
                inv.setItem(i, filler);
            }
        }

        // Place items
        for (Map.Entry<Integer, GuiItem> entry : items.entrySet()) {
            GuiItem guiItem = entry.getValue();
            int slot = entry.getKey();
            if (slot >= size) continue;

            ItemStack itemStack = new ItemStack(guiItem.material);
            ItemMeta meta = itemStack.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(colorize(guiItem.name));

                // Check if player has visited the world
                boolean locked = guiItem.requireVisited && !hasVisitedWorld(player, guiItem.world);
                List<String> lore;
                if (locked && !guiItem.visitedDeniedLore.isEmpty()) {
                    lore = colorizeList(guiItem.visitedDeniedLore);
                } else {
                    lore = colorizeList(guiItem.lore);
                }
                meta.setLore(lore);
                itemStack.setItemMeta(meta);
            }
            inv.setItem(slot, itemStack);
        }

        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();

        if (event.getView().getTitle().equals(colorize(title))) {
            event.setCancelled(true);

            int slot = event.getRawSlot();
            GuiItem guiItem = items.get(slot);
            if (guiItem == null) return;

            // Check if locked
            if (guiItem.requireVisited && !hasVisitedWorld(player, guiItem.world)) {
                return; // Don't teleport, world not visited yet
            }

            // Close inventory and RTP
            player.closeInventory();
            World world = Bukkit.getWorld(guiItem.world);
            if (world == null) {
                player.sendMessage(colorize("&cWorld not found: " + guiItem.world));
                return;
            }

            // Execute RTP to the target world directly (bypass GUI re-open)
            CmdTeleport.teleport(player, "rtp", world, null);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTitle().equals(colorize(title))) {
            event.setCancelled(true);
        }
    }

    private boolean hasVisitedWorld(Player player, String worldName) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) return false;

        // Check if player has the bypass permission (must be explicitly set, not from OP)
        if (player.isPermissionSet("betterrtp.gui.bypass") && player.hasPermission("betterrtp.gui.bypass")) return true;

        // Overworld is always accessible
        if (world.getEnvironment() == World.Environment.NORMAL) return true;

        // Check advancement via reflection (Paper/Folia 1.12+)
        try {
            String advancementKey;
            switch (world.getEnvironment()) {
                case NETHER:
                    advancementKey = "story/enter_the_nether";
                    break;
                case THE_END:
                    advancementKey = "story/enter_the_end";
                    break;
                default:
                    return true;
            }

            // Get NamespacedKey class and create key
            Class<?> namespacedKeyClass = Class.forName("org.bukkit.NamespacedKey");
            Object key = namespacedKeyClass.getConstructor(String.class, String.class)
                    .newInstance("minecraft", advancementKey);

            // Get advancement
            Object advancement = Bukkit.class.getMethod("getAdvancement", namespacedKeyClass)
                    .invoke(null, key);
            if (advancement == null) return false;

            // Get advancement progress from player
            Class<?> advancementClass = Class.forName("org.bukkit.advancement.Advancement");
            Object progress = player.getClass().getMethod("getAdvancementProgress", advancementClass)
                    .invoke(player, advancement);

            // Check isDone
            return (boolean) progress.getClass().getMethod("isDone").invoke(progress);
        } catch (Exception e) {
            // If reflection fails completely, default to NOT visited (safe default)
            return false;
        }
    }

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");

    private String colorize(String text) {
        // Parse hex colors &#RRGGBB -> §x§R§R§G§G§B§B
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder("\u00A7x");
            for (char c : hex.toCharArray()) {
                replacement.append("\u00A7").append(c);
            }
            matcher.appendReplacement(sb, replacement.toString());
        }
        matcher.appendTail(sb);
        // Then parse standard color codes
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    private List<String> colorizeList(List<String> list) {
        List<String> result = new ArrayList<>();
        for (String s : list) {
            result.add(colorize(s));
        }
        return result;
    }

    static class GuiItem {
        int slot;
        Material material;
        String name;
        List<String> lore = new ArrayList<>();
        String world;
        boolean requireVisited;
        List<String> visitedDeniedLore = new ArrayList<>();
    }
}
