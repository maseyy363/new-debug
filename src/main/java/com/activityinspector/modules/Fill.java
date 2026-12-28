package com.activityinspector.modules;

import meteordevelopment.meteorclient.renderer.Renderer3D;
import meteordevelopment.meteorclient.utils.render.color.Color;

/** Translucent fills for the flat shapes (discs and cone surfaces) that Meteor's box renderer cannot draw. */
final class Fill {
    private Fill() {}

    /** Filled regular polygon (a disc when sides is large) lying flat at height y. */
    static void polygon(Renderer3D r, double cx, double y, double cz, double radius, int sides, double phase, Color color) {
        double px = cx + radius * Math.cos(phase);
        double pz = cz + radius * Math.sin(phase);

        for (int i = 1; i <= sides; i++) {
            double a = phase + Math.PI * 2 * i / sides;
            double nx = cx + radius * Math.cos(a);
            double nz = cz + radius * Math.sin(a);
            // Triangle (center, prev, next) as a quad with a repeated corner.
            r.quad(cx, y, cz, px, y, pz, nx, y, nz, nx, y, nz, color);
            px = nx;
            pz = nz;
        }
    }

    /** Filled cone surface: triangles from the apex to a circle at the top. */
    static void cone(Renderer3D r, double cx, double apexY, double cz, double topY, double radius, int segments, Color color) {
        double px = cx + radius;
        double pz = cz;

        for (int i = 1; i <= segments; i++) {
            double a = Math.PI * 2 * i / segments;
            double nx = cx + radius * Math.cos(a);
            double nz = cz + radius * Math.sin(a);
            r.quad(cx, apexY, cz, px, topY, pz, nx, topY, nz, nx, topY, nz, color);
            px = nx;
            pz = nz;
        }
    }
}
