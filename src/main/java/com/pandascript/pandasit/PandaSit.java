package com.pandascript.pandasit;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PandaSit extends JavaPlugin implements Listener {
    private Set<Material> allowedStairs;
    private boolean requirePermission;
    private String sitPermission;
    // Folia handles players in different regions on different threads, so both maps are shared across threads.
    private final Map<UUID, Seat> seats = new ConcurrentHashMap<>();
    private final Set<Location> occupiedStairs = ConcurrentHashMap.newKeySet();

    private record Seat(ArmorStand marker, Location stair) {
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (Seat seat : seats.values()) {
            // On Folia the plugin is only disabled at shutdown, where the non-persistent markers are discarded anyway.
            if (Bukkit.isOwnedByCurrentRegion(seat.marker())) {
                seat.marker().eject();
                seat.marker().remove();
            }
        }
        seats.clear();
        occupiedStairs.clear();
    }

    private void loadConfig() {
        allowedStairs = new HashSet<>();
        for (String name : getConfig().getStringList("allowed-stairs")) {
            Material material = Material.matchMaterial(name);
            if (material == null || !material.name().endsWith("_STAIRS")) {
                getLogger().warning("Ignoring allowed-stairs entry '" + name + "': not a stair block on this server version");
                continue;
            }
            allowedStairs.add(material);
        }
        requirePermission = getConfig().getBoolean("require-permission", false);
        sitPermission = getConfig().getString("sit-permission", "pandasit.use");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        // Protection plugins deny block use in claims and regions; respect that.
        if (event.useInteractedBlock() == Event.Result.DENY) {
            return;
        }

        Player player = event.getPlayer();
        Block block = event.getClickedBlock();
        if (block == null || !allowedStairs.contains(block.getType())) {
            return;
        }
        // Leave sneak-clicks and clicks with an item alone so players can still build against stairs.
        if (player.isSneaking() || !player.getInventory().getItemInMainHand().getType().isAir()) {
            return;
        }
        if (requirePermission && !player.hasPermission(sitPermission)) {
            return;
        }
        if (seats.containsKey(player.getUniqueId()) || player.isInsideVehicle() || player.isGliding() || player.isFlying()) {
            return;
        }
        if (block.getBlockData() instanceof Stairs stairs && stairs.getHalf() == Bisected.Half.TOP) {
            return;
        }
        if (!block.getRelative(BlockFace.UP).isPassable()) {
            return;
        }

        Location stair = block.getLocation();
        if (!occupiedStairs.add(stair)) {
            return;
        }

        event.setCancelled(true);
        sit(player, stair);
    }

    private void sit(Player player, Location stair) {
        ArmorStand marker = stair.getWorld().spawn(stair.clone().add(0.5, 0.4, 0.5), ArmorStand.class, stand -> {
            stand.setVisible(false);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setMarker(true);
            stand.setSmall(true);
            stand.setSilent(true);
            stand.setPersistent(false);
        });
        seats.put(player.getUniqueId(), new Seat(marker, stair));
        // Another plugin can cancel the mount (combat tag, region rules); then undo the seat.
        if (!marker.addPassenger(player)) {
            seats.remove(player.getUniqueId());
            occupiedStairs.remove(stair);
            marker.remove();
        }
    }

    // Fires for every way a player leaves the seat: sneaking, teleporting, dying, or the marker being removed.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        if (event.getEntity() instanceof Player player) {
            Seat seat = seats.get(player.getUniqueId());
            if (seat != null && seat.marker().equals(event.getDismounted())) {
                stand(player, false);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Location stair = event.getBlock().getLocation();
        if (!occupiedStairs.contains(stair)) {
            return;
        }
        seats.entrySet().stream()
                .filter(entry -> entry.getValue().stair().equals(stair))
                .map(entry -> Bukkit.getPlayer(entry.getKey()))
                .filter(player -> player != null)
                .findFirst()
                .ifPresent(player -> stand(player, true));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        stand(event.getPlayer(), true);
    }

    private void stand(Player player, boolean eject) {
        Seat seat = seats.remove(player.getUniqueId());
        if (seat == null) {
            return;
        }
        occupiedStairs.remove(seat.stair());
        if (eject) {
            seat.marker().removePassenger(player);
        }
        seat.marker().remove();

        // Next tick, put the player on top of the stair so they don't end up inside it. Skip players who
        // left the seat by teleporting away or dying; the entity scheduler drops the task if they logged out.
        Location standUp = seat.stair().clone().add(0.5, 1.0, 0.5);
        player.getScheduler().run(this, task -> {
            Location now = player.getLocation();
            if (player.isDead() || !now.getWorld().equals(standUp.getWorld()) || now.distanceSquared(standUp) > 4) {
                return;
            }
            standUp.setYaw(now.getYaw());
            standUp.setPitch(now.getPitch());
            player.teleportAsync(standUp);
        }, null);
    }
}
