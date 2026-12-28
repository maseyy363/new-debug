package com.activityinspector.modules;

import com.activityinspector.ActivityInspectorAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.*;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Scores every loaded chunk by signs of long-term player activity and highlights the hot ones.
 *
 * <p>The module is purely passive: it only reads chunk data and entity positions the server already sent to this
 * client, and it never sends a packet.
 */
public class ActivityInspector extends Module {
    public enum AmethystMode {
        Clusters("Fully grown amethyst clusters"),
        AllGrowths("Clusters and all bud stages"),
        Budding("Budding amethyst blocks only");

        private final String title;

        AmethystMode(String title) {
            this.title = title;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    public enum MarkerHeight {
        Fixed,
        Activity,
        EyeLevel
    }

    /** A placed marker. Position and height are decided once and never change. */
    public static final class Beam {
        public final ChunkPos pos;
        public final double x, z;
        public final int y;
        /** 0 = underground activity, 1 = farms and growth, 2 = geodes. Decides the beam color. */
        public final int group;
        public double score;

        Beam(ChunkPos pos, double x, double z, int y, int group, double score) {
            this.pos = pos;
            this.x = x;
            this.z = z;
            this.y = y;
            this.group = group;
            this.score = score;
        }
    }

    public enum RingStyle {
        Dashed,
        Solid
    }

    public enum Preset {
        Custom,
        UndergroundBases,
        FarmsAndGrowth,
        Everything
    }

    private static final int INITIAL_SCAN_RADIUS = 32;
    private static final int RANKING_INTERVAL_TICKS = 10;
    private static final int HISTORY_SIZE = 64;
    private static final int HELIX_SEGMENTS = 64;
    private static final int RING_SEGMENTS = 64;

    // ------------------------------------------------------------------ settings

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDetectors = settings.createGroup("Detectors");
    private final SettingGroup sgTuning = settings.createGroup("Detector Tuning");
    private final SettingGroup sgDeepslate = settings.createGroup("Deepslate");
    private final SettingGroup sgRender = settings.createGroup("Render");
    private final SettingGroup sgStyle = settings.createGroup("Beam Style");

    private final Setting<Preset> preset = sgGeneral.add(new EnumSetting.Builder<Preset>()
        .name("preset")
        .description("Applies a ready-made set of detector toggles, weights and threshold. Pick Custom to keep your own values; you can tweak anything after applying.")
        .defaultValue(Preset.Custom)
        .onChanged(v -> applyPreset(v))
        .build()
    );

    private final Setting<Double> threshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("threshold")
        .description("Chunk score needed to count as a hot chunk (ESP, chat alert, HUD highlight).")
        .defaultValue(12)
        .min(0.5)
        .sliderRange(1, 100)
        .build()
    );

    private final Setting<Integer> detectorCap = sgGeneral.add(new IntSetting.Builder()
        .name("per-detector-cap")
        .description("Max blocks per detector counted toward one chunk's score, so one huge farm can't drown everything else.")
        .defaultValue(64)
        .min(1)
        .sliderRange(4, 256)
        .build()
    );

    private final Setting<Integer> chunksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("chunks-per-tick")
        .description("Minimum chunks scanned per tick. More is scanned when the scan budget allows.")
        .defaultValue(2)
        .range(1, 16)
        .sliderRange(1, 8)
        .build()
    );

    private final Setting<Integer> scanBudgetMs = sgGeneral.add(new IntSetting.Builder()
        .name("scan-budget-ms")
        .description("Extra time per tick (milliseconds) allowed to work through a backlog of newly loaded chunks, e.g. while flying fast. Lower it if you lose FPS.")
        .defaultValue(4)
        .range(0, 20)
        .sliderRange(0, 12)
        .build()
    );

    private final Setting<Integer> rescanSeconds = sgGeneral.add(new IntSetting.Builder()
        .name("rescan-interval")
        .description("Seconds between full rescans of loaded chunks, so growth that happens while you watch is picked up.")
        .defaultValue(20)
        .min(2)
        .sliderRange(5, 120)
        .build()
    );

    private final Setting<Boolean> chatAlerts = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-alerts")
        .description("Print a chat line when a chunk first crosses the threshold.")
        .defaultValue(true)
        .build()
    );

    private final EnumMap<Kind, Setting<Boolean>> enabled = new EnumMap<>(Kind.class);
    private final EnumMap<Kind, Setting<Double>> weight = new EnumMap<>(Kind.class);

    {
        // One toggle + one weight per detector. Edit the defaults here if you want a different starting profile.
        for (Kind kind : Kind.values()) {
            boolean on = switch (kind) {
                case DEEPSLATE, BASE_BLOCKS, TUNNELS, OVERGROWN -> true;
                default -> false;
            };

            double w = switch (kind) {
                case KELP, OVERGROWN -> 2.0;
                case TUNNELS -> 4.0;
                case BASE_BLOCKS -> 1.5;
                case COCOA, CUSTOM -> 1.0;
                case AMETHYST, NETHER_WART, SWEET_BERRIES, SUGAR_CANE, DEEPSLATE -> 0.5;
                case CROPS -> 0.25;
            };

            enabled.put(kind, sgDetectors.add(new BoolSetting.Builder()
                .name(kind.id)
                .description(kind.description + ".")
                .defaultValue(on)
                .onChanged(v -> requestRescan())
                .build()
            ));

            weight.put(kind, sgDetectors.add(new DoubleSetting.Builder()
                .name(kind.id + "-weight")
                .description("Score added per counted block for: " + kind.description + ".")
                .defaultValue(w)
                .min(0)
                .sliderRange(0, 5)
                .build()
            ));
        }
    }

    // Tuning

    private final Setting<Integer> kelpMinHeight = sgTuning.add(new IntSetting.Builder()
        .name("kelp-min-height")
        .description("Minimum kelp column height to count. Natural kelp is mostly shorter; tune this per server.")
        .defaultValue(12)
        .range(2, 26)
        .sliderRange(2, 26)
        .onChanged(v -> requestRescan())
        .build()
    );

    private final Setting<Boolean> kelpMaxAgeOnly = sgTuning.add(new BoolSetting.Builder()
        .name("kelp-max-age-only")
        .description("Only count kelp columns whose top segment has stopped growing (age 25).")
        .defaultValue(false)
        .onChanged(v -> requestRescan())
        .build()
    );

    private final Setting<AmethystMode> amethystMode = sgTuning.add(new EnumSetting.Builder<AmethystMode>()
        .name("amethyst-mode")
        .description("Which amethyst blocks count.")
        .defaultValue(AmethystMode.Clusters)
        .onChanged(v -> markLookupDirty())
        .build()
    );

    private final Setting<Integer> caneMinHeight = sgTuning.add(new IntSetting.Builder()
        .name("sugar-cane-min-height")
        .description("Minimum sugar cane column height to count.")
        .defaultValue(3)
        .range(2, 4)
        .sliderRange(2, 4)
        .onChanged(v -> requestRescan())
        .build()
    );

    private final Setting<List<Block>> customBlocks = sgTuning.add(new BlockListSetting.Builder()
        .name("custom-blocks")
        .description("Blocks counted by the 'custom' detector (enable it under Detectors).")
        .onChanged(v -> markLookupDirty())
        .build()
    );

    // Deepslate

    private final Setting<Integer> deepslateMaxY = sgDeepslate.add(new IntSetting.Builder()
        .name("deepslate-max-y")
        .description("Everything below this Y counts as the deepslate layer.")
        .defaultValue(0)
        .range(-64, 64)
        .sliderRange(-64, 16)
        .onChanged(v -> requestRescan())
        .build()
    );

    private final Setting<List<Block>> baseBlocks = sgDeepslate.add(new BlockListSetting.Builder()
        .name("base-blocks")
        .description("Blocks that almost never generate underground on their own. Counted below the deepslate threshold.")
        .defaultValue(
            Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN, Blocks.ENDER_CHEST, Blocks.ENCHANTING_TABLE, Blocks.ANVIL,
            Blocks.BEACON, Blocks.HOPPER, Blocks.DISPENSER, Blocks.DROPPER, Blocks.OBSERVER, Blocks.PISTON,
            Blocks.STICKY_PISTON, Blocks.REDSTONE_WIRE, Blocks.REPEATER, Blocks.COMPARATOR, Blocks.TNT,
            Blocks.BREWING_STAND, Blocks.GLASS, Blocks.GLASS_PANE, Blocks.IRON_BLOCK, Blocks.GOLD_BLOCK,
            Blocks.DIAMOND_BLOCK, Blocks.EMERALD_BLOCK, Blocks.NETHERITE_BLOCK, Blocks.REDSTONE_BLOCK,
            Blocks.SEA_LANTERN, Blocks.GLOWSTONE, Blocks.SHULKER_BOX, Blocks.WHITE_SHULKER_BOX,
            Blocks.ORANGE_SHULKER_BOX, Blocks.MAGENTA_SHULKER_BOX, Blocks.LIGHT_BLUE_SHULKER_BOX,
            Blocks.YELLOW_SHULKER_BOX, Blocks.LIME_SHULKER_BOX, Blocks.PINK_SHULKER_BOX, Blocks.GRAY_SHULKER_BOX,
            Blocks.LIGHT_GRAY_SHULKER_BOX, Blocks.CYAN_SHULKER_BOX, Blocks.PURPLE_SHULKER_BOX,
            Blocks.BLUE_SHULKER_BOX, Blocks.BROWN_SHULKER_BOX, Blocks.GREEN_SHULKER_BOX, Blocks.RED_SHULKER_BOX,
            Blocks.BLACK_SHULKER_BOX
        )
        .onChanged(v -> markLookupDirty())
        .build()
    );

    private final Setting<Integer> tunnelMinLength = sgDeepslate.add(new IntSetting.Builder()
        .name("tunnel-min-length")
        .description("A dug corridor must run at least this many blocks inside one chunk to count. Natural caves are irregular, so straight 1x2 corridors are almost always player-made.")
        .defaultValue(10)
        .range(4, 16)
        .sliderRange(4, 16)
        .onChanged(v -> requestRescan())
        .build()
    );

    private final Setting<List<Block>> deepslateBlocks = sgDeepslate.add(new BlockListSetting.Builder()
        .name("deepslate-blocks")
        .description("Blocks that suggest a player has been working down there. Mineshafts, strongholds, ancient cities and trial chambers also contain some of these.")
        .defaultValue(
            Blocks.TORCH, Blocks.WALL_TORCH, Blocks.LANTERN, Blocks.LADDER, Blocks.RAIL, Blocks.POWERED_RAIL,
            Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.BLAST_FURNACE, Blocks.CHEST, Blocks.BARREL, Blocks.COBBLESTONE
        )
        .onChanged(v -> markLookupDirty())
        .build()
    );

    private final Setting<Boolean> dwell = sgDeepslate.add(new BoolSetting.Builder()
        .name("track-player-time")
        .description("Accumulate how long other players are seen below the deepslate threshold, per chunk. Only players inside your entity tracking range can be observed.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> dwellPointsPerMinute = sgDeepslate.add(new DoubleSetting.Builder()
        .name("points-per-minute")
        .description("Score added per observed minute of player time in a chunk.")
        .defaultValue(4)
        .min(0)
        .sliderRange(0, 20)
        .visible(dwell::get)
        .build()
    );

    private final Setting<Double> dwellCap = sgDeepslate.add(new DoubleSetting.Builder()
        .name("player-time-cap")
        .description("Max score player time can contribute to one chunk.")
        .defaultValue(40)
        .min(1)
        .sliderRange(5, 200)
        .visible(dwell::get)
        .build()
    );

    private final Setting<Boolean> ignoreFriends = sgDeepslate.add(new BoolSetting.Builder()
        .name("ignore-friends")
        .description("Don't track time for players on your Meteor friends list.")
        .defaultValue(true)
        .visible(dwell::get)
        .build()
    );

    // Render

    private final Setting<Boolean> esp = sgRender.add(new BoolSetting.Builder()
        .name("esp")
        .description("Draw a beam, crosshair and standing-wave helix in the world at each hot chunk.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> espDistance = sgRender.add(new IntSetting.Builder()
        .name("esp-distance")
        .description("Only draw chunks within this many chunks of you.")
        .defaultValue(24)
        .min(2)
        .sliderRange(4, 64)
        .visible(esp::get)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How the boxes are rendered.")
        .defaultValue(ShapeMode.Both)
        .visible(esp::get)
        .build()
    );

    private final Setting<SettingColor> baseColor = sgStyle.add(new ColorSetting.Builder()
        .name("color")
        .description("Box color for chunks just over the threshold. Stronger chunks shift toward red.")
        .defaultValue(new SettingColor(255, 160, 40, 255))
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> tracers = sgRender.add(new BoolSetting.Builder()
        .name("tracers")
        .description("Draw a line from the screen center to each hot chunk.")
        .defaultValue(false)
        .visible(esp::get)
        .build()
    );

    private final Setting<Integer> maxBeams = sgRender.add(new IntSetting.Builder()
        .name("max-beams")
        .description("Maximum number of beams drawn at once (strongest first).")
        .defaultValue(12)
        .range(1, 64)
        .sliderRange(1, 32)
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> beamToSky = sgRender.add(new BoolSetting.Builder()
        .name("beam-to-sky")
        .description("Run the vertical beam from the activity up to the build limit, so it is visible from far away and from the surface.")
        .defaultValue(true)
        .visible(esp::get)
        .build()
    );

    private final Setting<MarkerHeight> markerHeight = sgStyle.add(new EnumSetting.Builder<MarkerHeight>()
        .name("marker-height")
        .description("Where the crosshair and helix sit. Fixed = the Y set below, never moves. Activity = depth of the detection. EyeLevel = follows you.")
        .defaultValue(MarkerHeight.Fixed)
        .visible(esp::get)
        .build()
    );

    private final Setting<Integer> markerY = sgStyle.add(new IntSetting.Builder()
        .name("marker-y")
        .description("Y level of the crosshair and helix when marker-height is Fixed.")
        .defaultValue(110)
        .range(-64, 320)
        .sliderRange(0, 256)
        .visible(() -> esp.get() && markerHeight.get() == MarkerHeight.Fixed)
        .build()
    );

    private final Setting<Integer> beamSpacing = sgRender.add(new IntSetting.Builder()
        .name("beam-spacing")
        .description("Minimum distance between two beams, in chunks. A weaker chunk this close to an existing beam is skipped.")
        .defaultValue(6)
        .range(1, 32)
        .sliderRange(1, 16)
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> animate = sgStyle.add(new BoolSetting.Builder()
        .name("animate")
        .description("Swing the helix strands. Off = completely still.")
        .defaultValue(false)
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> clearBeams = sgRender.add(new BoolSetting.Builder()
        .name("clear-beams")
        .description("Turn on to remove every placed beam. Switches itself back off.")
        .defaultValue(false)
        .onChanged(v -> onClearBeams(v))
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> spin = sgStyle.add(new BoolSetting.Builder()
        .name("spin")
        .description("Rotate the rings and the helix around the beam.")
        .defaultValue(true)
        .visible(esp::get)
        .build()
    );

    private final Setting<Double> spinSpeed = sgStyle.add(new DoubleSetting.Builder()
        .name("spin-speed")
        .description("Rotations per second. Stronger chunks spin a little faster.")
        .defaultValue(0.35)
        .min(0.05)
        .sliderRange(0.1, 2)
        .visible(() -> esp.get() && spin.get())
        .build()
    );

    private final Setting<Integer> ringCount = sgStyle.add(new IntSetting.Builder()
        .name("ring-count")
        .description("Number of concentric rings. Neighbouring rings spin in opposite directions.")
        .defaultValue(2)
        .range(1, 3)
        .sliderRange(1, 3)
        .visible(esp::get)
        .build()
    );

    private final Setting<RingStyle> ringStyle = sgStyle.add(new EnumSetting.Builder<RingStyle>()
        .name("ring-style")
        .description("Dashed rings make the spin visible; solid rings look cleaner.")
        .defaultValue(RingStyle.Dashed)
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> fill = sgStyle.add(new BoolSetting.Builder()
        .name("fill")
        .description("Fill the shapes with a translucent color instead of drawing outlines only.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> fillOpacity = sgStyle.add(new IntSetting.Builder()
        .name("fill-opacity")
        .description("How solid the fill is (0 = invisible, 255 = solid).")
        .defaultValue(70)
        .range(0, 255)
        .sliderRange(10, 200)
        .visible(fill::get)
        .build()
    );

    private final Setting<Boolean> risingRings = sgStyle.add(new BoolSetting.Builder()
        .name("rising-rings")
        .description("Rings that travel up the beam.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> groundPulse = sgStyle.add(new BoolSetting.Builder()
        .name("ground-pulse")
        .description("Shockwave circles expanding from the base.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> beamWidth = sgStyle.add(new DoubleSetting.Builder()
        .name("beam-width")
        .description("Width of the vertical beam in blocks. Above a tiny value it is drawn as a solid column, which is much easier to see than a line.")
        .defaultValue(0.8)
        .min(0.05)
        .sliderRange(0.1, 8)
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> colorByType = sgStyle.add(new BoolSetting.Builder()
        .name("color-by-type")
        .description("Pink beams for geodes, green for farms and growth, your chosen color for underground activity.")
        .defaultValue(true)
        .visible(esp::get)
        .build()
    );

    private final Setting<Integer> ringRadius = sgStyle.add(new IntSetting.Builder()
        .name("ring-radius")
        .description("Radius of the circle drawn under the helix, in blocks.")
        .defaultValue(12)
        .range(2, 64)
        .sliderRange(4, 32)
        .visible(esp::get)
        .build()
    );

    private final Setting<Integer> helixHeight = sgStyle.add(new IntSetting.Builder()
        .name("helix-height")
        .description("How tall the standing-wave helix is above the crosshair, in blocks.")
        .defaultValue(40)
        .range(4, 200)
        .sliderRange(8, 100)
        .visible(esp::get)
        .build()
    );

    private final Setting<Double> waveAmplitude = sgStyle.add(new DoubleSetting.Builder()
        .name("wave-amplitude")
        .description("Maximum sideways swing of the helix strands, in blocks. Actual swing scales with the chunk's score.")
        .defaultValue(1.6)
        .min(0.2)
        .sliderRange(0.5, 6)
        .visible(esp::get)
        .build()
    );

    private final Setting<Boolean> chunkBox = sgRender.add(new BoolSetting.Builder()
        .name("chunk-box")
        .description("Also draw a box around the chunk's detections.")
        .defaultValue(false)
        .visible(esp::get)
        .build()
    );

    // ------------------------------------------------------------------ state

    private final Map<ChunkPos, ChunkReport> reports = new HashMap<>();
    private final ArrayDeque<ChunkPos> queue = new ArrayDeque<>();
    private final Set<ChunkPos> queued = new HashSet<>();
    private final List<ChunkReport> ranking = new ArrayList<>();
    private final List<Beam> beams = new ArrayList<>();

    private final Map<Block, Kind> lookup = new HashMap<>();
    private final Set<Block> deepBlocks = new HashSet<>();
    private final Set<Block> strongBlocks = new HashSet<>();
    private boolean[] openGrid = new boolean[0];
    private final BlockPos.Mutable mut = new BlockPos.Mutable();

    private final double[] history = new double[HISTORY_SIZE];
    private int historyHead;

    private boolean lookupDirty = true;
    private boolean rescanRequested;
    private int tickCounter;
    private int hotCount;
    private double peakNearby;

    public ActivityInspector() {
        super(ActivityInspectorAddon.CATEGORY, "activity-inspector",
            "Scores chunks by growth and player-activity signs (overgrown geodes, kelp, cocoa, deepslate traffic, player time). Passive: sends no packets.");
    }

    // ------------------------------------------------------------------ public read API (used by the HUD)

    /** Chunks with a score above zero, strongest first. Do not modify. */
    public List<ChunkReport> getRanking() {
        return ranking;
    }

    public double[] getHistory() {
        return history;
    }

    /** Index of the oldest sample in {@link #getHistory()}. */
    public int getHistoryHead() {
        return historyHead;
    }

    public double getThreshold() {
        return threshold.get();
    }

    public int getHotCount() {
        return hotCount;
    }

    /** Highest chunk score within 8 chunks of the player at the last ranking update. */
    public double getPeakNearby() {
        return peakNearby;
    }

    public int getLoadedReportCount() {
        int n = 0;
        for (ChunkReport r : reports.values()) if (r.loaded) n++;
        return n;
    }

    public int getQueueSize() {
        return queue.size();
    }

    /** Short breakdown such as {@code K3 A24 D12 P2m10s}, listing only enabled detectors with hits. */
    public String describe(ChunkReport r) {
        StringBuilder sb = new StringBuilder();

        for (Kind kind : Kind.values()) {
            int c = r.counts[kind.ordinal()];
            if (c > 0 && enabled.get(kind).get()) sb.append(kind.tag).append(c).append(' ');
        }

        if (dwell.get() && r.dwellSeconds >= 1) {
            int s = (int) r.dwellSeconds;
            sb.append('P').append(s / 60).append('m').append(String.format("%02d", s % 60)).append('s');
            int shown = 0;
            for (String name : r.dwellNames) {
                if (shown++ == 0) sb.append(' ').append('[');
                else sb.append(',');
                sb.append(name);
                if (shown == 2) break;
            }
            if (shown > 0) sb.append(']');
        }

        return sb.toString().trim();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onActivate() {
        clearAll();
        lookupDirty = true;
        enqueueAroundPlayer();
    }

    @Override
    public void onDeactivate() {
        clearAll();
    }

    private void clearAll() {
        reports.clear();
        queue.clear();
        queued.clear();
        ranking.clear();
        beams.clear();
        Arrays.fill(history, 0);
        historyHead = 0;
        hotCount = 0;
        peakNearby = 0;
        tickCounter = 0;
    }

    private void markLookupDirty() {
        lookupDirty = true;
        rescanRequested = true;
    }

    private void requestRescan() {
        rescanRequested = true;
    }

    // ------------------------------------------------------------------ events

    private void onClearBeams(boolean v) {
        if (!v) return;
        beams.clear();
        clearBeams.set(false);
    }

    private static int activityY(ChunkReport r) {
        if (r.yMin != Integer.MAX_VALUE) return (r.yMin + r.yMax) / 2;
        if (r.dwellY != Integer.MIN_VALUE) return r.dwellY;
        return Integer.MIN_VALUE;
    }

    private int dominantGroup(ChunkReport r) {
        double geode = 0, growth = 0, underground = r.dwellScore;
        int cap = detectorCap.get();

        for (Kind kind : Kind.values()) {
            if (!enabled.get(kind).get()) continue;
            double v = weight.get(kind).get() * Math.min(r.counts[kind.ordinal()], cap);

            switch (kind) {
                case OVERGROWN, AMETHYST -> geode += v;
                case KELP, COCOA, CROPS, NETHER_WART, SWEET_BERRIES, SUGAR_CANE -> growth += v;
                default -> underground += v;
            }
        }

        if (geode > 0 && geode >= growth && geode >= underground) return 2;
        if (growth > 0 && growth >= underground) return 1;
        return 0;
    }

    /** Places new beams for hot chunks that aren't near an existing one. Existing beams are never moved or removed. */
    private void updateBeams(double thr) {
        int spacing = beamSpacing.get();

        for (ChunkReport r : ranking) { // strongest first
            if (r.score < thr) break;

            boolean blocked = false;
            for (Beam b : beams) {
                if (Math.max(Math.abs(b.pos.x - r.pos.x), Math.abs(b.pos.z - r.pos.z)) < spacing) {
                    if (b.pos.equals(r.pos)) b.score = r.score; // only the displayed strength updates
                    blocked = true;
                    break;
                }
            }
            if (blocked) continue;
            if (beams.size() >= maxBeams.get()) break;

            int y = activityY(r);
            if (y == Integer.MIN_VALUE) continue;

            beams.add(new Beam(r.pos, r.centerX(), r.centerZ(), y, dominantGroup(r), r.score));
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        clearAll();
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        enqueue(event.chunk().getPos());
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world == null || mc.player == null) return;

        tickCounter++;

        if (lookupDirty) rebuildLookup();

        if (rescanRequested || tickCounter % (rescanSeconds.get() * 20) == 0) {
            rescanRequested = false;
            for (ChunkReport r : reports.values()) if (r.loaded) enqueue(r.pos);
        }

        // Always scan a few chunks per tick, then keep going until the time budget runs out so a backlog from fast
        // travel (elytra, flying) clears quickly. Scanning reads data the server already sent, so it works at any height.
        long deadline = System.nanoTime() + scanBudgetMs.get() * 1_000_000L;
        int done = 0;
        while (!queue.isEmpty()) {
            if (done >= chunksPerTick.get() && System.nanoTime() >= deadline) break;

            ChunkPos pos = queue.poll();
            queued.remove(pos);
            scanChunk(pos);
            done++;
        }

        if (dwell.get()) trackPlayers();

        if (tickCounter % RANKING_INTERVAL_TICKS == 0) {
            if (tickCounter % 100 == 0) prune();
            rebuildRanking();
        }
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!esp.get() || mc.player == null || mc.world == null || beams.isEmpty()) return;

        double thr = threshold.get();
        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);
        int maxDist = espDistance.get();
        Color base = baseColor.get();

        double time = System.nanoTime() / 1.0e9;
        int skyY = mc.world.getBottomY() + mc.world.getHeight();

        Color strand = new Color(255, 238, 210, 220);

        for (Beam b : beams) {
            if (Math.max(Math.abs(b.pos.x - pcx), Math.abs(b.pos.z - pcz)) > maxDist) continue;

            Color axis = colorByType.get() && b.group == 2 ? new Color(255, 90, 210, 255)
                : colorByType.get() && b.group == 1 ? new Color(90, 220, 120, 255)
                : new Color(base.r, base.g, base.b, 255);

            double cx = b.x;
            double cz = b.z;
            double my = switch (markerHeight.get()) {
                case Fixed -> markerY.get();
                case Activity -> b.y + 1;
                case EyeLevel -> mc.player.getEyeY();
            };
            double level = Math.min(1, b.score / (thr * 3));

            // Vertical beam
            double beamBottom = Math.min(b.y, my);
            double beamTop = beamToSky.get() ? skyY : my + helixHeight.get() + 16;
            double bw = beamWidth.get() / 2;
            if (bw > 0.06) {
                Fx.column(event.renderer, cx, cz, beamBottom, beamTop, bw, axis, fillOpacity.get(), fill.get(), time);
            } else {
                event.renderer.line(cx, beamBottom, cz, cx, beamTop, cz, axis);
            }
            if (risingRings.get()) Fx.risingRings(event.renderer, cx, cz, beamBottom, beamTop, Math.max(bw, 0.3) + 1.2, 16, axis, time);
            if (groundPulse.get()) Fx.groundPulse(event.renderer, cx, my, cz, axis, time, ringRadius.get() * 1.3);

            double spinPhase = spin.get() ? time * spinSpeed.get() * (1 + 0.6 * level) * Math.PI * 2 : 0;

            // Rings: concentric horizontal circles under the helix. Neighbouring rings counter-rotate.
            double radius = ringRadius.get();
            if (fill.get()) {
                // Translucent disc under the rings, so the circle reads as a filled area on the ground plane.
                Fill.polygon(event.renderer, cx, my, cz, radius, RING_SEGMENTS, 0, new Color(axis.r, axis.g, axis.b, fillOpacity.get() / 3));
            }
            for (int k = 0; k < ringCount.get(); k++) {
                double rr = radius * (1 - 0.28 * k);
                double dir = (k % 2 == 0) ? 1 : -1;
                drawRing(event, cx, my, cz, rr, spinPhase * dir, ringStyle.get() == RingStyle.Dashed, axis);
            }

            // Orbiting marker on the outer ring so the rotation is obvious even on a solid ring.
            if (spin.get()) {
                double ox = cx + radius * Math.cos(spinPhase);
                double oz = cz + radius * Math.sin(spinPhase);
                event.renderer.line(ox, my, oz, ox, my + 2.0, oz, strand);
            }

            // Standing-wave helix: two mirrored strands in each of two perpendicular planes. The planes rotate when
            // spin is on, which makes it read as a true spinning helix.
            int halfWaves = Math.min(10, 5 + (int) (b.score / thr));
            double amplitude = waveAmplitude.get() * (0.35 + 0.65 * level);
            double swing = animate.get() ? Math.cos(time * Math.PI * 2 * (0.4 + 1.2 * level)) : 1.0;
            double height = helixHeight.get();

            double theta = spinPhase * 0.5;
            double ux = Math.cos(theta), uz = Math.sin(theta); // first plane direction
            double vx = -uz, vz = ux;                           // perpendicular plane direction

            double prevOffset = 0;
            double prevY = my;

            for (int i = 1; i <= HELIX_SEGMENTS; i++) {
                double t = i / (double) HELIX_SEGMENTS;
                double yy = my + t * height;
                double offset = amplitude * Math.sin(halfWaves * Math.PI * t) * swing;

                event.renderer.line(cx + prevOffset * ux, prevY, cz + prevOffset * uz, cx + offset * ux, yy, cz + offset * uz, strand);
                event.renderer.line(cx - prevOffset * ux, prevY, cz - prevOffset * uz, cx - offset * ux, yy, cz - offset * uz, strand);
                event.renderer.line(cx + prevOffset * vx, prevY, cz + prevOffset * vz, cx + offset * vx, yy, cz + offset * vz, strand);
                event.renderer.line(cx - prevOffset * vx, prevY, cz - prevOffset * vz, cx - offset * vx, yy, cz - offset * vz, strand);

                // Rungs between the strands, like a ladder, so the helix reads as a solid spinning structure.
                if (i % 3 == 0) {
                    Color rung = new Color(axis.r, axis.g, axis.b, 150);
                    event.renderer.line(cx + offset * ux, yy, cz + offset * uz, cx - offset * ux, yy, cz - offset * uz, rung);
                    event.renderer.line(cx + offset * vx, yy, cz + offset * vz, cx - offset * vx, yy, cz - offset * vz, rung);
                }

                prevOffset = offset;
                prevY = yy;
            }

            ChunkReport rep = reports.get(b.pos);
            if (chunkBox.get() && rep != null && rep.yMin != Integer.MAX_VALUE) {
                int y1 = rep.yMin;
                int y2 = Math.max(rep.yMax + 1, y1 + 4);
                double x1 = b.pos.x * 16.0;
                double z1 = b.pos.z * 16.0;
                Color side = new Color(base.r, base.g, base.b, fill.get() ? Math.min(fillOpacity.get(), 60) : 0);
                event.renderer.box(x1, y1, z1, x1 + 16, y2, z1 + 16, side, axis, shapeMode.get(), 0);
            }

            if (tracers.get()) {
                event.renderer.line(
                    RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    cx, my, cz,
                    axis
                );
            }
        }
    }

    private void drawRing(Render3DEvent event, double cx, double y, double cz, double radius, double phase, boolean dashed, Color color) {
        double prevX = cx + radius * Math.cos(phase);
        double prevZ = cz + radius * Math.sin(phase);

        for (int i = 1; i <= RING_SEGMENTS; i++) {
            double a = phase + Math.PI * 2 * i / RING_SEGMENTS;
            double nx = cx + radius * Math.cos(a);
            double nz = cz + radius * Math.sin(a);

            // Dashed: 4 segments on, 4 off (8 dashes around the ring).
            if (!dashed || ((i - 1) / 4) % 2 == 0) event.renderer.line(prevX, y, prevZ, nx, y, nz, color);

            prevX = nx;
            prevZ = nz;
        }
    }

    // ------------------------------------------------------------------ scanning

    private void enqueue(ChunkPos pos) {
        if (queued.add(pos)) queue.add(pos);
    }

    private void enqueueAroundPlayer() {
        if (mc.world == null || mc.player == null) return;

        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);

        for (int dx = -INITIAL_SCAN_RADIUS; dx <= INITIAL_SCAN_RADIUS; dx++) {
            for (int dz = -INITIAL_SCAN_RADIUS; dz <= INITIAL_SCAN_RADIUS; dz++) {
                ChunkPos pos = new ChunkPos(pcx + dx, pcz + dz);
                if (mc.world.getChunk(pos.x, pos.z, ChunkStatus.FULL, false) != null) enqueue(pos);
            }
        }
    }

    private void rebuildLookup() {
        lookupDirty = false;
        lookup.clear();
        deepBlocks.clear();
        strongBlocks.clear();

        lookup.put(Blocks.KELP, Kind.KELP);

        switch (amethystMode.get()) {
            case Clusters -> lookup.put(Blocks.AMETHYST_CLUSTER, Kind.AMETHYST);
            case AllGrowths -> {
                lookup.put(Blocks.AMETHYST_CLUSTER, Kind.AMETHYST);
                lookup.put(Blocks.LARGE_AMETHYST_BUD, Kind.AMETHYST);
                lookup.put(Blocks.MEDIUM_AMETHYST_BUD, Kind.AMETHYST);
                lookup.put(Blocks.SMALL_AMETHYST_BUD, Kind.AMETHYST);
            }
            case Budding -> lookup.put(Blocks.BUDDING_AMETHYST, Kind.AMETHYST);
        }

        lookup.put(Blocks.COCOA, Kind.COCOA);

        lookup.put(Blocks.WHEAT, Kind.CROPS);
        lookup.put(Blocks.CARROTS, Kind.CROPS);
        lookup.put(Blocks.POTATOES, Kind.CROPS);
        lookup.put(Blocks.BEETROOTS, Kind.CROPS);

        lookup.put(Blocks.NETHER_WART, Kind.NETHER_WART);
        lookup.put(Blocks.SWEET_BERRY_BUSH, Kind.SWEET_BERRIES);
        lookup.put(Blocks.SUGAR_CANE, Kind.SUGAR_CANE);

        // Custom wins over the built-ins if the same block is listed.
        for (Block block : customBlocks.get()) lookup.put(block, Kind.CUSTOM);

        deepBlocks.addAll(deepslateBlocks.get());
        strongBlocks.addAll(baseBlocks.get());
    }

    private void scanChunk(ChunkPos pos) {
        if (mc.world == null) return;

        Chunk chunk = mc.world.getChunk(pos.x, pos.z, ChunkStatus.FULL, false);
        if (chunk == null) return;

        ChunkReport report = reports.computeIfAbsent(pos, ChunkReport::new);
        report.resetBlocks();
        report.loaded = true;

        int deepMax = deepslateMaxY.get();
        int baseX = pos.x * 16;
        int baseZ = pos.z * 16;

        ChunkSection[] sections = chunk.getSectionArray();
        for (int si = 0; si < sections.length; si++) {
            ChunkSection section = sections[si];
            if (section == null || section.isEmpty()) continue;

            int oy = mc.world.getBottomY() + si * 16;

            for (int y = 0; y < 16; y++) {
                int wy = oy + y;
                boolean deep = wy < deepMax;

                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (state.isAir()) continue;

                        Block block = state.getBlock();

                        if (block == Blocks.BUDDING_AMETHYST && isOvergrown(baseX + x, wy, baseZ + z)) {
                            report.add(Kind.OVERGROWN, 1, wy);
                        }

                        Kind kind = lookup.get(block);
                        if (kind != null && evaluate(kind, state, chunk, baseX + x, wy, baseZ + z)) {
                            report.add(kind, 1, wy);
                        }

                        if (deep) {
                            if (deepBlocks.contains(block)) report.add(Kind.DEEPSLATE, 1, wy);
                            if (strongBlocks.contains(block)) report.add(Kind.BASE_BLOCKS, 1, wy);
                        }
                    }
                }
            }
        }

        if (enabled.get(Kind.TUNNELS).get()) scanTunnels(chunk, report, deepMax);
    }

    /**
     * A budding amethyst block counts as overgrown when every exposed face already holds a full amethyst cluster (at
     * least two). Natural geodes generate with a mix of empty faces and small buds, so this means it has been growing for
     * a long time, which needs the chunk to have been loaded and ticking. Neighbours are read through the world because
     * they can sit in another chunk.
     */
    private boolean isOvergrown(int wx, int wy, int wz) {
        int grown = 0;

        for (Direction dir : Direction.values()) {
            mut.set(wx + dir.getOffsetX(), wy + dir.getOffsetY(), wz + dir.getOffsetZ());
            BlockState n = mc.world.getBlockState(mut);

            if (n.isOf(Blocks.AMETHYST_CLUSTER)) {
                grown++;
            } else if (n.isAir() || n.isOf(Blocks.WATER)
                || n.isOf(Blocks.SMALL_AMETHYST_BUD) || n.isOf(Blocks.MEDIUM_AMETHYST_BUD) || n.isOf(Blocks.LARGE_AMETHYST_BUD)) {
                return false; // an exposed face that hasn't finished growing
            }
        }

        return grown >= 2;
    }

    /**
     * Finds straight dug corridors: 1 wide, 2 high, solid floor, ceiling and both walls, running at least
     * {@code tunnel-min-length} blocks along X or Z. Works on an "open" grid (non-opaque blocks) so torches, rails and
     * water inside a tunnel don't break it. Only cells inside this chunk are examined.
     */
    private void scanTunnels(Chunk chunk, ChunkReport report, int deepMax) {
        ChunkSection[] sections = chunk.getSectionArray();
        int bottom = mc.world.getBottomY();
        int top = Math.min(deepMax + 2, bottom + sections.length * 16);
        int ny = top - bottom;
        if (ny < 5) return;

        if (openGrid.length < ny * 256) openGrid = new boolean[ny * 256];
        boolean[] open = openGrid;

        for (int y = 0; y < ny; y++) {
            ChunkSection section = sections[y >> 4];
            boolean empty = section == null || section.isEmpty();

            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    open[(y * 16 + z) * 16 + x] = empty || !section.getBlockState(x, y & 15, z).isOpaque();
                }
            }
        }

        int min = tunnelMinLength.get();

        for (int y = 1; y < ny - 2; y++) {
            // Corridors running along X
            for (int z = 1; z < 15; z++) {
                int run = 0;
                for (int x = 0; x < 16; x++) {
                    boolean ok = open[(y * 16 + z) * 16 + x]
                        && open[((y + 1) * 16 + z) * 16 + x]
                        && !open[(y * 16 + z - 1) * 16 + x]
                        && !open[(y * 16 + z + 1) * 16 + x]
                        && !open[((y + 1) * 16 + z - 1) * 16 + x]
                        && !open[((y + 1) * 16 + z + 1) * 16 + x]
                        && !open[((y - 1) * 16 + z) * 16 + x]
                        && !open[((y + 2) * 16 + z) * 16 + x];

                    if (ok) {
                        run++;
                    } else {
                        if (run >= min) report.add(Kind.TUNNELS, 1, bottom + y);
                        run = 0;
                    }
                }
                if (run >= min) report.add(Kind.TUNNELS, 1, bottom + y);
            }

            // Corridors running along Z
            for (int x = 1; x < 15; x++) {
                int run = 0;
                for (int z = 0; z < 16; z++) {
                    boolean ok = open[(y * 16 + z) * 16 + x]
                        && open[((y + 1) * 16 + z) * 16 + x]
                        && !open[(y * 16 + z) * 16 + x - 1]
                        && !open[(y * 16 + z) * 16 + x + 1]
                        && !open[((y + 1) * 16 + z) * 16 + x - 1]
                        && !open[((y + 1) * 16 + z) * 16 + x + 1]
                        && !open[((y - 1) * 16 + z) * 16 + x]
                        && !open[((y + 2) * 16 + z) * 16 + x];

                    if (ok) {
                        run++;
                    } else {
                        if (run >= min) report.add(Kind.TUNNELS, 1, bottom + y);
                        run = 0;
                    }
                }
                if (run >= min) report.add(Kind.TUNNELS, 1, bottom + y);
            }
        }
    }

    // ------------------------------------------------------------------ presets

    private void applyPreset(Preset p) {
        if (p == Preset.Custom) return;

        for (Kind kind : Kind.values()) enabled.get(kind).set(false);

        switch (p) {
            case UndergroundBases -> {
                on(Kind.TUNNELS, 4.0);
                on(Kind.BASE_BLOCKS, 1.5);
                on(Kind.DEEPSLATE, 0.5);
                dwell.set(true);
                threshold.set(10.0);
                deepslateMaxY.set(0);
                tunnelMinLength.set(10);
            }
            case FarmsAndGrowth -> {
                on(Kind.OVERGROWN, 2.0);
                on(Kind.KELP, 2.0);
                on(Kind.AMETHYST, 0.5);
                on(Kind.COCOA, 1.0);
                on(Kind.CROPS, 0.25);
                on(Kind.NETHER_WART, 0.5);
                on(Kind.SWEET_BERRIES, 0.5);
                on(Kind.SUGAR_CANE, 0.5);
                dwell.set(false);
                threshold.set(12.0);
                kelpMinHeight.set(12);
            }
            case Everything -> {
                on(Kind.OVERGROWN, 2.0);
                on(Kind.KELP, 2.0);
                on(Kind.AMETHYST, 0.5);
                on(Kind.COCOA, 1.0);
                on(Kind.CROPS, 0.25);
                on(Kind.NETHER_WART, 0.5);
                on(Kind.SWEET_BERRIES, 0.5);
                on(Kind.SUGAR_CANE, 0.5);
                on(Kind.TUNNELS, 4.0);
                on(Kind.BASE_BLOCKS, 1.5);
                on(Kind.DEEPSLATE, 0.5);
                dwell.set(true);
                threshold.set(15.0);
            }
            default -> { }
        }
    }

    private void on(Kind kind, double w) {
        enabled.get(kind).set(true);
        weight.get(kind).set(w);
    }

    /** Decides whether this single block counts for its detector. */
    private boolean evaluate(Kind kind, BlockState state, Chunk chunk, int wx, int wy, int wz) {
        return switch (kind) {
            case KELP -> {
                // Only look at the top segment (the KELP block); the stem below it is KELP_PLANT.
                if (kelpMaxAgeOnly.get() && age(state, Properties.AGE_25) < 25) yield false;

                int height = 1;
                mut.set(wx, wy - 1, wz);
                while (chunk.getBlockState(mut).isOf(Blocks.KELP_PLANT)) {
                    height++;
                    mut.move(Direction.DOWN);
                }

                yield height >= kelpMinHeight.get();
            }
            case AMETHYST, CUSTOM -> true;
            case COCOA -> age(state, Properties.AGE_2) == 2;
            case CROPS -> state.isOf(Blocks.BEETROOTS)
                ? age(state, Properties.AGE_3) == 3
                : age(state, Properties.AGE_7) == 7;
            case NETHER_WART, SWEET_BERRIES -> age(state, Properties.AGE_3) == 3;
            case SUGAR_CANE -> {
                // Count each column once, from its top block.
                mut.set(wx, wy + 1, wz);
                if (chunk.getBlockState(mut).isOf(Blocks.SUGAR_CANE)) yield false;

                int height = 1;
                mut.set(wx, wy - 1, wz);
                while (chunk.getBlockState(mut).isOf(Blocks.SUGAR_CANE)) {
                    height++;
                    mut.move(Direction.DOWN);
                }

                yield height >= caneMinHeight.get();
            }
            case DEEPSLATE, BASE_BLOCKS, TUNNELS, OVERGROWN -> false; // handled separately in scanChunk
        };
    }

    private static int age(BlockState state, IntProperty property) {
        return state.contains(property) ? state.get(property) : -1;
    }

    // ------------------------------------------------------------------ player time

    private void trackPlayers() {
        int maxY = deepslateMaxY.get();

        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player == mc.player) continue;
            if (player.getY() >= maxY) continue;
            if (ignoreFriends.get() && Friends.get().isFriend(player)) continue;

            ChunkPos pos = new ChunkPos(
                Math.floorDiv((int) Math.floor(player.getX()), 16),
                Math.floorDiv((int) Math.floor(player.getZ()), 16)
            );

            ChunkReport report = reports.computeIfAbsent(pos, ChunkReport::new);
            report.dwellSeconds += 0.05; // one client tick
            report.dwellY = (int) Math.floor(player.getY());
            report.dwellPlayers.add(player.getUuid());
            report.dwellNames.add(player.getName().getString());
        }
    }

    // ------------------------------------------------------------------ ranking / alerts

    /** Drops reports for chunks that are no longer loaded, unless they hold observed player time. */
    private void prune() {
        Iterator<ChunkReport> it = reports.values().iterator();
        while (it.hasNext()) {
            ChunkReport r = it.next();
            if (!r.loaded) continue;

            boolean stillLoaded = mc.world.getChunk(r.pos.x, r.pos.z, ChunkStatus.FULL, false) != null;
            if (stillLoaded) continue;

            if (r.dwellSeconds > 0) {
                r.loaded = false;
                r.resetBlocks();
            } else {
                it.remove();
            }
        }
    }

    private void rebuildRanking() {
        ranking.clear();
        hotCount = 0;
        peakNearby = 0;

        double thr = threshold.get();
        int cap = detectorCap.get();
        boolean useDwell = dwell.get();

        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);

        List<ChunkReport> newlyHot = new ArrayList<>();

        for (ChunkReport r : reports.values()) {
            double blocks = 0;
            for (Kind kind : Kind.values()) {
                if (!enabled.get(kind).get()) continue;
                blocks += weight.get(kind).get() * Math.min(r.counts[kind.ordinal()], cap);
            }

            double player = 0;
            if (useDwell && r.dwellSeconds > 0) {
                player = Math.min(r.dwellSeconds / 60.0 * dwellPointsPerMinute.get(), dwellCap.get());
            }

            r.blockScore = blocks;
            r.dwellScore = player;
            r.score = blocks + player;

            if (r.score <= 0) {
                r.alerted = false;
                continue;
            }

            ranking.add(r);

            if (Math.max(Math.abs(r.pos.x - pcx), Math.abs(r.pos.z - pcz)) <= 8) {
                peakNearby = Math.max(peakNearby, r.score);
            }

            if (r.score >= thr) {
                hotCount++;
                if (!r.alerted) {
                    r.alerted = true;
                    newlyHot.add(r);
                }
            } else {
                r.alerted = false;
            }
        }

        ranking.sort(Comparator.comparingDouble((ChunkReport r) -> r.score).reversed());
        updateBeams(thr);

        history[historyHead] = peakNearby;
        historyHead = (historyHead + 1) % HISTORY_SIZE;

        if (chatAlerts.get() && !newlyHot.isEmpty()) alert(newlyHot);
    }

    private void alert(List<ChunkReport> newlyHot) {
        newlyHot.sort(Comparator.comparingDouble((ChunkReport r) -> r.score).reversed());

        if (newlyHot.size() <= 3) {
            for (ChunkReport r : newlyHot) {
                ChatUtils.info("%s", String.format("Hot chunk at %d, %d  score %.1f  [%s]", r.centerX(), r.centerZ(), r.score, describe(r)));
            }
        } else {
            ChunkReport best = newlyHot.getFirst();
            ChatUtils.info("%s", String.format("%d new hot chunks. Strongest at %d, %d  score %.1f  [%s]",
                newlyHot.size(), best.centerX(), best.centerZ(), best.score, describe(best)));
        }
    }
}
