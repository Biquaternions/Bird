package me.biquaternions.bird.threadedregions;

import ca.spottedleaf.concurrentutil.collection.MultiThreadedQueue;
import com.mojang.logging.LogUtils;
import io.papermc.paper.threadedregions.RegionizedServerInitEvent;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketProcessor;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import java.util.concurrent.CopyOnWriteArrayList;

public final class RegionizedServer {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final RegionizedServer INSTANCE = new RegionizedServer();

    // TODO: public final RegionizedTaskQueue taskQueue = new RegionizedTaskQueue();

    private final CopyOnWriteArrayList<ServerLevel> worlds = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Connection> connections = new CopyOnWriteArrayList<>();

    private final MultiThreadedQueue<Runnable> globalTickQueue = new MultiThreadedQueue<>();

    // TODO: private final GlobalTickTickHandle tickHandle = new GlobalTickTickHandle(this);

    public final PacketProcessor packetProcessor = new PacketProcessor(null);

    public static RegionizedServer getInstance() {
        return INSTANCE;
    }

    public void addConnection(final Connection conn) {
        this.connections.add(conn);
    }

    public boolean removeConnection(final Connection conn) {
        return this.connections.remove(conn);
    }

    public void addWorld(final ServerLevel world) {
        this.worlds.add(world);
    }

    public void init() {
        // call init event _before_ scheduling anything
        new RegionizedServerInitEvent().callEvent();

        // TODO: Schedule worlds to tick
    }

    /**
     * Returns the current tick of the region ticking.
     * @throws IllegalStateException If there is no current region.
     */
    public static long getCurrentTick() throws IllegalStateException {
    }

}
