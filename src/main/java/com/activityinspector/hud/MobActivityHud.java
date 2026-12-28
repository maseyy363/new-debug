package com.activityinspector.hud;

import com.activityinspector.ActivityInspectorAddon;
import com.activityinspector.modules.MobActivity;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.systems.hud.HudElementInfo;
import meteordevelopment.meteorclient.systems.hud.HudRenderer;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.Color;

import java.util.List;

/** List of active mob chunks with how long the oldest mob has stayed in each. */
public class MobActivityHud extends HudElement {
    public static final HudElementInfo<MobActivityHud> INFO = new HudElementInfo<>(
        ActivityInspectorAddon.HUD_GROUP,
        "mob-activity",
        "Chunks where mobs have stayed, and for how long.",
        MobActivityHud::new
    );

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> scale = sgGeneral.add(new DoubleSetting.Builder()
        .name("scale")
        .description("Size of the element.")
        .defaultValue(1.0)
        .min(0.5)
        .sliderRange(0.5, 3)
        .build()
    );

    private final Setting<Integer> rows = sgGeneral.add(new IntSetting.Builder()
        .name("rows")
        .description("Most chunks listed.")
        .defaultValue(6)
        .range(1, 20)
        .sliderRange(1, 12)
        .build()
    );

    public MobActivityHud() {
        super(INFO);
    }

    @Override
    public void render(HudRenderer renderer) {
        double s = scale.get();
        double pad = 4 * s;

        MobActivity module = Modules.get().get(MobActivity.class);
        boolean live = module != null && module.isActive();
        List<String> lines = live ? module.getTopLines(rows.get()) : List.of();

        if (!live && !isInEditor()) {
            setSize(0, 0);
            return;
        }

        String title = live ? "MOB ACTIVITY  " + module.getActiveCount() + " active, " + module.getTrackedMobs() + " mobs tracked" : "MOB ACTIVITY";
        if (lines.isEmpty()) lines = List.of(live ? "no active chunks yet" : "enable the mob-activity module");

        double lineH = renderer.textHeight(true, s);
        double w = renderer.textWidth(title, true, s);
        for (String l : lines) w = Math.max(w, renderer.textWidth(l, true, s));
        w += pad * 2;
        double h = pad * 2 + lineH * (lines.size() + 1) + pad * 0.5 * lines.size();

        setSize(w, h);

        renderer.quad(x, y, w, h, new Color(6, 14, 22, 215));
        renderer.quad(x, y, w, 2 * s, new Color(70, 220, 230, 255));
        renderer.text(title, x + pad, y + pad, new Color(70, 220, 230, 255), true, s);

        double ty = y + pad + lineH + pad * 0.5;
        for (String l : lines) {
            renderer.text(l, x + pad, ty, new Color(230, 235, 245, 255), true, s);
            ty += lineH + pad * 0.5;
        }
    }
}
