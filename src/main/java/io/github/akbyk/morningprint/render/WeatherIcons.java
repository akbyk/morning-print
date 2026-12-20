package io.github.akbyk.morningprint.render;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Draws simple black-and-white weather icons with Java2D, so no image assets are needed.
 * Every icon is designed in a 100x100 box and scaled to the requested size.
 */
final class WeatherIcons {

    private WeatherIcons() {}

    static void draw(Graphics2D g0, WeatherCodes.Icon icon, boolean day, int x, int y, int size) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.translate(x, y);
            g.scale(size / 100.0, size / 100.0);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (icon) {
                case CLEAR -> {
                    if (day) sun(g, 50, 50, 1.0); else moon(g, 50, 50, 1.0);
                }
                case PARTLY -> {
                    if (day) sun(g, 36, 36, 0.7); else moon(g, 38, 34, 0.7);
                    cloud(g, 8, 12);
                }
                case CLOUD -> cloud(g, 0, 0);
                case FOG -> fog(g);
                case DRIZZLE -> {
                    cloud(g, 0, -16);
                    drops(g, 2);
                }
                case RAIN -> {
                    cloud(g, 0, -16);
                    drops(g, 3);
                }
                case SNOW -> {
                    cloud(g, 0, -16);
                    flakes(g);
                }
                case THUNDER -> {
                    cloud(g, 0, -16);
                    bolt(g);
                }
            }
        } finally {
            g.dispose();
        }
    }

    private static void sun(Graphics2D g, double cx, double cy, double s) {
        double r = 17 * s;
        g.draw(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            double r1 = 26 * s, r2 = 38 * s;
            g.draw(new Line2D.Double(cx + Math.cos(a) * r1, cy + Math.sin(a) * r1,
                    cx + Math.cos(a) * r2, cy + Math.sin(a) * r2));
        }
    }

    private static void moon(Graphics2D g, double cx, double cy, double s) {
        double r = 30 * s;
        Area a = new Area(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        double off = 16 * s;
        a.subtract(new Area(new Ellipse2D.Double(cx - r + off, cy - r - off * 0.6, 2 * r, 2 * r)));
        g.fill(a);
    }

    /** A cloud filled white with a black outline, so it can sit on top of a sun or moon. */
    private static void cloud(Graphics2D g, double dx, double dy) {
        Area a = new Area(new Ellipse2D.Double(10 + dx, 40 + dy, 40, 40));
        a.add(new Area(new Ellipse2D.Double(28 + dx, 22 + dy, 50, 50)));
        a.add(new Area(new Ellipse2D.Double(58 + dx, 44 + dy, 34, 34)));
        a.add(new Area(new RoundRectangle2D.Double(14 + dx, 56 + dy, 74, 24, 24, 24)));
        g.setColor(Color.WHITE);
        g.fill(a);
        g.setColor(Color.BLACK);
        g.draw(a);
    }

    private static void drops(Graphics2D g, int count) {
        double[] xs = count == 2 ? new double[]{38, 62} : new double[]{30, 50, 70};
        double len = count == 2 ? 10 : 16;
        for (double x : xs) {
            g.draw(new Line2D.Double(x + 4, 74, x - 4, 74 + len));
        }
    }

    private static void flakes(Graphics2D g) {
        for (double x : new double[]{30, 50, 70}) {
            double cy = x == 50 ? 88 : 80;
            for (int i = 0; i < 3; i++) {
                double a = Math.PI / 3 * i;
                g.draw(new Line2D.Double(x - Math.cos(a) * 6, cy - Math.sin(a) * 6,
                        x + Math.cos(a) * 6, cy + Math.sin(a) * 6));
            }
        }
    }

    private static void bolt(Graphics2D g) {
        Polygon p = new Polygon();
        p.addPoint(54, 62);
        p.addPoint(38, 82);
        p.addPoint(50, 82);
        p.addPoint(42, 98);
        p.addPoint(64, 74);
        p.addPoint(52, 74);
        p.addPoint(60, 62);
        g.fill(p);
    }

    private static void fog(Graphics2D g) {
        g.draw(new Line2D.Double(14, 30, 86, 30));
        g.draw(new Line2D.Double(24, 46, 90, 46));
        g.draw(new Line2D.Double(10, 62, 76, 62));
        g.draw(new Line2D.Double(22, 78, 84, 78));
    }
}
