package io.github.dankianhao.inkin;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.util.AtomicFile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 手写画板。
 *
 * 笔迹用 perfect-freehand 算法生成轮廓（和 Excalidraw 同款）。
 * 支持：颜色、六档粗细、网格、整笔橡皮、撤销 / 重做、双指缩放平移、双击复位。
 *
 * 坐标系有两套：
 *   视图坐标（触摸点）  ←→  画布坐标（笔迹存储、导出）
 * 换算：canvas = (view - offset) / scale
 */
public class InkPad extends View {

    public static final int TOOL_DRAW = 0;
    public static final int TOOL_ERASE = 1;
    public static final int TOOL_SELECT = 2;

    public interface SelectionListener {
        void onSelectionChanged(int count);
    }

    public interface EditListener {
        void onEditChanged();
    }

    public static final int[] COLORS = {0xFF111111, 0xFFD32F2F, 0xFF1565C0, 0xFF2E7D32};
    public static final String[] COLOR_NAMES = {"黑", "红", "蓝", "绿"};

    /** 六档粗细，从极细到很粗。前几档是给高密度屏幕用的，平板上原来最细那档都嫌粗。 */
    public static final double[] SIZES = {7, 11, 16, 22, 30, 42};
    public static final String[] SIZE_NAMES = {"极细", "很细", "细", "中", "粗", "很粗"};
    public static final int DEFAULT_SIZE_INDEX = 2;

    private static final double PEN_THINNING = 0.55;
    private static final float MIN_SCALE = 0.35f;
    private static final float MAX_SCALE = 6f;
    private static final int MAX_EXPORT_SIDE = 4096;
    private static final long MAX_EXPORT_PIXELS = 16_000_000L;

    private static class Stroke {
        final List<float[]> pts = new ArrayList<>();  // 画布坐标 {x, y, pressure}
        boolean hasPressure;
        int color;
        double size;
        Path outline;

        void invalidate() {
            outline = null;
        }

        Path path() {
            if (outline == null) {
                Freehand.Opts o = new Freehand.Opts();
                o.size = size;
                o.thinning = PEN_THINNING;
                o.simulatePressure = !hasPressure;
                outline = Freehand.outline(pts, o);
            }
            return outline;
        }
    }

    private final List<Stroke> strokes = new ArrayList<>();
    private final List<List<Stroke>> undoStack = new ArrayList<>();
    private final List<List<Stroke>> redoStack = new ArrayList<>();
    private Stroke current;
    private int tool = TOOL_DRAW;

    private final List<float[]> lassoPoints = new ArrayList<>();
    private final Set<Stroke> selection =
            Collections.newSetFromMap(new IdentityHashMap<Stroke, Boolean>());
    private final RectF selectionBounds = new RectF();
    private SelectionListener selectionListener;
    private EditListener editListener;
    private boolean lassoDrawing = false;
    private boolean movingSelection = false;
    private float dragStartX, dragStartY;
    private float dragLastX, dragLastY;
    private boolean dragChanged = false;

    private int colorIndex = 0;
    private int sizeIndex = DEFAULT_SIZE_INDEX;
    private boolean grid = false;

    // 视图变换
    private float scale = 1f;
    private float offsetX = 0f;
    private float offsetY = 0f;

    // 手势状态
    private boolean gesturing = false;
    private boolean ignoreUntilUp = false;
    private boolean gestureNeedsRebase = false;   // 指针数量变了，下一帧重新取基线

    /** 最近一次触控笔接触的时间（uptimeMillis）。笔在用的期间，手指一律不认。 */
    private long lastStylusAt = 0;
    /** 笔是否悬停在屏幕上方（离得很近）。 */
    private boolean stylusHovering = false;
    /** 笔离开屏幕后，手指继续被忽略的时长。 */
    private static final long STYLUS_GRACE_MS = 2500;
    private boolean gestureArmed = false;         // 死区：动够了才真正开始平移/缩放
    private float gestureStartSpan = 1f;
    private float gestureStartScale = 1f;
    private float gestureStartMidX = 0f, gestureStartMidY = 0f;
    private float gestureStartOffsetX = 0f, gestureStartOffsetY = 0f;

    private int activePointerId = -1;
    private boolean activeIsStylus;
    private boolean activeIsEraserStroke;

    // ---------------- 调试日志 ----------------

    private static String actionName(int a) {
        switch (a) {
            case MotionEvent.ACTION_DOWN: return "DOWN";
            case MotionEvent.ACTION_UP: return "UP";
            case MotionEvent.ACTION_MOVE: return "MOVE";
            case MotionEvent.ACTION_CANCEL: return "CANCEL";
            case MotionEvent.ACTION_POINTER_DOWN: return "PTR_DOWN";
            case MotionEvent.ACTION_POINTER_UP: return "PTR_UP";
            default: return String.valueOf(a);
        }
    }

    private static String toolName(int t) {
        switch (t) {
            case MotionEvent.TOOL_TYPE_FINGER: return "FINGER";
            case MotionEvent.TOOL_TYPE_STYLUS: return "STYLUS";
            case MotionEvent.TOOL_TYPE_MOUSE: return "MOUSE";
            case MotionEvent.TOOL_TYPE_ERASER: return "ERASER";
            default: return "T" + t;
        }
    }

    private void logEvent(String where, MotionEvent e) {
        StringBuilder sb = new StringBuilder();
        sb.append(where).append(' ').append(actionName(e.getActionMasked()))
          .append(" n=").append(e.getPointerCount());
        for (int i = 0; i < e.getPointerCount() && i < 5; i++) {
            sb.append(" {i").append(i)
              .append(" id").append(e.getPointerId(i))
              .append(' ').append(toolName(e.getToolType(i)))
              .append(" p").append(String.format("%.2f", e.getPressure(i)))
              .append(" x").append((int) e.getX(i))
              .append(" y").append((int) e.getY(i)).append('}');
        }
        if (gesturing) {
            sb.append(" GEST scale=").append(String.format("%.2f", scale))
              .append(" off=").append((int) offsetX).append(',').append((int) offsetY);
        }
        android.util.Log.e("IMTEST", sb.toString());
    }

    private final Paint ink = new Paint();
    private final Paint paper = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint selectionPaint = new Paint();
    private final Paint lassoPaint = new Paint();
    private final GestureDetector gestures;

    private float minX, minY, maxX, maxY;

    public InkPad(Context c) {
        super(c);
        init();
        load();
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                resetView();
                return true;
            }
        });
    }

    private void init() {
        ink.setAntiAlias(true);
        ink.setStyle(Paint.Style.FILL);
        paper.setColor(Color.WHITE);
        gridPaint.setColor(0xFFE9E9E9);
        gridPaint.setStrokeWidth(1f);
        selectionPaint.setAntiAlias(true);
        selectionPaint.setStyle(Paint.Style.STROKE);
        selectionPaint.setStrokeWidth(5f);
        selectionPaint.setColor(0x551E696D);
        lassoPaint.setAntiAlias(true);
        lassoPaint.setStyle(Paint.Style.STROKE);
        lassoPaint.setStrokeWidth(2.5f);
        lassoPaint.setColor(0xFF1E696D);
        lassoPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{9, 7}, 0));
        setBackgroundColor(Color.WHITE);
    }

    // ---------------- 笔的设置 ----------------

    public int colorIndex() {
        return colorIndex;
    }

    public void selectColor(int i) {
        colorIndex = Math.max(0, Math.min(i, COLORS.length - 1));
    }

    public String colorName() {
        return COLOR_NAMES[colorIndex];
    }

    public int sizeIndex() {
        return sizeIndex;
    }

    public void selectSize(int i) {
        sizeIndex = Math.max(0, Math.min(i, SIZES.length - 1));
    }

    public String sizeName() {
        return SIZE_NAMES[sizeIndex];
    }

    public boolean toggleGrid() {
        grid = !grid;
        invalidate();
        return grid;
    }

    public String toggleGridStateName() {
        return grid ? "关闭网格" : "开启网格";
    }

    public void setEraser(boolean on) {
        setTool(on ? TOOL_ERASE : TOOL_DRAW);
    }

    public void setTool(int next) {
        if (next != TOOL_DRAW && next != TOOL_ERASE && next != TOOL_SELECT) {
            next = TOOL_DRAW;
        }
        if (tool != next) {
            cancelSelectionGesture();
            if (next != TOOL_SELECT) clearSelection();
            tool = next;
        }
        invalidate();
    }

    public boolean isEraser() {
        return tool == TOOL_ERASE;
    }

    public int tool() {
        return tool;
    }

    public int selectedCount() {
        return selection.size();
    }

    public void setSelectionListener(SelectionListener listener) {
        selectionListener = listener;
    }

    public void setEditListener(EditListener listener) {
        editListener = listener;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    // ---------------- 视图变换 ----------------

    public void resetView() {
        scale = 1f;
        offsetX = 0f;
        offsetY = 0f;
        invalidate();
    }

    /** 供外部在尺寸变化后调用，避免旧的 offset 把画布推到视野外。 */
    public void clampView() {
        clampOffsets();
        invalidate();
    }

    /** 视图坐标 → 画布坐标 */
    private float toCanvasX(float vx) {
        return (vx - offsetX) / scale;
    }

    private float toCanvasY(float vy) {
        return (vy - offsetY) / scale;
    }

    // ---------------- 绘制 ----------------

    @Override
    protected void onDraw(Canvas c) {
        c.drawRect(0, 0, getWidth(), getHeight(), paper);

        c.save();
        c.translate(offsetX, offsetY);
        c.scale(scale, scale);

        if (grid) drawGrid(c);

        for (Stroke s : strokes) {
            if (s == current && s.pts.size() < 2) continue;
            ink.setColor(s.color);
            c.drawPath(s.path(), ink);
        }
        drawSelection(c);
        c.restore();
    }

    private void drawSelection(Canvas c) {
        if (!selection.isEmpty()) {
            selectionPaint.setStrokeWidth(4f / Math.max(scale, 0.01f));
            for (Stroke s : selection) {
                c.drawPath(s.path(), selectionPaint);
            }
            if (updateSelectionBounds()) {
                Paint dashed = new Paint(lassoPaint);
                dashed.setStrokeWidth(2f / Math.max(scale, 0.01f));
                dashed.setColor(0x991E696D);
                c.drawRoundRect(selectionBounds,
                        10f / Math.max(scale, 0.01f),
                        10f / Math.max(scale, 0.01f), dashed);
            }
        }
        if (lassoDrawing && lassoPoints.size() > 1) {
            Path path = new Path();
            float[] first = lassoPoints.get(0);
            path.moveTo(first[0], first[1]);
            for (int i = 1; i < lassoPoints.size(); i++) {
                float[] p = lassoPoints.get(i);
                path.lineTo(p[0], p[1]);
            }
            lassoPaint.setStrokeWidth(2.5f / Math.max(scale, 0.01f));
            c.drawPath(path, lassoPaint);
        }
    }

    private void drawGrid(Canvas c) {
        float step = 40 * getResources().getDisplayMetrics().density;
        if (step < 8) return;
        float l = toCanvasX(0), t = toCanvasY(0);
        float r = toCanvasX(getWidth()), b = toCanvasY(getHeight());
        float startX = (float) Math.floor(l / step) * step;
        float startY = (float) Math.floor(t / step) * step;
        for (float x = startX; x < r; x += step) c.drawLine(x, t, x, b, gridPaint);
        for (float y = startY; y < b; y += step) c.drawLine(l, y, r, y, gridPaint);
    }

    // ---------------- 触摸 ----------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int am = e.getActionMasked();

        // 系统判定手掌或取消本次交互时，先清理未完成的状态。
        // 不能只 return：否则正在写的笔画、手势基线和 ignoreUntilUp 会残留到下一次输入。
        if (am == MotionEvent.ACTION_CANCEL
                || (e.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
            android.util.Log.e("IMTEST", "cancel interaction: " + actionName(am)
                    + " flags=" + e.getFlags());
            rollbackCurrent();
            finishStroke();
            endGesture();
            cancelSelectionGesture();
            ignoreUntilUp = false;
            saveNow();
            return true;
        }

        gestures.onTouchEvent(e);

        // 有笔参与就记一笔时间；之后一段时间内手指完全不做数。
        if (stylusIndex(e) >= 0) {
            lastStylusAt = android.os.SystemClock.uptimeMillis();
        } else if (stylusActive()) {
            // 笔刚用过，这个事件又没有笔 —— 是手掌/手指，直接吃掉，
            // 既不起笔，也不参与缩放平移。手掌压屏推走画布就是这里进来的。
            android.util.Log.e("IMTEST", "ignore non-stylus while pen in use: "
                    + actionName(am) + " n=" + e.getPointerCount());
            return true;
        }
        if (am != MotionEvent.ACTION_MOVE || gesturing) {
            logEvent("TOUCH", e);
        }

        switch (e.getActionMasked()) {

            case MotionEvent.ACTION_DOWN: {
                if (!insideView(e.getX(), e.getY())) return false;
                requestUnbufferedDispatch(e);
                ignoreUntilUp = false;
                int idx = preferStylusIndex(e, 0);
                if (tool == TOOL_SELECT) {
                    activePointerId = e.getPointerId(idx);
                    activeIsStylus = e.getToolType(idx) == MotionEvent.TOOL_TYPE_STYLUS;
                    float cx = toCanvasX(e.getX(idx));
                    float cy = toCanvasY(e.getY(idx));
                    updateSelectionBounds();
                    if (!selection.isEmpty() && selectionBounds.contains(cx, cy)) {
                        beginSelectionDrag(cx, cy);
                    } else {
                        clearSelection();
                        beginLasso(cx, cy);
                    }
                    return true;
                }
                startWith(e, idx);
                return true;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                // 笔在写的时候，别的手指一律当手掌，忽略
                if (activeIsStylus && activePointerId >= 0) return true;

                if (e.getPointerCount() >= 2) {
                    // 手指数量变了，指针索引会重排——必须重新取基线，
                    // 否则下一帧的 mid/span 会拿错指针，画面会突然跳到别处。
                    if (tool == TOOL_SELECT) {
                        cancelSelectionGesture();
                    } else {
                        rollbackCurrent();
                    }
                    if (gesturing) {
                        gestureNeedsRebase = true;
                    } else {
                        beginGesture(e);
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (gesturing) {
                    updateGesture(e);
                    return true;
                }
                if (ignoreUntilUp) return true;
                if (tool == TOOL_SELECT) {
                    if (lassoDrawing) {
                        if (!insideView(e.getX(0), e.getY(0))) {
                            cancelSelectionGesture();
                            ignoreUntilUp = true;
                            return true;
                        }
                        addLassoPoint(e);
                    } else if (movingSelection) {
                        updateSelectionDrag(e);
                    }
                    return true;
                }

                int idx = pointerIndexOf(e, activePointerId);
                if (idx < 0) return true;

                if (activeIsEraserStroke) {
                    int hs = e.getHistorySize();
                    for (int h = 0; h < hs; h++) {
                        float vx = e.getHistoricalX(idx, h);
                        float vy = e.getHistoricalY(idx, h);
                        if (!insideView(vx, vy)) {
                            finishAtBoundary();
                            return true;
                        }
                        eraseAt(toCanvasX(vx), toCanvasY(vy));
                    }
                    float vx = e.getX(idx);
                    float vy = e.getY(idx);
                    if (!insideView(vx, vy)) {
                        finishAtBoundary();
                        return true;
                    }
                    eraseAt(toCanvasX(vx), toCanvasY(vy));
                    invalidate();
                    return true;
                }

                if (current == null) return true;

                int hs = e.getHistorySize();
                for (int h = 0; h < hs; h++) {
                    float vx = e.getHistoricalX(idx, h);
                    float vy = e.getHistoricalY(idx, h);
                    if (!insideView(vx, vy)) {
                        finishAtBoundary();
                        return true;
                    }
                    addPoint(toCanvasX(vx), toCanvasY(vy), pressureAt(e, idx, h));
                }
                float vx = e.getX(idx);
                float vy = e.getY(idx);
                if (!insideView(vx, vy)) {
                    finishAtBoundary();
                    return true;
                }
                addPoint(toCanvasX(vx), toCanvasY(vy), pressureAt(e, idx, -1));
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                if (gesturing) {
                    if (e.getPointerCount() - 1 >= 2) {
                        // 还有两根以上：下一帧要重新取基线（索引又变了）
                        gestureNeedsRebase = true;
                    } else {
                        endGesture();
                        ignoreUntilUp = true;   // 剩下一根手指不要接着画
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                if (gesturing) {
                    endGesture();
                    return true;
                }
                if (tool == TOOL_SELECT) {
                    if (lassoDrawing) finishLasso();
                    if (movingSelection) finishSelectionDrag();
                    return true;
                }
                if (current != null) current.invalidate();
                finishStroke();
                ignoreUntilUp = false;
                saveNow();  // 笔画完成即落盘，避免抬手后立刻杀进程时丢最后一笔
                notifyEdit();
                return true;
            }

            default:
                return false;
        }
    }

    // ---------------- 手势 ----------------

    private void beginGesture(MotionEvent e) {
        android.util.Log.e("IMTEST", "beginGesture span=" + (int) span(e)
                + " mid=" + (int) midX(e) + "," + (int) midY(e)
                + " scale=" + String.format("%.2f", scale));
        gesturing = true;
        gestureArmed = false;          // 重新从死区开始
        gestureStartSpan = span(e);
        gestureStartScale = scale;
        gestureStartMidX = midX(e);
        gestureStartMidY = midY(e);
        gestureStartOffsetX = offsetX;
        gestureStartOffsetY = offsetY;
    }

    private void updateGesture(MotionEvent e) {
        if (e.getPointerCount() < 2) return;

        // 指针数量刚变过（第三根手指落下 / 抬起一根）：用当前的指针重新取基线，
        // 这一帧不做任何变换，避免索引重排造成的跳变。
        if (gestureNeedsRebase) {
            beginGesture(e);
            gestureNeedsRebase = false;
            return;
        }

        float span = span(e);
        if (gestureStartSpan <= 0 || span <= 0) return;

        // 死区：两根手指刚放上去时的小幅抖动不该让画布跑掉
        float dmid = (float) Math.hypot(midX(e) - gestureStartMidX, midY(e) - gestureStartMidY);
        float dspan = Math.abs(span / gestureStartSpan - 1f);
        if (!gestureArmed) {
            float deadPx = 10 * getResources().getDisplayMetrics().density;
            if (dmid < deadPx && dspan < 0.06f) return;
            gestureArmed = true;
        }

        float newScale = gestureStartScale * (span / gestureStartSpan);
        newScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, newScale));

        // 以两指中点为锚：中点在画布上的位置保持不变
        float cx = (gestureStartMidX - gestureStartOffsetX) / gestureStartScale;
        float cy = (gestureStartMidY - gestureStartOffsetY) / gestureStartScale;

        float oldOx = offsetX, oldOy = offsetY, oldScale = scale;
        scale = newScale;
        offsetX = midX(e) - cx * scale;
        offsetY = midY(e) - cy * scale;
        clampOffsets();
        if (Math.abs(offsetX - oldOx) > 30 || Math.abs(offsetY - oldOy) > 30
                || Math.abs(scale - oldScale) > 0.05f) {
            android.util.Log.e("IMTEST", "PAN d=" + (int) (offsetX - oldOx) + ","
                    + (int) (offsetY - oldOy) + " scale " + String.format("%.2f", oldScale)
                    + "->" + String.format("%.2f", scale));
        }
        invalidate();
    }

    /**
     * 画布不能被推到视野之外：始终保证至少 20% 的画布还看得见。
     * 这是防止"一失手就一片空白、再也找不回来"的最后一道防线。
     */
    private void clampOffsets() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float minOX = w * 0.2f - w * scale;
        float maxOX = w * 0.8f;
        float minOY = h * 0.2f - h * scale;
        float maxOY = h * 0.8f;
        if (minOX > maxOX) { float m = (minOX + maxOX) / 2f; minOX = maxOX = m; }
        if (minOY > maxOY) { float m = (minOY + maxOY) / 2f; minOY = maxOY = m; }
        offsetX = Math.max(minOX, Math.min(maxOX, offsetX));
        offsetY = Math.max(minOY, Math.min(maxOY, offsetY));
    }

    private void endGesture() {
        gesturing = false;
    }

    private float span(MotionEvent e) {
        if (e.getPointerCount() < 2) return 0;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    private float midX(MotionEvent e) {
        return (e.getX(0) + e.getX(1)) / 2f;
    }

    private float midY(MotionEvent e) {
        return (e.getY(0) + e.getY(1)) / 2f;
    }

    // ---------------- 框选 ----------------

    private void beginLasso(float x, float y) {
        lassoDrawing = true;
        lassoPoints.clear();
        lassoPoints.add(new float[]{x, y});
        invalidate();
    }

    private void addLassoPoint(MotionEvent e) {
        int idx = pointerIndexOf(e, activePointerId);
        if (idx < 0) idx = 0;
        float x = toCanvasX(e.getX(idx));
        float y = toCanvasY(e.getY(idx));
        if (lassoPoints.isEmpty()) {
            lassoPoints.add(new float[]{x, y});
            return;
        }
        float[] last = lassoPoints.get(lassoPoints.size() - 1);
        if (Math.hypot(x - last[0], y - last[1])
                < 2f / Math.max(scale, 0.01f)) return;
        lassoPoints.add(new float[]{x, y});
        invalidate();
    }

    private void finishLasso() {
        lassoDrawing = false;
        if (lassoPoints.size() >= 3) {
            Path lasso = new Path();
            float[] first = lassoPoints.get(0);
            lasso.moveTo(first[0], first[1]);
            for (int i = 1; i < lassoPoints.size(); i++) {
                float[] p = lassoPoints.get(i);
                lasso.lineTo(p[0], p[1]);
            }
            lasso.close();

            selection.clear();
            for (Stroke stroke : strokes) {
                for (float[] p : stroke.pts) {
                    if (pointInLasso(p[0], p[1])) {
                        selection.add(stroke);
                        break;
                    }
                }
            }
        }
        lassoPoints.clear();
        updateSelectionBounds();
        notifySelection();
        invalidate();
    }

    private void beginSelectionDrag(float x, float y) {
        movingSelection = true;
        dragChanged = false;
        dragStartX = dragLastX = x;
        dragStartY = dragLastY = y;
    }

    private void updateSelectionDrag(MotionEvent e) {
        int idx = pointerIndexOf(e, activePointerId);
        if (idx < 0) idx = 0;
        float x = toCanvasX(e.getX(idx));
        float y = toCanvasY(e.getY(idx));
        if (!dragChanged && Math.hypot(x - dragStartX, y - dragStartY)
                < 1.5f / Math.max(scale, 0.01f)) return;

        if (!dragChanged) {
            pushUndo();
            Map<Stroke, Stroke> copied = new IdentityHashMap<>();
            Set<Stroke> nextSelection =
                    Collections.newSetFromMap(new IdentityHashMap<Stroke, Boolean>());
            for (Stroke stroke : selection) copied.put(stroke, copyStroke(stroke, 0, 0));
            List<Stroke> moved = new ArrayList<>(strokes.size());
            for (Stroke stroke : strokes) {
                Stroke replacement = copied.get(stroke);
                if (replacement == null) moved.add(stroke);
                else {
                    moved.add(replacement);
                    nextSelection.add(replacement);
                }
            }
            strokes.clear();
            strokes.addAll(moved);
            selection.clear();
            selection.addAll(nextSelection);
            dragChanged = true;
        }

        float dx = x - dragLastX;
        float dy = y - dragLastY;
        if (dx == 0 && dy == 0) return;
        for (Stroke stroke : selection) {
            for (float[] p : stroke.pts) {
                p[0] += dx;
                p[1] += dy;
            }
            stroke.invalidate();
        }
        dragLastX = x;
        dragLastY = y;
        updateSelectionBounds();
        invalidate();
    }

    private void finishSelectionDrag() {
        movingSelection = false;
        if (dragChanged) {
            saveNow();
            notifyEdit();
        }
        dragChanged = false;
    }

    private void cancelSelectionGesture() {
        lassoDrawing = false;
        lassoPoints.clear();
        if (movingSelection && dragChanged) {
            saveNow();
            notifyEdit();
        }
        movingSelection = false;
        dragChanged = false;
    }

    public void clearSelection() {
        if (selection.isEmpty()) return;
        selection.clear();
        selectionBounds.setEmpty();
        notifySelection();
        invalidate();
    }

    public void deleteSelection() {
        if (selection.isEmpty()) return;
        pushUndo();
        strokes.removeAll(selection);
        selection.clear();
        selectionBounds.setEmpty();
        notifySelection();
        invalidate();
        saveNow();
        notifyEdit();
    }

    public void duplicateSelection() {
        if (selection.isEmpty()) return;
        pushUndo();
        float offset = 18f * getResources().getDisplayMetrics().density
                / Math.max(scale, 0.01f);
        Set<Stroke> copies =
                Collections.newSetFromMap(new IdentityHashMap<Stroke, Boolean>());
        for (Stroke stroke : new ArrayList<>(selection)) {
            Stroke copy = copyStroke(stroke, offset, offset);
            strokes.add(copy);
            copies.add(copy);
        }
        selection.clear();
        selection.addAll(copies);
        updateSelectionBounds();
        notifySelection();
        invalidate();
        saveNow();
        notifyEdit();
    }

    private Stroke copyStroke(Stroke source, float dx, float dy) {
        Stroke copy = new Stroke();
        copy.color = source.color;
        copy.size = source.size;
        copy.hasPressure = source.hasPressure;
        for (float[] p : source.pts) {
            copy.pts.add(new float[]{p[0] + dx, p[1] + dy, p[2]});
        }
        return copy;
    }

    private boolean pointInLasso(float x, float y) {
        boolean inside = false;
        for (int i = 0, j = lassoPoints.size() - 1;
             i < lassoPoints.size(); j = i++) {
            float xi = lassoPoints.get(i)[0], yi = lassoPoints.get(i)[1];
            float xj = lassoPoints.get(j)[0], yj = lassoPoints.get(j)[1];
            boolean crosses = ((yi > y) != (yj > y))
                    && (x < (xj - xi) * (y - yi) / (yj - yi + 1e-6f) + xi);
            if (crosses) inside = !inside;
        }
        return inside;
    }

    private boolean updateSelectionBounds() {
        if (selection.isEmpty()) {
            selectionBounds.setEmpty();
            return false;
        }
        boolean first = true;
        float maxStrokeSize = 0;
        for (Stroke stroke : selection) {
            maxStrokeSize = Math.max(maxStrokeSize, (float) stroke.size);
            for (float[] p : stroke.pts) {
                if (first) {
                    selectionBounds.set(p[0], p[1], p[0], p[1]);
                    first = false;
                } else {
                    selectionBounds.left = Math.min(selectionBounds.left, p[0]);
                    selectionBounds.top = Math.min(selectionBounds.top, p[1]);
                    selectionBounds.right = Math.max(selectionBounds.right, p[0]);
                    selectionBounds.bottom = Math.max(selectionBounds.bottom, p[1]);
                }
            }
        }
        if (!first) {
            float pad = 10f / Math.max(scale, 0.01f) + maxStrokeSize * 0.55f;
            selectionBounds.inset(-pad, -pad);
        }
        return !selectionBounds.isEmpty();
    }

    private void notifySelection() {
        if (selectionListener != null) selectionListener.onSelectionChanged(selection.size());
    }

    private void notifyEdit() {
        if (editListener != null) editListener.onEditChanged();
    }

    // ---------------- 画线 ----------------

    private void startWith(MotionEvent e, int idx) {
        activePointerId = e.getPointerId(idx);
        activeIsStylus = e.getToolType(idx) == MotionEvent.TOOL_TYPE_STYLUS;

        if (tool == TOOL_ERASE) {
            activeIsEraserStroke = true;
            pushUndo();
            eraseAt(toCanvasX(e.getX(idx)), toCanvasY(e.getY(idx)));
            invalidate();
            return;
        }
        activeIsEraserStroke = false;
        pushUndo();
        current = new Stroke();
        current.color = COLORS[colorIndex];
        // 笔是"物理笔"：屏幕上的粗细恒定，放大画布时按缩放折算回画布单位。
        // 于是放大后写的字，屏幕上看一样粗，在画布里却更细 —— 缩回去就比原来的小。
        current.size = SIZES[sizeIndex] / Math.max(scale, 0.01f);
        float p = pressureAt(e, idx, -1);
        current.hasPressure = p > 0;
        current.pts.add(new float[]{toCanvasX(e.getX(idx)), toCanvasY(e.getY(idx)), p});
        strokes.add(current);
        invalidate();
    }

    private void finishStroke() {
        current = null;
        activePointerId = -1;
        activeIsEraserStroke = false;
    }

    /** 采样点离开可视画板时结束当前笔，后续路径丢弃到抬笔为止。 */
    private void finishAtBoundary() {
        android.util.Log.e("IMTEST", "stroke clipped at view boundary");
        if (current != null) current.invalidate();
        finishStroke();
        ignoreUntilUp = true;
        invalidate();
        saveNow();
        notifyEdit();
    }

    private void rollbackCurrent() {
        if (current != null) {
            strokes.remove(current);
            current = null;
        }
    }

    private int preferStylusIndex(MotionEvent e, int fallback) {
        int s = stylusIndex(e);
        return s >= 0 ? s : fallback;
    }

    /**
     * 笔是否"在用"：
     *   1. 笔悬停在屏幕上方（离得近）—— 最可靠的信号，笔一离开悬停就结束
     *   2. 或者刚接触过屏幕（短宽限，兜住悬停事件丢失的情况）
     */
    private boolean stylusActive() {
        if (stylusHovering) return true;
        long now = android.os.SystemClock.uptimeMillis();
        return lastStylusAt > 0 && (now - lastStylusAt) < STYLUS_GRACE_MS;
    }

    /** 笔悬停：这是"准备写字"的信号，比计时器准得多。 */
    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                int t = e.getToolType(i);
                if (t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER) {
                    stylusHovering = true;
                    lastStylusAt = android.os.SystemClock.uptimeMillis();
                    break;
                }
            }
        } else if (a == MotionEvent.ACTION_HOVER_EXIT) {
            stylusHovering = false;
        }
        return super.onGenericMotionEvent(e);
    }

    private int stylusIndex(MotionEvent e) {
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (e.getToolType(i) == MotionEvent.TOOL_TYPE_STYLUS) return i;
        }
        return -1;
    }

    private int pointerIndexOf(MotionEvent e, int id) {
        if (id < 0) return -1;
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (e.getPointerId(i) == id) return i;
        }
        return -1;
    }

    private float pressureAt(MotionEvent e, int idx, int historyIndex) {
        if (e.getToolType(idx) != MotionEvent.TOOL_TYPE_STYLUS) return -1f;
        float p = historyIndex >= 0
                ? e.getHistoricalPressure(idx, historyIndex)
                : e.getPressure(idx);
        if (p <= 0.005f) return -1f;
        p = Math.min(1f, p);
        return (float) Math.pow(p, 0.6);
    }

    private void addPoint(float x, float y, float pressure) {
        if (current == null) return;
        float[] last = current.pts.get(current.pts.size() - 1);
        if (Math.hypot(x - last[0], y - last[1]) < 0.8f) return;

        if (pressure > 0) {
            current.hasPressure = true;
        } else if (current.hasPressure) {
            pressure = last[2] > 0 ? last[2] : 0.5f;
        }

        if (current.hasPressure && current.pts.size() == 1 && pressure > 0) {
            current.pts.get(0)[2] = pressure;
        }

        current.pts.add(new float[]{x, y, pressure});
        current.invalidate();
    }

    // ---------------- 持久化 ----------------

    private File storeFile() {
        return new File(getContext().getFilesDir(), "pad.dat");
    }

    private void saveNow() {
        AtomicFile file = new AtomicFile(storeFile());
        FileOutputStream raw = null;
        try {
            raw = file.startWrite();
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw));
            out.writeInt(1);
            out.writeInt(strokes.size());
            for (Stroke s : strokes) {
                out.writeInt(s.color);
                out.writeFloat((float) s.size);
                out.writeBoolean(s.hasPressure);
                out.writeInt(s.pts.size());
                for (float[] pt : s.pts) {
                    out.writeFloat(pt[0]);
                    out.writeFloat(pt[1]);
                    out.writeFloat(pt[2]);
                }
            }
            out.flush();
            file.finishWrite(raw);
            raw = null;
        } catch (Throwable t) {
            if (raw != null) file.failWrite(raw);
            android.util.Log.e("IMTEST", "save failed: " + t);
        }
    }

    private void load() {
        File f = storeFile();
        File backup = new File(f.getAbsolutePath() + ".bak");
        if ((!f.exists() && !backup.exists()) || f.length() > 8 * 1024 * 1024) return;
        AtomicFile file = new AtomicFile(f);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(file.openRead()))) {
            int ver = in.readInt();
            if (ver != 1) return;
            int n = in.readInt();
            if (n < 0 || n > 5000) return;
            for (int i = 0; i < n; i++) {
                Stroke s = new Stroke();
                s.color = in.readInt();
                s.size = in.readFloat();
                s.hasPressure = in.readBoolean();
                int c = in.readInt();
                if (c < 0 || c > 200000) return;
                for (int j = 0; j < c; j++) {
                    s.pts.add(new float[]{in.readFloat(), in.readFloat(), in.readFloat()});
                }
                strokes.add(s);
            }
            android.util.Log.e("IMTEST", "loaded " + strokes.size() + " strokes");
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "load failed: " + t);
            strokes.clear();
        }
    }

    /** 输入视图被系统移除前，丢弃未完成笔画并强制落盘。 */
    @Override
    protected void onDetachedFromWindow() {
        rollbackCurrent();
        finishStroke();
        endGesture();
        cancelSelectionGesture();
        saveNow();
        super.onDetachedFromWindow();
    }

    private void pushUndo() {
        List<Stroke> snap = new ArrayList<>(strokes);
        undoStack.add(snap);
        if (undoStack.size() > 30) undoStack.remove(0);
        redoStack.clear();   // 有新编辑动作，重做历史作废
    }

    private void eraseAt(float x, float y) {
        float r = 14f / scale;
        for (int i = strokes.size() - 1; i >= 0; i--) {
            if (hit(strokes.get(i), x, y, r)) {
                strokes.remove(i);
                return;
            }
        }
    }

    private boolean hit(Stroke s, float x, float y, float r) {
        for (float[] p : s.pts) {
            if (Math.hypot(p[0] - x, p[1] - y) <= r) return true;
        }
        return false;
    }

    private boolean insideView(float x, float y) {
        return x >= 0 && y >= 0 && x <= getWidth() && y <= getHeight();
    }

    public boolean isEmpty() {
        return strokes.isEmpty();
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        clearSelection();
        redoStack.add(new ArrayList<>(strokes));
        if (redoStack.size() > 30) redoStack.remove(0);
        List<Stroke> prev = undoStack.remove(undoStack.size() - 1);
        strokes.clear();
        strokes.addAll(prev);
        current = null;
        invalidate();
        saveNow();
        notifyEdit();
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        clearSelection();
        undoStack.add(new ArrayList<>(strokes));
        List<Stroke> next = redoStack.remove(redoStack.size() - 1);
        strokes.clear();
        strokes.addAll(next);
        current = null;
        invalidate();
        saveNow();
        notifyEdit();
    }

    public void clear() {
        if (strokes.isEmpty()) return;
        clearSelection();
        pushUndo();
        strokes.clear();
        current = null;
        invalidate();
        saveNow();
        notifyEdit();
    }

    private void recomputeBounds() {
        minX = minY = Float.MAX_VALUE;
        maxX = maxY = -Float.MAX_VALUE;
        boolean first = true;
        for (Stroke s : strokes) {
            for (float[] p : s.pts) {
                if (first) {
                    minX = maxX = p[0];
                    minY = maxY = p[1];
                    first = false;
                    continue;
                }
                if (p[0] < minX) minX = p[0];
                if (p[0] > maxX) maxX = p[0];
                if (p[1] < minY) minY = p[1];
                if (p[1] > maxY) maxY = p[1];
            }
        }
    }

    /**
     * 导出：按所有笔迹的包围盒裁，不按当前视野。
     * 这样缩放到别处去写，也不会把写好的东西漏掉。
     */
    public Bitmap render() {
        if (strokes.isEmpty()) return null;
        recomputeBounds();
        if (maxX < minX || maxY < minY) return null;

        float d = getResources().getDisplayMetrics().density;
        float maxSize = 0;
        for (Stroke s : strokes) maxSize = Math.max(maxSize, (float) s.size);
        float pad = 14 * d + maxSize * 0.55f;   // 半径 + 边距，避免粗笔画被裁掉
        int l = (int) Math.floor(minX - pad);
        int t = (int) Math.floor(minY - pad);
        int r = (int) Math.ceil(maxX + pad);
        int b = (int) Math.ceil(maxY + pad);
        if (r - l < 24 || b - t < 24) return null;

        int sourceW = r - l;
        int sourceH = b - t;
        double exportScale = Math.min(1d, Math.min(
                MAX_EXPORT_SIDE / (double) sourceW,
                MAX_EXPORT_SIDE / (double) sourceH));
        exportScale = Math.min(exportScale, Math.sqrt(
                MAX_EXPORT_PIXELS / ((double) sourceW * sourceH)));
        int outW = Math.max(1, (int) Math.round(sourceW * exportScale));
        int outH = Math.max(1, (int) Math.round(sourceH * exportScale));

        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        } catch (Throwable ex) {
            android.util.Log.e("IMTEST", "render bitmap failed: " + ex);
            return null;
        }
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        c.scale((float) exportScale, (float) exportScale);
        c.translate(-l, -t);
        if (grid) drawGridOnExport(c, l, t, r, b);
        for (Stroke s : strokes) {
            ink.setColor(s.color);
            c.drawPath(s.path(), ink);
        }
        return bmp;
    }

    /** 导出时的网格：按导出画布的范围铺，不跟随视图变换。 */
    private void drawGridOnExport(Canvas c, int l, int t, int r, int b) {
        float step = 40 * getResources().getDisplayMetrics().density;
        if (step < 8) return;
        float startX = (float) Math.floor(l / step) * step;
        float startY = (float) Math.floor(t / step) * step;
        for (float x = startX; x < r; x += step) c.drawLine(x, t, x, b, gridPaint);
        for (float y = startY; y < b; y += step) c.drawLine(l, y, r, y, gridPaint);
    }
}












