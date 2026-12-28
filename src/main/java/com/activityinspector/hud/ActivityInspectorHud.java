package com.activityinspector.hud;

import com.activityinspector.ActivityInspectorAddon;
import com.activityinspector.modules.ActivityInspector;
import com.activityinspector.modules.ChunkReport;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.systems.hud.HudElementInfo;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Scope-style readout: night-sky panel with a horizon band, a thin orange crosshair (vertical axis full height,
 * horizontal axis shorter and off-centre), a slim standing-wave helix rising from the horizontal axis whose amplitude
 * follows the strongest chunk score near you, and spectrum bars along the bottom showing that score over the last
 * ~30 seconds. Below it, a ranked list of the hottest chunks.
 */
public class ActivityInspectorHud extends HudElement {
    public static final HudElementInfo<ActivityInspectorHud> INFO = new HudElementInfo<>(
        ActivityInspectorAddon.HUD_GROUP,
        "activity-inspector",
        "Scope-style readout of nearby chunk activity from the Activity Inspector module.",
        ActivityInspectorHud::new
    );

    private static final double BASE_WIDTH = 190;
    private static final double SCOPE_HEIGHT = 140;
    private static final double IDLE_AMPLITUDE = 0.06; // purely cosmetic "breathing" so the wave is visible with no signal
    private static final int WAVE_SEGMENTS = 72;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> scale = sgGeneral.add(new DoubleSetting.Builder()
        .name("scale")
        .description("Size of the element.")
        .defaultValue(1)
        .min(0.5)
        .sliderRange(0.5, 3)
        .build()
    );

    private final Setting<Boolean> showScope = sgGeneral.add(new BoolSetting.Builder()
        .name("show-scope")
        .description("Show the wave and spectrum panel.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> showList = sgGeneral.add(new BoolSetting.Builder()
        .name("show-list")
        .description("Show the ranked list of hottest chunks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> listSize = sgGeneral.add(new IntSetting.Builder()
        .name("list-size")
        .description("How many chunks to list.")
        .defaultValue(5)
        .range(1, 12)
        .sliderRange(1, 12)
        .visible(showList::get)
        .build()
    );

    private final Setting<Boolean> spin = sgGeneral.add(new BoolSetting.Builder()
        .name("spin")
        .description("Rotate the ring around the crosshair.")
        .defaultValue(true)
        .visible(showScope::get)
        .build()
    );

    private final Setting<SettingColor> accent = sgGeneral.add(new ColorSetting.Builder()
        .name("accent-color")
        .description("Color of the axes, bars and hot entries.")
        .defaultValue(new SettingColor(255, 160, 40, 255))
        .build()
    );

    public ActivityInspectorHud() {
        super(INFO);
    }

    @Override
    public void render(HudRenderer renderer) {
        double s = scale.get();
        double w = BASE_WIDTH * s;
        double pad = 4 * s;
        double lineH = renderer.textHeight(true, s) + 2 * s;

        ActivityInspector module = Modules.get().get(ActivityInspector.class);
        boolean live = module != null && module.isActive() && mc.player != null;

        double h = lineH + pad; // header
        if (showScope.get()) h += SCOPE_HEIGHT * s + pad;
        if (showList.get()) h += lineH * (listSize.get() + 1) + pad;

        setSize(w, h);

        Color orange = accent.get();
        Color white = new Color(235, 240, 255, 255);
        Color dim = new Color(150, 165, 195, 255);

        // Panel background
        renderer.quad(x, y, w, h, new Color(6, 12, 30, 200));

        // Header
        double cursor = y + pad / 2;
        renderer.text("ACTIVITY INSPECTOR", x + pad, cursor, orange, true, s);

        String status = live ? module.getHotCount() + " hot" : "off";
        renderer.text(status, x + w - pad - renderer.textWidth(status, true, s), cursor, live && module.getHotCount() > 0 ? orange : dim, true, s);
        cursor += lineH + pad / 2;

        if (showScope.get()) {
            drawScope(renderer, module, live, x + pad, cursor, w - 2 * pad, SCOPE_HEIGHT * s, s, orange);
            cursor += SCOPE_HEIGHT * s + pad;
        }

        if (showList.get()) {
            if (!live) {
                renderer.text("Enable the Activity Inspector module", x + pad, cursor, dim, true, s);
                return;
            }

            double thr = module.getThreshold();
            String summary = String.format("%d chunks scanned   queue %d", module.getLoadedReportCount(), module.getQueueSize());
            renderer.text(summary, x + pad, cursor, dim, true, s);
            cursor += lineH;

            List<ChunkReport> ranking = module.getRanking();
            int shown = Math.min(listSize.get(), ranking.size());

            for (int i = 0; i < shown; i++) {
                ChunkReport r = ranking.get(i);
                boolean hot = r.score >= thr;

                double dist = Math.hypot(r.centerX() - mc.player.getX(), r.centerZ() - mc.player.getZ());
                String line = String.format("%d, %d  %dm  %.1f  %s", r.centerX(), r.centerZ(), (int) dist, r.score, module.describe(r));

                renderer.text(line, x + pad, cursor, hot ? orange : white, true, s);
                cursor += lineH;
            }

            if (shown == 0) renderer.text("nothing above zero yet", x + pad, cursor, dim, true, s);
        }
    }

    private void drawScope(HudRenderer r, ActivityInspector module, boolean live, double px, double py, double pw, double ph, double s, Color orange) {
        double cx = px + pw * 0.38;     // crosshair sits left of centre, like the reference
        double axisY = py + ph * 0.64;  // horizon / horizontal axis

        // Sky: near-black navy at the top, royal blue toward the horizon.
        Color skyTop = new Color(3, 8, 32, 255);
        Color skyLow = new Color(24, 62, 140, 255);
        r.quad(px, py, pw, axisY - py, skyTop, skyTop, skyLow, skyLow);

        // A few soft horizontal cloud bands (two stacked fades each, purely decorative).
        double drift = (System.nanoTime() / 1.0e9) * 2.0 * s;
        double[][] bands = {{0.10, 0.07, 22}, {0.28, 0.09, 26}, {0.45, 0.06, 18}};
        for (double[] b : bands) {
            double by = py + (axisY - py) * b[0];
            double bh = (axisY - py) * b[1];
            double bx = px + ((drift * (1 + b[0]) + b[0] * pw * 3) % (pw * 1.2)) - pw * 0.2;
            double bw = pw * 0.55;
            double x0 = Math.max(px, bx);
            double x1 = Math.min(px + pw, bx + bw);
            if (x1 <= x0) continue;
            Color clear = new Color(170, 200, 255, 0);
            Color haze = new Color(170, 200, 255, (int) b[2]);
            r.quad(x0, by, x1 - x0, bh, clear, clear, haze, haze);
            r.quad(x0, by + bh, x1 - x0, bh, haze, haze, clear, clear);
        }

        // Sea / ground below the horizon: dark, fading to black at the bottom.
        Color seaTop = new Color(10, 30, 80, 255);
        Color seaBottom = new Color(3, 9, 28, 255);
        r.quad(px, axisY, pw, py + ph - axisY, seaTop, seaTop, seaBottom, seaBottom);

        // Dark horizon band with a faint lighter rim, like the curved shoreline in the reference.
        double bandY = axisY + (py + ph - axisY) * 0.30;
        r.quad(px, bandY, pw, 3 * s, new Color(2, 6, 20, 230));
        r.line(px, bandY - 1, px + pw, bandY - 1, new Color(60, 100, 170, 120));

        double threshold = live ? module.getThreshold() : 1;
        double peak = live ? module.getPeakNearby() : 0;
        double level = Math.min(1, peak / (threshold * 2)); // 0..1, saturates at twice the threshold
        int hot = live ? module.getHotCount() : 0;

        // Spectrum bars along the bottom: peak score near you, sampled every half second, newest on the right.
        if (live) {
            double[] hist = module.getHistory();
            int head = module.getHistoryHead();
            double barTop = bandY + 5 * s;
            double barAreaH = py + ph - barTop - 1;
            double bw = pw / hist.length;

            for (int i = 0; i < hist.length; i++) {
                double v = hist[(head + i) % hist.length];
                if (v <= 0) continue;

                double frac = Math.min(1, v / (threshold * 2));
                double bh = Math.max(1, frac * barAreaH);
                Color c = new Color(80, 170, 170, (int) (80 + 110 * frac));
                r.quad(px + i * bw + 0.5, py + ph - 1 - bh, Math.max(1, bw - 1), bh, c);
            }
        }

        // Axes: thin orange lines. Vertical runs the full height, horizontal is shorter and off-centre.
        Color axis = new Color(orange.r, orange.g, orange.b, 255);
        r.line(px + pw * 0.04, axisY, px + pw * 0.75, axisY, axis);
        r.line(cx, py, cx, py + ph, axis);

        // Standing-wave helix rising from the horizontal axis: two strands mirrored about the vertical axis that cross
        // at each node. More hot chunks = more nodes. Amplitude and speed follow the strongest nearby score.
        int halfWaves = Math.min(10, 6 + hot);
        double amplitude = pw * (0.035 + 0.075 * level);
        double seconds = System.nanoTime() / 1.0e9;
        double swing = Math.cos(seconds * Math.PI * 2 * (0.4 + 1.2 * level));

        double waveTop = py + ph * 0.10;
        Color strand = new Color(255, 238, 210, 210);
        double prevOffset = 0;
        double prevY = axisY;

        for (int i = 1; i <= WAVE_SEGMENTS; i++) {
            double t = i / (double) WAVE_SEGMENTS;
            double yy = axisY - t * (axisY - waveTop);
            double offset = amplitude * Math.sin(halfWaves * Math.PI * t) * swing;

            r.line(cx + prevOffset, prevY, cx + offset, yy, strand);
            r.line(cx - prevOffset, prevY, cx - offset, yy, strand);

            prevOffset = offset;
            prevY = yy;
        }

        // Spinning rings around the crosshair centre: dashed, counter-rotating, speed follows the nearby peak score.
        double ringSpin = spin.get() ? seconds * Math.PI * 2 * (0.25 + 0.75 * level) : 0;
        for (int k = 0; k < 2; k++) {
            double rr = pw * 0.11 * (1 - 0.35 * k);
            double dir = (k == 0) ? 1 : -1;
            Color ringColor = new Color(orange.r, orange.g, orange.b, k == 0 ? 230 : 150);
            double ph0 = ringSpin * dir;
            double pxp = cx + rr * Math.cos(ph0);
            double pyp = axisY + rr * Math.sin(ph0);
            for (int i = 1; i <= 48; i++) {
                double a = ph0 + Math.PI * 2 * i / 48;
                double nx = cx + rr * Math.cos(a);
                double ny = axisY + rr * Math.sin(a);
                if (((i - 1) / 4) % 2 == 0) r.line(pxp, pyp, nx, ny, ringColor);
                pxp = nx;
                pyp = ny;
            }
        }
        if (spin.get()) {
            double dx = cx + pw * 0.11 * Math.cos(ringSpin);
            double dy = axisY + pw * 0.11 * Math.sin(ringSpin);
            r.quad(dx - 1.5 * s, dy - 1.5 * s, 3 * s, 3 * s, new Color(255, 238, 210, 255));
        }

        // Readout in the corner
        if (live) {
            String readout = String.format("peak %.1f / %.0f", peak, threshold);
            r.text(readout, px + pw - 3 * s - r.textWidth(readout, true, s * 0.9), py + 3 * s, new Color(200, 215, 245, 255), true, s * 0.9);
        }
    }
}
