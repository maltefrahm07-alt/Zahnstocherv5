package de.zahnstocher;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.*;

/** Sturmbogen, Zeituhr, Betäubung */
final class Extras implements Listener {

    private static final int UHR_DAUER = 100;        // 5 Sekunden
    private static final int UHR_PAUSE = 90 * 20;    // 90 Sekunden
    private static final double UHR_RADIUS = 30;

    private final ZahnstocherPlugin plugin;
    private final NamespacedKey itemKey, pfeilKey, kraftKey, betaeubtKey, zeitKey;
    private final Map<UUID, Integer> betaeubtBis = new HashMap<>();
    private final Map<UUID, Integer> uhrBereit = new HashMap<>();
    private final Map<Entity, Vector> gebremst = new HashMap<>();
    private final Set<Entity> ohneSchwerkraft = new HashSet<>();
    private final Set<Block> netze = new HashSet<>();
    private final List<Material> bloecke = Arrays.stream(Material.values())
            .filter(m -> !m.name().startsWith("LEGACY_") && m.isBlock() && m.isItem() && !m.isAir())
            .toList();

    Extras(ZahnstocherPlugin plugin) {
        this.plugin = plugin;
        itemKey = new NamespacedKey(plugin, "item");
        pfeilKey = new NamespacedKey(plugin, "pfeil");
        kraftKey = new NamespacedKey(plugin, "kraft");
        betaeubtKey = new NamespacedKey(plugin, "betaeubt");
        zeitKey = new NamespacedKey(plugin, "zeit");
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::texturen, 20L, 4L);
    }

    // ---------- Items ----------

    private ItemStack basis(Material material, String id, String name, NamedTextColor farbe, String... info) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, farbe, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(Arrays.stream(info).map(t -> (Component) Component.text(t, NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)).toList());
        meta.setItemModel(new NamespacedKey("zahnstocher", id));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    ItemStack bogen() {
        ItemStack item = basis(Material.BOW, "sturmbogen", "Sturmbogen", NamedTextColor.LIGHT_PURPLE,
                "Schießt das erste passende Item aus dem Inventar");
        ItemMeta meta = item.getItemMeta();
        meta.addEnchant(Enchantment.POWER, 12, true);
        meta.addEnchant(Enchantment.UNBREAKING, 12, true);
        meta.addEnchant(Enchantment.PUNCH, 2, true);
        meta.addEnchant(Enchantment.FLAME, 1, true);
        meta.addEnchant(Enchantment.INFINITY, 1, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        item.setItemMeta(meta);
        return item;
    }

    ItemStack uhr() {
        return basis(Material.CLOCK, "zeituhr", "Zeituhr", NamedTextColor.GOLD,
                "Rechtsklick: 5 Sek. Zeitlupe", "Abklingzeit: 90 Sek.");
    }

    ItemStack zufall() {
        return basis(Material.PURPUR_BLOCK, "zufallsblock", "Zufallsblock", NamedTextColor.DARK_PURPLE,
                "Unendlich: wird beim Platzieren ein zufälliger Block");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlatzieren(BlockPlaceEvent event) {
        if (!id(event.getItemInHand()).equals("zufallsblock")) return;
        event.setCancelled(true); // so wird das Item nicht verbraucht
        Block b = event.getBlockPlaced();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!b.isReplaceable()) return;
            Material m = bloecke.get(ThreadLocalRandom.current().nextInt(bloecke.size()));
            b.setType(m, false);
            zweiteHaelfte(b);
            b.getWorld().spawnParticle(Particle.WITCH, b.getLocation().add(0.5, 0.5, 0.5), 25, 0.4, 0.4, 0.4, 0);
        });
    }

    /** Türen, hohe Blumen und Betten bestehen aus zwei Blöcken */
    private void zweiteHaelfte(Block b) {
        BlockData d = b.getBlockData();
        if (d instanceof Bed bett) {
            Block kopf = b.getRelative(bett.getFacing());
            if (!kopf.getType().isAir()) return;
            Bed oben = (Bed) bett.clone();
            oben.setPart(Bed.Part.HEAD);
            kopf.setBlockData(oben, false);
        } else if (d instanceof Bisected halb && !(d instanceof Stairs) && !(d instanceof TrapDoor)) {
            Block dar = b.getRelative(BlockFace.UP);
            if (!dar.getType().isAir()) return;
            Bisected oben = (Bisected) halb.clone();
            oben.setHalf(Bisected.Half.TOP);
            dar.setBlockData(oben, false);
        }
    }

    private String id(ItemStack item) {
        if (item == null || item.isEmpty() || !item.hasItemMeta()) return "";
        String id = item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        return id == null ? "" : id;
    }

    // ---------- Bremsen und Betäuben ----------

    private void bremsen(LivingEntity e, NamespacedKey key, double faktor, boolean schwerkraft) {
        List<Attribute> werte = new ArrayList<>(List.of(Attribute.MOVEMENT_SPEED,
                Attribute.JUMP_STRENGTH, Attribute.ATTACK_SPEED));
        if (schwerkraft) werte.add(Attribute.GRAVITY);
        for (Attribute a : werte) {
            AttributeInstance inst = e.getAttribute(a);
            if (inst == null) continue;
            AttributeModifier mod = new AttributeModifier(key, faktor,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1);
            inst.removeModifier(mod);
            inst.addTransientModifier(mod);
        }
    }

    private void loesen(LivingEntity e, NamespacedKey key) {
        for (Attribute a : List.of(Attribute.MOVEMENT_SPEED, Attribute.JUMP_STRENGTH,
                Attribute.ATTACK_SPEED, Attribute.GRAVITY)) {
            AttributeInstance inst = e.getAttribute(a);
            if (inst == null) continue;
            for (AttributeModifier mod : List.copyOf(inst.getModifiers())) {
                if (mod.getKey().equals(key)) inst.removeModifier(mod);
            }
        }
    }

    void betaeuben(LivingEntity e, int ticks) {
        int ende = plugin.getServer().getCurrentTick() + ticks;
        betaeubtBis.merge(e.getUniqueId(), ende, Math::max);
        bremsen(e, betaeubtKey, -1.0, false);
        e.getWorld().spawnParticle(Particle.WITCH, e.getEyeLocation(), 25, 0.4, 0.2, 0.4, 0);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= ticks || !e.isValid() || e.isDead()) {
                    cancel();
                    return;
                }
                Particle.DustOptions lila = new Particle.DustOptions(Color.fromRGB(170, 0, 255), 1.2f);
                double r = e.getWidth() / 2 + 0.6;
                for (int i = 0; i < 20; i++) {
                    double a = 2 * Math.PI * i / 20 + t * 0.2;
                    for (double h : new double[]{0.2, e.getHeight() * 0.6}) {
                        e.getWorld().spawnParticle(Particle.DUST,
                                e.getLocation().add(Math.cos(a) * r, h, Math.sin(a) * r), 1, lila);
                    }
                }
                t += 2;
            }
        }.runTaskTimer(plugin, 0L, 2L);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (betaeubtBis.getOrDefault(e.getUniqueId(), 0) <= plugin.getServer().getCurrentTick()) {
                betaeubtBis.remove(e.getUniqueId());
                loesen(e, betaeubtKey);
            }
        }, ticks);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBetaeubtAngriff(EntityDamageByEntityEvent event) {
        Integer ende = betaeubtBis.get(event.getDamager().getUniqueId());
        if (ende != null && ende > plugin.getServer().getCurrentTick()) event.setCancelled(true);
    }

    // ---------- Zeituhr ----------

    @EventHandler
    public void onUhr(PlayerInteractEvent event) {
        if (!event.getAction().isRightClick() || event.getHand() != EquipmentSlot.HAND) return;
        if (!id(event.getItem()).equals("zeituhr")) return;
        event.setCancelled(true);
        Player p = event.getPlayer();
        int jetzt = plugin.getServer().getCurrentTick();
        int rest = uhrBereit.getOrDefault(p.getUniqueId(), 0) - jetzt;
        if (rest > 0) {
            p.sendActionBar(Component.text("Noch " + (rest / 20 + 1) + " Sekunden", NamedTextColor.RED));
            return;
        }
        uhrBereit.put(p.getUniqueId(), jetzt + UHR_PAUSE);
        p.setCooldown(Material.CLOCK, UHR_PAUSE);
        zeitlupe(p);
    }

    private void zeitlupe(Player owner) {
        owner.getWorld().playSound(owner.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 2f, 0.5f);
        Set<LivingEntity> betroffen = new HashSet<>();
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t++ >= UHR_DAUER || !owner.isOnline()) {
                    betroffen.forEach(e -> loesen(e, zeitKey));
                    freigeben();
                    cancel();
                    return;
                }
                for (Entity e : owner.getNearbyEntities(UHR_RADIUS, UHR_RADIUS, UHR_RADIUS)) {
                    if (e.equals(owner)) continue;
                    if (e instanceof LivingEntity l) {
                        if (betroffen.add(l)) bremsen(l, zeitKey, -0.9, true);
                        if (t % 5 == 0) {
                            e.getWorld().spawnParticle(Particle.REVERSE_PORTAL,
                                    l.getEyeLocation(), 2, 0.3, 0.3, 0.3, 0);
                        }
                    } else if (e instanceof Projectile || e instanceof TNTPrimed || e instanceof FallingBlock) {
                        if (e instanceof Projectile pr && owner.equals(pr.getShooter())) continue;
                        if (e instanceof AbstractArrow ar && ar.isInBlock()) continue;
                        if (!gebremst.containsKey(e)) {
                            gebremst.put(e, e.getVelocity());
                            if (e.hasGravity()) ohneSchwerkraft.add(e);
                            e.setGravity(false);
                        }
                        e.setVelocity(gebremst.get(e).clone().multiply(0.08));
                    }
                }
                // Partikelring um den Besitzer
                for (int i = 0; i < 24; i++) {
                    double a = 2 * Math.PI * i / 24 + t * 0.05;
                    owner.getWorld().spawnParticle(Particle.WITCH,
                            owner.getLocation().add(Math.cos(a) * 3, 0.2, Math.sin(a) * 3), 1, 0, 0, 0, 0);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void freigeben() {
        gebremst.forEach((e, v) -> {
            if (!e.isValid()) return;
            if (ohneSchwerkraft.contains(e)) e.setGravity(true);
            e.setVelocity(v);
        });
        gebremst.clear();
        ohneSchwerkraft.clear();
    }

    // ---------- Sturmbogen ----------

    private String modus(Material m) {
        if (m.name().endsWith("LIGHTNING_ROD")) return "blitz";
        return switch (m) {
            case TNT -> "tnt";
            case TNT_MINECART -> "tntlore";
            case BLUE_ICE -> "eis";
            case WATER_BUCKET -> "wasser";
            case SLIME_BALL -> "schleim";
            case ENDER_PEARL -> "teleport";
            case WIND_CHARGE -> "wind";
            case FIRE_CHARGE -> "feuer";
            case COBWEB -> "netz";
            default -> null;
        };
    }

    /** Wie bei Pfeilen: erst Nebenhand, dann Inventar von Slot 1 an */
    private ItemStack munition(Player p) {
        List<ItemStack> reihe = new ArrayList<>();
        reihe.add(p.getInventory().getItemInOffHand());
        reihe.addAll(Arrays.asList(p.getInventory().getStorageContents()));
        for (ItemStack i : reihe) {
            if (i != null && !i.isEmpty() && art(i.getType()) != null) return i;
        }
        return null;
    }

    private String art(Material m) {
        if (Tag.ITEMS_ARROWS.isTagged(m)) return "pfeil";
        if (m == Material.FIREWORK_ROCKET) return "rakete";
        return modus(m);
    }

    /** Textur passend zum geladenen Item, aber nie während des Spannens */
    private void texturen() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            ItemStack bogen = p.getInventory().getItemInMainHand();
            if (p.isHandRaised() || !id(bogen).equals("sturmbogen")) continue;
            ItemStack m = munition(p);
            String art = m == null ? "pfeil" : art(m.getType());
            NamespacedKey model = new NamespacedKey("zahnstocher",
                    art.equals("pfeil") ? "sturmbogen" : "sturmbogen_" + art);
            ItemMeta meta = bogen.getItemMeta();
            if (model.equals(meta.getItemModel())) continue;
            meta.setItemModel(model);
            bogen.setItemMeta(meta);
            p.getInventory().setItemInMainHand(bogen);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSchuss(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player p) || !id(event.getBow()).equals("sturmbogen")) return;
        event.setConsumeItem(false);
        ItemStack geladen = munition(p);
        if (geladen == null) return;
        String modus = art(geladen.getType());

        if (modus.equals("rakete")) {
            event.setCancelled(true);
            FireworkMeta daten = (FireworkMeta) geladen.getItemMeta();
            Vector flug = p.getEyeLocation().getDirection().multiply(1.0 + 2.0 * event.getForce());
            p.getWorld().spawn(p.getEyeLocation(), Firework.class, f -> {
                f.setFireworkMeta(daten);
                f.setShotAtAngle(true);
                f.setShooter(p);
                f.setVelocity(flug);
            });
            p.getWorld().playSound(p.getLocation(), Sound.ITEM_CROSSBOW_SHOOT, 1f, 1f);
            return;
        }
        if (modus.equals("pfeil") || !(event.getProjectile() instanceof AbstractArrow pfeil)) return;
        pfeil.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        var daten = pfeil.getPersistentDataContainer();
        daten.set(pfeilKey, PersistentDataType.STRING, modus);
        daten.set(kraftKey, PersistentDataType.FLOAT, event.getForce());

        Particle spur = switch (modus) {
            case "eis" -> Particle.SNOWFLAKE;
            case "wasser" -> Particle.SPLASH;
            case "schleim" -> Particle.ITEM_SLIME;
            case "teleport" -> Particle.PORTAL;
            case "wind" -> Particle.REVERSE_PORTAL;
            case "blitz" -> Particle.WITCH;
            case "netz" -> Particle.REVERSE_PORTAL;
            default -> Particle.FLAME;
        };
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!pfeil.isValid() || pfeil.isInBlock() || t++ > 200) {
                    cancel();
                    return;
                }
                pfeil.getWorld().spawnParticle(spur, pfeil.getLocation(), 6, 0.1, 0.1, 0.1, 0);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    @EventHandler
    public void onEinschlag(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof AbstractArrow pfeil)) return;
        var daten = pfeil.getPersistentDataContainer();
        String modus = daten.get(pfeilKey, PersistentDataType.STRING);
        if (modus == null || !(pfeil.getShooter() instanceof Player p)) return;
        float kraft = daten.getOrDefault(kraftKey, PersistentDataType.FLOAT, 1f);
        daten.remove(pfeilKey); // nur einmal auslösen

        LivingEntity ziel = event.getHitEntity() instanceof LivingEntity l ? l : null;
        Location loc = ziel != null ? ziel.getLocation() : pfeil.getLocation();
        if (ziel == null && event.getHitBlock() != null && event.getHitBlockFace() != null) {
            loc = event.getHitBlock().getRelative(event.getHitBlockFace()).getLocation().add(0.5, 0, 0.5);
        }
        Location ort = loc;
        Vector richtung = pfeil.getVelocity().clone();

        plugin.getServer().getScheduler().runTask(plugin, () -> {
            wirken(modus, p, ziel, ort, richtung, kraft);
            pfeil.remove();
        });
    }

    private void wirken(String modus, Player p, LivingEntity ziel, Location ort, Vector richtung, float kraft) {
        World w = ort.getWorld();
        if (ziel != null) ziel.setNoDamageTicks(0);
        switch (modus) {
            // Explosionen zerstören keine Blöcke
            case "tnt" -> w.createExplosion(ort, 4f, false, true, p);
            case "tntlore" -> w.createExplosion(ort, 2f + 6f * kraft, false, true, p);
            case "blitz" -> {
                w.strikeLightningEffect(ort);
                nahe(ort, 3, p).forEach(e -> e.damage(10, p));
                w.spawnParticle(Particle.WITCH, ort, 80, 1, 1, 1, 0.2);
            }
            case "eis" -> {
                for (LivingEntity e : nahe(ort, 4, p)) {
                    betaeuben(e, 40);
                    e.setFreezeTicks(e.getMaxFreezeTicks() + 40);
                }
                w.spawnParticle(Particle.SNOWFLAKE, ort, 200, 2, 1, 2, 0.05);
                w.playSound(ort, Sound.BLOCK_GLASS_BREAK, 1.5f, 0.7f);
            }
            case "wasser" -> {
                for (LivingEntity e : nahe(ort, 5, p)) {
                    Vector v = e.getLocation().toVector().subtract(ort.toVector()).setY(0);
                    if (v.lengthSquared() > 0.01) e.setVelocity(v.normalize().multiply(1.4).setY(0.5));
                }
                w.getNearbyEntities(ort, 5, 3, 5).forEach(e -> e.setFireTicks(0));
                w.spawnParticle(Particle.SPLASH, ort, 500, 2.5, 0.5, 2.5, 0.1);
                w.playSound(ort, Sound.ENTITY_GENERIC_SPLASH, 1.5f, 1f);
            }
            case "schleim" -> {
                if (ziel != null && richtung.lengthSquared() > 0.01) {
                    ziel.setVelocity(richtung.normalize().multiply(3).setY(1));
                }
                w.spawnParticle(Particle.ITEM_SLIME, ort, 60, 0.5, 0.5, 0.5, 0);
                w.playSound(ort, Sound.ENTITY_SLIME_SQUISH, 2f, 0.8f);
            }
            case "teleport" -> {
                Location dahin = ort.clone().setDirection(p.getLocation().getDirection());
                p.teleport(dahin);
                p.setFallDistance(0);
                w.spawnParticle(Particle.PORTAL, ort, 100, 0.5, 1, 0.5, 0.5);
                w.playSound(ort, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
            }
            case "wind" -> {
                for (Entity e : w.getNearbyEntities(ort, 4, 3, 4)) {
                    if (e instanceof LivingEntity) e.setVelocity(e.getVelocity().setY(1.5));
                }
                w.spawnParticle(Particle.GUST_EMITTER_LARGE, ort, 1);
                w.playSound(ort, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 2f, 1f);
            }
            case "feuer" -> {
                w.createExplosion(ort, 2.5f, false, true, p);
                nahe(ort, 4, p).forEach(e -> e.setFireTicks(120));
                w.spawnParticle(Particle.FLAME, ort, 200, 1.5, 1, 1.5, 0.1);
            }
            case "netz" -> {
                Block b = ort.getBlock();
                if (b.getType().isAir()) {
                    netze.add(b);
                    b.setType(Material.COBWEB, false);
                    plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                        netzWeg(b);
                        netze.remove(b);
                    }, 80);
                }
            }
            default -> {
            }
        }
    }

    private List<LivingEntity> nahe(Location ort, double r, Player ausser) {
        List<LivingEntity> liste = new ArrayList<>();
        for (Entity e : ort.getWorld().getNearbyEntities(ort, r, r, r)) {
            if (e instanceof LivingEntity l && !(e instanceof ArmorStand) && !e.equals(ausser)) liste.add(l);
        }
        return liste;
    }

    private void netzWeg(Block b) {
        if (b.getType() == Material.COBWEB) b.setType(Material.AIR, false);
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        freigeben();
        netze.forEach(this::netzWeg);
    }
}
