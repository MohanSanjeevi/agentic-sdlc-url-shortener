package com.example.sdlc.workspace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Small LCS-based unified diff generator (good enough for reviewable patches of source files). */
public final class UnifiedDiff {

    private static final int CONTEXT = 3;

    private UnifiedDiff() {
    }

    public static String diff(String path, String before, String after) {
        List<String> a = before == null ? List.of() : Arrays.asList(before.split("\n", -1));
        List<String> b = after == null ? List.of() : Arrays.asList(after.split("\n", -1));
        List<int[]> ops = editScript(a, b); // {type, aIdx, bIdx}; type 0 = same, 1 = delete, 2 = insert
        StringBuilder out = new StringBuilder();
        out.append("--- ").append(before == null ? "/dev/null" : "a/" + path).append('\n');
        out.append("+++ ").append(after == null ? "/dev/null" : "b/" + path).append('\n');

        int i = 0;
        while (i < ops.size()) {
            if (ops.get(i)[0] == 0) {
                i++;
                continue;
            }
            int start = Math.max(0, i - CONTEXT);
            int end = i;
            int lastChange = i;
            while (end < ops.size()) {
                if (ops.get(end)[0] != 0) lastChange = end;
                else if (end - lastChange > CONTEXT * 2) break;
                end++;
            }
            end = Math.min(ops.size(), lastChange + CONTEXT + 1);
            int aStart = -1, bStart = -1, aLen = 0, bLen = 0;
            StringBuilder hunk = new StringBuilder();
            for (int k = start; k < end; k++) {
                int[] op = ops.get(k);
                if (aStart < 0) {
                    aStart = op[1];
                    bStart = op[2];
                }
                switch (op[0]) {
                    case 0 -> {
                        hunk.append(' ').append(a.get(op[1])).append('\n');
                        aLen++;
                        bLen++;
                    }
                    case 1 -> {
                        hunk.append('-').append(a.get(op[1])).append('\n');
                        aLen++;
                    }
                    default -> {
                        hunk.append('+').append(b.get(op[2])).append('\n');
                        bLen++;
                    }
                }
            }
            out.append("@@ -").append(aLen == 0 ? aStart : aStart + 1).append(',').append(aLen)
                    .append(" +").append(bLen == 0 ? bStart : bStart + 1).append(',').append(bLen).append(" @@\n");
            out.append(hunk);
            i = end;
        }
        return out.toString();
    }

    private static List<int[]> editScript(List<String> a, List<String> b) {
        int n = a.size(), m = b.size();
        int[][] lcs = new int[n + 1][m + 1];
        for (int x = n - 1; x >= 0; x--) {
            for (int y = m - 1; y >= 0; y--) {
                lcs[x][y] = a.get(x).equals(b.get(y)) ? lcs[x + 1][y + 1] + 1 : Math.max(lcs[x + 1][y], lcs[x][y + 1]);
            }
        }
        List<int[]> ops = new ArrayList<>();
        int x = 0, y = 0;
        while (x < n && y < m) {
            if (a.get(x).equals(b.get(y))) {
                ops.add(new int[]{0, x++, y++});
            } else if (lcs[x + 1][y] >= lcs[x][y + 1]) {
                ops.add(new int[]{1, x++, y});
            } else {
                ops.add(new int[]{2, x, y++});
            }
        }
        while (x < n) ops.add(new int[]{1, x++, y});
        while (y < m) ops.add(new int[]{2, x, y++});
        return ops;
    }
}
