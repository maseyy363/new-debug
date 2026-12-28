package com.activityinspector.modules;

import net.minecraft.util.math.ChunkPos;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Raw observations for one chunk. Scores are derived from these by the module so setting changes apply instantly. */
public final class ChunkReport {
    public final ChunkPos pos;

    /** Per-detector block counts from the last scan of this chunk. */
    public final int[] counts = new int[Kind.values().length];
    public int yMin = Integer.MAX_VALUE;
    public int yMax = Integer.MIN_VALUE;

    /** Seconds another player was observed in this chunk below the deepslate threshold. Survives chunk unload. */
    public double dwellSeconds;
    public int dwellY = Integer.MIN_VALUE;
    public final Set<UUID> dwellPlayers = new HashSet<>();
    public final Set<String> dwellNames = new java.util.LinkedHashSet<>();

    public boolean loaded;
    public boolean alerted;

    public double blockScore;
    public double dwellScore;
    public double score;

    public ChunkReport(ChunkPos pos) {
        this.pos = pos;
    }

    public void resetBlocks() {
        java.util.Arrays.fill(counts, 0);
        yMin = Integer.MAX_VALUE;
        yMax = Integer.MIN_VALUE;
    }

    public void add(Kind kind, int amount, int y) {
        counts[kind.ordinal()] += amount;
        if (y < yMin) yMin = y;
        if (y > yMax) yMax = y;
    }

    public int centerX() {
        return pos.x * 16 + 8;
    }

    public int centerZ() {
        return pos.z * 16 + 8;
    }
}
