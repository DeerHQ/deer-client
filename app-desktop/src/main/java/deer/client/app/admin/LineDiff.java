package deer.client.app.admin;

import java.util.List;

/** Le righe tolte ({@code -}) e aggiunte ({@code +}) fra due testi, per la conferma prima di salvare. */
final class LineDiff {
    private static final int MAX = 4000;

    private LineDiff() {}

    static String of(String before, String after) {
        List<String> a = before.lines().toList();
        List<String> b = after.lines().toList();
        int head = 0;
        while (head < a.size() && head < b.size() && a.get(head).equals(b.get(head))) {
            head++;
        }
        int tail = 0;
        while (tail < a.size() - head && tail < b.size() - head
                && a.get(a.size() - 1 - tail).equals(b.get(b.size() - 1 - tail))) {
            tail++;
        }
        a = a.subList(head, a.size() - tail);
        b = b.subList(head, b.size() - tail);
        StringBuilder out = new StringBuilder("@@ " + (head + 1) + " @@\n");
        if (a.size() > MAX || b.size() > MAX) {
            a.forEach(l -> out.append("- ").append(l).append('\n'));
            b.forEach(l -> out.append("+ ").append(l).append('\n'));
            return out.toString();
        }
        int[][] common = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                common[i][j] = a.get(i).equals(b.get(j)) ? common[i + 1][j + 1] + 1
                        : Math.max(common[i + 1][j], common[i][j + 1]);
            }
        }
        int i = 0;
        int j = 0;
        while (i < a.size() || j < b.size()) {
            if (i < a.size() && j < b.size() && a.get(i).equals(b.get(j))) {
                i++;
                j++;
            } else if (j >= b.size() || i < a.size() && common[i + 1][j] >= common[i][j + 1]) {
                out.append("- ").append(a.get(i++)).append('\n');
            } else {
                out.append("+ ").append(b.get(j++)).append('\n');
            }
        }
        return out.toString();
    }
}
