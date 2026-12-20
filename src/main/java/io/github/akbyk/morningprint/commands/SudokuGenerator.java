package io.github.akbyk.morningprint.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Makes sudokus that have exactly one solution, so they can always be solved by logic alone.
 * Grids are int[81], row by row, 0 = empty.
 */
public final class SudokuGenerator {

    public enum Level {
        EASY(38), MEDIUM(31), HARD(26);
        final int clues;
        Level(int clues) { this.clues = clues; }
    }

    public record Puzzle(int[] puzzle, int[] solution, Level level, int clues) {}

    private SudokuGenerator() {}

    public static Puzzle generate(Level level, Random random) {
        Puzzle best = null;
        // Hard targets can occasionally get stuck above the goal; try a few grids and keep the closest.
        for (int attempt = 0; attempt < 6; attempt++) {
            int[] solution = solvedGrid(random);
            int[] puzzle = removeClues(solution, level.clues, random);
            int clues = count(puzzle);
            if (best == null || clues < best.clues()) best = new Puzzle(puzzle, solution, level, clues);
            if (clues <= level.clues) break;
        }
        return best;
    }

    static int[] solvedGrid(Random random) {
        int[] g = new int[81];
        fill(g, 0, random);
        return g;
    }

    private static boolean fill(int[] g, int pos, Random random) {
        if (pos == 81) return true;
        List<Integer> digits = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9));
        Collections.shuffle(digits, random);
        for (int d : digits) {
            if (allowed(g, pos, d)) {
                g[pos] = d;
                if (fill(g, pos + 1, random)) return true;
                g[pos] = 0;
            }
        }
        return false;
    }

    /** Takes clues away in symmetric pairs, but only while the solution stays unique. */
    private static int[] removeClues(int[] solution, int target, Random random) {
        int[] g = solution.clone();
        List<Integer> cells = new ArrayList<>();
        for (int i = 0; i <= 40; i++) cells.add(i); // cell i pairs with 80 - i (40 is the centre)
        Collections.shuffle(cells, random);
        int clues = 81;
        for (int i : cells) {
            if (clues <= target) break;
            int j = 80 - i;
            int a = g[i], b = g[j];
            g[i] = 0;
            g[j] = 0;
            if (countSolutions(g, 2) == 1) {
                clues -= (i == j) ? 1 : 2;
            } else {
                g[i] = a;
                g[j] = b;
            }
        }
        return g;
    }

    /** Counts solutions, stopping at limit. */
    public static int countSolutions(int[] grid, int limit) {
        int[] g = grid.clone();
        return solve(g, limit);
    }

    private static int solve(int[] g, int limit) {
        // Pick the empty cell with the fewest options; much faster than going in order.
        int bestCell = -1, bestMask = 0, bestCount = 10;
        for (int i = 0; i < 81; i++) {
            if (g[i] != 0) continue;
            int mask = candidates(g, i);
            int n = Integer.bitCount(mask);
            if (n == 0) return 0;
            if (n < bestCount) {
                bestCount = n;
                bestCell = i;
                bestMask = mask;
                if (n == 1) break;
            }
        }
        if (bestCell < 0) return 1; // full grid: one solution found
        int found = 0;
        for (int d = 1; d <= 9 && found < limit; d++) {
            if ((bestMask & (1 << d)) == 0) continue;
            g[bestCell] = d;
            found += solve(g, limit - found);
            g[bestCell] = 0;
        }
        return found;
    }

    private static int candidates(int[] g, int pos) {
        int r = pos / 9, c = pos % 9, used = 0;
        for (int k = 0; k < 9; k++) {
            used |= 1 << g[r * 9 + k];
            used |= 1 << g[k * 9 + c];
        }
        int br = r / 3 * 3, bc = c / 3 * 3;
        for (int dr = 0; dr < 3; dr++) for (int dc = 0; dc < 3; dc++) used |= 1 << g[(br + dr) * 9 + bc + dc];
        return ~used & 0b11_1111_1110;
    }

    private static boolean allowed(int[] g, int pos, int d) {
        return (candidates(g, pos) & (1 << d)) != 0;
    }

    private static int count(int[] g) {
        int n = 0;
        for (int v : g) if (v != 0) n++;
        return n;
    }
}
