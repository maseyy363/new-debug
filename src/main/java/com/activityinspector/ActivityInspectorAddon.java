package com.activityinspector;

import com.activityinspector.hud.ActivityInspectorHud;
import com.activityinspector.hud.MobActivityHud;
import com.activityinspector.hud.SpawnerAlertHud;
import com.activityinspector.modules.ActivityInspector;
import com.activityinspector.modules.MobActivity;
import com.activityinspector.modules.SpawnerDetect;
import com.activityinspector.modules.SpawnerNotifier;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudGroup;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

public class ActivityInspectorAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("Activity Inspector");
    public static final HudGroup HUD_GROUP = new HudGroup("Activity Inspector");

    @Override
    public void onInitialize() {
        LOG.info("Initializing Activity Inspector");

        Modules.get().add(new ActivityInspector());
        Modules.get().add(new SpawnerDetect());
        Modules.get().add(new SpawnerNotifier());
        Modules.get().add(new MobActivity());
        Hud.get().register(ActivityInspectorHud.INFO);
        Hud.get().register(SpawnerAlertHud.INFO);
        Hud.get().register(MobActivityHud.INFO);
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    /** Must match the root package, otherwise Meteor's event bus can't reach this addon's @EventHandler methods. */
    @Override
    public String getPackage() {
        return "com.activityinspector";
    }
}
