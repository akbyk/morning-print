package io.github.akbyk.morningprint.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Builds small criss-cross puzzles: words placed across and down, every word crossing at least
 * one other, no two words touching side by side. Same Random seed = same puzzle.
 */
public final class CrosswordGenerator {

    public record Entry(String word, String clue) {}

    public record Placed(String word, String clue, int row, int col, boolean across, int number) {}

    /** grid[r][c] is a letter, or 0 for an empty square. */
    public record Crossword(int rows, int cols, char[][] grid, List<Placed> words) {}

    private static final int WORK = 25;

    private CrosswordGenerator() {}

    /**
     * @param targetWords how many words to aim for
     * @param maxSize     largest width/height allowed, so the grid prints big enough
     */
    public static Crossword generate(List<Entry> pool, Random random, int targetWords, int maxSize) {
        Crossword best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int attempt = 0; attempt < 80; attempt++) {
            Crossword c = attempt(pool, random, targetWords, maxSize);
            if (c == null) continue;
            // More words is better; among equals, prefer a compact, square-ish grid.
            int score = c.words().size() * 1000 - c.rows() * c.cols() - Math.abs(c.rows() - c.cols()) * 5;
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null) throw new IllegalStateException("Couldn't build a crossword from the word list");
        return best;
    }

    private static Crossword attempt(List<Entry> pool, Random random, int target, int maxSize) {
        List<Entry> words = new ArrayList<>(pool);
        Collections.shuffle(words, random);
        char[][] g = new char[WORK][WORK];
        boolean[][] across = new boolean[WORK][WORK];
        boolean[][] down = new boolean[WORK][WORK];
        List<int[]> spots = new ArrayList<>(); // r, c, across?1:0 per placed word
        List<Entry> placed = new ArrayList<>();

        Entry first = words.stream().filter(e -> e.word().length() >= 5 && e.word().length() <= 7)
                .findFirst().orElse(words.getFirst());
        int r0 = WORK / 2, c0 = (WORK - first.word().length()) / 2;
        put(g, across, down, first.word(), r0, c0, true);
        spots.add(new int[]{r0, c0, 1});
        placed.add(first);

        for (Entry e : words) {
            if (placed.size() >= target) break;
            if (placed.contains(e)) continue;
            String w = e.word();
            int bestR = -1, bestC = -1, bestCross = 0;
            boolean bestAcross = false;
            for (int p = 0; p < placed.size(); p++) {
                String other = placed.get(p).word();
                int[] s = spots.get(p);
                boolean newAcross = s[2] == 0; // cross the other word perpendicularly
                for (int i = 0; i < w.length(); i++) {
                    for (int j = 0; j < other.length(); j++) {
                        if (w.charAt(i) != other.charAt(j)) continue;
                        int r = newAcross ? s[0] + j : s[0] - i;
                        int c = newAcross ? s[1] - i : s[1] + j;
                        int cross = fits(g, across, down, w, r, c, newAcross);
                        if (cross > bestCross || (cross == bestCross && cross > 0 && random.nextBoolean())) {
                            if (cross > 0 && boundsOk(g, w, r, c, newAcross, maxSize)) {
                                bestCross = cross;
                                bestR = r;
                                bestC = c;
                                bestAcross = newAcross;
                            }
                        }
                    }
                }
            }
            if (bestCross > 0) {
                put(g, across, down, w, bestR, bestC, bestAcross);
                spots.add(new int[]{bestR, bestC, bestAcross ? 1 : 0});
                placed.add(e);
            }
        }
        if (placed.size() < 4) return null;
        return crop(g, placed, spots);
    }

    /** Returns how many existing letters the word would cross, or 0 if it can't go there. */
    private static int fits(char[][] g, boolean[][] across, boolean[][] down, String w, int r, int c, boolean horizontal) {
        int dr = horizontal ? 0 : 1, dc = horizontal ? 1 : 0;
        int endR = r + dr * (w.length() - 1), endC = c + dc * (w.length() - 1);
        if (r < 1 || c < 1 || endR >= WORK - 1 || endC >= WORK - 1) return 0;
        if (g[r - dr][c - dc] != 0 || g[endR + dr][endC + dc] != 0) return 0; // must not extend another word
        int crossings = 0;
        for (int k = 0; k < w.length(); k++) {
            int rr = r + dr * k, cc = c + dc * k;
            char cell = g[rr][cc];
            if (cell == 0) {
                // Free square: the neighbours beside it must be empty too, or we'd make nonsense words.
                if (horizontal ? (g[rr - 1][cc] != 0 || g[rr + 1][cc] != 0)
                               : (g[rr][cc - 1] != 0 || g[rr][cc + 1] != 0)) return 0;
            } else {
                if (cell != w.charAt(k)) return 0;
                if (horizontal ? across[rr][cc] : down[rr][cc]) return 0; // overlapping in the same direction
                crossings++;
            }
        }
        return crossings;
    }

    private static boolean boundsOk(char[][] g, String w, int r, int c, boolean horizontal, int maxSize) {
        int minR = r, maxR = horizontal ? r : r + w.length() - 1;
        int minC = c, maxC = horizontal ? c + w.length() - 1 : c;
        for (int rr = 0; rr < WORK; rr++) {
            for (int cc = 0; cc < WORK; cc++) {
                if (g[rr][cc] == 0) continue;
                minR = Math.min(minR, rr);
                maxR = Math.max(maxR, rr);
                minC = Math.min(minC, cc);
                maxC = Math.max(maxC, cc);
            }
        }
        return maxR - minR + 1 <= maxSize && maxC - minC + 1 <= maxSize;
    }

    private static void put(char[][] g, boolean[][] across, boolean[][] down, String w, int r, int c, boolean horizontal) {
        for (int k = 0; k < w.length(); k++) {
            int rr = horizontal ? r : r + k, cc = horizontal ? c + k : c;
            g[rr][cc] = w.charAt(k);
            if (horizontal) across[rr][cc] = true; else down[rr][cc] = true;
        }
    }

    private static Crossword crop(char[][] g, List<Entry> placed, List<int[]> spots) {
        int minR = WORK, maxR = 0, minC = WORK, maxC = 0;
        for (int r = 0; r < WORK; r++) {
            for (int c = 0; c < WORK; c++) {
                if (g[r][c] == 0) continue;
                minR = Math.min(minR, r);
                maxR = Math.max(maxR, r);
                minC = Math.min(minC, c);
                maxC = Math.max(maxC, c);
            }
        }
        int rows = maxR - minR + 1, cols = maxC - minC + 1;
        char[][] out = new char[rows][cols];
        for (int r = 0; r < rows; r++) System.arraycopy(g[minR + r], minC, out[r], 0, cols);

        // Number the squares where words start, reading order, like a newspaper crossword.
        List<int[]> starts = new ArrayList<>();
        for (int[] s : spots) starts.add(new int[]{s[0] - minR, s[1] - minC});
        List<int[]> unique = new ArrayList<>();
        starts.stream()
                .sorted(Comparator.<int[]>comparingInt(s -> s[0]).thenComparingInt(s -> s[1]))
                .forEach(s -> {
                    if (unique.stream().noneMatch(u -> u[0] == s[0] && u[1] == s[1])) unique.add(s);
                });
        List<Placed> words = new ArrayList<>();
        for (int i = 0; i < placed.size(); i++) {
            int r = spots.get(i)[0] - minR, c = spots.get(i)[1] - minC;
            int number = 0;
            for (int u = 0; u < unique.size(); u++) {
                if (unique.get(u)[0] == r && unique.get(u)[1] == c) number = u + 1;
            }
            words.add(new Placed(placed.get(i).word(), placed.get(i).clue(), r, c, spots.get(i)[2] == 1, number));
        }
        words.sort(Comparator.comparingInt(Placed::number));
        return new Crossword(rows, cols, out, words);
    }
}
