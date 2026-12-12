package io.github.dankianhao.inkin;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.ink.brush.Brush;
import androidx.ink.brush.InputToolType;
import androidx.ink.brush.StockBrushes;
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer;
import androidx.ink.strokes.ImmutableStrokeInputBatch;
import androidx.ink.strokes.InProgressStroke;
import androidx.ink.strokes.MutableStrokeInputBatch;
import androidx.ink.strokes.Stroke;
import androidx.ink.strokes.StrokeInput;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 手写画板。
 *
 * 笔迹全部交给 androidx.ink（谷歌官方墨迹库）：
 *   - 笔迹构建：InProgressStroke + MutableStrokeInputBatch（笔压、倾斜、方位都由它处理）
 *   - 笔迹渲染：CanvasStrokeRenderer（宽度、端帽、连接处都是官方实现）
 *   - 笔迹数据：Stroke / ImmutableStrokeInputBatch（自带序列化结构）
 *
 * 手势用框架自带的 ScaleGestureDetector（捏合缩放 + 双指平移），不再手搓。
 *
 * 只有"画布视图变换 + 存储 + 橡皮命中"这三块是本项目自己的逻辑。
 */
public class InkPad extends View {

    /** 笔色 */
    public static final int[] COLORS = {0xFF111111, 0xFFD32F2F, 0xFF1565C0, 0xFF2E7D32};
    public static final String[] COLOR_NAMES = {"黑", "红", "蓝", "绿"};

    /** 六档粗细，单位是厘米（ink 的 stroke unit 就是物理长度） */
    public static final float[] SIZES = {0.04f, 0.06f, 0.09f, 0.13f, 0.18f, 0.26f};
    public static final String[] SIZE_NAMES = {"极细", "很细", "细", "中", "粗", "很粗"};
    public static final int DEFAULT_SIZE_INDEX = 2;

    private static final float MIN_SCALE = 0.35f;
    private static final float MAX_SCALE = 6f;

    /** 笔在用的时候，手指完全不做数。 */
    private static final long STYLUS_TOUCH_GRACE_MS = 2500;
    /** 面板外的这一圈也算画板，用于拖动。 */

    // ---------------- 状态 ----------------

    private final List<Stroke> strokes = new ArrayList<>();
    private final List<List<Stroke>> undoStack = new ArrayList<>();
    private final List<List<Stroke>> redoStack = new ArrayList<>();

    private InProgressStroke inProgress;
    private MutableStrokeInputBatch pendingInputs;
    private final StrokeInput scratchInput = new StrokeInput();
    private long strokeStartMs;

    private boolean eraser = false;
    private int colorIndex = 0;
    private int sizeIndex = DEFAULT_SIZE_INDEX;
    private boolean grid = false;

    private float scale = 1f;
    private float offsetX = 0f;
    private float offsetY = 0f;

    private long lastStylusAt = 0;
    private boolean stylusHovering = false;
    private boolean activeIsStylus = false;

    private boolean saveScheduled = false;

    private CanvasStrokeRenderer renderer;   // 在构造函数里创建，便于计时

    /**
     * 一个画布单位（= 1 像素）等于多少厘米。
     * ink 的坐标单位是厘米，笔的粗细也是厘米；我们不换算坐标，
     * 而是把这个比例告诉 ink，它自己换算，笔宽就对了。
     */
    private float strokeUnitCm = 0.01f;
    private final Matrix drawMatrix = new Matrix();
    private final Matrix identity = new Matrix();
    private final Paint paper = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint inkColor = new Paint();

    private final GestureDetector gestures;
    private final ScaleGestureDetector scaleDetector;

    public InkPad(Context c) {
        super(c);
        long t0 = android.os.SystemClock.uptimeMillis();
        float xdpi = getResources().getDisplayMetrics().xdpi;
        if (xdpi <= 1f) xdpi = 160f;
        strokeUnitCm = 2.54f / xdpi;   // 1px 的物理长度
        renderer = CanvasStrokeRenderer.create(true);
        paper.setColor(Color.WHITE);
        gridPaint.setColor(0xFFE9E9E9);
        gridPaint.setStrokeWidth(1f);
        setBackgroundColor(Color.WHITE);

        load();

        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                resetView();
                return true;
            }
        });

        android.util.Log.e("IMTEST", "InkPad init (renderer+load) in "
                + (android.os.SystemClock.uptimeMillis() - t0) + "ms");
        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float newScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * d.getScaleFactor()));
                float cx = (d.getFocusX() - offsetX) / scale;
                float cy = (d.getFocusY() - offsetY) / scale;
                scale = newScale;
                offsetX = d.getFocusX() - cx * scale;
                offsetY = d.getFocusY() - cy * scale;
                clampOffsets();
                invalidate();
                return true;
            }

            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                // 一进入缩放手势，就把正在写的这一笔丢掉：多半是手掌按上来了
                if (inProgress != null) {
                    inProgress = null;
                    pendingInputs = null;
                }
                return true;
            }
        });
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

    public void setEraser(boolean on) {
        eraser = on;
        invalidate();
    }

    public boolean isEraser() {
        return eraser;
    }

    private Brush currentBrush() {
        return new Brush.Builder()
                .setFamily(StockBrushes.INSTANCE.pressurePen(StockBrushes.PressurePenVersion.LATEST))
                .setColorIntArgb(COLORS[colorIndex])
                .setSize(SIZES[sizeIndex])
                .setEpsilon(0.02f)
                .build();
    }

    private Brush brushWith(int argb, float size) {
        return new Brush.Builder()
                .setFamily(StockBrushes.INSTANCE.pressurePen(StockBrushes.PressurePenVersion.LATEST))
                .setColorIntArgb(argb)
                .setSize(size)
                .setEpsilon(0.02f)
                .build();
    }

    // ---------------- 视图变换 ----------------

    public void resetView() {
        scale = 1f;
        offsetX = 0f;
        offsetY = 0f;
        invalidate();
    }

    public void clampView() {
        clampOffsets();
        invalidate();
    }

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
            renderer.draw(c, s, identity);
        }
        if (inProgress != null) {
            if (inProgress.isUpdateNeeded()) {
                inProgress.updateShape(inProgress.getVersion());
            }
            renderer.draw(c, inProgress, identity);
        }
        c.restore();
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
        gestures.onTouchEvent(e);
        scaleDetector.onTouchEvent(e);

        int am = e.getActionMasked();

        // 官方推荐的防手掌误触：系统标记为手掌的事件整组丢弃
        if ((e.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
            return true;
        }

        if (hasStylusPointer(e)) {
            lastStylusAt = android.os.SystemClock.uptimeMillis();
        } else if (stylusActive()) {
            // 笔在用（悬停或刚写过）：手指一律不认，既不起笔也不参与手势
            return true;
        }

        switch (am) {
            case MotionEvent.ACTION_DOWN:
                pushUndo();
                if (eraser) {
                    eraseAt(toCanvasX(e.getX()), toCanvasY(e.getY()));
                    invalidate();
                } else {
                    startStroke(e);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (eraser) {
                    for (int h = 0; h < e.getHistorySize(); h++) {
                        eraseAt(toCanvasX(e.getHistoricalX(0, h)), toCanvasY(e.getHistoricalY(0, h)));
                    }
                    eraseAt(toCanvasX(e.getX()), toCanvasY(e.getY()));
                    invalidate();
                } else {
                    appendStrokeInputs(e);
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (inProgress != null) {
                    appendStrokeInputs(e);
                    finishStroke();
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                inProgress = null;
                pendingInputs = null;
                return true;

            default:
                return true;
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE) {
            if (hasStylusPointer(e)) {
                stylusHovering = true;
                lastStylusAt = android.os.SystemClock.uptimeMillis();
            }
        } else if (a == MotionEvent.ACTION_HOVER_EXIT) {
            stylusHovering = false;
        }
        return super.onGenericMotionEvent(e);
    }

    private boolean hasStylusPointer(MotionEvent e) {
        for (int i = 0; i < e.getPointerCount(); i++) {
            int t = e.getToolType(i);
            if (t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER) return true;
        }
        return false;
    }

    private boolean stylusActive() {
        if (stylusHovering) return true;
        long now = android.os.SystemClock.uptimeMillis();
        return lastStylusAt > 0 && (now - lastStylusAt) < STYLUS_TOUCH_GRACE_MS;
    }

    // ---------------- 笔迹 ----------------

    private InputToolType toolTypeOf(MotionEvent e, int index) {
        int t = e.getToolType(index);
        if (t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER) {
            return InputToolType.STYLUS;
        }
        if (t == MotionEvent.TOOL_TYPE_MOUSE) return InputToolType.MOUSE;
        return InputToolType.TOUCH;
    }

    private void startStroke(MotionEvent e) {
        activeIsStylus = hasStylusPointer(e);
        strokeStartMs = android.os.SystemClock.uptimeMillis();
        inProgress = new InProgressStroke();
        inProgress.start(currentBrush());
        pendingInputs = new MutableStrokeInputBatch();
        addInput(e, 0, -1);
        flushInputs();
    }

    private void appendStrokeInputs(MotionEvent e) {
        if (inProgress == null) return;
        for (int h = 0; h < e.getHistorySize(); h++) {
            addInput(e, 0, h);
        }
        addInput(e, 0, -1);
        flushInputs();
        invalidate();
    }

    private void addInput(MotionEvent e, int index, int historyIndex) {
        if (pendingInputs == null) return;
        float x = historyIndex >= 0 ? e.getHistoricalX(index, historyIndex) : e.getX(index);
        float y = historyIndex >= 0 ? e.getHistoricalY(index, historyIndex) : e.getY(index);
        float p = historyIndex >= 0 ? e.getHistoricalPressure(index, historyIndex) : e.getPressure(index);
        long t = android.os.SystemClock.uptimeMillis() - strokeStartMs;
        // 参数顺序：toolType, x, y, elapsed, strokeUnitLengthCm, pressure, tilt, orientation
        // 第 5 个是 stroke_unit_length，不是压感——传错会被 ink 当成单位不一致直接抛异常
        pendingInputs.add(toolTypeOf(e, index), toCanvasX(x), toCanvasY(y), t,
                strokeUnitCm, Math.min(1f, p), 0f, 0f);
    }

    private void flushInputs() {
        if (inProgress == null || pendingInputs == null || pendingInputs.isEmpty()) return;
        ImmutableStrokeInputBatch batch = pendingInputs.toImmutable();
        inProgress.enqueueInputs(batch, ImmutableStrokeInputBatch.EMPTY);
        pendingInputs.clear();
    }

    private void finishStroke() {
        if (inProgress == null) return;
        flushInputs();
        inProgress.finishInput();
        if (inProgress.getInputCount() > 0) {
            strokes.add(inProgress.toImmutable());
        }
        inProgress = null;
        pendingInputs = null;
        invalidate();
        scheduleSave();
    }

    // ---------------- 橡皮 ----------------

    private void eraseAt(float x, float y) {
        float r = 14f / scale;
        for (int i = strokes.size() - 1; i >= 0; i--) {
            if (hits(strokes.get(i), x, y, r)) {
                strokes.remove(i);
                scheduleSave();
                return;
            }
        }
    }

    private boolean hits(Stroke s, float x, float y, float r) {
        ImmutableStrokeInputBatch in = s.getInputs();
        float r2 = r * r;
        for (int i = 0; i < in.getSize(); i++) {
            ScratchCoords c = coords(in.get(i));
            float dx = c.x - x, dy = c.y - y;
            if (dx * dx + dy * dy <= r2) return true;
        }
        return false;
    }

    private static final class ScratchCoords {
        float x, y, p;
    }

    private ScratchCoords coords(StrokeInput si) {
        ScratchCoords c = new ScratchCoords();
        c.x = si.getX();
        c.y = si.getY();
        c.p = si.getPressure();
        return c;
    }

    // ---------------- 撤销 / 重做 ----------------

    public boolean isEmpty() {
        return strokes.isEmpty();
    }

    private void pushUndo() {
        undoStack.add(new ArrayList<>(strokes));
        if (undoStack.size() > 30) undoStack.remove(0);
        redoStack.clear();
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.add(new ArrayList<>(strokes));
        if (redoStack.size() > 30) redoStack.remove(0);
        strokes.clear();
        strokes.addAll(undoStack.remove(undoStack.size() - 1));
        inProgress = null;
        invalidate();
        scheduleSave();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.add(new ArrayList<>(strokes));
        strokes.clear();
        strokes.addAll(redoStack.remove(redoStack.size() - 1));
        inProgress = null;
        invalidate();
        scheduleSave();
    }

    public void clear() {
        if (strokes.isEmpty()) return;
        pushUndo();
        strokes.clear();
        inProgress = null;
        invalidate();
        scheduleSave();
    }

    // ---------------- 导出 ----------------

    public Bitmap render() {
        if (strokes.isEmpty()) return null;
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (Stroke s : strokes) {
            ImmutableStrokeInputBatch in = s.getInputs();
            for (int i = 0; i < in.getSize(); i++) {
                StrokeInput si = in.get(i);
                if (si.getX() < minX) minX = si.getX();
                if (si.getX() > maxX) maxX = si.getX();
                if (si.getY() < minY) minY = si.getY();
                if (si.getY() > maxY) maxY = si.getY();
            }
        }
        float d = getResources().getDisplayMetrics().density;
        float pad = 14 * d;
        int l = (int) Math.floor(minX - pad);
        int t = (int) Math.floor(minY - pad);
        int r = (int) Math.ceil(maxX + pad);
        int b = (int) Math.ceil(maxY + pad);
        if (r - l < 24 || b - t < 24) return null;

        Bitmap bmp = Bitmap.createBitmap(r - l, b - t, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        c.translate(-l, -t);
        if (grid) drawGrid(c);
        for (Stroke s : strokes) {
            renderer.draw(c, s, identity);
        }
        return bmp;
    }

    // ---------------- 持久化 ----------------

    private File storeFile() {
        return new File(getContext().getFilesDir(), "pad2.dat");
    }

    private void scheduleSave() {
        if (saveScheduled) return;
        saveScheduled = true;
        postDelayed(() -> {
            saveScheduled = false;
            saveNow();
        }, 400);
    }

    private void saveNow() {
        File f = storeFile();
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp)))) {
            out.writeInt(2);
            out.writeInt(strokes.size());
            for (Stroke s : strokes) {
                out.writeInt(s.getBrush().getColorIntArgb());
                out.writeFloat(s.getBrush().getSize());
                ImmutableStrokeInputBatch in = s.getInputs();
                out.writeInt(in.getSize());
                for (int i = 0; i < in.getSize(); i++) {
                    StrokeInput si = in.get(i);
                    out.writeFloat(si.getX());
                    out.writeFloat(si.getY());
                    out.writeFloat(si.getPressure());
                }
            }
            out.flush();
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "save failed: " + t);
        }
    }

    private void load() {
        File f = storeFile();
        if (!f.exists() || f.length() > 8 * 1024 * 1024) return;
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(f)))) {
            int ver = in.readInt();
            if (ver != 2) return;
            int n = in.readInt();
            if (n < 0 || n > 5000) return;
            for (int i = 0; i < n; i++) {
                int argb = in.readInt();
                float size = in.readFloat();
                int cnt = in.readInt();
                if (cnt < 0 || cnt > 200000) return;
                MutableStrokeInputBatch batch = new MutableStrokeInputBatch();
                for (int j = 0; j < cnt; j++) {
                    float x = in.readFloat();
                    float y = in.readFloat();
                    float p = in.readFloat();
                    batch.add(InputToolType.STYLUS, x, y, j * 4L, strokeUnitCm, p, 0f, 0f);
                }
                Brush brush = brushWith(argb, size);
                strokes.add(new Stroke(brush, batch.toImmutable()));
            }
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "load failed: " + t);
            strokes.clear();
        }
    }
}






