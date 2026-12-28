package com.activityinspector.modules;

import com.activityinspector.ActivityInspectorAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.*;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Finds spawner blocks in the chunk data the server has sent this client and marks them with a purple column and
 * spinning hexagons. Passive: it reads loaded chunks only and sends nothing. If the server hides or fakes spawner
 * blocks, none are found.
 */
public class SpawnerDetect extends Module {
        private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTargets = settings.createGroup("Targets");
    private final SettingGroup sgBases = settings.createGroup("Bases");
    private final SettingGroup sgStyle = settings.createGroup("Style");
    private final SettingGroup sgScan = settings.createGroup("Scanning");

    private final Setting<Boolean> findSpawners = sgTargets.add(new BoolSetting.Builder()
        .name("find-spawners")
        .description("Beam on every spawner block in loaded chunks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> findBases = sgTargets.add(new BoolSetting.Builder()
        .name("find-bases")
        .description("Beam on suspicious chunks: ones holding several blocks players build with (hoppers, shulkers, pistons, storage, ...). Works at any height, not only under deepslate.")
        .defaultValue(true)
        .build()
    );

    private final Setting<List<Block>> baseBlocks = sgBases.add(new BlockListSetting.Builder()
        .name("base-blocks")
        .description("Blocks that count toward a base. Natural structures (villages, mineshafts) contain a few of some of these, which is why a chunk needs several.")
        .defaultValue(
            Blocks.ENDER_CHEST, Blocks.BEACON, Blocks.HOPPER, Blocks.DISPENSER, Blocks.DROPPER, Blocks.OBSERVER,
            Blocks.PISTON, Blocks.STICKY_PISTON, Blocks.REPEATER, Blocks.COMPARATOR, Blocks.REDSTONE_WIRE,
            Blocks.REDSTONE_BLOCK, Blocks.IRON_BLOCK, Blocks.GOLD_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.EMERALD_BLOCK,
            Blocks.NETHERITE_BLOCK, Blocks.ENCHANTING_TABLE, Blocks.ANVIL, Blocks.BREWING_STAND, Blocks.BLAST_FURNACE,
            Blocks.FURNACE, Blocks.BARREL, Blocks.CHEST, Blocks.CRAFTING_TABLE, Blocks.SEA_LANTERN, Blocks.GLOWSTONE,
            Blocks.SHULKER_BOX, Blocks.WHITE_SHULKER_BOX, Blocks.ORANGE_SHULKER_BOX, Blocks.MAGENTA_SHULKER_BOX,
            Blocks.LIGHT_BLUE_SHULKER_BOX, Blocks.YELLOW_SHULKER_BOX, Blocks.LIME_SHULKER_BOX, Blocks.PINK_SHULKER_BOX,
            Blocks.GRAY_SHULKER_BOX, Blocks.LIGHT_GRAY_SHULKER_BOX, Blocks.CYAN_SHULKER_BOX, Blocks.PURPLE_SHULKER_BOX,
            Blocks.BLUE_SHULKER_BOX, Blocks.BROWN_SHULKER_BOX, Blocks.GREEN_SHULKER_BOX, Blocks.RED_SHULKER_BOX,
            Blocks.BLACK_SHULKER_BOX
        )
        .build()
    );

    private final Setting<Integer> baseMinBlocks = sgBases.add(new IntSetting.Builder()
        .name("min-blocks")
        .description("How many of those blocks a chunk needs before it gets a base beam. Lower = more sensitive, more false positives.")
        .defaultValue(6)
        .range(1, 200)
        .sliderRange(2, 40)
        .build()
    );

    private final Setting<Integer> baseMinY = sgBases.add(new IntSetting.Builder()
        .name("min-y")
        .description("Ignore base blocks below this height. -64 covers everything, deepslate included.")
        .defaultValue(-64)
        .range(-2048, 2048)
        .sliderRange(-64, 320)
        .build()
    );

    private final Setting<Integer> baseMaxY = sgBases.add(new IntSetting.Builder()
        .name("max-y")
        .description("Ignore base blocks above this height. 320 covers everything, so bases above deepslate and on the surface count.")
        .defaultValue(320)
        .range(-2048, 2048)
        .sliderRange(-64, 320)
        .build()
    );

    private final Setting<Boolean> baseChat = sgBases.add(new BoolSetting.Builder()
        .name("base-chat-alerts")
        .description("Print coordinates in chat when a new suspicious chunk is found.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> beams = sgGeneral.add(new BoolSetting.Builder()
        .name("beams")
        .description("Draw a beam up from each spawner.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> scanRadius = sgGeneral.add(new IntSetting.Builder()
        .name("scan-radius")
        .description("Only look for spawners within this many chunks of you (6 = a 13x13 chunk area). Beams outside it are hidden.")
        .defaultValue(6)
        .range(1, 32)
        .sliderRange(1, 16)
        .build()
    );

    private final Setting<Boolean> chat = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-alerts")
        .description("Print coordinates in chat when a new spawner is found.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> color = sgStyle.add(new ColorSetting.Builder()
        .name("color")
        .description("Beam, ring and outline color.")
        .defaultValue(new SettingColor(165, 60, 255, 255))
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
        .name("beam-thickness")
        .description("Thickness of the beam in blocks. 1 = one block wide. Go bigger to see it from far away.")
        .defaultValue(1.5)
        .min(0.1)
        .sliderRange(0.2, 30)
        .build()
    );

    private final Setting<SettingColor> baseColor = sgStyle.add(new ColorSetting.Builder()
        .name("base-color")
        .description("Beam color for suspicious chunks (bases).")
        .defaultValue(new SettingColor(255, 150, 40, 255))
        .build()
    );

    private final Setting<Double> baseThickness = sgStyle.add(new DoubleSetting.Builder()
        .name("base-beam-thickness")
        .description("Thickness of base beams in blocks.")
        .defaultValue(2.0)
        .min(0.1)
        .sliderRange(0.2, 30)
        .build()
    );

    private final Setting<Boolean> toSky = sgStyle.add(new BoolSetting.Builder()
        .name("beam-to-sky")
        .description("Run the beam from the spawner to the build limit.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> beamLength = sgStyle.add(new IntSetting.Builder()
        .name("beam-length")
        .description("Beam height in blocks when beam-to-sky is off.")
        .defaultValue(128)
        .range(4, 512)
        .sliderRange(16, 320)
        .visible(() -> !toSky.get())
        .build()
    );

    private final Setting<Boolean> rings = sgStyle.add(new BoolSetting.Builder()
        .name("hexagons")
        .description("Optional: two spinning hexagon outlines around the spawner.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> ringRadius = sgStyle.add(new DoubleSetting.Builder()
        .name("hexagon-radius")
        .description("Radius of the hexagons in blocks.")
        .defaultValue(4)
        .min(0.5)
        .sliderRange(1, 24)
        .visible(rings::get)
        .build()
    );

    private final Setting<Double> spinSpeed = sgStyle.add(new DoubleSetting.Builder()
        .name("spin-speed")
        .description("Rotations per second.")
        .defaultValue(0.4)
        .min(0)
        .sliderRange(0, 2)
        .visible(rings::get)
        .build()
    );

    private final Setting<Integer> chunksPerTick = sgScan.add(new IntSetting.Builder()
        .name("chunks-per-tick")
        .description("Minimum chunks scanned per tick.")
        .defaultValue(2)
        .range(1, 16)
        .sliderRange(1, 8)
        .build()
    );

    private final Setting<Integer> budgetMs = sgScan.add(new IntSetting.Builder()
        .name("scan-budget-ms")
        .description("Extra time per tick (ms) to clear a backlog of new chunks, e.g. while flying fast.")
        .defaultValue(3)
        .range(0, 20)
        .sliderRange(0, 12)
        .build()
    );

    private final Setting<Integer> rescanSeconds = sgScan.add(new IntSetting.Builder()
        .name("rescan-interval")
        .description("Seconds between rescans, so broken spawners are removed from the list.")
        .defaultValue(30)
        .min(5)
        .sliderRange(10, 120)
        .build()
    );

    private final List<BlockPos> spawners = new ArrayList<>();
    private final Set<BlockPos> spawnerSet = new HashSet<>();
    private final Set<ChunkPos> scanned = new HashSet<>();
    private final ArrayDeque<ChunkPos> queue = new ArrayDeque<>();
    private final Set<ChunkPos> queued = new HashSet<>();
    private static final class BaseHit {
        final ChunkPos pos;
        final double x, y, z;
        final int count;

        BaseHit(ChunkPos pos, double x, double y, double z, int count) {
            this.pos = pos;
            this.x = x;
            this.y = y;
            this.z = z;
            this.count = count;
        }
    }

    private final Map<ChunkPos, BaseHit> bases = new HashMap<>();
    private final Set<Block> baseSet = new HashSet<>();
    private long lastFoundNanos;
    private int tickCounter;

    public SpawnerDetect() {
        super(ActivityInspectorAddon.CATEGORY, "spawner-detect",
            "Beams on spawners (purple) and suspicious chunks that look like bases (orange), found in the chunk data the server sent you. Passive: sends no packets.");
    }

    /** Spawners found so far. Do not modify. */
    public List<BlockPos> getSpawners() {
        return spawners;
    }

    /** {@link System#nanoTime()} of the most recent new spawner, or 0 if none yet. */
    public long getLastFoundNanos() {
        return lastFoundNanos;
    }

    public BlockPos nearest(double x, double y, double z) {
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;

        for (BlockPos bp : spawners) {
            double dx = bp.getX() + 0.5 - x;
            double dy = bp.getY() + 0.5 - y;
            double dz = bp.getZ() + 0.5 - z;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = bp;
            }
        }

        return best;
    }

    @Override
    public void onActivate() {
        clearAll();
        if (mc.world == null || mc.player == null) return;

        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);

        int r = scanRadius.get();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                ChunkPos pos = new ChunkPos(pcx + dx, pcz + dz);
                if (mc.world.getChunk(pos.x, pos.z, ChunkStatus.FULL, false) != null) enqueue(pos);
            }
        }
    }

    @Override
    public void onDeactivate() {
        clearAll();
    }

    private void clearAll() {
        spawners.clear();
        spawnerSet.clear();
        bases.clear();
        scanned.clear();
        queue.clear();
        queued.clear();
        lastFoundNanos = 0;
        tickCounter = 0;
    }

    private boolean inRange(ChunkPos pos) {
        if (mc.player == null) return false;
        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);
        return Math.max(Math.abs(pos.x - pcx), Math.abs(pos.z - pcz)) <= scanRadius.get();
    }

    private void enqueue(ChunkPos pos) {
        if (inRange(pos) && queued.add(pos)) queue.add(pos);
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

        if (tickCounter % (rescanSeconds.get() * 20) == 0) {
            for (ChunkPos pos : scanned) enqueue(pos);
        }

        if (tickCounter % 20 == 0) {
            int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
            int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);
            int r = scanRadius.get();
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    ChunkPos cp = new ChunkPos(pcx + dx, pcz + dz);
                    if (!scanned.contains(cp) && mc.world.getChunk(cp.x, cp.z, ChunkStatus.FULL, false) != null) enqueue(cp);
                }
            }
        }

        if (tickCounter % 100 == 0) {
            scanned.removeIf(pos -> {
                if (mc.world.getChunk(pos.x, pos.z, ChunkStatus.FULL, false) != null) return false;
                bases.remove(pos);
                return true;
            });
        }

        baseSet.clear();
        baseSet.addAll(baseBlocks.get());

        long deadline = System.nanoTime() + budgetMs.get() * 1_000_000L;
        int done = 0;
        while (!queue.isEmpty()) {
            if (done >= chunksPerTick.get() && System.nanoTime() >= deadline) break;

            ChunkPos pos = queue.poll();
            queued.remove(pos);
            scanChunk(pos);
            done++;
        }
    }

    private void scanChunk(ChunkPos pos) {
        Chunk chunk = mc.world.getChunk(pos.x, pos.z, ChunkStatus.FULL, false);
        if (chunk == null) return;

        scanned.add(pos);

        List<BlockPos> found = new ArrayList<>();
        boolean wantSpawners = findSpawners.get();
        boolean wantBases = findBases.get();
        int minY = baseMinY.get();
        int maxY = baseMaxY.get();
        int baseCount = 0;
        double sx = 0, sy = 0, sz = 0;
        ChunkSection[] sections = chunk.getSectionArray();
        int bottom = mc.world.getBottomY();

        for (int si = 0; si < sections.length; si++) {
            ChunkSection section = sections[si];
            if (section == null || section.isEmpty()) continue;

            int oy = bottom + si * 16;

            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (state.isAir()) continue;

                        if (wantSpawners && state.isOf(Blocks.SPAWNER)) {
                            found.add(new BlockPos(pos.x * 16 + x, oy + y, pos.z * 16 + z));
                        } else if (wantBases && oy + y >= minY && oy + y <= maxY && baseSet.contains(state.getBlock())) {
                            baseCount++;
                            sx += pos.x * 16 + x + 0.5;
                            sy += oy + y;
                            sz += pos.z * 16 + z + 0.5;
                        }
                    }
                }
            }
        }

        // Suspicious chunk: enough player-built blocks in one chunk.
        if (wantBases && baseCount >= baseMinBlocks.get()) {
            BaseHit hit = new BaseHit(pos, sx / baseCount, sy / baseCount, sz / baseCount, baseCount);
            boolean fresh = bases.put(pos, hit) == null;
            if (fresh) {
                lastFoundNanos = System.nanoTime();
                if (baseChat.get()) {
                    ChatUtils.info("%s", String.format("Suspicious chunk (%d base blocks) at %d, %d, %d", baseCount, (int) hit.x, (int) hit.y, (int) hit.z));
                }
            }
        } else {
            bases.remove(pos);
        }

        // Drop spawners in this chunk that are gone now (broken), then add new ones.
        Set<BlockPos> foundSet = new HashSet<>(found);
        spawners.removeIf(bp -> {
            if ((bp.getX() >> 4) != pos.x || (bp.getZ() >> 4) != pos.z) return false;
            if (foundSet.contains(bp)) return false;
            spawnerSet.remove(bp);
            return true;
        });

        for (BlockPos bp : found) {
            if (!spawnerSet.add(bp)) continue;

            spawners.add(bp);
            lastFoundNanos = System.nanoTime();

            if (chat.get()) {
                ChatUtils.info("%s", String.format("Spawner found at %d, %d, %d", bp.getX(), bp.getY(), bp.getZ()));
            }
        }
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!beams.get() || (spawners.isEmpty() && bases.isEmpty()) || mc.player == null || mc.world == null) return;

        int pcx = Math.floorDiv((int) Math.floor(mc.player.getX()), 16);
        int pcz = Math.floorDiv((int) Math.floor(mc.player.getZ()), 16);
        int maxDist = scanRadius.get();
        int skyY = mc.world.getBottomY() + mc.world.getHeight();

        // When Spawner Notifier is on it draws the nearest spawner as a red cone, so skip that one here.
        SpawnerNotifier notifier = Modules.get().get(SpawnerNotifier.class);
        BlockPos skip = (notifier != null && notifier.isActive()) ? nearest(mc.player.getX(), mc.player.getY(), mc.player.getZ()) : null;

        Color line = new Color(color.get().r, color.get().g, color.get().b, 255);
        Color side = new Color(line.r, line.g, line.b, fill.get() ? fillOpacity.get() : 0);
        ShapeMode mode = fill.get() ? ShapeMode.Both : ShapeMode.Lines;
        double w = beamWidth.get() / 2;
        double phase = System.nanoTime() / 1.0e9 * Math.PI * 2 * spinSpeed.get();

        if (findBases.get()) {
            Color bline = new Color(baseColor.get().r, baseColor.get().g, baseColor.get().b, 255);
            double bw = baseThickness.get() / 2;
            double btime = System.nanoTime() / 1.0e9;

            for (BaseHit hit : bases.values()) {
                if (Math.max(Math.abs(hit.pos.x - pcx), Math.abs(hit.pos.z - pcz)) > maxDist) continue;

                double btop = toSky.get() ? Math.max(skyY, hit.y + 64) : hit.y + 1 + beamLength.get();
                Fx.column(event.renderer, hit.x, hit.z, hit.y, btop, bw, bline, fillOpacity.get(), fill.get(), btime);
                if (risingRings.get()) Fx.risingRings(event.renderer, hit.x, hit.z, hit.y, btop, bw + 1.2, 4, bline, btime);
                if (groundPulse.get()) Fx.groundPulse(event.renderer, hit.x, hit.y + 0.1, hit.z, bline, btime, Math.max(8, bw * 4));
            }
        }

        if (!findSpawners.get()) return;

        for (BlockPos bp : spawners) {
            if (Math.max(Math.abs((bp.getX() >> 4) - pcx), Math.abs((bp.getZ() >> 4) - pcz)) > maxDist) continue;

            if (bp.equals(skip)) continue;

            double x = bp.getX() + 0.5;
            double z = bp.getZ() + 0.5;
            double top = toSky.get() ? Math.max(skyY, bp.getY() + 64) : bp.getY() + 1 + beamLength.get();

            // Solid translucent column, so the beam is visible and has real width.
            double time = System.nanoTime() / 1.0e9;
            Fx.column(event.renderer, x, z, bp.getY() + 1, top, w, line, fillOpacity.get(), fill.get(), time);
            if (risingRings.get()) Fx.risingRings(event.renderer, x, z, bp.getY() + 1, top, w + 1.2, 6, line, time);
            if (groundPulse.get()) Fx.groundPulse(event.renderer, x, bp.getY() + 0.1, z, line, time, Math.max(6, w * 4));
            event.renderer.box(bp.getX(), bp.getY(), bp.getZ(), bp.getX() + 1, bp.getY() + 1, bp.getZ() + 1, side, line, mode, 0);

            if (rings.get()) {
                if (fill.get()) {
                    Color hexFill = new Color(line.r, line.g, line.b, fillOpacity.get() / 2);
                    Fill.polygon(event.renderer, x, bp.getY() + 0.5, z, ringRadius.get(), 6, phase, hexFill);
                    Fill.polygon(event.renderer, x, bp.getY() + 6.5, z, ringRadius.get() * 0.7, 6, -phase, hexFill);
                }
                polygon(event, x, bp.getY() + 0.5, z, ringRadius.get(), 6, phase, line);
                polygon(event, x, bp.getY() + 6.5, z, ringRadius.get() * 0.7, 6, -phase, line);
            }
        }
    }

    private static void polygon(Render3DEvent event, double cx, double y, double cz, double radius, int sides, double phase, Color color) {
        double prevX = cx + radius * Math.cos(phase);
        double prevZ = cz + radius * Math.sin(phase);

        for (int i = 1; i <= sides; i++) {
            double a = phase + Math.PI * 2 * i / sides;
            double nx = cx + radius * Math.cos(a);
            double nz = cz + radius * Math.sin(a);
            event.renderer.line(prevX, y, prevZ, nx, y, nz, color);
            prevX = nx;
            prevZ = nz;
        }
    }
}
