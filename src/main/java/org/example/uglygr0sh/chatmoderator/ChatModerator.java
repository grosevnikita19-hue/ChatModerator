package org.example.uglygr0sh.chatmoderator;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

public class ChatModerator extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private final Set<UUID> alertsDisabled = new HashSet<>();
    private final Map<UUID, Map<String, Integer>> playerWarnings = new HashMap<>();
    private File punishmentsFile, messagesFile, listFile, checkFile, unmuteFile;
    private FileConfiguration punishmentsConfig, messagesConfig, listConfig, checkConfig, unmuteConfig;
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("dd.MM.yyyy HH:mm");

    private String color(String text) {
        if (text == null) return "";
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private String formatTime(long seconds) {
        long minutes = seconds / 60;
        long secs = seconds % 60;
        return (minutes > 0 ? minutes + " мин. " : "") + secs + " сек.";
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        createCustomConfigs();

        PluginCommand cmd = getCommand("chatmoderator");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }

        getServer().getPluginManager().registerEvents(this, this);

        CommandSender console = Bukkit.getConsoleSender();
        console.sendMessage(color("&1==============================================="));
        console.sendMessage(color("&9    ChatModerator &7| &d&lfodi4ka studio"));
        console.sendMessage(color("&f    Статус: &aВключен успешно!"));
        console.sendMessage(color("&1==============================================="));
    }

    private void createCustomConfigs() {
        punishmentsFile = new File(getDataFolder(), "punishments.yml");
        if (!punishmentsFile.exists()) try { punishmentsFile.createNewFile(); } catch (IOException e) { e.printStackTrace(); }
        punishmentsConfig = YamlConfiguration.loadConfiguration(punishmentsFile);

        messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) saveResource("messages.yml", false);
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);

        listFile = new File(getDataFolder(), "list.yml");
        if (!listFile.exists()) saveResource("list.yml", false);
        listConfig = YamlConfiguration.loadConfiguration(listFile);

        checkFile = new File(getDataFolder(), "check.yml");
        if (!checkFile.exists()) saveResource("check.yml", false);
        checkConfig = YamlConfiguration.loadConfiguration(checkFile);

        unmuteFile = new File(getDataFolder(), "unmute.yml");
        if (!unmuteFile.exists()) saveResource("unmute.yml", false);
        unmuteConfig = YamlConfiguration.loadConfiguration(unmuteFile);
    }

    private String getMsg(String path) {
        return color(messagesConfig.getString(path, "&cMissing: " + path));
    }

    private void savePunishments() {
        try { punishmentsConfig.save(punishmentsFile); } catch (IOException e) { e.printStackTrace(); }
    }

    private void logPunishment(UUID uuid, String name, String reason, int duration, long expireAt) {
        punishmentsConfig.set("active_mutes." + uuid.toString() + ".name", name);
        punishmentsConfig.set("active_mutes." + uuid.toString() + ".expire", expireAt);
        punishmentsConfig.set("active_mutes." + uuid.toString() + ".issued", System.currentTimeMillis());
        punishmentsConfig.set("active_mutes." + uuid.toString() + ".reason", reason);
        savePunishments();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission("chatmoderator.bypass")) return;

        UUID uuid = player.getUniqueId();
        long expire = punishmentsConfig.getLong("active_mutes." + uuid.toString() + ".expire", 0);
        long currentTime = System.currentTimeMillis() / 1000;
        long diff = expire - currentTime;

        if (expire != 0 && diff <= 0) {
            punishmentsConfig.set("active_mutes." + uuid.toString(), null);
            savePunishments();
        } else if (diff > 0) {
            String reason = punishmentsConfig.getString("active_mutes." + uuid.toString() + ".reason", "Нарушение");
            for (String line : messagesConfig.getStringList("messages.active-mute-table")) {
                player.sendMessage(color(line.replace("%reason%", reason).replace("%time%", formatTime(diff))));
            }
            event.setCancelled(true);
            return;
        }

        ConfigurationSection cats = getConfig().getConfigurationSection("categories");
        if (cats == null) return;

        String msg = event.getMessage().toLowerCase();
        String normalized = msg.replaceAll("[^а-яА-Яa-zA-Z0-9 ]", "").replaceAll("\\s+", " ").toLowerCase();
        String strictlyClean = normalized.replace(" ", "");

        for (String catKey : cats.getKeys(false)) {
            for (String word : getConfig().getStringList("categories." + catKey + ".words")) {
                String target = word.toLowerCase();
                if (msg.contains(target) || normalized.contains(target) || strictlyClean.contains(target)) {
                    event.setCancelled(true);
                    handleViolation(player, catKey, word);
                    return;
                }
            }
        }
    }

    private void handleViolation(Player player, String category, String caughtWord) {
        UUID uuid = player.getUniqueId();
        playerWarnings.putIfAbsent(uuid, new HashMap<>());
        Map<String, Integer> warns = playerWarnings.get(uuid);
        int count = warns.getOrDefault(category, 0) + 1;

        if (count >= 2) {
            int duration = getConfig().getInt("categories." + category + ".mute-time");
            String reason = getConfig().getString("categories." + category + ".mute-reason");
            long expireAt = (System.currentTimeMillis() / 1000) + duration;
            logPunishment(uuid, player.getName(), reason, duration, expireAt);
            warns.put(category, 0);

            for (String line : messagesConfig.getStringList("messages.mute-table")) {
                player.sendMessage(color(line.replace("%reason%", reason).replace("%time%", formatTime(duration))));
            }
            broadcastAdmin(getMsg("settings.mute-announcement").replace("%player%", player.getName()), "chatmoderator.alerts");
        } else {
            warns.put(category, count);
            player.sendMessage(getMsg("messages.warning").replace("%category%", category));
            broadcastAdmin(getMsg("settings.alert-format").replace("%player%", player.getName()).replace("%category%", category).replace("%word%", caughtWord), "chatmoderator.alerts");
        }
    }

    private void broadcastAdmin(String msg, String perm) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission(perm) && !alertsDisabled.contains(p.getUniqueId())) p.sendMessage(msg);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {

        if (!sender.hasPermission("chatmoderator.use") && !sender.isOp()) {
            sender.sendMessage(getMsg("messages.no-permission"));
            return true;
        }

        if (args.length == 0) return false;
        Player p = (sender instanceof Player) ? (Player) sender : null;

        switch (args[0].toLowerCase()) {
            case "reload":
                if (!sender.hasPermission("chatmoderator.reload")) return noPerm(sender);
                reloadConfig();
                createCustomConfigs();
                sender.sendMessage(getMsg("messages.reloaded"));
                break;
            case "remove":
                if (!sender.hasPermission("chatmoderator.remove") || args.length < 3) return false;
                String cat = args[1].toUpperCase();
                List<String> words = getConfig().getStringList("categories." + cat + ".words");
                if (words.remove(args[2])) {
                    getConfig().set("categories." + cat + ".words", words);
                    saveConfig();
                    sender.sendMessage(color("&aСлово '" + args[2] + "' удалено из " + cat));
                }
                break;
            case "check":
                if (!sender.hasPermission("chatmoderator.check") || p == null || args.length < 2) return false;
                String targetName = args[1];
                String uuidStr = getUUIDByName(targetName);
                if (uuidStr == null) {
                    p.sendMessage(color("&cИгрок " + targetName + " не имеет активных блокировок."));
                    return true;
                }
                openCheckMenu(p, targetName, uuidStr);
                break;
            case "list":
                if (!sender.hasPermission("chatmoderator.list") || p == null) return false;
                openListMenu(p, 0);
                break;
            case "unmute":
                if (!sender.hasPermission("chatmoderator.unmute") || args.length < 2) return false;
                unmuteProcess(args[1], sender);
                break;
            case "add":
                if (!sender.hasPermission("chatmoderator.add") || args.length < 3) return false;
                String catAdd = args[1].toUpperCase();
                List<String> wordsAdd = getConfig().getStringList("categories." + catAdd + ".words");
                wordsAdd.add(args[2]);
                getConfig().set("categories." + catAdd + ".words", wordsAdd);
                saveConfig();
                sender.sendMessage(getMsg("messages.word-added").replace("%word%", args[2]).replace("%category%", catAdd));
                break;
            case "alerts":
                if (!sender.hasPermission("chatmoderator.alerts") || p == null) return noPerm(sender);
                if (alertsDisabled.contains(p.getUniqueId())) {
                    alertsDisabled.remove(p.getUniqueId());
                    p.sendMessage(getMsg("messages.alerts-on"));
                } else {
                    alertsDisabled.add(p.getUniqueId());
                    p.sendMessage(getMsg("messages.alerts-off"));
                }
                break;
        }
        return true;
    }

    private String getUUIDByName(String name) {
        ConfigurationSection mutes = punishmentsConfig.getConfigurationSection("active_mutes");
        if (mutes == null) return null;
        for (String key : mutes.getKeys(false)) {
            if (name.equalsIgnoreCase(mutes.getString(key + ".name"))) return key;
        }
        return null;
    }

    private void unmuteProcess(String name, CommandSender sender) {
        String uuid = getUUIDByName(name);
        if (uuid != null) {
            punishmentsConfig.set("active_mutes." + uuid, null);
            savePunishments();
            sender.sendMessage(getMsg("messages.unmuted").replace("%player%", name));
            Player target = Bukkit.getPlayer(name);
            if (target != null) target.sendMessage(getMsg("messages.unmuted-target"));
        } else {
            sender.sendMessage(color("&cУ игрока " + name + " нет активных мутов."));
        }
    }

    private void openCheckMenu(Player p, String target, String uuid) {
        Inventory inv = Bukkit.createInventory(null, 45, color(checkConfig.getString("title").replace("%player%", target)));
        applyItemsFromConfig(inv, checkConfig, target);
        String reason = punishmentsConfig.getString("active_mutes." + uuid + ".reason", "Неизвестно");
        inv.setItem(22, createHead(target, reason));
        p.openInventory(inv);
    }

    private void openListMenu(Player p, int page) {
        Inventory inv = Bukkit.createInventory(null, 54, color(listConfig.getString("title") + " #" + page));
        applyItemsFromConfig(inv, listConfig, null);

        ConfigurationSection mutes = punishmentsConfig.getConfigurationSection("active_mutes");
        if (mutes != null) {
            List<String> keys = new ArrayList<>(mutes.getKeys(false));
            int slot = 10;
            for (int i = page * 28; i < keys.size() && slot < 44; i++) {
                if (slot % 9 == 0 || (slot + 1) % 9 == 0) slot++;
                String key = keys.get(i);
                inv.setItem(slot++, createHead(mutes.getString(key + ".name"), mutes.getString(key + ".reason")));
            }
        }
        p.openInventory(inv);
    }

    private void openUnmuteMenu(Player p, String target, String from) {
        String sourceTag = from.equals("list") ? "§0§r" : "§1§r";
        Inventory inv = Bukkit.createInventory(null, 54, color(unmuteConfig.getString("title") + ": " + target) + sourceTag);
        applyItemsFromConfig(inv, unmuteConfig, target);
        p.openInventory(inv);
    }

    private void applyItemsFromConfig(Inventory inv, FileConfiguration cfg, String target) {
        ConfigurationSection items = cfg.getConfigurationSection("items");
        if (items == null) return;
        for (String key : items.getKeys(false)) {
            if (items.getString(key + ".material") == null) continue;
            Material m = Material.valueOf(items.getString(key + ".material"));
            String name = color(items.getString(key + ".name"));
            if (target != null) name = name.replace("%player%", target);
            ItemStack it = new ItemStack(m);
            ItemMeta mt = it.getItemMeta(); mt.setDisplayName(name); it.setItemMeta(mt);

            if (items.contains(key + ".slots")) {
                for (int s : items.getIntegerList(key + ".slots")) inv.setItem(s, it);
            } else {
                inv.setItem(items.getInt(key + ".slot"), it);
            }
        }
    }

    private ItemStack createHead(String name, String reason) {
        ItemStack i = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta m = (SkullMeta) i.getItemMeta();
        m.setOwner(name);
        m.setDisplayName(color("&dИгрок: " + name));
        String uuid = getUUIDByName(name);
        List<String> lore = new ArrayList<>();
        lore.add(color("&7Причина: &f" + reason));
        if (uuid != null) {
            long issued = punishmentsConfig.getLong("active_mutes." + uuid + ".issued");
            long expire = punishmentsConfig.getLong("active_mutes." + uuid + ".expire") * 1000;
            lore.add(color("&7Выдано: &e" + dateFormat.format(new Date(issued))));
            lore.add(color("&7Истекает: &c" + dateFormat.format(new Date(expire))));
        }
        m.setLore(lore);
        i.setItemMeta(m);
        return i;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        String title = e.getView().getTitle();
        if (title.contains("Список") || title.contains("Проверка") || title.contains("Управление")) {
            e.setCancelled(true);
            Player p = (Player) e.getWhoClicked();
            ItemStack item = e.getCurrentItem();
            if (item == null || item.getType() == Material.AIR) return;
            int slot = e.getRawSlot();

            if (item.getType() == Material.PLAYER_HEAD) {
                String target = ChatColor.stripColor(item.getItemMeta().getDisplayName()).replace("Игрок: ", "");
                openUnmuteMenu(p, target, title.contains("Список") ? "list" : "check");
            } else if (title.contains("Список")) {
                String strippedTitle = ChatColor.stripColor(title);
                if (strippedTitle.contains("#")) {
                    int currentPage = Integer.parseInt(strippedTitle.split("#")[1].trim());
                    if (slot == listConfig.getInt("items.next.slot")) {
                        openListMenu(p, currentPage + 1);
                    } else if (slot == listConfig.getInt("items.back.slot")) {
                        if (currentPage > 0) openListMenu(p, currentPage - 1);
                    }
                }
            } else if (item.getType() == Material.GREEN_STAINED_GLASS_PANE && title.contains("Управление")) {
                String target = ChatColor.stripColor(title).split(":")[1].trim();
                unmuteProcess(target, p);
                p.closeInventory();
            } else if (item.getType() == Material.RED_STAINED_GLASS_PANE && title.contains("Управление")) {
                if (title.endsWith("§0§r")) openListMenu(p, 0);
                else p.closeInventory();
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String a, String[] args) {

        if (!s.hasPermission("chatmoderator.use") && !s.isOp()) return Collections.emptyList();

        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            if (s.hasPermission("chatmoderator.reload")) suggestions.add("reload");
            if (s.hasPermission("chatmoderator.unmute")) suggestions.add("unmute");
            if (s.hasPermission("chatmoderator.alerts")) suggestions.add("alerts");
            if (s.hasPermission("chatmoderator.add")) suggestions.add("add");
            if (s.hasPermission("chatmoderator.remove")) suggestions.add("remove");
            if (s.hasPermission("chatmoderator.check")) suggestions.add("check");
            if (s.hasPermission("chatmoderator.list")) suggestions.add("list");
            return suggestions.stream().filter(st -> st.startsWith(args[0].toLowerCase())).collect(Collectors.toList());
        }
        if (args.length == 2) {
            if ((args[0].equalsIgnoreCase("add") || args[0].equalsIgnoreCase("remove")) && s.hasPermission("chatmoderator.add")) {
                ConfigurationSection cats = getConfig().getConfigurationSection("categories");
                return cats == null ? new ArrayList<>() : new ArrayList<>(cats.getKeys(false));
            }
            if ((args[0].equalsIgnoreCase("unmute") || args[0].equalsIgnoreCase("check")) && (s.hasPermission("chatmoderator.unmute") || s.hasPermission("chatmoderator.check"))) {
                ConfigurationSection mutes = punishmentsConfig.getConfigurationSection("active_mutes");
                if (mutes == null) return new ArrayList<>();
                return mutes.getKeys(false).stream().map(k -> punishmentsConfig.getString("active_mutes." + k + ".name"))
                        .filter(name -> name != null && name.toLowerCase().startsWith(args[1].toLowerCase())).collect(Collectors.toList());
            }
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("remove") && s.hasPermission("chatmoderator.remove")) {
            String cat = args[1].toUpperCase();
            return getConfig().getStringList("categories." + cat + ".words").stream()
                    .filter(w -> w.toLowerCase().startsWith(args[2].toLowerCase())).collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    private boolean noPerm(CommandSender s) { s.sendMessage(getMsg("messages.no-permission")); return true; }
}