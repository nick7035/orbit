package com.orbit.code;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 줄 단위 3-way 합치기 (git 의 diff3 와 같은 방식).
 * base(공통 조상), ours(내 변경), theirs(들어온 변경)를 비교해서
 * 서로 다른 곳을 고쳤으면 둘 다 넣고, 같은 곳을 다르게 고쳤으면 충돌 표시를 넣어요.
 *
 * <pre>
 * &lt;&lt;&lt;&lt;&lt;&lt;&lt; 내 변경 (login)
 * ...
 * =======
 * ...
 * &gt;&gt;&gt;&gt;&gt;&gt;&gt; 들어온 변경 (main)
 * </pre>
 */
public final class Merge3 {

    public static final String START = "<<<<<<< ";
    public static final String MID = "=======";
    public static final String END = ">>>>>>> ";
    /** 이보다 크면 비교가 너무 오래 걸려서 통째로 충돌로 봐요 */
    private static final int MAX_LINES = 50_000;
    /** 다른 줄이 이보다 많으면 (메모리를 아끼려고) 통째로 충돌로 봐요 */
    private static final int MAX_EDITS = 3_000;

    private Merge3() {
    }

    public static final class Result {
        public final String text;
        /** 충돌난 곳 수 (0 이면 자동으로 합쳐졌어요) */
        public final int conflicts;

        Result(String text, int conflicts) {
            this.text = text;
            this.conflicts = conflicts;
        }

        public boolean clean() {
            return conflicts == 0;
        }
    }

    /**
     * 충돌 표시가 남아 있는지. 줄 처음의 &lt;&lt;&lt;&lt;&lt;&lt;&lt; → ======= → &gt;&gt;&gt;&gt;&gt;&gt;&gt; 가 순서대로 있어야 해요
     * (마크다운 ===== 밑줄과 헷갈리지 않게). 큰 파일도 한 번만 훑어요.
     */
    public static boolean hasMarkers(String text) {
        if (text == null) return false;
        int state = 0; // 0 시작 찾기, 1 가운데 찾기, 2 끝 찾기
        for (int from = 0; from < text.length(); ) {
            int newline = text.indexOf('\n', from);
            int end = newline < 0 ? text.length() : newline;
            if (state == 0) {
                if (text.startsWith(START, from)) state = 1;
            } else if (state == 1) {
                int length = end > from && text.charAt(end - 1) == '\r' ? end - from - 1 : end - from;
                if (length == MID.length() && text.startsWith(MID, from)) state = 2;
            } else if (text.startsWith(END, from)) {
                return true;
            }
            from = end + 1;
        }
        return false;
    }

    /** 공통 조상을 모를 때: 어느 쪽이 바뀐 것인지 알 수 없어서 파일 통째로 충돌로 남겨요 */
    public static Result conflict(String ours, String theirs, String oursLabel, String theirsLabel) {
        if (ours.equals(theirs)) return new Result(ours, 0);
        return new Result(conflictBlock(Arrays.asList(lines(ours)), Arrays.asList(lines(theirs)), oursLabel, theirsLabel,
                new StringBuilder()).toString(), 1);
    }

    public static Result merge(String base, String ours, String theirs, String oursLabel, String theirsLabel) {
        base = base == null ? "" : base;
        ours = ours == null ? "" : ours;
        theirs = theirs == null ? "" : theirs;
        if (ours.equals(theirs)) return new Result(ours, 0);
        if (base.equals(ours)) return new Result(theirs, 0);
        if (base.equals(theirs)) return new Result(ours, 0);

        String[] b = lines(base), o = lines(ours), t = lines(theirs);
        int[] mo = match(b, o), mt = match(b, t);
        if (mo == null || mt == null) {
            // 너무 커서 비교하지 못했어요: 파일 통째로 충돌
            return new Result(conflictBlock(Arrays.asList(o), Arrays.asList(t), oursLabel, theirsLabel, new StringBuilder()).toString(), 1);
        }

        List<String> out = new ArrayList<>();
        int conflicts = 0;
        int i = 0, oi = 0, ti = 0;
        while (true) {
            // 셋이 똑같은 구간
            while (i < b.length && mo[i] == oi && mt[i] == ti) {
                out.add(b[i]);
                i++;
                oi++;
                ti++;
            }
            if (i >= b.length && oi >= o.length && ti >= t.length) break;
            // 다음에 셋이 다시 만나는 base 줄 찾기
            int j = i, oEnd = o.length, tEnd = t.length;
            while (j < b.length && !(mo[j] >= oi && mt[j] >= ti)) j++;
            if (j < b.length) {
                oEnd = mo[j];
                tEnd = mt[j];
            }
            List<String> bc = Arrays.asList(b).subList(i, j);
            List<String> oc = Arrays.asList(o).subList(oi, oEnd);
            List<String> tc = Arrays.asList(t).subList(ti, tEnd);
            if (oc.equals(bc)) {
                out.addAll(tc);        // 들어온 쪽만 바뀜
            } else if (tc.equals(bc) || oc.equals(tc)) {
                out.addAll(oc);        // 내 쪽만 바뀜, 또는 둘이 똑같이 바뀜
            } else {
                conflicts++;
                out.add(START + label(oursLabel));
                out.addAll(oc);
                out.add(MID);
                out.addAll(tc);
                out.add(END + label(theirsLabel));
            }
            i = j;
            oi = oEnd;
            ti = tEnd;
        }
        return new Result(String.join("\n", out), conflicts);
    }

    private static StringBuilder conflictBlock(List<String> o, List<String> t, String ol, String tl, StringBuilder sb) {
        sb.append(START).append(label(ol)).append('\n');
        for (String s : o) sb.append(s).append('\n');
        sb.append(MID).append('\n');
        for (String s : t) sb.append(s).append('\n');
        sb.append(END).append(label(tl));
        return sb;
    }

    private static String label(String s) {
        return s == null || s.isBlank() ? "변경" : s;
    }

    private static String[] lines(String s) {
        return s.split("\n", -1);
    }

    /**
     * base 의 각 줄이 other 의 몇 번째 줄과 같은지 (없으면 -1).
     * 앞뒤 같은 부분은 바로 맞추고, 가운데만 Myers diff 로 비교해요.
     */
    static int[] match(String[] a, String[] b) {
        int[] m = new int[a.length];
        Arrays.fill(m, -1);
        int pre = 0;
        while (pre < a.length && pre < b.length && a[pre].equals(b[pre])) {
            m[pre] = pre;
            pre++;
        }
        int suf = 0;
        while (suf < a.length - pre && suf < b.length - pre && a[a.length - 1 - suf].equals(b[b.length - 1 - suf])) {
            m[a.length - 1 - suf] = b.length - 1 - suf;
            suf++;
        }
        int n = a.length - pre - suf, k = b.length - pre - suf;
        if (n == 0 || k == 0) return m;
        if (n > MAX_LINES || k > MAX_LINES) return null;
        return myers(a, pre, n, b, pre, k, m) ? m : null;
    }

    /** Myers O((N+M)D) diff: a[ao..ao+n) 와 b[bo..bo+k) 의 같은 줄을 m 에 기록 */
    private static boolean myers(String[] a, int ao, int n, String[] b, int bo, int k, int[] m) {
        int max = n + k;
        int offset = max;
        int[] v = new int[2 * max + 2];
        List<int[]> trace = new ArrayList<>();
        int found = -1;
        for (int d = 0; d <= max; d++) {
            if (d > MAX_EDITS) return false;
            // 이번 단계에서 쓰는 범위(-d-1 ~ d+1)만 저장해요
            trace.add(Arrays.copyOfRange(v, offset - d - 1 < 0 ? 0 : offset - d - 1, Math.min(v.length, offset + d + 2)));
            for (int kk = -d; kk <= d; kk += 2) {
                int x;
                if (kk == -d || (kk != d && v[offset + kk - 1] < v[offset + kk + 1])) {
                    x = v[offset + kk + 1];
                } else {
                    x = v[offset + kk - 1] + 1;
                }
                int y = x - kk;
                while (x < n && y < k && a[ao + x].equals(b[bo + y])) {
                    x++;
                    y++;
                }
                v[offset + kk] = x;
                if (x >= n && y >= k) {
                    found = d;
                    break;
                }
            }
            if (found >= 0) break;
        }
        if (found < 0) return false;
        // 거꾸로 따라가며 같은 줄(대각선)을 기록
        int x = n, y = k;
        for (int d = found; d > 0; d--) {
            int[] pv = trace.get(d);
            int base = Math.max(0, offset - d - 1); // pv[0] 이 v[base]
            int kk = x - y;
            int prevK;
            if (kk == -d || (kk != d && pv[offset + kk - 1 - base] < pv[offset + kk + 1 - base])) {
                prevK = kk + 1;
            } else {
                prevK = kk - 1;
            }
            int prevX = pv[offset + prevK - base];
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                x--;
                y--;
                m[ao + x] = bo + y;
            }
            x = prevX;
            y = prevY;
        }
        while (x > 0 && y > 0) {
            x--;
            y--;
            m[ao + x] = bo + y;
        }
        return true;
    }

    /**
     * 충돌 표시를 한 번에 정리해요. choice: ours(내 것) | theirs(들어온 것) | both(둘 다)
     * 줄바꿈(\n, \r\n)은 원래 파일 것을 그대로 둬요.
     */
    public static String resolveAll(String text, String choice) {
        if (text == null || text.isEmpty()) return text;
        String[] lines = text.split("(?<=\n)", -1);
        StringBuilder out = new StringBuilder(text.length());
        List<String> ours = new ArrayList<>();
        List<String> theirs = new ArrayList<>();
        List<String> raw = new ArrayList<>();
        int state = 0; // 0 밖, 1 내 것, 2 들어온 것
        for (String line : lines) {
            String t = line.endsWith("\r\n") ? line.substring(0, line.length() - 2) : line.endsWith("\n") ? line.substring(0, line.length() - 1) : line;
            if (state == 0 && t.startsWith(START)) { state = 1; ours.clear(); theirs.clear(); raw.clear(); raw.add(line); continue; }
            if (state == 1 && t.equals(MID)) { state = 2; raw.add(line); continue; }
            if (state == 2 && t.startsWith(END)) {
                if (!"theirs".equals(choice)) ours.forEach(out::append);
                if (!"ours".equals(choice)) theirs.forEach(out::append);
                // 마지막 줄에 줄바꿈이 없던 파일이면 남은 끝 줄바꿈을 맞춰요
                if (!line.endsWith("\n") && out.length() > 0 && out.charAt(out.length() - 1) == '\n') {
                    int cut = out.length() >= 2 && out.charAt(out.length() - 2) == '\r' ? 2 : 1;
                    out.setLength(out.length() - cut);
                }
                state = 0;
                continue;
            }
            if (state == 0) out.append(line);
            else { raw.add(line); (state == 1 ? ours : theirs).add(line); }
        }
        if (state != 0) raw.forEach(out::append); // 닫히지 않은 표시는 건드리지 않아요
        return out.toString();
    }
}
