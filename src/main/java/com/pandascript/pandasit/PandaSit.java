package com.pandascript.pandasit;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;

public class PandaSit extends JavaPlugin implements Listener {
    private Set<Material> allowedStairs;
    private boolean requirePermission;
    private String sitPermission;
    private Map<Player, ArmorStand> sittingPlayers;
    private Map<Location, Player> occupiedStairs;
    private SchedulerAdapter scheduler;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadConfig();
        
        sittingPlayers = new HashMap<>();
        occupiedStairs = new HashMap<>();
        
        scheduler = detectScheduler();
        
        getServer().getPluginManager().registerEvents(this, this);
        
        getLogger().info("PandaSit enabled");
    }

    @Override
    public void onDisable() {
        for (Player player : new HashSet<>(sittingPlayers.keySet())) {
            ArmorStand marker = sittingPlayers.remove(player);
            if (marker != null) {
                marker.removePassenger(player);
                marker.remove();
            }
            occupiedStairs.values().removeIf(p -> p.equals(player));
        }
        getLogger().info("PandaSit disabled");
    }

    private void loadConfig() {
        FileConfiguration config = getConfig();
        allowedStairs = new HashSet<>();
        
        List<String> stairList = config.getStringList("allowed-stairs");
        for (String stairName : stairList) {
            try {
                Material material = Material.valueOf(stairName.toUpperCase());
                if (material.name().endsWith("_STAIRS")) {
                    allowedStairs.add(material);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        
        requirePermission = config.getBoolean("require-permission", false);
        sitPermission = config.getString("sit-permission", "pandasit.use");
    }

    private SchedulerAdapter detectScheduler() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return new FoliaSchedulerAdapter();
        } catch (ClassNotFoundException e) {
            return new PaperSchedulerAdapter(this);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        Block block = event.getClickedBlock();
        
        if (block == null || !allowedStairs.contains(block.getType())) {
            return;
        }

        if (requirePermission && !player.hasPermission(sitPermission)) {
            return;
        }

        if (sittingPlayers.containsKey(player)) {
            return;
        }

        Location blockLocation = normalizeBlockLocation(block.getLocation());
        if (occupiedStairs.containsKey(blockLocation)) {
            return;
        }

        event.setCancelled(true);
        sitPlayer(player, block);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!sittingPlayers.containsKey(player)) {
            return;
        }

        Location from = event.getFrom();
        Location to = event.getTo();
        
        if (to != null && (from.getBlockX() != to.getBlockX() || 
            from.getBlockY() != to.getBlockY() || 
            from.getBlockZ() != to.getBlockZ())) {
            unsitPlayer(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerToggleSneak(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        if (event.isSneaking() && sittingPlayers.containsKey(player)) {
            unsitPlayer(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Location blockLocation = normalizeBlockLocation(block.getLocation());
        
        Player sittingPlayer = occupiedStairs.get(blockLocation);
        if (sittingPlayer != null) {
            unsitPlayer(sittingPlayer);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (sittingPlayers.containsKey(player)) {
            unsitPlayer(player);
        }
    }

    private void sitPlayer(Player player, Block block) {
        Location blockLocation = normalizeBlockLocation(block.getLocation());
        Location sitLocation = blockLocation.clone().add(0.5, 0.4, 0.5);
        
        ArmorStand marker = blockLocation.getWorld().spawn(sitLocation, ArmorStand.class, stand -> {
            stand.setVisible(false);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setMarker(true);
            stand.setSmall(true);
            stand.setCollidable(false);
            stand.setCustomName("");
            stand.setCustomNameVisible(false);
            stand.setSilent(true);
            stand.setHealth(stand.getMaxHealth());
        });
        
        marker.addPassenger(player);
        
        scheduler.runTask(marker.getLocation(), () -> {
            marker.setHealth(marker.getMaxHealth());
        });
        
        sittingPlayers.put(player, marker);
        occupiedStairs.put(blockLocation, player);
    }

    private Location normalizeBlockLocation(Location location) {
        Location normalized = location.clone();
        normalized.setX(location.getBlockX());
        normalized.setY(location.getBlockY());
        normalized.setZ(location.getBlockZ());
        normalized.setPitch(0);
        normalized.setYaw(0);
        return normalized;
    }

    private void unsitPlayer(Player player) {
        ArmorStand marker = sittingPlayers.remove(player);
        if (marker != null) {
            Location blockLocation = null;
            for (Map.Entry<Location, Player> entry : occupiedStairs.entrySet()) {
                if (entry.getValue().equals(player)) {
                    blockLocation = entry.getKey();
                    break;
                }
            }
            
            float pitch = player.getLocation().getPitch();
            float yaw = player.getLocation().getYaw();
            
            marker.removePassenger(player);
            
            if (blockLocation != null) {
                Location teleportLocation = blockLocation.clone().add(0.5, 1.0, 0.5);
                teleportLocation.setPitch(pitch);
                teleportLocation.setYaw(yaw);
                player.teleport(teleportLocation);
            }
            
            scheduler.runTask(marker.getLocation(), () -> marker.remove());
            
            occupiedStairs.values().removeIf(p -> p.equals(player));
        }
    }

    interface SchedulerAdapter {
        void runTask(Location location, Runnable task);
    }

    private static class PaperSchedulerAdapter implements SchedulerAdapter {
        private final JavaPlugin plugin;

        PaperSchedulerAdapter(JavaPlugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public void runTask(Location location, Runnable task) {
            new BukkitRunnable() {
                @Override
                public void run() {
                    task.run();
                }
            }.runTask(plugin);
        }
    }

    private static class FoliaSchedulerAdapter implements SchedulerAdapter {
        @Override
        public void runTask(Location location, Runnable task) {
            try {
                Object world = location != null ? location.getWorld() : null;
                if (world != null) {
                    Object scheduler = world.getClass().getMethod("getScheduler").invoke(world);
                    scheduler.getClass().getMethod("execute", Object.class, Runnable.class).invoke(scheduler, null, task);
                } else {
                    task.run();
                }
            } catch (Exception e) {
                task.run();
            }
        }
    }
}

