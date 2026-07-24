package me.biquaternions.bird.threadedregions;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class TickWorlds {

    public static final class ConcreteWorldTickHandle extends TickRegionScheduler.WorldScheduleHandle {

        private static final long MILLISECONDS_10 = TimeUnit.MILLISECONDS.toMillis(10L);

        public final ServerLevel world;

        public ConcreteWorldTickHandle(final ServerLevel world, final long start) {
            super(world, start);
            this.world = world;
        }

        @Override
        protected boolean tryMarkTicking() {
            return false;
        }

        @Override
        protected boolean markNotTicking() {
            return false;
        }

        @Override
        protected void tickRegion(final long tickCount, final long startTime, final long scheduledEnd) {
            MinecraftServer.getServer().tickServer(startTime, scheduledEnd, MILLISECONDS_10, this.world);
        }

        @Override
        protected void runRegionTasks(final BooleanSupplier canContinue) {
        }

        @Override
        protected boolean hasIntermediateTasks() {
            return false;
        }
    }

}
