package com.chesssmp;

import org.bukkit.*;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;

public final class ChessSMP extends JavaPlugin implements Listener, CommandExecutor {
    private enum Side { BLACK, WHITE }
    private enum Piece { PAWN, KNIGHT, BISHOP, ROOK, QUEEN, KING }

    private final Map<UUID, Piece> pieces = new HashMap<>();
    private final Map<UUID, Side> sides = new HashMap<>();
    private final Map<UUID, Integer> charge = new HashMap<>();
    private final Map<UUID, Integer> killProgress = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Set<UUID> permanentlyOut = new HashSet<>();
    private final Random random = new Random();
    private NamespacedKey itemKey;
    private static final String MENU = ChatColor.DARK_AQUA + "Royal Chessboard";
    private static final String PREFIX = ChatColor.GOLD + "[ChessSMP] " + ChatColor.RESET;

    @Override public void onEnable() {
        itemKey = new NamespacedKey(this, "item_type");
        loadStoredPlayers();
        Objects.requireNonNull(getCommand("chess")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        registerRecipes();
        Bukkit.getScheduler().runTaskTimer(this, this::refreshPassives, 20L, 60L);
        getLogger().info("ChessSMP loaded. Back up your world before testing gameplay changes.");
    }

    @Override public void onDisable() { saveAll(); }

    private void loadStoredPlayers() {
        for (String raw : getConfig().getConfigurationSection("players") == null ? Set.<String>of() : getConfig().getConfigurationSection("players").getKeys(false)) {
            try {
                UUID id = UUID.fromString(raw); String base = "players." + raw;
                pieces.put(id, Piece.valueOf(getConfig().getString(base + ".piece", "PAWN")));
                sides.put(id, Side.valueOf(getConfig().getString(base + ".side", "WHITE")));
                charge.put(id, Math.max(0, Math.min(5, getConfig().getInt(base + ".charge", 3))));
                killProgress.put(id, getConfig().getInt(base + ".kills", 0));
            } catch (RuntimeException ignored) { getLogger().warning("Skipped invalid saved ChessSMP player entry: " + raw); }
        }
        for (String raw : getConfig().getStringList("permanently-out")) try { permanentlyOut.add(UUID.fromString(raw)); } catch (IllegalArgumentException ignored) {}
    }

    private void saveAll() {
        for (UUID id : new HashSet<>(pieces.keySet())) {
            String base = "players." + id;
            getConfig().set(base + ".piece", pieces.getOrDefault(id, Piece.PAWN).name());
            getConfig().set(base + ".side", sides.getOrDefault(id, Side.WHITE).name());
            getConfig().set(base + ".charge", charge.getOrDefault(id, 3));
            getConfig().set(base + ".kills", killProgress.getOrDefault(id, 0));
        }
        getConfig().set("permanently-out", permanentlyOut.stream().map(UUID::toString).toList());
        saveConfig();
    }

    @EventHandler public void onLogin(PlayerLoginEvent e) {
        if (permanentlyOut.contains(e.getPlayer().getUniqueId())) e.disallow(PlayerLoginEvent.Result.KICK_BANNED,
                ChatColor.RED + "You are out of Checkmate Charge. A Heart of Revival is required to return.");
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!pieces.containsKey(p.getUniqueId())) {
            charge.put(p.getUniqueId(), 3); killProgress.put(p.getUniqueId(), 0);
            sides.put(p.getUniqueId(), random.nextBoolean() ? Side.BLACK : Side.WHITE);
            setPiece(p, Piece.PAWN);
        } else applyPieceStats(p);
        giveBoard(p); refreshPassives();
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) { saveAll(); }

    private void assignRandom(Player p, boolean announce) {
        // A reroll by a current King first frees that King slot and removes the old crown.
        if (pieces.getOrDefault(p.getUniqueId(), Piece.PAWN) == Piece.KING) setPiece(p, Piece.PAWN);
        List<Piece> choices = new ArrayList<>(List.of(Piece.PAWN, Piece.KNIGHT, Piece.BISHOP, Piece.ROOK, Piece.QUEEN));
        if (kingCount() < 2) choices.add(Piece.KING);
        Piece chosen = choices.get(random.nextInt(choices.size()));
        if (chosen == Piece.KING) {
            if (hasKingSide(Side.BLACK) && hasKingSide(Side.WHITE)) chosen = Piece.PAWN;
            else sides.put(p.getUniqueId(), hasKingSide(Side.BLACK) ? Side.WHITE : Side.BLACK);
        }
        setPiece(p, chosen);
        if (announce) p.sendTitle(ChatColor.GOLD + pretty(chosen), ChatColor.GRAY + sideName(p) + " side", 5, 35, 10);
    }

    private int kingCount() { return (int) pieces.values().stream().filter(v -> v == Piece.KING).count(); }
    private boolean hasKingSide(Side side) { return pieces.entrySet().stream().anyMatch(e -> e.getValue() == Piece.KING && sides.getOrDefault(e.getKey(), Side.WHITE) == side); }
    private String sideName(Player p) { return sides.getOrDefault(p.getUniqueId(), Side.WHITE) == Side.BLACK ? "Black" : "White"; }
    private String pretty(Piece piece) { String s = piece.name().toLowerCase(Locale.ROOT); return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private void setPiece(Player p, Piece piece) {
        UUID id = p.getUniqueId();
        Piece old = pieces.put(id, piece);
        if (old == Piece.BISHOP && piece != Piece.BISHOP) {
            ItemStack held = p.getInventory().getItemInMainHand();
            if (held.getType() == Material.CROSSBOW && held.containsEnchantment(Enchantment.QUICK_CHARGE) && held.getEnchantmentLevel(Enchantment.QUICK_CHARGE) == 5) held.removeEnchantment(Enchantment.QUICK_CHARGE);
        }
        if (old == Piece.KING && piece != Piece.KING) removeKingCrown(p);
        if (piece == Piece.KING && old != Piece.KING) giveKingCrown(p);
        applyPieceStats(p);
        p.sendMessage(PREFIX + "You are now " + sideName(p) + " " + pretty(piece) + ".");
        saveAll();
    }

    private void applyPieceStats(Player p) {
        boolean king = pieces.getOrDefault(p.getUniqueId(), Piece.PAWN) == Piece.KING;
        var attr = p.getAttribute(Attribute.MAX_HEALTH);
        if (attr != null) attr.setBaseValue(king ? 40.0 : 20.0);
        if (p.getHealth() > (king ? 40.0 : 20.0)) p.setHealth(king ? 40.0 : 20.0);
    }

    private void giveKingCrown(Player p) {
        Side side = sides.getOrDefault(p.getUniqueId(), Side.WHITE);
        ItemStack crown = new ItemStack(Material.LEATHER_HELMET);
        ItemMeta meta = crown.getItemMeta();
        meta.setDisplayName(side == Side.BLACK ? ChatColor.BLACK + "Black King's Crown" : ChatColor.WHITE + "White King's Crown");
        if (meta instanceof LeatherArmorMeta leather) leather.setColor(side == Side.BLACK ? Color.BLACK : Color.WHITE);
        meta.setCustomModelData(side == Side.BLACK ? 1012 : 1013);
        meta.setLore(List.of(ChatColor.GRAY + "Exclusive to the " + sideName(p) + " King"));
        meta.addEnchant(Enchantment.PROTECTION, 3, true);
        meta.addEnchant(Enchantment.BINDING_CURSE, 1, true);
        meta.addEnchant(Enchantment.VANISHING_CURSE, 1, true);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, "KING_CROWN_" + side.name());
        crown.setItemMeta(meta);
        ItemStack old = p.getInventory().getHelmet();
        if (old != null && old.getType() != Material.AIR && !isKingCrown(old)) p.getWorld().dropItemNaturally(p.getLocation(), old);
        p.getInventory().setHelmet(crown);
    }

    private void removeKingCrown(Player p) {
        ItemStack helmet = p.getInventory().getHelmet();
        if (isKingCrown(helmet)) p.getInventory().setHelmet(null);
        for (int i = 0; i < p.getInventory().getSize(); i++) if (isKingCrown(p.getInventory().getItem(i))) p.getInventory().setItem(i, null);
    }
    private boolean isKingCrown(ItemStack item) { return hasType(item, "KING_CROWN_BLACK") || hasType(item, "KING_CROWN_WHITE"); }

    private void giveBoard(Player p) {
        if (containsType(p, "ROYAL_CHESSBOARD")) return;
        ItemStack board = customItem(Material.HEART_OF_THE_SEA, "ROYAL_CHESSBOARD", ChatColor.GOLD + "Royal Chessboard",
                List.of(ChatColor.GRAY + "Right-click to open your piece and abilities", ChatColor.YELLOW + "Checkmate Charge: " + charge.getOrDefault(p.getUniqueId(), 3) + "/5"), 1001);
        p.getInventory().addItem(board);
    }

    private ItemStack customItem(Material material, String type, String name, List<String> lore, int model) {
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name); meta.setLore(lore); meta.setCustomModelData(model);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, type);
        item.setItemMeta(meta); return item;
    }
    private String typeOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }
    private boolean hasType(ItemStack item, String type) { return Objects.equals(typeOf(item), type); }
    private boolean containsType(Player p, String type) { return Arrays.stream(p.getInventory().getContents()).anyMatch(i -> hasType(i, type)); }

    @EventHandler public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer(); ItemStack item = e.getItem(); String type = typeOf(item);
        if ("ROYAL_CHESSBOARD".equals(type)) { e.setCancelled(true); openBoard(p); }
        else if ("PIECE_REROLL".equals(type)) { e.setCancelled(true); item.setAmount(item.getAmount() - 1); assignRandom(p, true); }
        else if ("BISHOPS_EYE".equals(type)) { e.setCancelled(true); useBishopsEye(p); }
        else if ("HEART_OF_REVIVAL".equals(type)) { e.setCancelled(true); p.sendMessage(PREFIX + "Hold the Heart and use /chess revive <player> to revive someone."); }
    }

    private void openBoard(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, MENU);
        Piece piece = pieces.getOrDefault(p.getUniqueId(), Piece.PAWN);
        inv.setItem(4, named(Material.NETHER_STAR, ChatColor.GOLD + sideName(p) + " " + pretty(piece), List.of(ChatColor.GRAY + "Your current piece")));
        inv.setItem(13, named(Material.EXPERIENCE_BOTTLE, ChatColor.GREEN + "Checkmate Charge: " + charge.getOrDefault(p.getUniqueId(), 3) + "/5", List.of(ChatColor.GRAY + "At 5 charge, abilities are upgraded", ChatColor.GRAY + "Charge is never shown in the action bar")));
        inv.setItem(22, named(abilityIcon(piece), ChatColor.AQUA + "Use " + pretty(piece) + " Ability", List.of(ChatColor.YELLOW + "Click to activate", ChatColor.GRAY + abilityDescription(piece))));
        inv.setItem(26, named(Material.BARRIER, ChatColor.RED + "Close", List.of()));
        p.openInventory(inv);
    }
    private Material abilityIcon(Piece p) { return switch (p) { case PAWN -> Material.IRON_INGOT; case KNIGHT -> Material.MACE; case BISHOP -> Material.ENDER_EYE; case ROOK -> Material.SHIELD; case QUEEN -> Material.DIAMOND; case KING -> Material.GOLDEN_HELMET; }; }
    private String abilityDescription(Piece p) { return switch (p) { case PAWN -> "No special ability"; case KNIGHT -> "Leap and smash on landing"; case BISHOP -> "Teleport up to 30 blocks (upgraded at 5 charge)"; case ROOK -> "Disable a nearby enemy shield"; case QUEEN -> "Dash forward"; case KING -> "Royal rally for nearby allies"; }; }
    private ItemStack named(Material material, String name, List<String> lore) { ItemStack i = new ItemStack(material); ItemMeta m = i.getItemMeta(); m.setDisplayName(name); m.setLore(lore); i.setItemMeta(m); return i; }

    @EventHandler public void onMenu(InventoryClickEvent e) {
        if (!MENU.equals(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getRawSlot() == 22) { p.closeInventory(); useAbility(p); }
        else if (e.getRawSlot() == 26) p.closeInventory();
    }

    private void useAbility(Player p) {
        Piece piece = pieces.getOrDefault(p.getUniqueId(), Piece.PAWN);
        if (piece == Piece.PAWN) { p.sendMessage(PREFIX + "Pawns have no special ability."); return; }
        long now = System.currentTimeMillis(); long ready = cooldowns.getOrDefault(p.getUniqueId(), 0L);
        if (now < ready) { p.sendMessage(PREFIX + "Ability cooldown: " + ((ready - now + 999) / 1000) + "s"); return; }
        int power = charge.getOrDefault(p.getUniqueId(), 3);
        boolean upgraded = power >= 5;
        switch (piece) {
            case KNIGHT -> { p.setVelocity(p.getLocation().getDirection().multiply(upgraded ? 1.0 : 0.8).setY(upgraded ? 1.3 : 1.05)); p.sendMessage(PREFIX + "Land near an opponent to perform your smash!"); }
            case BISHOP -> teleportBishop(p, upgraded);
            case ROOK -> disableNearestShield(p, upgraded);
            case QUEEN -> dash(p, upgraded);
            case KING -> {
                for (Player ally : p.getWorld().getPlayers()) if (ally != p && ally.getLocation().distanceSquared(p.getLocation()) <= (upgraded ? 256 : 144) && sides.getOrDefault(ally.getUniqueId(), Side.WHITE) == sides.getOrDefault(p.getUniqueId(), Side.WHITE)) ally.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, upgraded ? 160 : 100, upgraded ? 1 : 0));
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, upgraded ? 160 : 100, upgraded ? 1 : 0));
            }
            default -> { }
        }
        cooldowns.put(p.getUniqueId(), now + 15000L);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .7f, 1.4f);
    }

    private void teleportBishop(Player p, boolean upgraded) {
        int range = upgraded ? 30 : 20;
        org.bukkit.block.Block hit = p.getTargetBlockExact(range);
        if (hit == null) { p.sendMessage(PREFIX + "Look at a block within " + range + " blocks."); return; }
        Location target = hit.getLocation().add(0.5, 1, 0.5);
        if (!target.getBlock().isPassable() || !target.clone().add(0, 1, 0).getBlock().isPassable()) { p.sendMessage(PREFIX + "That landing spot is blocked."); return; }
        target.setYaw(p.getLocation().getYaw()); target.setPitch(p.getLocation().getPitch()); p.teleport(target);
    }
    private void useBishopsEye(Player p) {
        long now = System.currentTimeMillis(); long ready = cooldowns.getOrDefault(p.getUniqueId(), 0L);
        if (now < ready) { p.sendMessage(PREFIX + "Ability cooldown: " + ((ready - now + 999) / 1000) + "s"); return; }
        dash(p); cooldowns.put(p.getUniqueId(), now + 15000L);
    }
    private void dash(Player p) { dash(p, false); }
    private void dash(Player p, boolean upgraded) { Vector v = p.getLocation().getDirection().normalize().multiply(upgraded ? 2.5 : 1.8); v.setY(Math.max(0.25, v.getY() + (upgraded ? 0.45 : 0.25))); p.setVelocity(v); p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 20, .4, .2, .4, .03); }
    private void disableNearestShield(Player p) { disableNearestShield(p, false); }
    private void disableNearestShield(Player p, boolean upgraded) {
        double rangeSquared = upgraded ? 100 : 36;
        Player target = Bukkit.getOnlinePlayers().stream().filter(t -> t != p && t.getWorld() == p.getWorld() && t.getLocation().distanceSquared(p.getLocation()) <= rangeSquared)
                .min(Comparator.comparingDouble(t -> t.getLocation().distanceSquared(p.getLocation()))).orElse(null);
        if (target == null) { p.sendMessage(PREFIX + "No opponent is close enough."); return; }
        target.setCooldown(Material.SHIELD, 600); target.sendMessage(PREFIX + "Your shield has been disabled for 30 seconds!"); p.sendMessage(PREFIX + "Disabled " + target.getName() + "'s shield for 30 seconds.");
    }

    @EventHandler public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        if (pieces.getOrDefault(p.getUniqueId(), Piece.PAWN) != Piece.KNIGHT || p.getFallDistance() < 2.5f) return;
        Player victim = p.getNearbyEntities(4, 2, 4).stream().filter(x -> x instanceof Player).map(x -> (Player)x)
                .filter(x -> sides.getOrDefault(x.getUniqueId(), Side.WHITE) != sides.getOrDefault(p.getUniqueId(), Side.WHITE))
                .min(Comparator.comparingDouble(x -> x.getLocation().distanceSquared(p.getLocation()))).orElse(null);
        if (victim != null) {
            double damage = Math.min(10.0, Math.max(2.0, p.getFallDistance() * 1.5));
            victim.damage(damage, p); victim.getWorld().spawnParticle(Particle.CRIT, victim.getLocation().add(0, 1, 0), 25, .5, .4, .5, .1);
            e.setCancelled(true);
        }
    }

    private void refreshPassives() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Piece piece = pieces.getOrDefault(p.getUniqueId(), Piece.PAWN);
            switch (piece) {
                case ROOK -> p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 100, 1, true, false, true));
                case KNIGHT -> p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 1, true, false, true));
                case QUEEN, KING -> {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 100, 0, true, false, true));
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 0, true, false, true));
                    PotionEffectType weaving = PotionEffectType.getByKey(NamespacedKey.minecraft("weaving"));
                    if (weaving != null) p.addPotionEffect(new PotionEffect(weaving, 100, 0, true, false, true));
                }
                default -> { }
            }
            ItemStack held = p.getInventory().getItemInMainHand();
            if (piece == Piece.BISHOP && held.getType() == Material.CROSSBOW) held.addUnsafeEnchantment(Enchantment.QUICK_CHARGE, 5);
            if (p.getInventory().getHelmet() != null && hasType(p.getInventory().getHelmet(), "CROWN_OF_CHECKMATE")) p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 100, 2, true, false, true));
            if (hasType(held, "KNIGHTSTAR") || hasType(p.getInventory().getItemInOffHand(), "KNIGHTSTAR")) p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 2, true, false, true));
        }
    }

    @EventHandler public void onHeldItemChange(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        ItemStack old = p.getInventory().getItem(e.getPreviousSlot());
        if (pieces.getOrDefault(p.getUniqueId(), Piece.PAWN) == Piece.BISHOP) {
            if (old != null && old.getType() == Material.CROSSBOW && old.containsEnchantment(Enchantment.QUICK_CHARGE) && old.getEnchantmentLevel(Enchantment.QUICK_CHARGE) == 5)
                old.removeEnchantment(Enchantment.QUICK_CHARGE);
            ItemStack next = p.getInventory().getItem(e.getNewSlot());
            if (next != null && next.getType() == Material.CROSSBOW) next.addUnsafeEnchantment(Enchantment.QUICK_CHARGE, 5);
        }
    }

    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Player dead = e.getEntity(); Player killer = dead.getKiller(); UUID deadId = dead.getUniqueId();
        Piece deadPiece = pieces.getOrDefault(deadId, Piece.PAWN);
        e.getDrops().removeIf(this::isKingCrown);
        charge.put(deadId, charge.getOrDefault(deadId, 3) - 1);
        if (charge.get(deadId) <= 0) { charge.put(deadId, 0); permanentlyOut.add(deadId); }
        if (killer != null && killer != dead) {
            UUID kid = killer.getUniqueId();
            charge.put(kid, Math.min(5, charge.getOrDefault(kid, 3) + 1));
            if (deadPiece == Piece.KING) {
                Piece killerOld = pieces.getOrDefault(kid, Piece.PAWN);
                Side kingSide = sides.getOrDefault(deadId, Side.WHITE);
                Side killerSide = sides.getOrDefault(kid, Side.WHITE);
                sides.put(kid, kingSide); sides.put(deadId, killerSide);
                setPiece(killer, Piece.KING); setPiece(dead, killerOld);
                // If two Kings fought, refresh both monochrome crowns to match their new sides.
                if (killerOld == Piece.KING) { removeKingCrown(killer); giveKingCrown(killer); removeKingCrown(dead); giveKingCrown(dead); }
                killer.sendMessage(PREFIX + "You defeated the King and inherited the crown!");
            }
            int kills = killProgress.getOrDefault(kid, 0) + 1;
            if (kills >= 3) { killProgress.put(kid, 0); assignRandom(killer, true); }
            else killProgress.put(kid, kills);
        }
        saveAll();
        Bukkit.getScheduler().runTaskLater(this, () -> { if (dead.isOnline() && !permanentlyOut.contains(deadId)) giveBoard(dead); }, 1L);
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent e) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            Player p = e.getPlayer();
            if (permanentlyOut.contains(p.getUniqueId())) { p.kickPlayer(ChatColor.RED + "You are out of Checkmate Charge. A Heart of Revival is required to return."); return; }
            applyPieceStats(p);
            if (pieces.getOrDefault(p.getUniqueId(), Piece.PAWN) == Piece.KING) giveKingCrown(p);
            giveBoard(p);
        }, 1L);
    }

    private void registerRecipes() {
        addRecipe("heart_of_revival", customItem(Material.TOTEM_OF_UNDYING, "HEART_OF_REVIVAL", ChatColor.RED + "Heart of Revival", List.of(ChatColor.GRAY + "Use /chess revive <player> while holding this"), 1010), new String[]{"GTG", "GNG", "GTG"}, Map.of('G', Material.GOLD_INGOT, 'T', Material.GHAST_TEAR, 'N', Material.NETHER_STAR));
        addRecipe("piece_reroll", customItem(Material.COMPASS, "PIECE_REROLL", ChatColor.AQUA + "Chess Reroll", List.of(ChatColor.GRAY + "Right-click to reroll your piece"), 1011), new String[]{"GDG", "DCD", "GDG"}, Map.of('G', Material.GOLD_INGOT, 'D', Material.DIAMOND, 'C', Material.COMPASS));
        addRecipe("crown_checkmate", customItem(Material.GOLDEN_HELMET, "CROWN_OF_CHECKMATE", ChatColor.DARK_PURPLE + "Crown of Checkmate", List.of(ChatColor.GRAY + "Strength III while worn"), 1002), new String[]{"NBN", "NGN", "GS "}, Map.of('N', Material.NETHERITE_BLOCK, 'B', Material.GOLDEN_HELMET, 'G', Material.GOLD_BLOCK, 'S', Material.NETHER_STAR));
        addRecipe("bishops_eye", customItem(Material.ENDER_EYE, "BISHOPS_EYE", ChatColor.LIGHT_PURPLE + "Bishop's Eye", List.of(ChatColor.GRAY + "Right-click to dash"), 1003), new String[]{"ESE", "CNC", "ESE"}, Map.of('E', Material.ECHO_SHARD, 'S', Material.NETHER_STAR, 'C', Material.END_CRYSTAL, 'N', Material.ENDER_EYE));
        addRecipe("knightstar", customItem(Material.NETHER_STAR, "KNIGHTSTAR", ChatColor.AQUA + "Knightstar", List.of(ChatColor.GRAY + "Speed III while held"), 1004), new String[]{"DND", "MPM", "DND"}, Map.of('D', Material.NETHERITE_INGOT, 'N', Material.DIAMOND_BLOCK, 'M', Material.PHANTOM_MEMBRANE, 'P', Material.NETHER_STAR));
    }

    private void addRecipe(String key, ItemStack result, String[] shape, Map<Character, Material> ingredients) {
        NamespacedKey recipeKey = new NamespacedKey(this, key);
        Bukkit.removeRecipe(recipeKey);
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result); recipe.shape(shape);
        ingredients.forEach(recipe::setIngredient); Bukkit.addRecipe(recipe);
    }

    @EventHandler public void onCraft(CraftItemEvent e) {
        String type = typeOf(e.getCurrentItem());
        if (type == null || !Set.of("CROWN_OF_CHECKMATE", "BISHOPS_EYE", "KNIGHTSTAR").contains(type)) return;
        String path = "legendary-crafted." + type;
        if (e.isShiftClick()) { e.setCancelled(true); if (e.getWhoClicked() instanceof Player p) p.sendMessage(PREFIX + "Craft one legendary at a time."); return; }
        if (getConfig().getBoolean(path, false)) { e.setCancelled(true); if (e.getWhoClicked() instanceof Player p) p.sendMessage(PREFIX + "That legendary has already been crafted on this server."); return; }
        getConfig().set(path, true); saveConfig();
        Bukkit.broadcastMessage(PREFIX + ChatColor.LIGHT_PURPLE + type.replace('_', ' ') + " has been crafted for the first and only time!");
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("board")) {
            if (sender instanceof Player p) openBoard(p); else sender.sendMessage("Players only."); return true;
        }
        if (args[0].equalsIgnoreCase("piece") && sender instanceof Player p) {
            p.sendMessage(PREFIX + sideName(p) + " " + pretty(pieces.getOrDefault(p.getUniqueId(), Piece.PAWN)) + " | Checkmate Charge: " + charge.getOrDefault(p.getUniqueId(), 3) + "/5 | Kills to reroll: " + (3 - killProgress.getOrDefault(p.getUniqueId(), 0))); return true;
        }
        if (args[0].equalsIgnoreCase("revive") && sender.hasPermission("chesssmp.admin") && args.length >= 2) {
            if (!(sender instanceof Player p) || !hasType(p.getInventory().getItemInMainHand(), "HEART_OF_REVIVAL")) { sender.sendMessage(PREFIX + "An admin must hold a Heart of Revival to use this command."); return true; }
            OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
            if (!permanentlyOut.remove(target.getUniqueId())) { sender.sendMessage(PREFIX + "That player is not waiting for revival."); return true; }
            ItemStack hand = p.getInventory().getItemInMainHand(); hand.setAmount(hand.getAmount() - 1);
            charge.put(target.getUniqueId(), 3); saveAll(); sender.sendMessage(PREFIX + target.getName() + " has been revived with 3 Checkmate Charge.");
            if (target.isOnline()) { Player online = target.getPlayer(); if (online != null) online.kickPlayer("You have been revived! Rejoin the server."); }
            return true;
        }
        if (args[0].equalsIgnoreCase("reload") && sender.hasPermission("chesssmp.admin")) { reloadConfig(); sender.sendMessage(PREFIX + "Config reloaded."); return true; }
        sender.sendMessage(PREFIX + "/chess board | /chess piece | /chess revive <player> | /chess reload"); return true;
    }
}
