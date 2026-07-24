package me.biquaternions.bird.threadedregions;

import ca.spottedleaf.common.time.Schedule;
import ca.spottedleaf.common.time.TickData;
import ca.spottedleaf.common.time.TickTime;
import ca.spottedleaf.common.util.TimeUtil;
import ca.spottedleaf.concurrentutil.numa.OSNuma;
import ca.spottedleaf.concurrentutil.scheduler.EDFSchedulerThreadPool;
import ca.spottedleaf.concurrentutil.scheduler.SchedulableTick;
import ca.spottedleaf.concurrentutil.scheduler.Scheduler;
import ca.spottedleaf.concurrentutil.scheduler.StealingScheduledThreadPool;
import ca.spottedleaf.moonrise.common.util.MoonriseConstants;
import ca.spottedleaf.moonrise.common.util.TickThread;
import com.mojang.logging.LogUtils;
import io.papermc.paper.threadedregions.TickRegions;
import it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

@NullMarked
public class TickRegionScheduler {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadMXBean THREAD_MX_BEAN = ManagementFactory.getThreadMXBean();
    private static final boolean MEASURE_CPU_TIME;
    static {
        MEASURE_CPU_TIME = THREAD_MX_BEAN.isThreadCpuTimeSupported();
        if (MEASURE_CPU_TIME) {
            THREAD_MX_BEAN.setThreadCpuTimeEnabled(true);
        } else {
            LOGGER.warn("TickRegionScheduler CPU time measurement is not available");
        }
    }

    public static final int TICK_RATE = 20;
    public static final long TIME_BETWEEN_TICKS = 1_000_000_000L / TICK_RATE; // ns
    // Folia start - watchdog
    public static final FoliaWatchdogThread WATCHDOG_THREAD = new FoliaWatchdogThread();
    static {
        WATCHDOG_THREAD.start();
    }
    // Folia end - watchdog

    private final Scheduler scheduler;

    public static enum SchedulerType {
        EDF,
        WORK_STEALING;
    }

    public TickRegionScheduler(final SchedulerType schedulerType, final int initialThreads) {
        final ThreadFactory threadFactory = new ThreadFactory() {
            private final AtomicInteger idGenerator = new AtomicInteger();
            // on Linux, thread affinity is copied from the parent thread - but we do not want that, so we need
            // to adjust the thread affinity of child threads
            // the group allows the numa instance to accurately collect the child threads
            private final ThreadGroup threadGroup = new ThreadGroup("Folia Region Scheduler ThreadGroup");

            @Override
            public Thread newThread(final Runnable run) {
                final Thread ret = new TickThreadRunner(this.threadGroup, run, "Folia Region Scheduler Thread #" + this.idGenerator.getAndIncrement());
                ret.setUncaughtExceptionHandler(TickRegionScheduler.this::uncaughtException);
                return ret;
            }
        };

        switch (schedulerType) {
            case EDF: {
                this.scheduler = new EDFSchedulerThreadPool(initialThreads, threadFactory);
                break;
            }
            case WORK_STEALING: {
                this.scheduler = new StealingScheduledThreadPool(
                    threadFactory, MoonriseConstants.NUMA_ENABLE ? OSNuma.getNativeInstance() : OSNuma.NoOp.INSTANCE
                );
                ((StealingScheduledThreadPool)this.scheduler).setFlags(StealingScheduledThreadPool.FLAG_SCHEDULE_EVENLY);
                break;
            }
            default: {
                throw new IllegalStateException("Unknown scheduler type: " + schedulerType);
            }
        }
    }

    public void start() {
        if (this.scheduler instanceof EDFSchedulerThreadPool edfSchedulerThreadPool) {
            edfSchedulerThreadPool.start();
        }
    }

    public void setThreads(final int threads) {
        if (this.scheduler instanceof StealingScheduledThreadPool stealingScheduledThreadPool) {
            final Int2IntLinkedOpenHashMap threadAllocation;
            final long stealThresholdNS = TimeUnit.MILLISECONDS.toNanos(3L);
            final long taskTimeSliceNS = TimeUnit.MILLISECONDS.toNanos(2L);

            if (!MoonriseConstants.NUMA_ENABLE) {
                threadAllocation = new Int2IntLinkedOpenHashMap();
                threadAllocation.put(0, threads);

                LOGGER.info("Bird is using {} tick threads", threads);
            } else {
                final int nodes = stealingScheduledThreadPool.getNuma().getTotalNumaNodes();

                final int threadsPerNode = Math.max(1, threads / nodes);

                threadAllocation = new Int2IntLinkedOpenHashMap(nodes);
                for (int i = 0; i < nodes; ++i) {
                    threadAllocation.put(i, threadsPerNode);
                }

                LOGGER.info("Bird is using {} tick threads per NUMA node, with {} NUMA nodes detected", threadsPerNode, nodes);
            }

            stealingScheduledThreadPool.setThreadAllocation(threadAllocation, stealThresholdNS, taskTimeSliceNS);
        }
    }

    public int getTotalThreadCount() {
        return this.scheduler.getAliveThreads().length;
    }

    private static void setTickingWorld(final @Nullable ServerLevel world) {
        final Thread currentThread = Thread.currentThread();
        if (!(currentThread instanceof TickThreadRunner tickThreadRunner)) {
            throw new IllegalStateException("Must be tick thread runner");
        }

        // TODO: Complete set ticking world logic
    }

    private void uncaughtException(final Thread thread, final Throwable throwable) {
        LOGGER.error("Uncaught exception in tick thread \"{}\"", thread.getName(), throwable);

        // prevent further ticks from occurring
        // we CANNOT sync, because WE ARE ON A SCHEDULER THREAD
        this.scheduler.halt();

        MinecraftServer.getServer().stopServer();
    }

    /**
     * Returns the current ticking region, or {@code null} if there is no ticking region.
     * If this thread is not a TickThread, then returns {@code null}.
     */
    public static @Nullable ServerLevel getCurrentWorld() {
        if (!(Thread.currentThread() instanceof TickThreadRunner tickThreadRunner)) {
            return WorldShutdownThread.getWorld();
        }
        return tickThreadRunner.currentTickingWorld;
    }

    /**
     * Returns the current ticking region's world regionised data, or {@code null} if there is no ticking region.
     * If this thread is not a TickThread, then returns {@code null}.
     */
    public static RegionizedWorldData getCurrentRegionizedWorldData() {
    }



    // By using our own thread object, we can use a field for the current region rather than a ThreadLocal.
    // This is much faster than a thread local, since the thread local has to use a map lookup.
    private static final class TickThreadRunner extends TickThread {

        private ServerLevel currentTickingWorld;

        public TickThreadRunner(final ThreadGroup group, final Runnable run, final String name) {
            super(group, run, name);
        }

    }

    public static abstract class WorldScheduleHandle extends SchedulableTick {
        protected long currentTick;
        protected long lastTickStart;

        protected final TickData tickTimes5s;
        protected final TickData tickTimes15s;
        protected final TickData tickTimes1m;
        protected final TickData tickTimes5m;
        protected final TickData tickTimes15m;
        protected TickTime currentTickData;
        protected long intermediateTaskTime = 0L;
        protected long intermediateTaskTimeCPU = 0L;
        protected Thread currentTickingThread;

        // TODO: public final TickWorlds.TickWorldData region;
        public final ServerLevel world;
        private final AtomicBoolean cancelled = new AtomicBoolean();

        protected final Schedule tickSchedule;

        private TickRegionScheduler scheduler;

        public WorldScheduleHandle(final ServerLevel world, final long firstStart) {
            this.currentTick = 0L;
            this.lastTickStart = TimeUtil.DEADLINE_NOT_SET;
            this.tickTimes5s = new TickData(TimeUnit.SECONDS.toNanos(5L));
            this.tickTimes15s = new TickData(TimeUnit.SECONDS.toNanos(15L));
            this.tickTimes1m = new TickData(TimeUnit.MINUTES.toNanos(1L));
            this.tickTimes5m = new TickData(TimeUnit.MINUTES.toNanos(5L));
            this.tickTimes15m = new TickData(TimeUnit.MINUTES.toNanos(15L));
            this.world = world;

            this.setScheduledStart(firstStart);
            this.tickSchedule = new Schedule(firstStart == TimeUtil.DEADLINE_NOT_SET ? firstStart : firstStart - TIME_BETWEEN_TICKS);
        }

        /**
         * Subclasses should call this instead of {@link #setScheduledStart(long)}
         * so that the tick schedule and scheduled start remain synchronised
         */
        protected final void updateScheduledStart(final long to) {
            this.setScheduledStart(to);
            this.tickSchedule.setLastPeriod(to == TimeUtil.DEADLINE_NOT_SET ? to : to - TIME_BETWEEN_TICKS);
        }

        public final void markNonSchedulable() {
            this.cancelled.set(true);
        }

        public final boolean isMarkedAsNonSchedulable() {
            return this.cancelled.get();
        }

        protected abstract boolean tryMarkTicking();

        protected abstract boolean markNotTicking();

        protected abstract void tickRegion(final long tickCount, final long startTime, final long scheduledEnd);

        protected abstract void runRegionTasks(final BooleanSupplier canContinue);

        protected abstract boolean hasIntermediateTasks();

        @Override
        public final boolean hasTasks() {
            return this.hasIntermediateTasks();
        }

        @Override
        public final boolean runTasks(final BooleanSupplier canContinue) {
        }

        @Override
        public final boolean runTick() {
        }

        /**
         * Only safe to call if this tick data matches the current ticking region.
         */
        protected void addTickTime(final TickTime time) {
            synchronized (this) {
                this.currentTickData = null;
                this.currentTickingThread = null;
                this.tickTimes5s.addDataFrom(time);
                this.tickTimes15s.addDataFrom(time);
                this.tickTimes1m.addDataFrom(time);
                this.tickTimes5m.addDataFrom(time);
                this.tickTimes15m.addDataFrom(time);
            }
        }

        private TickTime adjustCurrentTickData(final long tickEnd) {
            final TickTime currentTickData = this.currentTickData;
            if (currentTickData == null) {
                return null;
            }

            final long cpuEnd = MEASURE_CPU_TIME ? THREAD_MX_BEAN.getThreadCpuTime(this.currentTickingThread.threadId()) : 0L;

            return new TickTime(
                currentTickData.previousTickStart(), currentTickData.scheduledTickStart(),
                currentTickData.tickStart(), currentTickData.tickStartCPU(),
                tickEnd, cpuEnd, 0L, 0L, // TODO
                MEASURE_CPU_TIME
            );
        }

        public final TickData.TickReportData getTickReport5s(final long currTime) {
            synchronized (this) {
                return this.tickTimes5s.generateTickReport(this.adjustCurrentTickData(currTime), currTime, TIME_BETWEEN_TICKS);
            }
        }

        public final TickData.TickReportData getTickReport15s(final long currTime) {
            synchronized (this) {
                return this.tickTimes15s.generateTickReport(this.adjustCurrentTickData(currTime), currTime, TIME_BETWEEN_TICKS);
            }
        }

        public final TickData.TickReportData getTickReport1m(final long currTime) {
            synchronized (this) {
                return this.tickTimes1m.generateTickReport(this.adjustCurrentTickData(currTime), currTime, TIME_BETWEEN_TICKS);
            }
        }

        public final TickData.TickReportData getTickReport5m(final long currTime) {
            synchronized (this) {
                return this.tickTimes5m.generateTickReport(this.adjustCurrentTickData(currTime), currTime, TIME_BETWEEN_TICKS);
            }
        }

        public final TickData.TickReportData getTickReport15m(final long currTime) {
            synchronized (this) {
                return this.tickTimes15m.generateTickReport(this.adjustCurrentTickData(currTime), currTime, TIME_BETWEEN_TICKS);
            }
        }

        /**
         * Only safe to call if this tick data matches the current ticking region.
         */
        private void incrementTickCount() {
            ++this.currentTick;
        }

        /**
         * Only safe to call if this tick data matches the current ticking region.
         */
        public final long getCurrentTick() {
            return this.currentTick;
        }

        protected final void setCurrentTick(final long value) {
            this.currentTick = value;
        }

    }

}
