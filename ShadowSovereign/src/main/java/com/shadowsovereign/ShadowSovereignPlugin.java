package com.shadowsovereign;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class ShadowSovereignPlugin extends JavaPlugin implements CommandExecutor {

    // ===== Settings you can change =====
    private static final double RADIUS = 15.0;               // blast radius in blocks
    private static final int LIGHTNING_STRIKES = 10;         // lightning bolts before the explosion
    private static final double MAX_DAMAGE = 20.0;           // damage at the center (20 = 10 hearts)
    private static final double MIN_DAMAGE = 6.0;            // damage at the edge
    private static final boolean BREAK_BLOCKS = false;       // true = explosion destroys blocks
    private static final int ABILITY1_COOLDOWN_SECONDS = 30;
    private static final int ABILITY2_DURATION_SECONDS = 20;
    private static final int ABILITY2_COOLDOWN_SECONDS = 60;
    // ===================================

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
        getLogger().info("ShadowSovereign enabled.");
    }

    private ItemStack createSword() {
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(Component.text("Shadow Sovereign", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("/ability1 - Lightning storm", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("/ability2 - Shadow form", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false)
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

    // ---------- Ability 1: lightning + explosion ----------
    private void ability1(Player player) {
        if (onCooldown(player, cooldown1)) return;
        cooldown1.put(player.getUniqueId(), System.currentTimeMillis() + ABILITY1_COOLDOWN_SECONDS * 1000L);

        final Location center = player.getLocation().clone();
        final World world = center.getWorld();

        new BukkitRunnable() {
            int strikes = 0;

            @Override
            public void run() {
                if (strikes >= LIGHTNING_STRIKES) {
                    cancel();
                    detonate(player, center);
                    return;
                }
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                double angle = rnd.nextDouble() * Math.PI * 2;
                double dist = rnd.nextDouble() * RADIUS;
                Location spot = center.clone().add(Math.cos(angle) * dist, 0, Math.sin(angle) * dist);
                world.strikeLightningEffect(spot);
                strikes++;
            }
        }.runTaskTimer(this, 0L, 3L);
    }

    private void detonate(Player caster, Location center) {
        World world = center.getWorld();

        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.7f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1);
        for (double r = 3; r <= RADIUS; r += 3) {
            int points = (int) (r * 3);
            for (int i = 0; i < points; i++) {
                double a = 2 * Math.PI * i / points;
                Location loc = center.clone().add(Math.cos(a) * r, 0.5, Math.sin(a) * r);
                world.spawnParticle(Particle.EXPLOSION, loc, 1);
            }
        }

        for (Entity e : world.getNearbyEntities(center, RADIUS, RADIUS, RADIUS)) {
            if (!(e instanceof LivingEntity target)) continue;
            if (e.equals(caster) || e instanceof ArmorStand) continue;
            double dist = e.getLocation().distance(center);
            if (dist > RADIUS) continue;

            double damage = Math.max(MIN_DAMAGE, MAX_DAMAGE * (1.0 - dist / RADIUS));
            target.damage(damage, caster);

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

    // ---------- Ability 2: invisibility + strength 3 ----------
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

        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, ticks, 0, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, 2, false, true)); // amplifier 2 = Strength III

        Location loc = player.getLocation();
        player.getWorld().playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
        player.getWorld().spawnParticle(Particle.SMOKE, loc.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.02);
        player.sendMessage(Component.text("Shadow form active for " + ABILITY2_DURATION_SECONDS + "s.", NamedTextColor.DARK_PURPLE));

        new BukkitRunnable() {
            @Override
            public void run() {
                ability2Active.remove(id);
                if (player.isOnline()) {
                    player.sendMessage(Component.text("Shadow form has ended.", NamedTextColor.GRAY));
                }
            }
        }.runTaskLater(this, ticks);
    }
}
