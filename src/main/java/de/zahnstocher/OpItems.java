package de.zahnstocher;

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class OpItems implements Listener, CommandExecutor {

    private static final Pattern GIVE = Pattern.compile(
            "^/?(?:minecraft:)?give(?:\\s+(\\S+))?\\s+(op[ _]?items|charged[ _]?mace|donnerzack|aluhut|sturmbogen|bogen|zeituhr|uhr|zufallsblock)(?:\\s+1)?\\s*$",
            Pattern.CASE_INSENSITIVE);

    private static final double BLITZ_SCHADEN = 8.0;       // wie beim Zahnstocher
    private static final long TOTEM_PAUSE = 20 * 60 * 1000; // 20 Minuten

    private final ZahnstocherPlugin plugin;
    private final NamespacedKey itemKey, modusKey, flugKey, totemKey, speerKey;
    private final Set<UUID> eigenerSchaden = new HashSet<>();
    private final Map<UUID, Integer> letzterTreffer = new HashMap<>();
    private double winkel;
    private Extras extras;
    private final Map<UUID, Integer> schwebt = new HashMap<>();
    private static final Particle.DustOptions LILA =
            new Particle.DustOptions(Color.fromRGB(170, 0, 255), 1.4f);

    OpItems(ZahnstocherPlugin plugin) {
        this.plugin = plugin;
        itemKey = new NamespacedKey(plugin, "item");
        modusKey = new NamespacedKey(plugin, "modus");
        flugKey = new NamespacedKey(plugin, "flug");
        totemKey = new NamespacedKey(plugin, "totem");
        speerKey = new NamespacedKey(plugin, "zahnstocher");
    }

    void start() {
        extras = new Extras(plugin);
        plugin.getServer().getPluginManager().registerEvents(extras, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            winkel += 0.5;
            for (Player p : plugin.getServer().getOnlinePlayers()) {
                helm(p);
                gelandet(p);
                handPartikel(p);
            }
        }, 0L, 4L);
    }

    // ---------- Items ----------

    private ItemStack basis(Material material, String id, String name, NamedTextColor farbe) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, farbe, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.setItemModel(new NamespacedKey("zahnstocher", id));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    private void verzaubern(ItemStack item, int level, Enchantment... liste) {
        ItemMeta meta = item.getItemMeta();
        for (Enchantment e : liste) meta.addEnchant(e, level, true);
        item.setItemMeta(meta);
    }

    private ItemStack mace() {
        ItemStack item = basis(Material.MACE, "charged_mace", "Charged mace", NamedTextColor.GOLD);
        verzaubern(item, 12, Enchantment.DENSITY, Enchantment.BREACH, Enchantment.SHARPNESS,
                Enchantment.SMITE, Enchantment.BANE_OF_ARTHROPODS, Enchantment.UNBREAKING,
                Enchantment.MENDING);
        verzaubern(item, 3, Enchantment.WIND_BURST);
        return item;
    }

    private ItemStack donnerzack() {
        ItemStack item = basis(Material.TRIDENT, "donnerzack", "Donnerzack", NamedTextColor.AQUA);
        verzaubern(item, 12, Enchantment.SHARPNESS, Enchantment.IMPALING,
                Enchantment.UNBREAKING, Enchantment.MENDING);
        setzeModus(item, "riptide");
        return item;
    }

    private void setzeModus(ItemStack item, String modus) {
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(modusKey, PersistentDataType.STRING, modus);
        boolean loyalty = modus.equals("loyalty");
        if (loyalty) meta.addEnchant(Enchantment.LOYALTY, 3, true);
        else meta.removeEnchant(Enchantment.LOYALTY);
        meta.lore(List.of(
                Component.text(loyalty ? "Modus: Loyalty (Werfen)" : "Modus: Riptide III (Fliegen)",
                        NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("Schleichen + Mausrad: Modus wechseln", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false)));
        item.setItemMeta(meta);
    }

    private ItemStack aluhut() {
        ItemStack item = basis(Material.NETHERITE_HELMET, "aluhut", "Aluhut", NamedTextColor.GRAY);
        verzaubern(item, 4, Enchantment.PROTECTION);
        verzaubern(item, 3, Enchantment.UNBREAKING, Enchantment.RESPIRATION, Enchantment.THORNS);
        verzaubern(item, 1, Enchantment.MENDING, Enchantment.AQUA_AFFINITY);
        // ohne Rüstungstextur zeigt das Spiel das 3D-Modell auf dem Kopf
        item.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(EquipmentSlot.HEAD).build());
        return item;
    }

    private String id(ItemStack item) {
        if (item == null || item.isEmpty() || !item.hasItemMeta()) return "";
        String id = item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        return id == null ? "" : id;
    }

    // ---------- Befehle ----------

    private void give(CommandSender sender, String ziel, String was) {
        if (!sender.hasPermission("zahnstocher.give")) {
            sender.sendMessage(Component.text("Keine Berechtigung.", NamedTextColor.RED));
            return;
        }
        Player p = ziel == null || ziel.equals("@s") || ziel.equals("@p")
                ? (sender instanceof Player s ? s : null)
                : plugin.getServer().getPlayerExact(ziel);
        if (p == null) {
            sender.sendMessage(Component.text("Spieler nicht gefunden.", NamedTextColor.RED));
            return;
        }
        String name = was.toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "");
        List<ItemStack> items = switch (name) {
            case "chargedmace" -> List.of(mace());
            case "donnerzack" -> List.of(donnerzack());
            case "aluhut" -> List.of(aluhut());
            case "sturmbogen", "bogen" -> List.of(extras.bogen());
            case "zeituhr", "uhr" -> List.of(extras.uhr());
            case "zufallsblock" -> List.of(extras.zufall());
            default -> List.of(plugin.createItem(), mace(), donnerzack(), aluhut(), extras.bogen(),
                    extras.uhr(), extras.zufall());
        };
        for (ItemStack item : items) {
            p.getInventory().addItem(item).values()
                    .forEach(rest -> p.getWorld().dropItem(p.getLocation(), rest));
        }
        if (items.stream().anyMatch(i -> i.getType() == Material.BOW)) {
            // ein Pfeil ist nötig, damit man spannen kann; ganz hinten, damit andere Items Vorrang haben
            ItemStack hinten = p.getInventory().getItem(35);
            if (hinten == null || hinten.isEmpty()) p.getInventory().setItem(35, new ItemStack(Material.ARROW));
            else p.getInventory().addItem(new ItemStack(Material.ARROW));
        }
        sender.sendMessage(Component.text("Items an " + p.getName() + " gegeben.", NamedTextColor.AQUA));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        give(sender, args.length > 0 ? args[0] : null, "opitems");
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Matcher m = GIVE.matcher(event.getMessage());
        if (m.matches()) {
            event.setCancelled(true);
            give(event.getPlayer(), m.group(1), m.group(2));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsoleCommand(ServerCommandEvent event) {
        Matcher m = GIVE.matcher(event.getCommand());
        if (m.matches()) {
            event.setCancelled(true);
            give(event.getSender(), m.group(1), m.group(2));
        }
    }

    // ---------- Treffer ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity target) || target instanceof ArmorStand) return;

        // geworfener Donnerzack
        if (event.getDamager() instanceof Trident t && t.getShooter() instanceof Player p
                && id(t.getItemStack()).equals("donnerzack")) {
            blitz(p, target, false);
            return;
        }

        if (!(event.getDamager() instanceof Player p)) return;
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (eigenerSchaden.contains(p.getUniqueId())) return;

        ItemStack hand = p.getInventory().getItemInMainHand();
        switch (id(hand)) {
            case "charged_mace" -> blitz(p, target, true);
            case "donnerzack" -> blitz(p, target, false);
            default -> {
                if (hand.hasItemMeta() && hand.getItemMeta().getPersistentDataContainer()
                        .has(speerKey, PersistentDataType.BYTE)) {
                    funken(target.getLocation().add(0, 1, 0), Particle.REVERSE_PORTAL, 20);
                }
            }
        }
    }

    private void blitz(Player p, LivingEntity target, boolean explosion) {
        int now = plugin.getServer().getCurrentTick();
        Integer zuletzt = letzterTreffer.get(target.getUniqueId());
        if (zuletzt != null && now - zuletzt < 10) return;
        letzterTreffer.put(target.getUniqueId(), now);

        Location loc = target.getLocation();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            World world = loc.getWorld();
            world.strikeLightningEffect(loc);
            eigenerSchaden.add(p.getUniqueId());
            try {
                if (target.isValid() && !target.isDead()) {
                    target.setNoDamageTicks(0);
                    target.damage(BLITZ_SCHADEN, p);
                }
                if (explosion) {
                    // trifft Gegner, zerstört keine Blöcke, verletzt dich nicht
                    world.createExplosion(loc, 2.5f, false, false, p);
                }
            } finally {
                eigenerSchaden.remove(p.getUniqueId());
            }
            funken(loc.clone().add(0, 1, 0), Particle.WITCH, 60);
            if (explosion) {
                if (target.isValid()) extras.betaeuben(target, 30);
                ring(loc, Particle.WITCH, 3);
                ring(loc, Particle.WITCH, 4);
                funken(loc.clone().add(0, 0.5, 0), Particle.REVERSE_PORTAL, 25);
                world.playSound(loc, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1f, 0.9f);
            } else {
                ring(loc, Particle.PORTAL, 2.5);
            }
        });
    }

    // ---------- Donnerzack ----------

    @EventHandler(ignoreCancelled = true)
    public void onSlot(PlayerItemHeldEvent event) {
        Player p = event.getPlayer();
        if (!p.isSneaking()) return;
        ItemStack item = p.getInventory().getItem(event.getPreviousSlot());
        if (!id(item).equals("donnerzack")) return;
        int diff = Math.abs(event.getNewSlot() - event.getPreviousSlot());
        if (diff != 1 && diff != 8) return; // nur ein Mausrad-Schritt

        event.setCancelled(true);
        String alt = item.getItemMeta().getPersistentDataContainer().get(modusKey, PersistentDataType.STRING);
        String neu = "loyalty".equals(alt) ? "riptide" : "loyalty";
        setzeModus(item, neu);
        p.getInventory().setItem(event.getPreviousSlot(), item);
        p.sendActionBar(Component.text("Donnerzack: " + (neu.equals("loyalty") ? "Loyalty" : "Riptide III"),
                NamedTextColor.AQUA));
        p.playSound(p.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.5f, 2f);
        funken(p.getLocation().add(0, 1, 0), Particle.WITCH, 30);
    }

    @EventHandler(ignoreCancelled = true)
    public void onThrow(PlayerLaunchProjectileEvent event) {
        ItemStack item = event.getItemStack();
        if (!id(item).equals("donnerzack")) return;
        Player p = event.getPlayer();

        if (event.getProjectile() instanceof Trident trident
                && trident.getItemStack().containsEnchantment(Enchantment.LOYALTY)) {
            blitzSpur(trident);
            return;
        }

        // Riptide-Modus: nicht werfen, sondern selbst fliegen (auch an Land)
        event.setCancelled(true);
        ItemStack kopie = item.clone();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            p.setVelocity(p.getLocation().getDirection().multiply(3.0));
            p.startRiptideAttack(8, 8f, kopie);
            schwebt.put(p.getUniqueId(), plugin.getServer().getCurrentTick());
            p.setFallDistance(0);
            p.playSound(p.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 1f);
            new BukkitRunnable() {
                int t = 0;

                @Override
                public void run() {
                    if (!p.isOnline() || t++ > 15) {
                        cancel();
                        return;
                    }
                    funken(p.getLocation().add(0, 1, 0), Particle.WITCH, 8);
                    funken(p.getLocation(), Particle.REVERSE_PORTAL, 3);
                }
            }.runTaskTimer(plugin, 0L, 1L);
        });
    }

    private void blitzSpur(Trident trident) {
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!trident.isValid() || trident.isInBlock() || t > 60) {
                    cancel();
                    return;
                }
                Location loc = trident.getLocation();
                if (t > 2 && t % 2 == 0) loc.getWorld().strikeLightningEffect(loc);
                funken(loc, Particle.WITCH, 10);
                funken(loc, Particle.PORTAL, 3);
                t++;
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void gelandet(Player p) {
        Integer start = schwebt.get(p.getUniqueId());
        if (start == null || plugin.getServer().getCurrentTick() - start < 15) return;
        if (p.isInWater() || p.isOnGround()) {
            // kurz warten, damit der Fallschaden der Landung noch abgefangen wird
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> schwebt.remove(p.getUniqueId(), start), 5);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL
                && schwebt.containsKey(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // ---------- Aluhut ----------

    private void helm(Player p) {
        var daten = p.getPersistentDataContainer();
        boolean traegt = id(p.getInventory().getHelmet()).equals("aluhut");
        if (traegt) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 40, 1, true, false, true));
            if (!p.getAllowFlight()) {
                p.setAllowFlight(true);
                daten.set(flugKey, PersistentDataType.BYTE, (byte) 1);
            }
            funken(p.getLocation().add(Math.cos(winkel) * 0.5, 2.3, Math.sin(winkel) * 0.5),
                    Particle.REVERSE_PORTAL, 1);
            if (p.isFlying()) funken(p.getLocation(), Particle.REVERSE_PORTAL, 3);
        } else if (daten.has(flugKey, PersistentDataType.BYTE)) {
            daten.remove(flugKey);
            if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) {
                p.setFlying(false);
                p.setAllowFlight(false);
                // damit man beim Absetzen nicht abstürzt
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 200, 0));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onToedlich(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player p)) return;
        if (!id(p.getInventory().getHelmet()).equals("aluhut")) return;
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID
                || event.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (event.getFinalDamage() < p.getHealth()) return;
        // ein echtes Totem in der Hand wird zuerst benutzt
        if (p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
                || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING) return;

        long jetzt = System.currentTimeMillis();
        long zuletzt = p.getPersistentDataContainer().getOrDefault(totemKey, PersistentDataType.LONG, 0L);
        if (jetzt - zuletzt < TOTEM_PAUSE) return;
        p.getPersistentDataContainer().set(totemKey, PersistentDataType.LONG, jetzt);

        event.setCancelled(true);
        p.setHealth(1.0);
        p.setFireTicks(0);
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
        p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
        p.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
        p.getWorld().playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 1f, 1f);
        funken(p.getLocation().add(0, 1, 0), Particle.TOTEM_OF_UNDYING, 100);
        p.sendMessage(Component.text("Dein Aluhut hat dich gerettet! Wieder bereit in 20 Minuten.",
                NamedTextColor.GOLD));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        letzterTreffer.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (p.getPersistentDataContainer().has(flugKey, PersistentDataType.BYTE)
                    && p.getGameMode() == GameMode.SURVIVAL) {
                p.setAllowFlight(false);
            }
        }
    }

    // ---------- Partikel ----------

    private void handPartikel(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        String id = id(hand);
        boolean speer = !hand.isEmpty() && hand.hasItemMeta()
                && hand.getItemMeta().getPersistentDataContainer().has(speerKey, PersistentDataType.BYTE);
        if (!speer && !id.equals("charged_mace") && !id.equals("donnerzack")) return;
        Particle particle = id.equals("charged_mace") ? Particle.WITCH
                : id.equals("donnerzack") ? Particle.WITCH : Particle.PORTAL;
        // Spirale um die Beine, damit die Sicht frei bleibt
        for (int i = 0; i < 2; i++) {
            double a = winkel + i * Math.PI;
            Vector v = new Vector(Math.cos(a) * 0.7, 0.2, Math.sin(a) * 0.7);
            p.getWorld().spawnParticle(particle, p.getLocation().add(v), 1, 0, 0, 0, 0);
        }
    }

    private void funken(Location loc, Particle particle, int anzahl) {
        loc.getWorld().spawnParticle(Particle.DUST, loc, Math.max(1, anzahl / 3), 0.3, 0.3, 0.3, 0, LILA);
        loc.getWorld().spawnParticle(particle, loc, anzahl, 0.3, 0.3, 0.3, 0.05);
    }

    private void ring(Location mitte, Particle particle, double radius) {
        for (int i = 0; i < 48; i++) {
            double a = 2 * Math.PI * i / 48;
            Location l = mitte.clone().add(Math.cos(a) * radius, 0.3, Math.sin(a) * radius);
            mitte.getWorld().spawnParticle(particle, l, 1, 0, 0, 0, 0);
            mitte.getWorld().spawnParticle(Particle.DUST, l, 1, LILA);
        }
    }
}
