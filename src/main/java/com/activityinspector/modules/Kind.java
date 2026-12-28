package com.activityinspector.modules;

/** One detector. Each has its own on/off toggle and weight in the module settings. */
public enum Kind {
    KELP("kelp", "K", "Tall kelp columns"),
    AMETHYST("amethyst", "A", "Amethyst growth"),
    OVERGROWN("overgrown-geodes", "G", "Budding amethyst with every exposed face fully grown (a geode left loaded for a long time)"),
    COCOA("cocoa", "C", "Ripe cocoa pods"),
    CROPS("crops", "F", "Fully grown wheat/carrot/potato/beetroot"),
    NETHER_WART("nether-wart", "N", "Fully grown nether wart"),
    SWEET_BERRIES("sweet-berries", "B", "Ripe sweet berry bushes"),
    SUGAR_CANE("sugar-cane", "S", "Tall sugar cane columns"),
    DEEPSLATE("deepslate-artifacts", "D", "Common player blocks (torches, rails, chests) in the deepslate layer"),
    BASE_BLOCKS("base-blocks", "H", "Rarely-natural base blocks (obsidian, shulkers, hoppers, glass, redstone) in the deepslate layer"),
    TUNNELS("tunnels", "T", "Straight 1-wide, 2-high dug corridors in the deepslate layer"),
    CUSTOM("custom", "X", "Your own block list");

    public final String id;
    public final String tag;
    public final String description;

    Kind(String id, String tag, String description) {
        this.id = id;
        this.tag = tag;
        this.description = description;
    }
}
