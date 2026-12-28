package com.activityinspector.modules;

import com.activityinspector.ActivityInspectorAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.util.math.BlockPos;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Alerts you to the spawners found by Spawner Detect: a red cone widening up from the nearest one, a spinning square
 * around it, a chat line with your label when a new one appears, and the red "spawner-alert" HUD box. Needs Spawner
 * Detect to be enabled.
 */
public class SpawnerNotifier extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgStyle = settings.createGroup("Style");

    private final Setting<String> label = sgGeneral.add(new StringSetting.Builder()
        .name("label")
        .description("Text shown on the HUD box and in chat.")
        .defaultValue("SPAWNER")
        .build()
    );

    private final Setting<Boolean> chat = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-alert")
        .description("Print your label and the coordinates in chat when a new spawner is found.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> cone = sgGeneral.add(new BoolSetting.Builder()
        .name("red-cone")
        .description("Draw a red cone widening upward from the nearest spawner.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> color = sgStyle.add(new ColorSetting.Builder()
        .name("color")
        .description("Cone and square color.")
        .defaultValue(new SettingColor(255, 40, 50, 255))
        .build()
    );

    private final Setting<Double> coneRadius = sgStyle.add(new DoubleSetting.Builder()
        .name("cone-radius")
        .description("Radius of the cone at the top, in blocks. Bigger = a wider, more obvious cone.")
        .defaultValue(10)
        .min(0.5)
        .sliderRange(1, 64)
        .visible(cone::get)
        .build()
    );

    private final Setting<Boolean> toSky = sgStyle.add(new BoolSetting.Builder()
        .name("cone-to-sky")
        .description("Run the cone from the spawner to the build limit.")
        .defaultValue(true)
        .visible(cone::get)
        .build()
    );

    private final Setting<Integer> coneLength = sgStyle.add(new IntSetting.Builder()
        .name("cone-length")
        .description("Cone height in blocks when cone-to-sky is off.")
        .defaultValue(128)
        .range(4, 512)
        .sliderRange(16, 320)
        .visible(() -> cone.get() && !toSky.get())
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
        .defaultValue(50)
        .range(0, 255)
        .sliderRange(10, 200)
        .visible(fill::get)
        .build()
    );

    private final Setting<Boolean> groundPulse = sgStyle.add(new BoolSetting.Builder()
        .name("ground-pulse")
        .description("Shockwave circles expanding from the base.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> square = sgStyle.add(new BoolSetting.Builder()
        .name("spinning-square")
        .description("A spinning square around the nearest spawner.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> squareRadius = sgStyle.add(new DoubleSetting.Builder()
        .name("square-radius")
        .description("Size of the spinning square in blocks.")
        .defaultValue(3.5)
        .min(0.5)
        .sliderRange(1, 24)
        .visible(square::get)
        .build()
    );

    private long lastSeenFound;

    public SpawnerNotifier() {
        super(ActivityInspectorAddon.CATEGORY, "spawner-notifier",
            "Red cone, label and HUD box for the spawners Spawner Detect finds. Enable Spawner Detect too.");
    }

    public String getLabel() {
        return label.get();
    }

    @Override
    public void onActivate() {
        SpawnerDetect detect = Modules.get().get(SpawnerDetect.class);
        // Don't re-announce spawners that were already known before this module was switched on.
        lastSeenFound = detect != null ? detect.getLastFoundNanos() : 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        SpawnerDetect detect = Modules.get().get(SpawnerDetect.class);
        if (detect == null || !detect.isActive() || mc.player == null) return;

        long found = detect.getLastFoundNanos();
        if (found == lastSeenFound) return;
        lastSeenFound = found;

        if (chat.get()) {
            BlockPos nearest = detect.nearest(mc.player.getX(), mc.player.getY(), mc.player.getZ());
            if (nearest != null) {
                ChatUtils.info("%s", String.format("%s  %d, %d, %d", label.get(), nearest.getX(), nearest.getY(), nearest.getZ()));
            }
        }
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        SpawnerDetect detect = Modules.get().get(SpawnerDetect.class);
        if (detect == null || !detect.isActive() || mc.player == null || mc.world == null) return;

        BlockPos bp = detect.nearest(mc.player.getX(), mc.player.getY(), mc.player.getZ());
        if (bp == null) return;

        Color line = new Color(color.get().r, color.get().g, color.get().b, 255);
        Color side = new Color(line.r, line.g, line.b, fill.get() ? Math.max(fillOpacity.get(), 40) : 0);
        ShapeMode mode = fill.get() ? ShapeMode.Both : ShapeMode.Lines;

        double x = bp.getX() + 0.5;
        double z = bp.getZ() + 0.5;
        double baseY = bp.getY() + 1;

        event.renderer.box(bp.getX(), bp.getY(), bp.getZ(), bp.getX() + 1, bp.getY() + 1, bp.getZ() + 1, side, line, mode, 0);

        if (cone.get()) {
            int skyY = mc.world.getBottomY() + mc.world.getHeight();
            double top = toSky.get() ? Math.max(skyY, baseY + 64) : baseY + coneLength.get();
            double height = top - baseY;
            double radius = coneRadius.get();
            final int spokes = 16;

            if (fill.get()) {
                Fx.gradientCone(event.renderer, x, baseY, z, top, radius, 32, line, fillOpacity.get() * 1.3, fillOpacity.get() * 0.12);
                Fx.column(event.renderer, x, z, baseY, top, 0.45, line, fillOpacity.get(), true, System.nanoTime() / 1.0e9);
            }

            // Spokes from the spawner (apex) out to a circle at the top, plus the axis.
            for (int i = 0; i < spokes; i++) {
                double a = Math.PI * 2 * i / spokes;
                event.renderer.line(x, baseY, z, x + radius * Math.cos(a), top, z + radius * Math.sin(a), line);
            }
            event.renderer.line(x, baseY, z, x, top, z, line);

            // Rings up the cone so its shape reads clearly.
            double now = System.nanoTime() / 1.0e9;
            for (int k = 0; k < 6; k++) {
                double t = (now * 18.0 / height + k / 6.0) % 1.0;   // rings travel up the cone, 18 blocks per second
                polygon(event, x, baseY + height * t, z, radius * t, 32, 0, Fx.alpha(line, 255 * (1 - 0.75 * t)));
            }
            if (groundPulse.get()) Fx.groundPulse(event.renderer, x, baseY - 0.9, z, line, now, Math.max(6, radius * 0.8));
        }

        if (square.get()) {
            double phase = System.nanoTime() / 1.0e9 * Math.PI * 2 * 0.5;
            if (fill.get()) {
                Color sqFill = new Color(line.r, line.g, line.b, fillOpacity.get());
                Fill.polygon(event.renderer, x, bp.getY() + 0.5, z, squareRadius.get(), 4, phase, sqFill);
            }
            polygon(event, x, bp.getY() + 0.5, z, squareRadius.get(), 4, phase, line);
            polygon(event, x, bp.getY() + 0.5, z, squareRadius.get() * 0.6, 4, -phase, line);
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
