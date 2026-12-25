package de.zahnstocher;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.AttackRange;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ZahnstocherPlugin extends JavaPlugin implements Listener {

    // erlaubt: give zahnstocher | give <Spieler> zahnstocher
    private static final Pattern GIVE = Pattern.compile(
            "^/?(?:minecraft:)?give(?:\\s+(\\S+))?\\s+zahnstocher(?:\\s+1)?\\s*$",
            Pattern.CASE_INSENSITIVE);

    private NamespacedKey key;
    private final Set<Block> soulFires = new HashSet<>();
    private final Set<UUID> blitzSchaden = new HashSet<>();
    private final Map<UUID, Integer> letzterBlitz = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        key = new NamespacedKey(this, "zahnstocher");
        getServer().getPluginManager().registerEvents(this, this);

        OpItems opItems = new OpItems(this);
        getServer().getPluginManager().registerEvents(opItems, this);
        getCommand("opitems").setExecutor(opItems);
        opItems.start();

        // Sättigung, solange der Speer in der Haupthand ist
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player p : getServer().getOnlinePlayers()) {
                if (isZahnstocher(p.getInventory().getItemInMainHand())) {
                    p.addPotionEffect(new PotionEffect(
                            PotionEffectType.SATURATION, 30, 0, true, false, true));
                }
            }
        }, 0L, 20L);
    }

    @Override
    public void onDisable() {
        soulFires.forEach(this::loeschen);
        soulFires.clear();
    }

    // ---------- Item ----------

    ItemStack createItem() {
        ItemStack item = new ItemStack(Material.NETHERITE_SPEAR);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Zahnstocher", NamedTextColor.AQUA, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.setItemModel(new NamespacedKey("zahnstocher", "zahnstocher"));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);

        var registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        var section = getConfig().getConfigurationSection("verzauberungen");
        for (String name : section.getKeys(false)) {
            Enchantment e = registry.get(NamespacedKey.minecraft(name));
            if (e == null) {
                getLogger().warning("Unbekannte Verzauberung: " + name);
                continue;
            }
            meta.addEnchant(e, section.getInt(name), true);
        }
        item.setItemMeta(meta);

        // Speere haben eine eigene Reichweiten-Komponente, deshalb wird diese verlängert
        AttackRange alt = item.getData(DataComponentTypes.ATTACK_RANGE);
        if (alt != null) {
            float plus = (float) getConfig().getDouble("extra-reichweite");
            item.setData(DataComponentTypes.ATTACK_RANGE, AttackRange.attackRange()
                    .minReach(alt.minReach())
                    .maxReach(alt.maxReach() + plus)
                    .minCreativeReach(alt.minCreativeReach())
                    .maxCreativeReach(alt.maxCreativeReach() + plus)
                    .hitboxMargin(alt.hitboxMargin())
                    .mobFactor(alt.mobFactor())
                    .build());
        }
        return item;
    }

    private boolean isZahnstocher(ItemStack item) {
        return item != null && !item.isEmpty() && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    // ---------- Befehle ----------

    private void give(CommandSender sender, String targetName) {
        if (!sender.hasPermission("zahnstocher.give")) {
            sender.sendMessage(Component.text("Keine Berechtigung.", NamedTextColor.RED));
            return;
        }
        Player target = targetName == null || targetName.equals("@s") || targetName.equals("@p")
                ? (sender instanceof Player p ? p : null)
                : getServer().getPlayerExact(targetName);
        if (target == null) {
            sender.sendMessage(Component.text("Spieler nicht gefunden.", NamedTextColor.RED));
            return;
        }
        target.getInventory().addItem(createItem()).values()
                .forEach(rest -> target.getWorld().dropItem(target.getLocation(), rest));
        sender.sendMessage(Component.text(target.getName() + " hat den Zahnstocher erhalten.",
                NamedTextColor.AQUA));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        give(sender, args.length > 0 ? args[0] : null);
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        Matcher m = GIVE.matcher(event.getMessage());
        if (m.matches()) {
            event.setCancelled(true);
            give(event.getPlayer(), m.group(1));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsoleCommand(ServerCommandEvent event) {
        Matcher m = GIVE.matcher(event.getCommand());
        if (m.matches()) {
            event.setCancelled(true);
            give(event.getSender(), m.group(1));
        }
    }

    // ---------- Treffer ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) return;
        if (!(event.getEntity() instanceof LivingEntity target) || target instanceof ArmorStand) return;
        if (blitzSchaden.contains(player.getUniqueId())) return; // eigener Blitzschaden
        if (!isZahnstocher(player.getInventory().getItemInMainHand())) return;

        int now = getServer().getCurrentTick();
        Integer last = letzterBlitz.get(target.getUniqueId());
        if (last != null && now - last < 10) return;
        letzterBlitz.put(target.getUniqueId(), now);

        Location loc = target.getLocation();
        getServer().getScheduler().runTask(this, () -> {
            // nur der Effekt: ein echter Blitz würde normales Feuer legen
            loc.getWorld().strikeLightningEffect(loc);
            if (target.isValid() && !target.isDead()) {
                blitzSchaden.add(player.getUniqueId());
                try {
                    target.setNoDamageTicks(0);
                    target.damage(getConfig().getDouble("blitz-schaden"), player);
                } finally {
                    blitzSchaden.remove(player.getUniqueId());
                }
            }
            blauesFeuer(loc, player);
            schockwelle(loc, player, target);
        });
    }

    private void blauesFeuer(Location center, Player owner) {
        List<Block> placed = new ArrayList<>();
        Block mitte = center.getBlock();
        for (BlockFace face : new BlockFace[]{BlockFace.SELF, BlockFace.NORTH,
                BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block b = mitte.getRelative(face);
            if (b.equals(owner.getLocation().getBlock())) continue;
            if (!b.getType().isAir() || !b.getRelative(BlockFace.DOWN).getType().isSolid()) continue;
            soulFires.add(b);
            // ohne Physik, sonst verschwindet Seelenfeuer außerhalb von Seelensand
            b.setBlockData(Material.SOUL_FIRE.createBlockData(), false);
            placed.add(b);
        }
        long ticks = getConfig().getLong("feuer-dauer-sekunden") * 20L;
        getServer().getScheduler().runTaskLater(this, () -> placed.forEach(b -> {
            loeschen(b);
            soulFires.remove(b);
        }), ticks);
    }

    private void loeschen(Block b) {
        if (b.getType() == Material.SOUL_FIRE) b.setType(Material.AIR, false);
    }

    @EventHandler
    public void onPhysics(BlockPhysicsEvent event) {
        if (soulFires.contains(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFireDamage(EntityDamageByBlockEvent event) {
        // der Besitzer verbrennt sich nicht am eigenen Feuer
        if (event.getDamager() != null && soulFires.contains(event.getDamager())
                && event.getEntity() instanceof Player p
                && isZahnstocher(p.getInventory().getItemInMainHand())) {
            event.setCancelled(true);
            p.setFireTicks(0);
        }
    }

    private void schockwelle(Location center, Player owner, LivingEntity target) {
        World world = center.getWorld();
        double max = getConfig().getDouble("schockwelle-radius");

        world.spawnParticle(Particle.SONIC_BOOM, center.clone().add(0, 1, 0), 1);
        world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 1.4f);
        world.playSound(center, Sound.ITEM_TRIDENT_THUNDER, 1.5f, 0.8f);

        for (Entity e : world.getNearbyEntities(center, max, 2, max)) {
            if (e.equals(owner) || e.equals(target) || !(e instanceof LivingEntity)
                    || e instanceof ArmorStand) continue;
            Vector push = e.getLocation().toVector().subtract(center.toVector()).setY(0);
            if (push.lengthSquared() < 0.01) continue;
            e.setVelocity(push.normalize().multiply(0.9).setY(0.45));
        }

        new BukkitRunnable() {
            double r = 0.5;

            @Override
            public void run() {
                if (r > max) {
                    cancel();
                    return;
                }
                int points = (int) (r * 14);
                Particle.DustOptions lila = new Particle.DustOptions(Color.fromRGB(170, 0, 255), 1.6f);
                for (int i = 0; i < points; i++) {
                    double a = 2 * Math.PI * i / points;
                    Location p = center.clone().add(Math.cos(a) * r, 0.2, Math.sin(a) * r);
                    world.spawnParticle(Particle.PORTAL, p, 1, 0, 0, 0, 0);
                    world.spawnParticle(Particle.DUST, p, 1, lila);
                    if (i % 3 == 0) {
                        world.spawnParticle(Particle.WITCH, p.add(0, 0.4, 0), 2, 0.1, 0.2, 0.1, 0.05);
                    }
                }
                r += 0.6;
            }
        }.runTaskTimer(this, 0L, 1L);
    }
}
