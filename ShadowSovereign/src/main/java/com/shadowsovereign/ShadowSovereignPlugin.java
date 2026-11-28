package com.shadowsovereign;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class ShadowSovereignPlugin extends JavaPlugin implements CommandExecutor, Listener {

    // ===== Settings you can change =====
    private static final double RADIUS = 15.0;               // blast radius in blocks
    private static final int LIGHTNING_STRIKES = 12;         // lightning bolts during the float
    private static final double MAX_DAMAGE = 20.0;           // damage at the center (20 = 10 hearts)
    private static final double MIN_DAMAGE = 6.0;            // damage at the edge
    private static final boolean BREAK_BLOCKS = false;       // true = explosion destroys blocks
    private static final double FLOAT_HEIGHT = 2.5;          // how high you float (keep 3 or less to avoid fall damage)
    private static final int FLOAT_TICKS = 50;               // float time (20 ticks = 1s). Keep under 70.
    private static final int ABILITY1_COOLDOWN_SECONDS = 30;
    private static final int ABILITY2_DURATION_SECONDS = 20;
    private static final int ABILITY2_COOLDOWN_SECONDS = 60;
    // ===================================

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Particle.DustOptions PURPLE_DUST =
            new Particle.DustOptions(Color.fromRGB(150, 40, 255), 1.6f);

    private NamespacedKey itemKey;
    private final Map<UUID, Long> cooldown1 = new HashMap<>();
    private final Map<UUID, Long> cooldown2 = new HashMap<>();
    private final Set<UUID> ability2Active = new HashSet<>();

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
                MM.deserialize("<!italic><dark_purple>/ability1 <dark_gray>- <gray>Storm of the Fallen King"),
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

    // ---------- Ability 1: float + lightning storm + explosion ----------
    private void ability1(Player player) {
        if (onCooldown(player, cooldown1)) return;
        cooldown1.put(player.getUniqueId(), System.currentTimeMillis() + ABILITY1_COOLDOWN_SECONDS * 1000L);

        final Location ground = player.getLocation().clone();
        final World world = ground.getWorld();
        final double hoverY = ground.getY() + FLOAT_HEIGHT;

        world.playSound(ground, Sound.BLOCK_BEACON_ACTIVATE, 2f, 0.5f);
        world.playSound(ground, Sound.ENTITY_WITHER_SPAWN, 0.8f, 1.6f);

        new BukkitRunnable() {
            int tick = 0;
            int strikes = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.isDead()) {
                    cancel();
                    return;
                }

                Location pl = player.getLocation();

                // Float: rise to the hover height, then hold there
                double dy = hoverY - pl.getY();
                Vector vel = player.getVelocity();
                vel.setY(Math.max(-0.1, Math.min(0.4, dy * 0.3)));
                player.setVelocity(vel);
                player.setFallDistance(0f);

                // Spiraling purple energy around the player
                double t = tick * 0.45;
                for (int i = 0; i < 3; i++) {
                    double a = t + i * (2 * Math.PI / 3);
                    double h = ((tick * 0.08) + i * 0.6) % 2.2;
                    Location p = pl.clone().add(Math.cos(a) * 1.3, h, Math.sin(a) * 1.3);
                    world.spawnParticle(Particle.DUST, p, 4, 0.05, 0.05, 0.05, 0, PURPLE_DUST);
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, p, 1, 0, 0, 0, 0.01);
                }
                world.spawnParticle(Particle.REVERSE_PORTAL, pl.clone().add(0, 1, 0), 12, 0.4, 0.8, 0.4, 0.1);
                if (tick % 4 == 0) {
                    world.spawnParticle(Particle.ELECTRIC_SPARK, pl.clone().add(0, 1, 0), 15, 0.8, 1, 0.8, 0.2);
                }

                // Ring on the ground showing the blast range
                if (tick % 5 == 0) {
                    for (int i = 0; i < 48; i++) {
                        double a = 2 * Math.PI * i / 48;
                        Location rp = ground.clone().add(Math.cos(a) * RADIUS, 0.15, Math.sin(a) * RADIUS);
                        world.spawnParticle(Particle.DUST, rp, 1, 0, 0, 0, 0, PURPLE_DUST);
                    }
                }

                // Lightning strikes around you
                if (tick >= 8 && (tick - 8) % 3 == 0 && strikes < LIGHTNING_STRIKES) {
                    ThreadLocalRandom rnd = ThreadLocalRandom.current();
                    double angle = rnd.nextDouble() * Math.PI * 2;
                    double dist = rnd.nextDouble() * RADIUS;
                    Location spot = ground.clone().add(Math.cos(angle) * dist, 0, Math.sin(angle) * dist);
                    world.strikeLightningEffect(spot);
                    world.spawnParticle(Particle.ELECTRIC_SPARK, spot, 40, 0.5, 1, 0.5, 0.3);
                    strikes++;
                }

                if (tick >= FLOAT_TICKS) {
                    cancel();
                    player.setFallDistance(0f);
                    detonate(player, ground);
                    return;
                }
                tick++;
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void detonate(Player caster, Location ground) {
        World world = ground.getWorld();
        Location center = caster.getLocation().clone();

        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.6f);
        world.playSound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 4f, 0.8f);
        world.playSound(center, Sound.ENTITY_WITHER_BREAK_BLOCK, 1.5f, 0.6f);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 3, 1, 1, 1, 0);
        world.spawnParticle(Particle.END_ROD, center, 80, 1.5, 1.5, 1.5, 0.3);
        world.spawnParticle(Particle.SOUL_FIRE_FLAME, center, 80, 1, 1, 1, 0.2);
        world.spawnParticle(Particle.DUST, center, 120, 2, 2, 2, 0, PURPLE_DUST);

        shockwave(ground);

        for (Entity e : world.getNearbyEntities(center, RADIUS, RADIUS, RADIUS)) {
            if (!(e instanceof LivingEntity target)) continue;
            if (e.equals(caster) || e instanceof ArmorStand) continue;
            double dist = e.getLocation().distance(center);
            if (dist > RADIUS) continue;

            double damage = Math.max(MIN_DAMAGE, MAX_DAMAGE * (1.0 - dist / RADIUS));
            target.damage(damage, caster);
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1));
            target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 100, 0));

            Vector push = e.getLocation().toVector().subtract(center.toVector());
            push.setY(0);
            if (push.lengthSquared() > 0) {
                push.normalize().multiply(1.2);
            }
            push.setY(0.6);
            target.setVelocity(push);
        }

        if (BREAK_BLOCKS) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            for (int i = 0; i < 6; i++) {
                double a = rnd.nextDouble() * Math.PI * 2;
                double d = rnd.nextDouble() * RADIUS;
                world.createExplosion(center.clone().add(Math.cos(a) * d, 0, Math.sin(a) * d), 4f, false, true, caster);
            }
        }
    }

    private void shockwave(Location ground) {
        World world = ground.getWorld();
        new BukkitRunnable() {
            double r = 1.0;

            @Override
            public void run() {
                if (r > RADIUS) {
                    cancel();
                    return;
                }
                int points = (int) (r * 6);
                for (int i = 0; i < points; i++) {
                    double a = 2 * Math.PI * i / points;
                    Location loc = ground.clone().add(Math.cos(a) * r, 0.2, Math.sin(a) * r);
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, loc, 1, 0, 0.1, 0, 0.02);
                    world.spawnParticle(Particle.DUST, loc, 1, 0, 0, 0, 0, PURPLE_DUST);
                    if (i % 3 == 0) {
                        world.spawnParticle(Particle.LARGE_SMOKE, loc, 1, 0, 0.1, 0, 0.01);
                    }
                }
                r += 1.5;
            }
        }.runTaskTimer(this, 0L, 1L);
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

        // Smoke puff as you vanish
        Location loc = player.getLocation();
        player.getWorld().playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
        player.getWorld().spawnParticle(Particle.SMOKE, loc.clone().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.03);
        player.getWorld().spawnParticle(Particle.LARGE_SMOKE, loc.clone().add(0, 1, 0), 20, 0.4, 0.8, 0.4, 0.02);

        // True invisibility: hidden from every other player (armor and held item too)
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
