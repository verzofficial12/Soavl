package com.shadowsovereign;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class ShadowSovereignPlugin extends JavaPlugin implements CommandExecutor, Listener {

    // ===== Settings you can change =====
    private static final double RADIUS = 15.0;               // how far the hands reach, in blocks
    private static final int MAX_HANDS = 8;                  // max hands + chains drawn on enemies (keeps lag low)
    private static final int MIN_HANDS = 6;                  // extra decorative hands if fewer enemies than this
    private static final double PULL_STOP = 3.0;             // enemies are pulled to this distance from you
    private static final double GRAB_DAMAGE = 4.0;           // damage when grabbed (4 = 2 hearts, 0 = none)
    private static final int IMMOBILIZE_SECONDS = 4;         // how long enemies are held after the pull
    private static final int RISE_TICKS = 10;                // hands rising time (20 ticks = 1 second)
    private static final int PULL_TICKS = 20;                // pulling time
    private static final int ABILITY1_COOLDOWN_SECONDS = 30;
    private static final int ABILITY2_DURATION_SECONDS = 20;
    private static final int ABILITY2_COOLDOWN_SECONDS = 60;
    // ===================================

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Particle.DustOptions PURPLE_DUST =
            new Particle.DustOptions(Color.fromRGB(150, 40, 255), 1.6f);
    private static final Particle.DustOptions SHADOW_DUST =
            new Particle.DustOptions(Color.fromRGB(20, 0, 35), 2.2f);
    private static final Particle.DustOptions CHAIN_LIGHT =
            new Particle.DustOptions(Color.fromRGB(165, 165, 180), 1.1f);
    private static final Particle.DustOptions CHAIN_DARK =
            new Particle.DustOptions(Color.fromRGB(55, 55, 68), 1.1f);

    private static class Grabbed {
        final LivingEntity entity;
        final boolean hadAI;
        Location hold;

        Grabbed(LivingEntity entity) {
            this.entity = entity;
            this.hadAI = entity.hasAI();
        }
    }

    private NamespacedKey itemKey;
    private final Map<UUID, Long> cooldown1 = new HashMap<>();
    private final Map<UUID, Long> cooldown2 = new HashMap<>();
    private final Set<UUID> ability2Active = new HashSet<>();
    private final List<Grabbed> activeGrabs = new ArrayList<>();

    @Override
    public void onEnable() {
        itemKey = new NamespacedKey(this, "shadow_sovereign");
        getCommand("giveShadow").setExecutor(this);
        getCommand("ability1").setExecutor(this);
        getCommand("ability2").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("ShadowSovereign enabled.");
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<>(ability2Active)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) revealToAll(p);
        }
        ability2Active.clear();

        for (Grabbed g : new ArrayList<>(activeGrabs)) {
            restore(g);
        }
        activeGrabs.clear();
    }

    // ---------- Item ----------
    private ItemStack createSword() {
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(MM.deserialize(
                "<!italic><bold><gradient:#c04bff:#1f1f1f>Shadow Sovereign</gradient></bold>"));
        meta.lore(List.of(
                MM.deserialize("<!italic><gray>Once borne by a warrior-king who marched"),
                MM.deserialize("<!italic><gray>alone into the endless night, and"),
                MM.deserialize("<!italic><gray>returned with the darkness as his army."),
                MM.deserialize("<!italic><gray>His enemies never saw the blade fall,"),
                MM.deserialize("<!italic><gray>only the shadow that came before it."),
                Component.empty(),
                MM.deserialize("<!italic><dark_purple>/ability1 <dark_gray>- <gray>Grasp of the Shadow King"),
                MM.deserialize("<!italic><dark_purple>/ability2 <dark_gray>- <gray>Cloak of Shadows")
        ));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        sword.setItemMeta(meta);
        return sword;
    }

    private boolean isShadowSovereign(ItemStack item) {
        if (item == null || item.getType() != Material.NETHERITE_SWORD || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    // ---------- Commands ----------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use this command.");
            return true;
        }

        switch (command.getName().toLowerCase()) {
            case "giveshadow" -> {
                player.getInventory().addItem(createSword()).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
                player.sendMessage(Component.text("You received the Shadow Sovereign.", NamedTextColor.DARK_PURPLE));
            }
            case "ability1" -> {
                if (!requireSword(player)) return true;
                ability1(player);
            }
            case "ability2" -> {
                if (!requireSword(player)) return true;
                ability2(player);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean requireSword(Player player) {
        if (!isShadowSovereign(player.getInventory().getItemInMainHand())) {
            player.sendMessage(Component.text("You must hold the Shadow Sovereign to use this.", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private boolean onCooldown(Player player, Map<UUID, Long> map) {
        Long until = map.get(player.getUniqueId());
        long now = System.currentTimeMillis();
        if (until != null && until > now) {
            long left = (until - now + 999) / 1000;
            player.sendMessage(Component.text("Ability on cooldown: " + left + "s", NamedTextColor.RED));
            return true;
        }
        return false;
    }

    // ---------- Ability 1: shadow hands + chains ----------
    private void ability1(Player player) {
        if (onCooldown(player, cooldown1)) return;
        cooldown1.put(player.getUniqueId(), System.currentTimeMillis() + ABILITY1_COOLDOWN_SECONDS * 1000L);

        final Location center = player.getLocation().clone();
        final World world = center.getWorld();
        final int pullEnd = RISE_TICKS + PULL_TICKS;
        final int total = pullEnd + IMMOBILIZE_SECONDS * 20;

        // Find enemies in range
        final List<Grabbed> grabbed = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(center, RADIUS, RADIUS, RADIUS)) {
            if (!(e instanceof LivingEntity target)) continue;
            if (e.equals(player) || e instanceof ArmorStand || target.isDead()) continue;
            if (target instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;
            if (e.getLocation().distance(center) > RADIUS) continue;
            grabbed.add(new Grabbed(target));
        }
        grabbed.sort(Comparator.comparingDouble(g -> g.entity.getLocation().distanceSquared(center)));

        // Extra decorative hands so the ability looks good even with few enemies
        final List<Location> decoHands = new ArrayList<>();
        int decoCount = Math.max(0, MIN_HANDS - grabbed.size());
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < decoCount; i++) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double dist = 5 + rnd.nextDouble() * (RADIUS - 5);
            decoHands.add(center.clone().add(Math.cos(angle) * dist, 0, Math.sin(angle) * dist));
        }

        // Immobilize everyone right away
        for (Grabbed g : grabbed) {
            g.entity.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, total + 10, 254, false, true));
        }
        activeGrabs.addAll(grabbed);

        world.playSound(center, Sound.ENTITY_WARDEN_EMERGE, 2f, 0.6f);
        world.playSound(center, Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.8f);
        world.playSound(center, Sound.BLOCK_CHAIN_PLACE, 2f, 0.6f);

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                // ----- End: release everyone -----
                if (tick >= total) {
                    for (Grabbed g : grabbed) {
                        if (g.entity.isValid()) {
                            Location l = g.entity.getLocation().add(0, 1, 0);
                            world.spawnParticle(Particle.LARGE_SMOKE, l, 15, 0.4, 0.8, 0.4, 0.02);
                            world.spawnParticle(Particle.CRIT, l, 20, 0.4, 0.8, 0.4, 0.3);
                            world.playSound(l, Sound.BLOCK_CHAIN_BREAK, 1.5f, 0.7f);
                        }
                        restore(g);
                    }
                    activeGrabs.removeAll(grabbed);
                    world.playSound(center, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
                    cancel();
                    return;
                }

                double scale = handScale(tick, total);
                boolean draw = tick % 2 == 0;

                // ----- Visuals -----
                if (draw) {
                    // Dark circle under the caster
                    double pulse = 3.0 + 0.3 * Math.sin(tick * 0.3);
                    for (int i = 0; i < 32; i++) {
                        double a = 2 * Math.PI * i / 32;
                        Location p = center.clone().add(Math.cos(a) * pulse, 0.1, Math.sin(a) * pulse);
                        world.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, SHADOW_DUST);
                        if (i % 4 == 0) world.spawnParticle(Particle.SOUL, p, 1, 0, 0.1, 0, 0.01);
                    }
                }
                if (tick % 5 == 0 && tick < pullEnd) {
                    for (int i = 0; i < 48; i++) {
                        double a = 2 * Math.PI * i / 48;
                        Location rp = center.clone().add(Math.cos(a) * RADIUS, 0.15, Math.sin(a) * RADIUS);
                        world.spawnParticle(Particle.DUST, rp, 1, 0, 0, 0, 0, PURPLE_DUST);
                    }
                }
                if (draw) {
                    Location fromPt = player.getLocation().add(0, 1.0, 0);
                    double tetherFrac = tick >= RISE_TICKS
                            ? Math.min(1.0, (tick - RISE_TICKS + 1) / 4.0) * scale
                            : 0.0;
                    int drawn = 0;
                    for (Grabbed g : grabbed) {
                        if (drawn >= MAX_HANDS) break;
                        if (!g.entity.isValid() || g.entity.isDead()) continue;
                        drawHand(world, g.entity.getLocation(), scale);
                        drawChains(world, g.entity, fromPt, scale, tetherFrac);
                        drawn++;
                    }
                    for (Location d : decoHands) {
                        drawHand(world, d, scale);
                    }
                }

                // ----- Grab moment -----
                if (tick == RISE_TICKS) {
                    world.playSound(center, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 2f, 0.7f);
                    for (Grabbed g : grabbed) {
                        LivingEntity t = g.entity;
                        if (!t.isValid() || t.isDead()) continue;
                        Location tl = t.getLocation().add(0, 1, 0);
                        world.spawnParticle(Particle.LARGE_SMOKE, tl, 25, 0.5, 0.8, 0.5, 0.03);
                        world.spawnParticle(Particle.CRIT, tl, 30, 0.5, 0.8, 0.5, 0.4);
                        world.playSound(tl, Sound.ENTITY_WITHER_BREAK_BLOCK, 0.8f, 0.6f);
                        world.playSound(tl, Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.8f);
                        if (GRAB_DAMAGE > 0) t.damage(GRAB_DAMAGE, player);
                    }
                }

                // ----- Pull toward the center -----
                if (tick >= RISE_TICKS && tick < pullEnd) {
                    if (tick % 6 == 0) {
                        world.playSound(center, Sound.BLOCK_CHAIN_HIT, 1.2f, 0.7f);
                    }
                    for (Grabbed g : grabbed) {
                        LivingEntity t = g.entity;
                        if (!t.isValid() || t.isDead()) continue;
                        Vector to = center.toVector().subtract(t.getLocation().toVector());
                        to.setY(0);
                        double dist = to.length();
                        if (dist > PULL_STOP) {
                            to.normalize().multiply(Math.min(0.7, dist * 0.35));
                            to.setY(0.08);
                            t.setVelocity(to);
                        } else {
                            t.setVelocity(new Vector(0, Math.min(0, t.getVelocity().getY()), 0));
                        }
                    }
                }

                // ----- Lock them in place -----
                if (tick == pullEnd) {
                    for (Grabbed g : grabbed) {
                        LivingEntity t = g.entity;
                        if (!t.isValid() || t.isDead()) continue;
                        g.hold = t.getLocation().clone();
                        if (!(t instanceof Player)) t.setAI(false);
                    }
                }

                // ----- Hold -----
                if (tick >= pullEnd) {
                    for (Grabbed g : grabbed) {
                        LivingEntity t = g.entity;
                        if (!t.isValid() || t.isDead() || g.hold == null) continue;
                        t.setVelocity(new Vector(0, Math.min(0, t.getVelocity().getY()), 0));
                        Location cur = t.getLocation();
                        double dx = cur.getX() - g.hold.getX();
                        double dz = cur.getZ() - g.hold.getZ();
                        if (dx * dx + dz * dz > 1.0) {
                            Location back = g.hold.clone();
                            back.setYaw(cur.getYaw());
                            back.setPitch(cur.getPitch());
                            t.teleport(back);
                        }
                        if (tick % 10 == 0) {
                            world.spawnParticle(Particle.SOUL, t.getLocation().add(0, 1, 0), 5, 0.4, 0.8, 0.4, 0.02);
                        }
                    }
                }

                tick++;
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private double handScale(int tick, int total) {
        if (tick < RISE_TICKS) return (tick + 1) / (double) RISE_TICKS;
        int retract = 8;
        if (tick > total - retract) return Math.max(0, (total - tick) / (double) retract);
        return 1.0;
    }

    /** Draws a giant hand: a palm ring on the ground and five claw-like fingers curling inward. */
    private void drawHand(World world, Location base, double scale) {
        if (scale <= 0) return;
        double curl = Math.min(1.0, scale);
        double height = 3.2 * scale;

        for (int i = 0; i < 8; i++) {
            double a = 2 * Math.PI * i / 8;
            world.spawnParticle(Particle.DUST, base.clone().add(Math.cos(a), 0.1, Math.sin(a)),
                    1, 0.1, 0.05, 0.1, 0, SHADOW_DUST);
        }

        for (int f = 0; f < 5; f++) {
            double a = 2 * Math.PI * f / 5 + 0.3;
            for (int k = 0; k <= 4; k++) {
                double t = k / 4.0;
                double r = 1.5 - 1.0 * curl * t * t;
                Location p = base.clone().add(Math.cos(a) * r, t * height, Math.sin(a) * r);
                world.spawnParticle(Particle.DUST, p, 1, 0.08, 0.08, 0.08, 0, SHADOW_DUST);
                if (k == 4) {
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, p, 1, 0.05, 0.05, 0.05, 0.01);
                }
            }
        }
        world.spawnParticle(Particle.LARGE_SMOKE, base.clone().add(0, height * 0.5, 0), 1, 0.8, 0.8, 0.8, 0.01);
    }

    /**
     * Draws chains on a grabbed enemy: two chains spiral up its body from the ground,
     * and a tether chain runs from the caster to the enemy.
     *
     * @param scale      0..1, how far the wrapping chains have climbed (also shrinks when retracting)
     * @param tetherFrac 0..1, how much of the caster-to-enemy chain is shown
     */
    private void drawChains(World world, LivingEntity t, Location from, double scale, double tetherFrac) {
        if (scale <= 0) return;
        Location base = t.getLocation();
        double bodyH = Math.max(1.0, t.getHeight());
        double radius = t.getWidth() / 2.0 + 0.3;

        // Two chains spiraling up the body
        int pts = 16;
        for (int h = 0; h < 2; h++) {
            for (int i = 0; i <= pts; i++) {
                double prog = i / (double) pts;
                if (prog > scale) break;
                double a = prog * Math.PI * 4 + h * Math.PI;
                Location p = base.clone().add(Math.cos(a) * radius, prog * bodyH, Math.sin(a) * radius);
                world.spawnParticle(Particle.DUST, p, 1, 0.02, 0.02, 0.02, 0,
                        (i % 2 == 0) ? CHAIN_LIGHT : CHAIN_DARK);
            }
        }

        // Chain from the caster to the enemy
        if (tetherFrac > 0) {
            Location to = base.clone().add(0, bodyH * 0.5, 0);
            Vector dir = to.toVector().subtract(from.toVector());
            double len = dir.length();
            if (len > 0.5) {
                dir.normalize();
                Vector perp = dir.clone().crossProduct(new Vector(0, 1, 0));
                if (perp.lengthSquared() < 0.001) {
                    perp = new Vector(1, 0, 0);
                } else {
                    perp.normalize();
                }
                double shown = len * tetherFrac;
                int i = 0;
                for (double d = 0.4; d <= shown; d += 0.5, i++) {
                    double off = (i % 2 == 0) ? 0.1 : -0.1;
                    Location p = from.clone()
                            .add(dir.clone().multiply(d))
                            .add(perp.clone().multiply(off));
                    world.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0,
                            (i % 2 == 0) ? CHAIN_LIGHT : CHAIN_DARK);
                    if (i % 4 == 0) {
                        world.spawnParticle(Particle.CRIT, p, 1, 0, 0, 0, 0);
                    }
                }
            }
        }
    }

    private void restore(Grabbed g) {
        LivingEntity t = g.entity;
        if (!t.isValid()) return;
        t.removePotionEffect(PotionEffectType.SLOWNESS);
        if (!(t instanceof Player)) t.setAI(g.hadAI);
    }

    // ---------- Ability 2: true invisibility + Strength 3 ----------
    private void ability2(Player player) {
        UUID id = player.getUniqueId();
        if (ability2Active.contains(id)) {
            player.sendMessage(Component.text("Shadow form is already active.", NamedTextColor.RED));
            return;
        }
        if (onCooldown(player, cooldown2)) return;

        int ticks = ABILITY2_DURATION_SECONDS * 20;
        cooldown2.put(id, System.currentTimeMillis() + (ABILITY2_DURATION_SECONDS + ABILITY2_COOLDOWN_SECONDS) * 1000L);
        ability2Active.add(id);

        Location loc = player.getLocation();
        player.getWorld().playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
        player.getWorld().spawnParticle(Particle.SMOKE, loc.clone().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.03);
        player.getWorld().spawnParticle(Particle.LARGE_SMOKE, loc.clone().add(0, 1, 0), 20, 0.4, 0.8, 0.4, 0.02);

        hideFromAll(player);
        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, ticks, 0, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, 2, false, true)); // amplifier 2 = Strength III

        player.sendMessage(Component.text("Shadow form active for " + ABILITY2_DURATION_SECONDS + "s.", NamedTextColor.DARK_PURPLE));

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!ability2Active.remove(id)) return; // already ended (death / quit)
                revealToAll(player);
                if (player.isOnline()) {
                    Location end = player.getLocation();
                    player.getWorld().playSound(end, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.8f);
                    player.getWorld().spawnParticle(Particle.SMOKE, end.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.03);
                    player.sendMessage(Component.text("Shadow form has ended.", NamedTextColor.GRAY));
                }
            }
        }.runTaskLater(this, ticks);
    }

    private void hideFromAll(Player p) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(p)) other.hidePlayer(this, p);
        }
    }

    private void revealToAll(Player p) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(p)) other.showPlayer(this, p);
        }
    }

    // ---------- Events (keep invisibility consistent) ----------
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player joined = event.getPlayer();
        for (UUID id : ability2Active) {
            Player hidden = Bukkit.getPlayer(id);
            if (hidden != null && !hidden.equals(joined)) {
                joined.hidePlayer(this, hidden);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (ability2Active.remove(p.getUniqueId())) {
            revealToAll(p);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        if (ability2Active.remove(p.getUniqueId())) {
            revealToAll(p);
        }
    }
}
