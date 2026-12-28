package com.activityinspector.modules;

import meteordevelopment.meteorclient.renderer.Renderer3D;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.utils.render.color.Color;

/** Shared world effects: glowing gradient beams, rising rings, ground pulses and gradient cones. */
final class Fx {
    private Fx() {}

    static Color alpha(Color c, double a) {
        return new Color(c.r, c.g, c.b, (int) Math.max(0, Math.min(255, a)));
    }

    /**
     * A glowing beam. With fill on it is three nested translucent layers (halo, body, bright core) whose opacity fades
     * toward the top, plus bright edge lines. With fill off it is just an outline box.
     */
    static void column(Renderer3D r, double cx, double cz, double y1, double y2, double hw, Color c, int opacity, boolean fill, double time) {
        if (!fill) {
            r.box(cx - hw, y1, cz - hw, cx + hw, y2, cz + hw, alpha(c, 0), alpha(c, 255), ShapeMode.Lines, 0);
            return;
        }

        double breathe = 0.88 + 0.12 * Math.sin(time * 3.0);
        double base = opacity * breathe;

        layer(r, cx, cz, y1, y2, hw, c, base * 0.45, base * 0.12);          // halo
        layer(r, cx, cz, y1, y2, hw * 0.62, c, base * 0.8, base * 0.2);     // body
        layer(r, cx, cz, y1, y2, Math.max(0.04, hw * 0.22), new Color(
            Math.min(255, c.r + 90), Math.min(255, c.g + 90), Math.min(255, c.b + 90), 255), Math.min(255, base * 1.6), base * 0.35); // core

        // Bright edges.
        Color edge = alpha(c, 230);
        r.line(cx - hw, y1, cz - hw, cx - hw, y2, cz - hw, edge);
        r.line(cx + hw, y1, cz - hw, cx + hw, y2, cz - hw, edge);
        r.line(cx + hw, y1, cz + hw, cx + hw, y2, cz + hw, edge);
        r.line(cx - hw, y1, cz + hw, cx - hw, y2, cz + hw, edge);
    }

    private static void layer(Renderer3D r, double cx, double cz, double y1, double y2, double hw, Color c, double aBottom, double aTop) {
        Color bot = alpha(c, aBottom);
        Color top = alpha(c, aTop);
        double x1 = cx - hw, x2 = cx + hw, z1 = cz - hw, z2 = cz + hw;
        face(r, x1, z1, x2, z1, y1, y2, top, bot);
        face(r, x2, z1, x2, z2, y1, y2, top, bot);
        face(r, x2, z2, x1, z2, y1, y2, top, bot);
        face(r, x1, z2, x1, z1, y1, y2, top, bot);
    }

    private static void face(Renderer3D r, double xa, double za, double xb, double zb, double y1, double y2, Color top, Color bot) {
        r.quad(xa, y2, za, xb, y2, zb, xb, y1, zb, xa, y1, za, top, top, bot, bot);
    }

    /** Rings that travel up a beam, fading as they rise. */
    static void risingRings(Renderer3D r, double cx, double cz, double y1, double y2, double radius, int sides, Color c, double time) {
        double length = y2 - y1;
        if (length <= 1) return;

        double spacing = 10;                                  // blocks between rings
        int count = (int) Math.min(30, Math.max(2, length / spacing));
        double offset = (time * 14.0) % spacing;              // 14 blocks per second

        for (int i = 0; i < count; i++) {
            double y = y1 + offset + i * spacing;
            if (y > y2) break;
            double t = (y - y1) / length;
            polygon(r, cx, y, cz, radius, sides, 0, alpha(c, 230 * (1 - 0.8 * t)));
        }
    }

    /** Circles that expand from the base and fade, like a shockwave. */
    static void groundPulse(Renderer3D r, double cx, double y, double cz, Color c, double time, double maxRadius) {
        for (int i = 0; i < 3; i++) {
            double t = (time * 0.5 + i / 3.0) % 1.0;
            polygon(r, cx, y, cz, maxRadius * t, 40, 0, alpha(c, 255 * (1 - t)));
        }
    }

    /** Cone surface that is solid at the apex and fades toward the top. */
    static void gradientCone(Renderer3D r, double cx, double apexY, double cz, double topY, double radius, int segments, Color c, double aApex, double aTop) {
        Color a = alpha(c, aApex);
        Color t = alpha(c, aTop);
        double px = cx + radius;
        double pz = cz;

        for (int i = 1; i <= segments; i++) {
            double ang = Math.PI * 2 * i / segments;
            double nx = cx + radius * Math.cos(ang);
            double nz = cz + radius * Math.sin(ang);
            r.quad(cx, apexY, cz, px, topY, pz, nx, topY, nz, nx, topY, nz, a, t, t, t);
            px = nx;
            pz = nz;
        }
    }

    static void polygon(Renderer3D r, double cx, double y, double cz, double radius, int sides, double phase, Color c) {
        double px = cx + radius * Math.cos(phase);
        double pz = cz + radius * Math.sin(phase);

        for (int i = 1; i <= sides; i++) {
            double a = phase + Math.PI * 2 * i / sides;
            double nx = cx + radius * Math.cos(a);
            double nz = cz + radius * Math.sin(a);
            r.line(px, y, pz, nx, y, nz, c);
            px = nx;
            pz = nz;
        }
    }
}
