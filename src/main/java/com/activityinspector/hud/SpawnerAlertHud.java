package com.activityinspector.hud;

import com.activityinspector.ActivityInspectorAddon;
import com.activityinspector.modules.SpawnerDetect;
import com.activityinspector.modules.SpawnerNotifier;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.systems.hud.HudElementInfo;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.util.math.BlockPos;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Red notifier box that appears while the Activity Inspector module knows about any spawner. */
public class SpawnerAlertHud extends HudElement {
    public static final HudElementInfo<SpawnerAlertHud> INFO = new HudElementInfo<>(
        ActivityInspectorAddon.HUD_GROUP,
        "spawner-alert",
        "Red notifier shown while the Activity Inspector has found spawners.",
        SpawnerAlertHud::new
    );

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> scale = sgGeneral.add(new DoubleSetting.Builder()
        .name("scale")
        .description("Size of the element.")
        .defaultValue(1.4)
        .min(0.5)
        .sliderRange(0.5, 4)
        .build()
    );

    private final Setting<Double> flashSeconds = sgGeneral.add(new DoubleSetting.Builder()
        .name("flash-seconds")
        .description("How long the box flashes after a new spawner is found.")
        .defaultValue(6)
        .min(0)
        .sliderRange(0, 20)
        .build()
    );

    public SpawnerAlertHud() {
        super(INFO);
    }

    @Override
    public void render(HudRenderer renderer) {
        double s = scale.get();
        double pad = 4 * s;

        SpawnerDetect detect = Modules.get().get(SpawnerDetect.class);
        SpawnerNotifier notifier = Modules.get().get(SpawnerNotifier.class);
        boolean live = detect != null && detect.isActive() && notifier != null && notifier.isActive() && mc.player != null;
        List<BlockPos> spawners = live ? detect.getSpawners() : List.of();

        if (spawners.isEmpty() && !isInEditor()) {
            setSize(0, 0);
            return;
        }

        // Nearest spawner for the second line.
        String detail = "none found yet";
        if (!spawners.isEmpty()) {
            BlockPos nearest = spawners.get(0);
            double best = Double.MAX_VALUE;
            for (BlockPos bp : spawners) {
                double dx = bp.getX() + 0.5 - mc.player.getX();
                double dy = bp.getY() + 0.5 - mc.player.getY();
                double dz = bp.getZ() + 0.5 - mc.player.getZ();
                double d = dx * dx + dy * dy + dz * dz;
                if (d < best) {
                    best = d;
                    nearest = bp;
                }
            }
            detail = String.format("%d found   nearest %dm  (%d, %d, %d)", spawners.size(), (int) Math.sqrt(best), nearest.getX(), nearest.getY(), nearest.getZ());
        }

        String title = live ? notifier.getLabel() : "SPAWNER";
        double beamW = 8 * s;
        double titleW = renderer.textWidth(title, true, s * 1.5);
        double detailW = renderer.textWidth(detail, true, s * 0.9);
        double w = Math.max(titleW, detailW) + pad * 2 + beamW;
        double h = renderer.textHeight(true, s * 1.5) + renderer.textHeight(true, s * 0.9) + pad * 3;

        setSize(w, h);

        // Pulse for a few seconds after a new find.
        boolean fresh = live && detect.getLastFoundNanos() != 0
            && (System.nanoTime() - detect.getLastFoundNanos()) / 1.0e9 < flashSeconds.get();
        double pulse = fresh ? 0.5 + 0.5 * Math.sin(System.nanoTime() / 1.0e9 * Math.PI * 4) : 0;

        renderer.quad(x, y, w, h, new Color(40 + (int) (80 * pulse), 4, 8, 215));
        renderer.quad(x, y, w, 2 * s, new Color(255, 40, 50, 255));

        // Red beam strip on the left: fades in from the top.
        Color beamTop = new Color(255, 40, 50, 0);
        Color beamBottom = new Color(255, 40, 50, 255);
        renderer.quad(x + pad / 2, y + 2 * s, beamW - pad / 2, h - 2 * s, beamTop, beamTop, beamBottom, beamBottom);

        renderer.text(title, x + pad + beamW, y + pad, new Color(255, 70 + (int) (60 * pulse), 70 + (int) (60 * pulse), 255), true, s * 1.5);
        renderer.text(detail, x + pad + beamW, y + pad * 2 + renderer.textHeight(true, s * 1.5), new Color(235, 235, 245, 255), true, s * 0.9);
    }
}
