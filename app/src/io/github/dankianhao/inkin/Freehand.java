package io.github.dankianhao.inkin;

import android.graphics.Path;

import java.util.ArrayList;
import java.util.List;

/**
 * perfect-freehand 的 Java 移植（第二版：参数与流程严格对齐原库）。
 * 原库：https://github.com/steveruizok/perfect-freehand （MIT, Copyright (c) 2021 Steve Ruiz）
 *
 * 与第一版相比，改回原库的行为：
 *   1. 点按「累计距离 >= size」抽稀（原来每 2px 收一个点，导致平滑过度、拖泥带水）
 *   2. 默认不收锋（原来强行加了 0.25 收锋，两端发尖、且末端收锋区移动会改前面的粗细）
 *   3. 模拟压感按 distance/size + 0.275 缓动（原来按速度，快速滑动会瞬间极细）
 *   4. 半径公式照抄：size * (0.5 - thinning * (0.5 - pressure))
 */
public final class Freehand {

    private Freehand() {
    }

    public static class Opts {
        public double size = 32;              // 注意：这是「直径的两倍」，半径最大 size*0.5
        public double thinning = 0.5;   // 库默认；实际取值在 InkPad 里设
        public double smoothing = 0.5;
        public double streamline = 0.5;
        public boolean simulatePressure = true;
    }

    /**
     * @param input 每个点 {x, y, pressure}，pressure 用真实笔压（0~1）；没有笔压时传 -1
     */
    public static Path outline(List<float[]> input, Opts o) {
        Path path = new Path();
        if (input == null || input.isEmpty() || o.size <= 0) return path;

        List<float[]> pts = strokePoints(input, o.streamline, o.size);
        if (pts.isEmpty()) return path;

        if (pts.size() == 1) {
            float[] p = pts.get(0);
            double r = o.size * (0.5 - o.thinning * (0.5 - 0.5));
            path.addCircle(p[0], p[1], (float) Math.max(0.5, r), Path.Direction.CW);
            return path;
        }

        // ---- 前 10 个点的平均压力，作为模拟压感的基准 ----
        double base = pts.get(0)[2];
        double acc = base;
        int n = Math.min(10, pts.size());
        for (int i = 0; i < n; i++) {
            double r = pts.get(i)[2];
            if (o.simulatePressure) {
                double s = Math.min(1, pts.get(i)[3] / o.size);
                double w = Math.min(1, 1 - s);
                r = Math.min(1, acc + (w - acc) * (s * 0.275));
            }
            acc = (acc + r) / 2;
        }
        base = acc;

        int len = pts.size();
        double[] radius = new double[len];
        double[] pressure = new double[len];

        for (int i = 0; i < len; i++) {
            float[] p = pts.get(i);
            double pr = p[2];
            if (o.simulatePressure) {
                double s = Math.min(1, p[3] / o.size);
                double w = Math.min(1, 1 - s);
                pr = Math.min(1, base + (w - base) * (s * 0.275));
            }
            pressure[i] = pr;
            double r = o.size * (0.5 - o.thinning * (0.5 - pr));
            radius[i] = Math.max(0.01, r);
        }

        // ---- 左右两侧轮廓 ----
        List<float[]> left = new ArrayList<>(len);
        List<float[]> right = new ArrayList<>(len);

        for (int i = 0; i < len; i++) {
            float[] cur = pts.get(i);
            float[] prev = pts.get(Math.max(0, i - 1));
            float[] next = pts.get(Math.min(len - 1, i + 1));

            double dx = next[0] - prev[0];
            double dy = next[1] - prev[1];
            double d = Math.hypot(dx, dy);
            if (d == 0) { dx = 1; dy = 0; d = 1; }
            dx /= d; dy /= d;

            double r = radius[i];
            left.add(new float[]{(float) (cur[0] - dy * r), (float) (cur[1] + dx * r)});
            right.add(new float[]{(float) (cur[0] + dy * r), (float) (cur[1] - dx * r)});
        }

        Path dots = new Path();
        path.moveTo(left.get(0)[0], left.get(0)[1]);
        for (int i = 1; i < len; i++) path.lineTo(left.get(i)[0], left.get(i)[1]);
        for (int i = len - 1; i >= 0; i--) path.lineTo(right.get(i)[0], right.get(i)[1]);
        path.close();

        // 圆端帽 + 转角补圆。
        // 原库用 13 段圆弧处理端帽和急转弯；这里用整圆补，填充结果等价，且不会在尖角处露缝。
        for (int i = 0; i < len; i++) {
            boolean end = (i == 0 || i == len - 1);
            boolean sharp = false;
            if (!end) {
                float[] a = pts.get(i - 1), b = pts.get(i), c = pts.get(i + 1);
                double ax = b[0] - a[0], ay = b[1] - a[1];
                double bx = c[0] - b[0], by = c[1] - b[1];
                double cos = (ax * bx + ay * by) / (Math.hypot(ax, ay) * Math.hypot(bx, by) + 1e-6);
                sharp = cos < 0.94;   // 大约夹角超过 20 度
            }
            if (end || sharp) {
                float[] p = pts.get(i);
                dots.addCircle(p[0], p[1], (float) Math.max(0.5, radius[i]), Path.Direction.CW);
            }
        }

        // 主体多边形和圆点绕向可能相反，直接叠加会在重叠处抵消出缺口。
        // 用并集合并，得到真正的连续填充。
        if (!dots.isEmpty()) {
            boolean ok = path.op(dots, Path.Op.UNION);
            if (!ok) path.addPath(dots);
        }

        return path;
    }

    /**
     * 重采样：只有从上一个保留点走了至少 size 距离，才收一个新点。
     * 这一步是原库「线看起来顺、且算得快」的关键。
     */
    private static List<float[]> strokePoints(List<float[]> input, double streamline, double size) {
        List<float[]> out = new ArrayList<>();
        double t = 0.15 + (1 - streamline) * 0.85;

        float[] first = input.get(0);
        double p0 = first[2] >= 0 ? first[2] : 0.5;
        out.add(new float[]{first[0], first[1], (float) p0, 0f, 0f});

        double running = 0;
        boolean resampled = false;
        float[] prevFiltered = new float[]{first[0], first[1], (float) p0};

        for (int i = 1; i < input.size(); i++) {
            float[] cur = input.get(i);
            boolean isLast = (i == input.size() - 1);

            float x = (float) (prevFiltered[0] + (cur[0] - prevFiltered[0]) * t);
            float y = (float) (prevFiltered[1] + (cur[1] - prevFiltered[1]) * t);
            if (x == prevFiltered[0] && y == prevFiltered[1]) continue;

            double d = Math.hypot(x - prevFiltered[0], y - prevFiltered[1]);
            running += d;

            if (!isLast && !resampled) {
                if (running < size) continue;
                resampled = true;
            }

            double pr = cur[2] >= 0 ? cur[2] : 0.5;
            out.add(new float[]{x, y, (float) pr, (float) d, (float) running});
            prevFiltered = new float[]{x, y, (float) pr};
        }
        return out;
    }
}







