package me.doom;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;

public class DoomSeason extends JavaPlugin implements Listener {

    enum Power { DASH, BLAST, LIGHTNING, SMASH, HEAL, FREEZE }

    enum Hero {
        SPIDERMAN("Spider-Man", Power.DASH, PotionEffectType.JUMP_BOOST, PotionEffectType.SPEED),
        IRONMAN("Iron Man", Power.BLAST, PotionEffectType.FIRE_RESISTANCE, PotionEffectType.SLOW_FALLING),
        THOR("Thor", Power.LIGHTNING, PotionEffectType.STRENGTH, PotionEffectType.RESISTANCE),
        HULK("Hulk", Power.SMASH, PotionEffectType.STRENGTH, PotionEffectType.JUMP_BOOST),
        CAPTAINAMERICA("Captain America", Power.SMASH, PotionEffectType.RESISTANCE, PotionEffectType.SPEED),
        WOLVERINE("Wolverine", Power.HEAL, PotionEffectType.REGENERATION, PotionEffectType.STRENGTH),
        SUPERMAN("Superman", Power.BLAST, PotionEffectType.STRENGTH, PotionEffectType.SLOW_FALLING),
        BATMAN("Batman", Power.DASH, PotionEffectType.NIGHT_VISION, PotionEffectType.RESISTANCE),
        FLASH("The Flash", Power.DASH, PotionEffectType.SPEED, PotionEffectType.HASTE),
        WONDERWOMAN("Wonder Woman", Power.HEAL, PotionEffectType.STRENGTH, PotionEffectType.RESISTANCE),
        GREENLANTERN("Green Lantern", Power.BLAST, PotionEffectType.RESISTANCE, PotionEffectType.NIGHT_VISION),
        AQUAMAN("Aquaman", Power.FREEZE, PotionEffectType.WATER_BREATHING, PotionEffectType.DOLPHINS_GRACE),
        DOOM("Doctor Doom", Power.LIGHTNING, PotionEffectType.STRENGTH, PotionEffectType.RESISTANCE);

        final String title; final Power power; final PotionEffectType a, b;
        Hero(String t, Power p, PotionEffectType a, PotionEffectType b) { title = t; power = p; this.a = a; this.b = b; }
    }

    private NamespacedKey crystalKey, powerKey, pieceKey;
    private static final Material[] PIECES = { Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
            Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS };
    private static final int DOOM_COLOR = 0x2B0A3D;
    private static final String[] PIECE_NAMES = { "Tyrant Crown", "Tyrant Plate", "Tyrant Greaves", "Tyrant Boots" };
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Set<UUID> flying = new HashSet<>();
    private UUID droppedCrystal;
    private boolean doomsdayRunning;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        crystalKey = new NamespacedKey(this, "god_crystal");
        powerKey = new NamespacedKey(this, "power");
        pieceKey = new NamespacedKey(this, "tyrant_piece");
        if (!getConfig().contains("season-ends-at")) newSeasonClock();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    private void newSeasonClock() {
        long days = getConfig().getLong("season-days", 14);
        getConfig().set("season-ends-at", System.currentTimeMillis() + days * 86_400_000L);
        getConfig().set("season-over", false);
        saveConfig();
    }

    private Hero hero(Player p) {
        String s = getConfig().getString("players." + p.getUniqueId() + ".hero");
        return s == null ? null : Hero.valueOf(s);
    }

    private boolean isDoom(Player p) {
        return p.getUniqueId().toString().equals(getConfig().getString("doom"));
    }

    private void setHero(Player p, Hero h) {
        Hero old = hero(p);
        if (old != null) { p.removePotionEffect(old.a); p.removePotionEffect(old.b); }
        getConfig().set("players." + p.getUniqueId() + ".hero", h.name());
        saveConfig();
        givePower(p);
        p.sendMessage(Component.text("You are now " + h.title + "!", NamedTextColor.GOLD));
    }

    private ItemStack item(Material m, String name, NamespacedKey key, int value) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.LIGHT_PURPLE));
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, value);
        meta.setEnchantmentGlintOverride(true);
        if (meta instanceof org.bukkit.inventory.meta.LeatherArmorMeta leather)
            leather.setColor(Color.fromRGB(DOOM_COLOR));
        i.setItemMeta(meta);
        return i;
    }

    private boolean has(ItemStack i, NamespacedKey key) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(key);
    }

    /** Only the newest crystal counts, so old copies disappear. */
    private boolean isCurrent(ItemStack i) {
        return has(i, crystalKey) && i.getItemMeta().getPersistentDataContainer()
                .get(crystalKey, PersistentDataType.INTEGER) == getConfig().getInt("crystal-serial");
    }

    private void givePower(Player p) {
        for (ItemStack i : p.getInventory().getContents())
            if (has(i, powerKey)) p.getInventory().remove(i);
        p.getInventory().addItem(item(Material.BLAZE_ROD, hero(p).title + " Power (right-click)", powerKey, 1));
        giveArmor(p, hero(p));
    }

    /** Original gear names and colours, in the same order as Hero (Doom is handled separately). */
    private static final String[] GEAR = { "Weaver", "Forge", "Tempest", "Titan", "Sentinel", "Feral",
            "Zenith", "Nightwatch", "Velocity", "Valor", "Lumen", "Tide" };
    private static final int[] GEAR_COLORS = { 0x1F8A8A, 0x6E7B8B, 0x6B7A2A, 0xD9771E, 0x7A1F2B, 0x2F5D3A,
            0xEDEDED, 0xC2A36B, 0x8FD400, 0x6A3FA0, 0xE86FA8, 0x8FC9E8 };

    private void giveArmor(Player p, Hero h) {
        EquipmentSlot[] slots = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
        boolean doom = h == Hero.DOOM;
        Material[] types = doom ? PIECES : new Material[] { Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
                Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS };
        String[] parts = { " Helm", " Vest", " Leggings", " Boots" };
        for (int n = 0; n < slots.length; n++) {
            ItemStack old = p.getInventory().getItem(slots[n]);
            if (old != null && !old.getType().isAir()) {
                // keep whatever they were wearing
                p.getInventory().addItem(old.clone()).values()
                        .forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
            }
            ItemStack piece = item(types[n], doom ? PIECE_NAMES[n] : GEAR[h.ordinal()] + parts[n], powerKey, 1);
            ItemMeta meta = piece.getItemMeta();
            if (!doom) meta.addEnchant(org.bukkit.enchantments.Enchantment.PROTECTION, 1, true);
            if (!doom && meta instanceof org.bukkit.inventory.meta.LeatherArmorMeta leather)
                leather.setColor(Color.fromRGB(GEAR_COLORS[h.ordinal()]));
            meta.setUnbreakable(true);
            piece.setItemMeta(meta);
            p.getInventory().setItem(slots[n], piece);
        }
    }

    private void effect(Player p, PotionEffectType t, int level) {
        p.addPotionEffect(new PotionEffect(t, 400, level, true, false, true));
    }

    private void tick() {
        if (!getConfig().getBoolean("season-over")
                && System.currentTimeMillis() >= getConfig().getLong("season-ends-at")) endSeason();

        for (Player p : Bukkit.getOnlinePlayers()) {
            Hero h = hero(p);
            if (h == null) continue;
            effect(p, h.a, 0);
            effect(p, h.b, 0);
            for (String c : getConfig().getStringList("players." + p.getUniqueId() + ".crystals")) {
                switch (c) {
                    case "speed" -> effect(p, PotionEffectType.SPEED, 1);
                    case "strength" -> effect(p, PotionEffectType.STRENGTH, 1);
                    case "sky" -> {
                        effect(p, PotionEffectType.JUMP_BOOST, 1);
                        effect(p, PotionEffectType.SLOW_FALLING, 0);
                    }
                    default -> { }
                }
            }

            boolean god = false;
            for (ItemStack i : p.getInventory().getContents()) {
                if (!has(i, crystalKey)) continue;
                if (isCurrent(i)) god = true; else p.getInventory().remove(i);
            }
            boolean survival = p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
            if (god) {
                int level = isDoom(p) ? 3 : 1;
                effect(p, PotionEffectType.STRENGTH, level);
                effect(p, PotionEffectType.RESISTANCE, level);
                effect(p, PotionEffectType.REGENERATION, level);
                p.setGlowing(true);
                if (survival) { p.setAllowFlight(true); flying.add(p.getUniqueId()); }
                p.sendActionBar(Component.text(isDoom(p) ? "GOD EMPEROR DOOM" : "YOU ARE A GOD", NamedTextColor.YELLOW));
            } else if (flying.remove(p.getUniqueId())) {
                p.setGlowing(false);
                if (survival) { p.setFlying(false); p.setAllowFlight(false); }
                p.removePotionEffect(PotionEffectType.STRENGTH);
                p.removePotionEffect(PotionEffectType.RESISTANCE);
                p.removePotionEffect(PotionEffectType.REGENERATION);
            }
        }

        // Rescue the crystal from the void
        if (droppedCrystal != null && Bukkit.getEntity(droppedCrystal) instanceof Item it
                && it.getLocation().getY() < it.getWorld().getMinHeight()) {
            it.setVelocity(new Vector());
            it.teleport(it.getWorld().getSpawnLocation());
            Bukkit.broadcast(Component.text("The God Crystal returned to spawn!", NamedTextColor.AQUA));
        }
    }

    private void endSeason() {
        getConfig().set("season-over", true);
        saveConfig();
        Bukkit.broadcast(Component.text("THE SEASON IS OVER. Doom may now use /doomsday", NamedTextColor.DARK_RED));
    }

    // ---------- players ----------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (hero(e.getPlayer()) == null) randomHero(e.getPlayer());
        else givePower(e.getPlayer());
    }

    private void randomHero(Player p) {
            Hero[] all = Hero.values();
        setHero(p, all[new Random().nextInt(all.length - 1)]); // Doom is last, so never random
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        getServer().getScheduler().runTask(this, () -> { if (hero(e.getPlayer()) != null) givePower(e.getPlayer()); });
    }

    /** Monsters sometimes drop a Tyrant piece. Players can trade or steal them. */
    @EventHandler
    public void onKill(EntityDeathEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(npcKey())) { npcDeath(e); return; }
        if (!(e.getEntity() instanceof Monster) || e.getEntity().getKiller() == null) return;
        if (getConfig().getString("doom") != null) return;
        if (Math.random() >= getConfig().getDouble("piece-drop-chance", 0.03)) return;
        int n = new Random().nextInt(PIECES.length);
        e.getDrops().add(item(PIECES[n], PIECE_NAMES[n], pieceKey, n));
        e.getEntity().getKiller().sendMessage(Component.text("A " + PIECE_NAMES[n] + " dropped!", NamedTextColor.GREEN));
    }

    /** Tyrant pieces are also hidden in structure chests. */
    @EventHandler
    public void onLoot(org.bukkit.event.world.LootGenerateEvent e) {
        if (!(e.getInventoryHolder() instanceof org.bukkit.block.Container)) return;
        if (getConfig().getString("doom") != null) return;
        if (Math.random() >= getConfig().getDouble("chest-chance", 0.15)) return;
        int n = new Random().nextInt(PIECES.length);
        e.getLoot().add(item(PIECES[n], PIECE_NAMES[n], pieceKey, n));
    }

    private NamespacedKey npcKey() {
        return new NamespacedKey(this, "hero_npc");
    }

    private void spawnNpc(Location at) {
        int n = new Random().nextInt(GEAR.length);
        String crystal = List.of("speed", "strength", "sky").get(new Random().nextInt(3));
        at.getWorld().spawn(at, Husk.class, npc -> {
            npc.setAdult();
            npc.customName(Component.text(GEAR[n] + " (NPC hero)", NamedTextColor.GOLD));
            npc.setCustomNameVisible(true);
            npc.setRemoveWhenFarAway(false);
            npc.setCanPickupItems(false);
            npc.getPersistentDataContainer().set(npcKey(), PersistentDataType.STRING, crystal);
            var gear = npc.getEquipment();
            gear.setHelmet(dyed(Material.LEATHER_HELMET, n));
            gear.setChestplate(dyed(Material.LEATHER_CHESTPLATE, n));
            gear.setLeggings(dyed(Material.LEATHER_LEGGINGS, n));
            gear.setBoots(dyed(Material.LEATHER_BOOTS, n));
            for (EquipmentSlot slot : new EquipmentSlot[] { EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                    EquipmentSlot.LEGS, EquipmentSlot.FEET })
                gear.setDropChance(slot, 0f);
        });
    }

    private ItemStack dyed(Material m, int n) {
        ItemStack i = new ItemStack(m);
        var meta = (org.bukkit.inventory.meta.LeatherArmorMeta) i.getItemMeta();
        meta.setColor(Color.fromRGB(GEAR_COLORS[n]));
        i.setItemMeta(meta);
        return i;
    }

    /** Beating an NPC hero works like beating a player: you take its crystal. */
    private void npcDeath(EntityDeathEvent e) {
        e.getDrops().clear();
        Player killer = e.getEntity().getKiller();
        if (killer == null) return;
        String crystal = e.getEntity().getPersistentDataContainer().get(npcKey(), PersistentDataType.STRING);
        String path = "players." + killer.getUniqueId() + ".crystals";
        List<String> mine = new ArrayList<>(getConfig().getStringList(path));
        if (!mine.contains(crystal)) {
            mine.add(crystal);
            getConfig().set(path, mine);
            saveConfig();
            killer.sendMessage(Component.text("You took the " + crystal + " crystal!", NamedTextColor.AQUA));
        }
        if (getConfig().getString("doom") == null && Math.random() < 0.15) {
            int n = new Random().nextInt(PIECES.length);
            e.getDrops().add(item(PIECES[n], PIECE_NAMES[n], pieceKey, n));
        }
    }

    private List<String> missingPieces(Player p) {
        List<String> missing = new ArrayList<>(Arrays.asList(PIECE_NAMES));
        for (ItemStack i : p.getInventory().getContents())
            if (has(i, pieceKey))
                missing.remove(PIECE_NAMES[i.getItemMeta().getPersistentDataContainer()
                        .get(pieceKey, PersistentDataType.INTEGER)]);
        return missing;
    }

    /** Full Tyrant Armor: Doom takes only a tiny part of every hit (about 10x tougher than netherite). */
    @EventHandler(ignoreCancelled = true)
    public void onDoomDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !isDoom(p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID
                || e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        for (ItemStack piece : p.getInventory().getArmorContents())
            if (!has(piece, powerKey)) return;
        e.setDamage(e.getDamage() * getConfig().getDouble("doom-damage-taken", 0.03));
    }

    // ---------- powers ----------

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND || !has(e.getItem(), powerKey) || e.getItem().getType() != Material.BLAZE_ROD) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        Hero h = hero(p);
        if (h == null) return;
        long now = System.currentTimeMillis();
        long ready = cooldowns.getOrDefault(p.getUniqueId(), 0L);
        if (now < ready) {
            p.sendActionBar(Component.text("Wait " + ((ready - now) / 1000 + 1) + "s", NamedTextColor.RED));
            return;
        }
        cooldowns.put(p.getUniqueId(), now + getConfig().getInt("cooldown-seconds") * 1000L);

        switch (h.power) {
            case DASH -> p.setVelocity(p.getLocation().getDirection().multiply(2).setY(0.6));
            case BLAST -> p.launchProjectile(SmallFireball.class);
            case LIGHTNING -> {
                var block = p.getTargetBlockExact(40);
                if (block != null) block.getWorld().strikeLightning(block.getLocation());
            }
            case SMASH -> {
                p.getWorld().spawnParticle(Particle.EXPLOSION, p.getLocation(), 8, 2, 0.5, 2);
                for (Entity en : p.getNearbyEntities(5, 3, 5))
                    if (en instanceof LivingEntity l) {
                        l.damage(8, p);
                        l.setVelocity(new Vector(0, 1, 0));
                    }
            }
            case HEAL -> p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
            case FREEZE -> {
                for (Entity en : p.getNearbyEntities(8, 4, 8))
                    if (en instanceof LivingEntity l)
                        l.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 4));
            }
        }
    }

    // ---------- keep the crystal and power items safe ----------

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (has(e.getItemDrop().getItemStack(), powerKey)) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(i -> has(i, powerKey));
        if (e.getKeepInventory()) dropCrystal(e.getEntity());
        takeCrystals(e.getEntity(), e.getEntity().getKiller());
    }

    /** The killer takes every crystal the other hero had. */
    private void takeCrystals(Player victim, Player killer) {
        if (killer == null || killer == victim) return;
        String from = "players." + victim.getUniqueId() + ".crystals";
        String to = "players." + killer.getUniqueId() + ".crystals";
        List<String> taken = getConfig().getStringList(from);
        if (taken.isEmpty()) return;
        List<String> mine = new ArrayList<>(getConfig().getStringList(to));
        for (String c : taken)
            if (!mine.contains(c)) mine.add(c);
        getConfig().set(to, mine);
        getConfig().set(from, null);
        saveConfig();
        killer.sendMessage(Component.text("You took the " + String.join(", ", taken) + " crystal!", NamedTextColor.AQUA));
        victim.sendMessage(Component.text("Your crystal was taken. Pick a new one with /crystal", NamedTextColor.RED));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        dropCrystal(e.getPlayer());
    }

    private void dropCrystal(Player p) {
        for (ItemStack i : p.getInventory().getContents())
            if (isCurrent(i)) {
                p.getWorld().dropItem(p.getLocation(), i.clone());
                p.getInventory().remove(i);
            }
    }

    @EventHandler
    public void onItemSpawn(ItemSpawnEvent e) {
        Item it = e.getEntity();
        if (!isCurrent(it.getItemStack())) return;
        it.setInvulnerable(true);
        it.setUnlimitedLifetime(true);
        it.setGlowing(true);
        droppedCrystal = it.getUniqueId();
    }

    @EventHandler
    public void onMobPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player) && has(e.getItem().getItemStack(), crystalKey)) e.setCancelled(true);
    }

    @EventHandler
    public void onHopper(InventoryPickupItemEvent e) {
        if (has(e.getItem().getItemStack(), crystalKey)) e.setCancelled(true);
    }

    private boolean locked(ItemStack i) {
        return has(i, crystalKey) || has(i, powerKey);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        ItemStack hotbar = e.getHotbarButton() >= 0 ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton()) : null;
        ItemStack off = e.getClick() == ClickType.SWAP_OFFHAND ? e.getWhoClicked().getInventory().getItemInOffHand() : null;
        ItemStack cur = e.getCurrentItem(), cursor = e.getCursor();
        boolean involved = locked(cur) || locked(cursor) || locked(hotbar) || locked(off);
        boolean container = e.getView().getTopInventory().getType() != InventoryType.CRAFTING;
        boolean bundle = (cur != null && cur.getType().name().endsWith("BUNDLE"))
                || cursor.getType().name().endsWith("BUNDLE");
        if (involved && (container || bundle)) e.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (locked(e.getOldCursor()) && e.getView().getTopInventory().getType() != InventoryType.CRAFTING)
            e.setCancelled(true);
    }

    @EventHandler
    public void onEntityClick(PlayerInteractEntityEvent e) {
        if (locked(e.getPlayer().getInventory().getItem(e.getHand()))) e.setCancelled(true);
    }

    @EventHandler
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (locked(e.getPlayerItem())) e.setCancelled(true);
    }

    // ---------- commands ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        String arg = args.length > 0 ? args[0].toLowerCase() : "";
        switch (c.getName()) {
            case "doom" -> {
                if (!(s instanceof Player p)) return true;
                if (arg.equals("pieces") && p.hasPermission("doomseason.admin")) {
                    for (int n = 0; n < PIECES.length; n++)
                        p.getInventory().addItem(item(PIECES[n], PIECE_NAMES[n], pieceKey, n));
                } else if (!arg.equals("claim")) {
                    List<String> missing = missingPieces(p);
                    p.sendMessage(missing.isEmpty() ? "You have all 4 pieces! Type /doom claim"
                            : "Still missing: " + String.join(", ", missing) + ". Monsters drop them.");
                } else if (getConfig().getString("doom") != null) {
                    p.sendMessage("Someone is already Doom. Only one person can be Doom!");
                } else if (!missingPieces(p).isEmpty()) {
                    p.sendMessage("You need all 4 pieces. Type /doom to see what is missing.");
                } else {
                    for (ItemStack i : p.getInventory().getContents())
                        if (has(i, pieceKey)) p.getInventory().remove(i);
                    getConfig().set("doom", p.getUniqueId().toString());
                    setHero(p, Hero.DOOM);
                    Bukkit.broadcast(Component.text(p.getName() + " IS NOW DOCTOR DOOM", NamedTextColor.DARK_GREEN));
                }
            }
            case "hero" -> {
                if (!(s instanceof Player p)) return true;
                String want = String.join("", args).replace("-", "").toUpperCase(Locale.ROOT);
                Hero pick = null;
                for (Hero h : Hero.values())
                    if (h != Hero.DOOM && h.name().equals(want)) pick = h;
                if (isDoom(p)) p.sendMessage("Doom cannot switch heroes.");
                else if (pick == null) p.sendMessage("Pick one: spiderman, ironman, thor, hulk, captainamerica, "
                        + "wolverine, superman, batman, flash, wonderwoman, greenlantern, aquaman");
                else setHero(p, pick);
            }
            case "crystal" -> {
                if (!(s instanceof Player p)) return true;
                if (!List.of("speed", "strength", "sky").contains(arg)) {
                    p.sendMessage("Pick one: /crystal speed, /crystal strength or /crystal sky");
                } else if (!getConfig().getStringList("players." + p.getUniqueId() + ".crystals").isEmpty()) {
                    p.sendMessage("You already have a crystal. You can only pick again if someone takes it.");
                } else {
                    for (PotionEffectType t : List.of(PotionEffectType.SPEED, PotionEffectType.STRENGTH,
                            PotionEffectType.JUMP_BOOST, PotionEffectType.SLOW_FALLING))
                        p.removePotionEffect(t);
                    getConfig().set("players." + p.getUniqueId() + ".crystals", List.of(arg));
                    saveConfig();
                    p.sendMessage(Component.text("You chose the " + arg + " crystal!", NamedTextColor.AQUA));
                }
            }
            case "npc" -> {
                if (!(s instanceof Player p)) return true;
                int count = 1;
                try { if (args.length > 0) count = Integer.parseInt(args[0]); }
                catch (NumberFormatException ex) { p.sendMessage("Use /npc 3"); return true; }
                count = Math.max(1, Math.min(count, 10));
                for (int i = 0; i < count; i++)
                    spawnNpc(p.getLocation().add(Math.random() * 10 - 5, 0, Math.random() * 10 - 5));
            }
            case "doomsday" -> {
                if (!(s instanceof Player p) || !isDoom(p)) s.sendMessage("Only Doom can do this.");
                else if (!getConfig().getBoolean("season-over")) p.sendMessage("The season is not over yet.");
                else if (doomsdayRunning || getConfig().getBoolean("doomsday-used")) p.sendMessage("Doomsday already happened.");
                else doomsday(p);
            }
            case "godcrystal" -> {
                if (!(s instanceof Player p)) return true;
                getConfig().set("crystal-serial", getConfig().getInt("crystal-serial") + 1);
                saveConfig();
                if (droppedCrystal != null && Bukkit.getEntity(droppedCrystal) != null) Bukkit.getEntity(droppedCrystal).remove();
                p.getWorld().dropItem(p.getLocation(), item(Material.NETHER_STAR, "God Crystal", crystalKey, getConfig().getInt("crystal-serial")));
                Bukkit.broadcast(Component.text("The God Crystal has appeared!", NamedTextColor.AQUA));
            }
            case "season" -> {
                if (arg.equals("end")) endSeason();
                else if (arg.equals("reset")) {
                    for (Player p : Bukkit.getOnlinePlayers()) p.getInventory().clear();
                    getConfig().set("players", null);
                    getConfig().set("doom", null);
                    getConfig().set("doomsday-used", false);
                    getConfig().set("crystal-serial", getConfig().getInt("crystal-serial") + 1);
                    newSeasonClock();
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        p.getActivePotionEffects().forEach(x -> p.removePotionEffect(x.getType()));
                        randomHero(p);
                    }
                } else s.sendMessage("Use /season end or /season reset");
            }
        }
        return true;
    }

    private void doomsday(Player doom) {
        doomsdayRunning = true;
        for (int i = 10; i > 0; i--) {
            int n = i;
            getServer().getScheduler().runTaskLater(this, () ->
                    Bukkit.broadcast(Component.text("DOOMSDAY IN " + n, NamedTextColor.DARK_RED)), (10 - i) * 20L);
        }
        getServer().getScheduler().runTaskLater(this, () -> {
            boolean breakBlocks = getConfig().getBoolean("destroy-blocks");
            for (Player p : Bukkit.getOnlinePlayers()) {
                World w = p.getWorld();
                w.setStorm(true);
                w.setThundering(true);
                for (int i = 0; i < 12; i++) {
                    Location l = p.getLocation().add(Math.random() * 30 - 15, 0, Math.random() * 30 - 15);
                    w.strikeLightningEffect(l);
                    w.createExplosion(l, 6f, breakBlocks, breakBlocks);
                }
                p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_DEATH, 1f, 0.6f);
                if (!p.equals(doom) && p.getGameMode() == GameMode.SURVIVAL) p.setHealth(0);
            }
            getConfig().set("doomsday-used", true);
            saveConfig();
            doomsdayRunning = false;
            Bukkit.broadcast(Component.text("DOOM HAS DESTROYED THE WORLD", NamedTextColor.DARK_RED));
        }, 200L);
    }
}
