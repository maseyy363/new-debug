package com.activityinspector.modules;

import com.activityinspector.ActivityInspectorAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.ChunkPos;

import java.util.*;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Tracks the mobs the server has sent your client: where they are, and how long each one has been standing in the same
 * chunk since you first saw it. Chunks with several mobs that have stayed put get a beam, and a chunk-sized plate that
 * follows your height so it comes down with you as you dig. Passive: it only reads entities the server already sent.
 *
 * Limits: the server only sends mobs that are near you (usually 48 to 128 blocks), so this cannot see mobs far away.
 * "How long" is measured from when you first saw the mob, not its true age.
 */
public class MobActivity extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Boolean> hostileMobs = sgGeneral.add(new BoolSetting.Builder()
        .name("hostile-mobs")
        .description("Track zombies, skeletons, creepers and other hostile mobs.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> passiveMobs = sgGeneral.add(new BoolSetting.Builder()
        .name("passive-mobs")
        .description("Track animals and villagers too.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> minMobs = sgGeneral.add(new IntSetting.Builder()
        .name("min-mobs")
        .description("Most mobs seen in one chunk at once before it counts as active.")
        .defaultValue(3)
        .range(1, 100)
        .sliderRange(1, 20)
        .build()
    );

    private final Setting<Integer> minSeconds = sgGeneral.add(new IntSetting.Builder()
        .name("min-seconds")
        .description("How long at least one mob must have stayed in the chunk. Filters out mobs just walking through.")
        .defaultValue(20)
        .range(0, 3600)
        .sliderRange(0, 300)
        .build()
    );

    private final Setting<Integer> showDistance = sgGeneral.add(new IntSetting.Builder()
        .name("show-distance")
        .description("Only show beams within this many chunks of you.")
        .defaultValue(12)
        .range(2, 64)
        .sliderRange(4, 32)
        .build()
    );

    private final Setting<Integer> maxBeams = sgGeneral.add(new IntSetting.Builder()
        .name("max-beams")
        .description("Most active chunks shown at once.")
        .defaultValue(8)
        .range(1, 50)
        .sliderRange(1, 20)
        .build()
    );

    private final Setting<Integer> forgetMinutes = sgGeneral.add(new IntSetting.Builder()
        .name("forget-minutes")
        .description("Keep a chunk's record this long after you last saw a mob in it.")
        .defaultValue(20)
        .range(1, 240)
        .sliderRange(1, 60)
        .build()
    );

    private final Setting<Boolean> chat = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-alerts")
        .description("Print coordinates in chat when a chunk becomes active.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> followY = sgRender.add(new BoolSetting.Builder()
        .name("follow-player-y")
        .description("The chunk plate sits at your height and comes down with you when you go lower. Off = it stays at the mobs' height.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> followOffset = sgRender.add(new DoubleSetting.Builder()
        .name("follow-offset")
        .description("Blocks above (+) or below (-) you to draw the plate.")
        .defaultValue(-1)
        .sliderRange(-10, 10)
        .visible(followY::get)
        .build()
    );

    private final Setting<Double> followSmoothing = sgRender.add(new DoubleSetting.Builder()
        .name("follow-smoothing")
        .description("How quickly the plate catches up with you (1 = instantly).")
        .defaultValue(0.4)
        .min(0.02)
        .max(1)
        .sliderRange(0.05, 1)
        .visible(followY::get)
        .build()
    );

    private final Setting<Boolean> plate = sgRender.add(new BoolSetting.Builder()
        .name("chunk-plate")
        .description("Draw the whole chunk as a flat plate.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> mobBoxes = sgRender.add(new BoolSetting.Builder()
        .name("mob-boxes")
        .description("Outline each tracked mob in an active chunk.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> toSky = sgRender.add(new BoolSetting.Builder()
        .name("beam-to-sky")
        .description("Run the beam up to the build limit.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> beamLength = sgRender.add(new IntSetting.Builder()
        .name("beam-length")
        .description("Beam height in blocks when beam-to-sky is off.")
        .defaultValue(96)
        .range(4, 512)
        .sliderRange(16, 320)
        .visible(() -> !toSky.get())
        .build()
    );

    private final Setting<Double> beamThickness = sgRender.add(new DoubleSetting.Builder()
        .name("beam-thickness")
        .description("Thickness of the beam in blocks.")
        .defaultValue(1.5)
        .min(0.1)
        .sliderRange(0.2, 30)
        .build()
    );

    private final Setting<Boolean> fill = sgRender.add(new BoolSetting.Builder()
        .name("fill")
        .description("Fill the beam and plate with a translucent color.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> fillOpacity = sgRender.add(new IntSetting.Builder()
        .name("fill-opacity")
        .description("How solid the fill is.")
        .defaultValue(70)
        .range(0, 255)
        .sliderRange(10, 200)
        .visible(fill::get)
        .build()
    );

    private final Setting<Integer> oldAfterMinutes = sgRender.add(new IntSetting.Builder()
        .name("old-after-minutes")
        .description("A mob that has stayed this long makes the beam fully red. Fresh activity is cyan.")
        .defaultValue(10)
        .range(1, 240)
        .sliderRange(1, 60)
        .build()
    );

    private final Setting<Boolean> risingRings = sgRender.add(new BoolSetting.Builder()
        .name("rising-rings")
        .description("Rings that travel up the beam.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> groundPulse = sgRender.add(new BoolSetting.Builder()
        .name("ground-pulse")
        .description("Shockwave circles expanding across the plate.")
        .defaultValue(true)
        .build()
    );

    private static final class MobRecord {
        final String type;
        ChunkPos chunk;
        long chunkSince;
        long lastSeen;

        MobRecord(String type, ChunkPos chunk, long tick) {
            this.type = type;
            this.chunk = chunk;
            this.chunkSince = tick;
            this.lastSeen = tick;
        }
    }

    private static final class Zone {
        final ChunkPos pos;
        int current;
        int peak;
        long mobTicks;
        long maxStay;
        long lastSeen;
        double avgY;
        boolean alerted;
        String oldestType = "mob";
        List<double[]> livePos = List.of();

        Zone(ChunkPos pos) {
            this.pos = pos;
        }
    }

    private static final class Live {
        int count;
        double sumY;
        long maxStay;
        String oldestType = "mob";
        final List<double[]> pos = new ArrayList<>();
    }

    private final Map<UUID, MobRecord> mobs = new HashMap<>();
    private final Map<ChunkPos, Zone> zones = new HashMap<>();
    private final List<Zone> hot = new ArrayList<>();
    private long tick;
    private double followedY;
    private boolean followInit;

    public MobActivity() {
        super(ActivityInspectorAddon.CATEGORY, "mob-activity",
            "Finds chunks where mobs have been standing and for how long, with a beam and a chunk plate that follows your height. Passive: reads only the mobs the server sent you.");
    }

    @Override
    public void onActivate() {
        clearAll();
    }

    @Override
    public void onDeactivate() {
        clearAll();
    }

    private void clearAll() {
        mobs.clear();
        zones.clear();
        hot.clear();
        tick = 0;
        followInit = false;
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        clearAll();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world == null || mc.player == null) return;

        tick++;

        // Plate height: ease toward the player's feet so it comes down with them.
        double target = mc.player.getY() + followOffset.get();
        if (!followInit) {
            followedY = target;
            followInit = true;
        } else {
            followedY += (target - followedY) * followSmoothing.get();
        }

        Map<ChunkPos, Live> live = new HashMap<>();
        boolean wantHostile = hostileMobs.get();
        boolean wantPassive = passiveMobs.get();

        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof MobEntity) || e.isRemoved()) continue;

            boolean hostile = e instanceof HostileEntity;
            if (hostile ? !wantHostile : !wantPassive) continue;

            ChunkPos cp = new ChunkPos(Math.floorDiv((int) Math.floor(e.getX()), 16), Math.floorDiv((int) Math.floor(e.getZ()), 16));

            MobRecord rec = mobs.get(e.getUuid());
            if (rec == null) {
                rec = new MobRecord(e.getType().getName().getString(), cp, tick);
                mobs.put(e.getUuid(), rec);
            }
            rec.lastSeen = tick;
            if (!rec.chunk.equals(cp)) {
                rec.chunk = cp;
                rec.chunkSince = tick;
            }

            long stay = tick - rec.chunkSince;
            Live lv = live.computeIfAbsent(cp, k -> new Live());
            lv.count++;
            lv.sumY += e.getY();
            lv.pos.add(new double[]{e.getX(), e.getY(), e.getZ()});
            if (stay >= lv.maxStay) {
                lv.maxStay = stay;
                lv.oldestType = rec.type;
            }
        }

        for (Zone z : zones.values()) {
            z.current = 0;
            z.livePos = List.of();
        }

        for (Map.Entry<ChunkPos, Live> en : live.entrySet()) {
            Zone z = zones.computeIfAbsent(en.getKey(), Zone::new);
            Live lv = en.getValue();
            double y = lv.sumY / lv.count;

            z.current = lv.count;
            z.peak = Math.max(z.peak, lv.count);
            z.mobTicks += lv.count;
            z.avgY = z.lastSeen == 0 ? y : z.avgY + (y - z.avgY) * 0.1;
            if (lv.maxStay >= z.maxStay) {
                z.maxStay = lv.maxStay;
                z.oldestType = lv.oldestType;
            }
            z.lastSeen = tick;
            z.livePos = lv.pos;
        }

        if (tick % 100 == 0) {
            mobs.values().removeIf(r -> tick - r.lastSeen > 600);
            long forget = forgetMinutes.get() * 1200L;
            zones.values().removeIf(z -> tick - z.lastSeen > forget);
        }

        rebuildHot();
    }

    private void rebuildHot() {
        hot.clear();

        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);
        long minStay = minSeconds.get() * 20L;

        for (Zone z : zones.values()) {
            if (z.peak < minMobs.get() || z.maxStay < minStay) continue;
            if (Math.max(Math.abs(z.pos.x - pcx), Math.abs(z.pos.z - pcz)) > showDistance.get()) continue;
            hot.add(z);

            if (!z.alerted) {
                z.alerted = true;
                if (chat.get()) {
                    ChatUtils.info("%s", String.format("Mob activity at %d, %d (%d mobs, oldest %s, y~%d)",
                        z.pos.x * 16 + 8, z.pos.z * 16 + 8, z.peak, formatTicks(z.maxStay), (int) z.avgY));
                }
            }
        }

        hot.sort((a, b) -> {
            int c = Long.compare(b.maxStay, a.maxStay);
            return c != 0 ? c : Integer.compare(b.peak, a.peak);
        });

        while (hot.size() > maxBeams.get()) hot.remove(hot.size() - 1);
    }

    /** Lines for the HUD: one per active chunk, longest stay first. */
    public List<String> getTopLines(int n) {
        List<String> out = new ArrayList<>();

        for (int i = 0; i < Math.min(n, hot.size()); i++) {
            Zone z = hot.get(i);
            double ago = (tick - z.lastSeen) / 20.0;
            out.add(String.format("%d, %d   %d %s   oldest %s   %s", z.pos.x * 16 + 8, z.pos.z * 16 + 8, z.current > 0 ? z.current : z.peak,
                z.current > 0 ? "now" : "peak", formatTicks(z.maxStay), z.current > 0 ? "live" : (int) ago + "s ago"));
        }

        return out;
    }

    public int getActiveCount() {
        return hot.size();
    }

    public int getTrackedMobs() {
        return mobs.size();
    }

    static String formatTicks(long ticks) {
        long s = ticks / 20;
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m " + (s % 60) + "s";
        return (s / 3600) + "h " + ((s % 3600) / 60) + "m";
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (hot.isEmpty() || mc.player == null || mc.world == null) return;

        double time = System.nanoTime() / 1.0e9;
        int skyY = mc.world.getBottomY() + mc.world.getHeight();
        double hw = beamThickness.get() / 2;
        double oldTicks = oldAfterMinutes.get() * 1200.0;

        for (Zone z : hot) {
            double t = Math.min(1, z.maxStay / oldTicks);
            Color line = new Color((int) (70 + 185 * t), (int) (220 - 150 * t), (int) (230 - 170 * t), 255);

            double cx = z.pos.x * 16 + 8;
            double cz = z.pos.z * 16 + 8;
            double plateY = followY.get() ? followedY : z.avgY;
            double bottom = Math.min(plateY, z.avgY);
            double top = toSky.get() ? Math.max(skyY, bottom + 64) : bottom + beamLength.get();

            Fx.column(event.renderer, cx, cz, bottom, top, hw, line, fillOpacity.get(), fill.get(), time);
            if (risingRings.get()) Fx.risingRings(event.renderer, cx, cz, bottom, top, hw + 1.2, 4, line, time);

            if (plate.get()) {
                double x1 = z.pos.x * 16.0;
                double z1 = z.pos.z * 16.0;
                event.renderer.box(x1, plateY - 0.05, z1, x1 + 16, plateY + 0.05, z1 + 16,
                    Fx.alpha(line, fill.get() ? fillOpacity.get() : 0), line, fill.get() ? ShapeMode.Both : ShapeMode.Lines, 0);
            }
            if (groundPulse.get()) Fx.groundPulse(event.renderer, cx, plateY + 0.1, cz, line, time, 8);

            // Marker at the depth the mobs really are at, so you can see how far you are from them.
            Fx.polygon(event.renderer, cx, z.avgY, cz, 3, 4, time, line);

            if (mobBoxes.get()) {
                Color boxLine = new Color(line.r, line.g, line.b, 255);
                Color boxSide = new Color(line.r, line.g, line.b, fill.get() ? 50 : 0);
                for (double[] p : z.livePos) {
                    event.renderer.box(p[0] - 0.3, p[1], p[2] - 0.3, p[0] + 0.3, p[1] + 1.8, p[2] + 0.3, boxSide, boxLine,
                        fill.get() ? ShapeMode.Both : ShapeMode.Lines, 0);
                }
            }
        }
    }
}
