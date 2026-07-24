package me.biquaternions.bird.threadedregions;

import io.papermc.paper.threadedregions.EntityScheduler;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.NullMarked;
import java.util.List;

@NullMarked
public class RegionizedWorldData {

    public final EntityScheduler.EntitySchedulerTickList entitySchedulerTickList = new EntityScheduler.EntitySchedulerTickList();
    private final ServerLevel world;

    public RegionizedWorldData(final ServerLevel world) {
        this.world = world;
    }

    public List<ServerPlayer> getLocalPlayers() {
    }

    // connections
    public void tickConnections() {
    }

    public int getEntityCount() {
    }

    public int getPlayerCount() {
    }

    public int getChunkCount() {
    }

}
