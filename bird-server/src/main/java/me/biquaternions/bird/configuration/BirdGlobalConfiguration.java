package me.biquaternions.bird.configuration;

import de.bsommerfeld.jshepherd.annotation.Key;
import de.bsommerfeld.jshepherd.annotation.PostInject;
import de.bsommerfeld.jshepherd.annotation.Section;
import de.bsommerfeld.jshepherd.core.ConfigurablePojo;
import de.bsommerfeld.jshepherd.core.ConfigurationLoader;
import me.biquaternions.bird.threadedregions.TickRegionScheduler;
import org.jspecify.annotations.NullMarked;
import java.nio.file.Paths;

@NullMarked
@SuppressWarnings({"unused", "FieldMayBeFinal", "FieldCanBeLocal"})
public class BirdGlobalConfiguration extends ConfigurablePojo<BirdGlobalConfiguration> {
    private BirdGlobalConfiguration() {
    }

    @SuppressWarnings("NullAway.Init")
    private static BirdGlobalConfiguration INSTANCE;
    public static BirdGlobalConfiguration getInstance() {
        return INSTANCE;
    }

    private static boolean INITIALIZED = false;
    public static void init() {
        if (INITIALIZED) {
            return;
        }

        INSTANCE = ConfigurationLoader.from(Paths.get("bird.yml"))
            .withComments()
            .load(BirdGlobalConfiguration::new);
        INSTANCE.save();
        INITIALIZED = true;
    }

    @Section("info")
    public Info info = new Info();
    public static class Info {
        @Key("version")
        public String version = "1.0";
    }

    @Section("async")
    public Async async = new Async();
    public static class Async {

        @Key("threads")
        private int rawThreads = 2;
        public transient int threads;

        @Key("scheduler")
        public TickRegionScheduler.SchedulerType scheduler = TickRegionScheduler.SchedulerType.EDF;

    }


    @PostInject
    public void handle() {
        this.async.threads = Math.max(2, this.async.rawThreads);
    }

}
