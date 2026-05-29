package me.SuperRonanCraft.BetterRTP.player.rtp;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;

import lombok.Getter;
import me.SuperRonanCraft.BetterRTP.BetterRTP;
import me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_FailedEvent;
import me.SuperRonanCraft.BetterRTP.references.customEvents.RTP_FindLocationEvent;
import me.SuperRonanCraft.BetterRTP.references.helpers.HelperRTP_Check;
import me.SuperRonanCraft.BetterRTP.references.rtpinfo.QueueData;
import me.SuperRonanCraft.BetterRTP.references.rtpinfo.QueueHandler;
import me.SuperRonanCraft.BetterRTP.references.rtpinfo.RandomLocation;
import me.SuperRonanCraft.BetterRTP.references.rtpinfo.worlds.WorldPlayer;
import me.SuperRonanCraft.BetterRTP.versions.AsyncHandler;

public class RTPPlayer {

    @Getter private final Player player;
    private final RTP settings;
    @Getter WorldPlayer worldPlayer;
    @Getter RTP_TYPE type;
    @Getter int attempts;

    private static Method getChunkAtAsyncMethod;

    static {
        try {
            // Paper/Folia API: World.getChunkAtAsync(int x, int z)
            getChunkAtAsyncMethod = World.class.getMethod("getChunkAtAsync", int.class, int.class);
        } catch (NoSuchMethodException e) {
            getChunkAtAsyncMethod = null;
        }
    }

    RTPPlayer(Player player, RTP settings, WorldPlayer worldPlayer, RTP_TYPE type) {
        this.player = player;
        this.settings = settings;
        this.worldPlayer = worldPlayer;
        this.type = type;
    }

    void randomlyTeleport(CommandSender sendi) {
        if (attempts >= settings.maxAttempts) //Cancel out, too many tries
            metMax(sendi, player);
        else {
            RTP_FindLocationEvent event = new RTP_FindLocationEvent(this);
            try {
                Bukkit.getServer().getPluginManager().callEvent(event);
            } catch (Throwable ignored) {
            }
            if (event.isCancelled()) {
                attempts++;
                randomlyTeleport(sendi);
                return;
            }
            AsyncHandler.async(() -> {
                Location loc;
                if (event.getLocation() != null)
                    loc = event.getLocation();
                else {
                    QueueData queueData = QueueHandler.getRandomAsync(worldPlayer);
                    if (queueData != null)
                        loc = queueData.getLocation();
                    else
                        loc = RandomLocation.generateLocation(worldPlayer);
                }
                if (loc == null) {
                    BetterRTP.debug("[RTP] Location generation returned null, retrying...");
                    attempts++;
                    AsyncHandler.async(() -> randomlyTeleport(sendi));
                    return;
                }
                attempts++;
                BetterRTP.debug("[RTP] Generated location: " + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + " in " + loc.getWorld().getName() + " (attempt " + attempts + ")");
                final Location finalLoc = loc;
                // Load chunk async via Paper API, then check safe location in callback
                loadChunkAsync(finalLoc, () -> {
                    BetterRTP.debug("[RTP] Chunk loaded, checking safe location...");
                    try {
                        attempt(sendi, finalLoc);
                    } catch (Throwable e) {
                        BetterRTP.debug("[RTP] Error in attempt: " + e.getMessage());
                        AsyncHandler.async(() -> randomlyTeleport(sendi));
                    }
                });
            });
        }
    }

    @SuppressWarnings("unchecked")
    private void loadChunkAsync(Location loc, Runnable callback) {
        int chunkX = loc.getBlockX() >> 4;
        int chunkZ = loc.getBlockZ() >> 4;
        World world = loc.getWorld();

        if (getChunkAtAsyncMethod != null) {
            try {
                // Paper/Folia: World.getChunkAtAsync(int, int) returns CompletableFuture<Chunk>
                // The callback runs on the region thread that owns the chunk
                CompletableFuture<Chunk> future = (CompletableFuture<Chunk>) getChunkAtAsyncMethod.invoke(world, chunkX, chunkZ);
                future.thenAccept(chunk -> callback.run());
                return;
            } catch (Throwable ignored) {
            }
        }
        // Fallback: run on region thread and force load
        AsyncHandler.syncAtLocation(loc, () -> {
            world.getChunkAt(chunkX, chunkZ);
            callback.run();
        });
    }

    private void attempt(CommandSender sendi, Location loc) {
        Location tpLoc;
        tpLoc = RandomLocation.getSafeLocation(worldPlayer.getWorldtype(), worldPlayer.getWorld(), loc, worldPlayer.getMinY(), worldPlayer.getMaxY(), worldPlayer.getBiomes());
        if (tpLoc != null && checkDepends(tpLoc)) {
            BetterRTP.debug("[RTP] Safe location found: " + tpLoc.getBlockX() + ", " + tpLoc.getBlockY() + ", " + tpLoc.getBlockZ());
            tpLoc.add(0.5, 0, 0.5);
            if (getPl().getEco().charge(player, worldPlayer)) {
                if (worldPlayer.getPlayerInfo().isApplyCooldown() && HelperRTP_Check.applyCooldown(player))
                    getPl().getCooldowns().add(player, worldPlayer.getWorld());
                tpLoc.setYaw(player.getLocation().getYaw());
                tpLoc.setPitch(player.getLocation().getPitch());
                final Location finalTpLoc = tpLoc;
                BetterRTP.debug("[RTP] Teleporting player on entity thread...");
                // Always ensure teleport runs on entity's owning thread
                BetterRTP.getInstance().getFoliaHandler().get().runAtEntity(player, task -> {
                    settings.teleport.sendPlayer(sendi, player, finalTpLoc, worldPlayer, attempts, type);
                });
            } else {
                BetterRTP.debug("[RTP] Economy charge failed");
                if (worldPlayer.getPlayerInfo().applyCooldown)
                    getPl().getCooldowns().removeCooldown(player, worldPlayer.getWorld());
                getPl().getPInfo().getRtping().remove(player);
            }
        } else {
            BetterRTP.debug("[RTP] Location not safe, retrying... (tpLoc=" + (tpLoc == null ? "null" : "failed depends") + ")");
            QueueHandler.remove(loc);
            AsyncHandler.async(() -> randomlyTeleport(sendi));
        }
    }

    private void metMax(CommandSender sendi, Player p) {
        settings.teleport.failedTeleport(p, sendi);
        getPl().getCooldowns().removeCooldown(p, worldPlayer.getWorld());
        getPl().getPInfo().getRtping().remove(p);
        try {
            Bukkit.getServer().getPluginManager().callEvent(new RTP_FailedEvent(this));
        } catch (Throwable ignored) {
        }
    }

    public static boolean checkDepends(Location loc) {
        return RTPPluginValidation.checkLocation(loc);
    }

    private BetterRTP getPl() {
        return BetterRTP.getInstance();
    }
}