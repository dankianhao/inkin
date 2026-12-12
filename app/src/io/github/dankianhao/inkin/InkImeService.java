package io.github.dankianhao.inkin;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 手写输入法，两种形态：
 *
 *   贴底（默认）：像普通键盘一样占着屏幕底部，App 会给它让位。
 *   悬浮      ：窗口铺满全屏、内容画在中间、占位和触摸区都自己报，App 界面完全不动，可拖动可缩放。
 *
 * 关键在于「窗口不动、动内容」——这是从讯飞的窗口结构量出来的。
 */
public class InkImeService extends InputMethodService {

    private static final int PANEL_W_MAX_DP = 520;
    private static final int PANEL_H_MAX_DP = 420;
    private static final int PANEL_W_MIN_DP = 240;
    private static final int PANEL_H_MIN_DP = 180;
    private static final int DOCK_H_MAX_DP = 340;
    private static final int CORNER_DP = 30;

    private FrameLayout root;
    private LinearLayout panel;
    private TextView handle;       // 悬浮时的拖动条
    private TextView corner;       // 悬浮时的缩放角
    private InkPad pad;
    private TextView status;
    private Button modeBtn;
    private Button eraserBtn;
    private Button colorBtn;
    private Button sizeBtn;
    private Button gridBtn;
    private LinearLayout picker;
    private int pickerKind = 0;   // 0=关, 1=颜色, 2=粗细
    private static final int PICKER_COLOR = 1;
    private static final int PICKER_SIZE = 2;

    private boolean floating = false;
    /** 面板周围留给拖动的触摸缓冲（dp）。 */
    private static final int DRAG_MARGIN_DP = 56;
    private boolean userMoved = false;
    private boolean hintedOutside = false;

    private int px = -1, py = -1;
    private int panelW = -1, panelH = -1;
    private final Rect touchRect = new Rect();

    private String targetPkg = "?";
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public View onCreateInputView() {
        android.util.Log.e("IMTEST", "onCreateInputView start");
        float d = getResources().getDisplayMetrics().density;

        root = new FrameLayout(this);
        root.setClipChildren(false);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(14 * d);
        bg.setStroke((int) (1 * d), 0xFFD0D0D0);
        panel.setBackground(bg);
        panel.setPadding((int) (6 * d), (int) (4 * d), (int) (6 * d), (int) (6 * d));

        handle = new TextView(this);
        handle.setText("⋯⋯");
        handle.setTextSize(11);
        handle.setTextColor(0xFFAAAAAA);
        handle.setGravity(Gravity.CENTER);
        handle.setOnTouchListener(this::onDrag);
        panel.addView(handle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (20 * d)));

        // 工具栏做成可横向滑动的“带子”：按钮多了就横着滑，不用挤
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.addView(button("发送", 0xFF1565C0, v -> sendImage()), fixLp(d, 76));
        bar.addView(button("撤销", 0xFF777777, v -> pad.undo()), fixLp(d, 64));
        bar.addView(button("重做", 0xFF777777, v -> pad.redo()), fixLp(d, 64));
        eraserBtn = button("橡皮", 0xFF777777, v -> toggleEraser());
        bar.addView(eraserBtn, fixLp(d, 64));
        bar.addView(button("清空", 0xFF777777, v -> pad.clear()), fixLp(d, 64));
        colorBtn = button("颜色", InkPad.COLORS[0], v -> togglePicker(PICKER_COLOR));
        colorBtn.setTextSize(11);
        bar.addView(colorBtn, fixLp(d, 64));
        sizeBtn = button(InkPad.SIZE_NAMES[InkPad.DEFAULT_SIZE_INDEX], 0xFF777777, v -> togglePicker(PICKER_SIZE));
        bar.addView(sizeBtn, fixLp(d, 64));
        gridBtn = button("网格", 0xFF777777, v -> toggleGrid());
        bar.addView(gridBtn, fixLp(d, 64));
        bar.addView(button("键盘", 0xFF455A64, v -> switchToTypingKeyboard()), fixLp(d, 60));
        bar.addView(button("存档", 0xFF777777, v -> openSettings()), fixLp(d, 64));
        modeBtn = button("悬浮", 0xFF00695C, v -> toggleMode());
        bar.addView(modeBtn, fixLp(d, 64));
        bar.addView(button("收起", 0xFF777777, v -> requestHideSelf(0)), fixLp(d, 64));

        android.widget.HorizontalScrollView barScroll = new android.widget.HorizontalScrollView(this);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.addView(bar, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(barScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 选择条：点「颜色」或「粗细」时从工具栏下方浮出
        picker = new LinearLayout(this);
        picker.setOrientation(LinearLayout.HORIZONTAL);
        picker.setGravity(Gravity.CENTER);
        picker.setPadding((int) (6 * d), (int) (2 * d), (int) (6 * d), (int) (2 * d));
        GradientDrawable pickerBg = new GradientDrawable();
        pickerBg.setColor(0xFFF2F2F2);
        pickerBg.setCornerRadius(10 * d);
        picker.setBackground(pickerBg);
        picker.setVisibility(View.GONE);
        panel.addView(picker, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextSize(9);
        status.setTextColor(0xFF888888);
        status.setText("目标: ?");
        panel.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pad = new InkPad(this);
        panel.addView(pad, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));


        // 缩放角（只有悬浮时出现）
        corner = new TextView(this);
        corner.setText("◢");
        corner.setTextSize(13);
        corner.setTextColor(0xFF999999);
        corner.setGravity(Gravity.CENTER);
        corner.setOnTouchListener(this::onResize);
        root.addView(corner, new FrameLayout.LayoutParams(
                (int) (CORNER_DP * d), (int) (CORNER_DP * d)));
        corner.setVisibility(View.GONE);

        // 恢复上次的形态和位置（贴底/悬浮、悬浮面板的坐标和大小）
        floating = Prefs.floating(this);
        px = Prefs.panelX(this);
        py = Prefs.panelY(this);
        panelW = Prefs.panelW(this);
        panelH = Prefs.panelH(this);
        userMoved = px >= 0 && py >= 0;
        modeBtn.setText(floating ? "贴底" : "悬浮");

        android.util.Log.e("IMTEST", "onCreateInputView built, root=" + root
                + " restored floating=" + floating + " px=" + px + " py=" + py);
        ui.post(this::applyLayout);
        return root;
    }

    /** 横屏时系统会想切到“全屏编辑”，那样就不走我们的输入视图了，必须关掉。 */
    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (info != null && info.packageName != null) targetPkg = info.packageName;
        if (status != null) status.setText("目标: " + targetPkg);
        if (isSensitiveInput(info)) {
            if (pad != null) pad.setEnabled(false);
            status.setText("密码输入：已禁用手写");
            ui.post(this::leaveSensitiveInput);
            return;
        }
        if (pad != null) pad.setEnabled(true);
        ui.post(this::applyLayout);
    }

    private boolean isSensitiveInput(EditorInfo info) {
        if (info == null) return false;
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return cls == InputType.TYPE_CLASS_NUMBER
                && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    /**
     * 密码类输入框不允许使用手写。优先自动切到用户配置的打字键盘；
     * 没有权限或没有配置时直接收起墨入，避免把敏感内容写进画板。
     */
    private void leaveSensitiveInput() {
        String typing = Prefs.typingIme(this);
        if (typing != null && !typing.equals(ImeSwitch.OUR_ID) && ImeSwitch.set(this, typing)) {
            toast("密码输入已切到打字键盘");
            requestHideSelf(0);
            return;
        }
        requestHideSelf(0);
        toast("密码输入已禁用手写，请切换键盘");
    }

    // ---------------- 模式切换 ----------------

    // ---------------- 选择条 ----------------

    private void togglePicker(int kind) {
        if (pad == null || picker == null) return;
        if (pickerKind == kind) {
            hidePicker();
            return;
        }
        pickerKind = kind;
        picker.removeAllViews();
        if (kind == PICKER_COLOR) {
            for (int i = 0; i < InkPad.COLORS.length; i++) {
                final int idx = i;
                picker.addView(dot(InkPad.COLORS[i], 26, pad.colorIndex() == i, v -> {
                    pad.selectColor(idx);
                    if (colorBtn != null) colorBtn.setBackgroundColor(InkPad.COLORS[idx]);
                    hidePicker();
                }));
            }
        } else {
            for (int i = 0; i < InkPad.SIZES.length; i++) {
                final int idx = i;
                int dia = 8 + i * 5;
                picker.addView(dot(0xFF333333, dia, pad.sizeIndex() == i, v -> {
                    pad.selectSize(idx);
                    if (sizeBtn != null) sizeBtn.setText(InkPad.SIZE_NAMES[idx]);
                    hidePicker();
                }));
            }
        }
        picker.setVisibility(View.VISIBLE);
    }

    private void hidePicker() {
        pickerKind = 0;
        if (picker != null) picker.setVisibility(View.GONE);
    }

    /** 一个可点的圆点：选中时描一圈蓝边。 */
    private View dot(int color, int diameterDp, boolean selected, View.OnClickListener l) {
        float d = getResources().getDisplayMetrics().density;
        FrameLayout holder = new FrameLayout(this);
        View dot = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke((int) ((selected ? 2.5 : 1) * d), selected ? 0xFF1565C0 : 0xFFCCCCCC);
        dot.setBackground(g);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                (int) (diameterDp * d), (int) (diameterDp * d));
        lp.gravity = Gravity.CENTER;
        holder.addView(dot, lp);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                (int) (52 * d), (int) (40 * d));
        holder.setLayoutParams(hlp);
        holder.setOnClickListener(l);
        return holder;
    }

    /**
     * 一键切到用户指定的打字键盘。
     * 当前输入法有权强制切换；失败就弹系统选择器兜底。
     */
    private void switchToTypingKeyboard() {
        String target = Prefs.typingIme(this);
        if (target == null) {
            toast("先去「存档/设置」里选一个打字键盘");
            openSettings();
            return;
        }
        if (ImeSwitch.set(this, target)) return;
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            android.os.IBinder token = getWindow().getWindow().getAttributes().token;
            imm.setInputMethod(token, target);
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "switch away failed: " + t);
            try {
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .showInputMethodPicker();
            } catch (Throwable ignored) {
            }
        }
    }

    private void openSettings() {
        try {
            Intent i = new Intent(this, SettingsActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("打不开设置: " + t.getClass().getSimpleName());
        }
    }

    /** 发出去之后，按设置留一份到用户选的目录。 */
    private void maybeArchive(android.graphics.Bitmap bmp) {
        if (bmp == null || !Archiver.enabled(this)) return;
        final android.graphics.Bitmap copy = bmp;
        new Thread(() -> {
            String name = Archiver.save(this, copy, friendlyName(targetPkg));
            if (name != null) {
                ui.post(() -> toast("已存档 " + name));
            }
        }, "archive").start();
    }

    private String friendlyName(String pkg) {
        if (pkg == null) return "?";
        if (pkg.startsWith("com.larus")) return "豆包";
        if (pkg.startsWith("com.deepseek")) return "DeepSeek";
        if (pkg.startsWith("com.facebook.aura")) return "Muse";
        if (pkg.contains("openai")) return "ChatGPT";
        if (pkg.contains("google")) return "Gemini";
        return pkg;
    }

    private void toggleGrid() {
        if (pad == null) return;
        boolean g = pad.toggleGrid();
        if (gridBtn != null) {
            gridBtn.setText(g ? "网格✓" : "网格");
            gridBtn.setBackgroundColor(g ? 0xFF00695C : 0xFF777777);
        }
        toast(g ? "网格已开" : "网格已关");
    }

    private void toggleEraser() {
        if (pad == null || eraserBtn == null) return;
        boolean on = !pad.isEraser();
        pad.setEraser(on);
        eraserBtn.setText(on ? "写字" : "橡皮");
        eraserBtn.setBackgroundColor(on ? 0xFFE65100 : 0xFF777777);
        toast(on ? "橡皮：点一笔就整笔删掉" : "回到写字");
    }

    private void toggleMode() {
        hidePicker();
        floating = !floating;
        modeBtn.setText(floating ? "贴底" : "悬浮");
        if (!floating) { panelW = -1; panelH = -1; userMoved = false; }
        applyLayout();
        saveGeometry();
        toast(floating ? "已切到悬浮：可以拖动和缩放" : "已切回贴底");
    }

    // ---------------- 布局 ----------------

    private void applyLayout() {
        android.util.Log.e("IMTEST", "applyLayout floating=" + floating + " root=" + root);
        if (root == null) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float d = dm.density;
        int sw = dm.widthPixels, sh = dm.heightPixels;

        if (floating) {
            int w = panelW > 0 ? panelW : Math.min(sw - (int) (24 * d), (int) (PANEL_W_MAX_DP * d));
            int h = panelH > 0 ? panelH : Math.min((int) (sh * 0.42f), (int) (PANEL_H_MAX_DP * d));
            w = Math.max((int) (PANEL_W_MIN_DP * d), Math.min(w, sw - (int) (8 * d)));
            h = Math.max((int) (PANEL_H_MIN_DP * d), Math.min(h, (int) (sh * 0.72f)));
            if (!userMoved) { px = (sw - w) / 2; py = (int) (sh * 0.34f); }
            px = Math.max(0, Math.min(px, sw - w));
            py = Math.max(0, Math.min(py, sh - h));

            panelW = w;
            panelH = h;

            panel.getLayoutParams().width = w;
            panel.getLayoutParams().height = h;
            panel.setX(px);
            panel.setY(py);

            corner.setX(px + w - (int) (CORNER_DP * d));
            corner.setY(py + h - (int) (CORNER_DP * d));
            corner.setVisibility(View.VISIBLE);

            handle.setVisibility(View.VISIBLE);

            // 窗口铺满全屏，占位自己报
            root.setMinimumWidth(sw);
            root.setMinimumHeight(sh);
            touchRect.set(px, py, px + w, py + h);
        } else {
            int h = Math.min((int) (sh * 0.46f), (int) (DOCK_H_MAX_DP * d));
            panel.getLayoutParams().width = sw;
            panel.getLayoutParams().height = h;
            panel.setX(0);
            panel.setY(0);

            corner.setVisibility(View.GONE);
            handle.setVisibility(View.GONE);

            // 贴底：窗口只需要这么高，交给系统按普通键盘处理
            root.setMinimumWidth(sw);
            root.setMinimumHeight(h);
            touchRect.set(0, sh - h, sw, sh);
        }
        panel.requestLayout();
        root.requestLayout();
        updateInputViewShown();
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (!floating) return;   // 贴底形态用系统默认计算
        DisplayMetrics dm = getResources().getDisplayMetrics();
        outInsets.contentTopInsets = dm.heightPixels - 1;
        outInsets.visibleTopInsets = dm.heightPixels - 1;

        // 只框住面板：面板外的触摸穿透给 App（这样能滚动对话）。
        // 代价是 App 收到面板外触摸会清输入焦点，系统就把键盘收掉——已知并接受。
        if (panel != null && panel.getWidth() > 0 && panel.getHeight() > 0) {
            int[] loc = new int[2];
            panel.getLocationOnScreen(loc);
            // 面板周围留一圈缓冲：拖动时手指会短暂越过面板边缘，
            // 而系统是在按下那一刻定死触摸区域的、中途改不掉。
            // 没有这圈缓冲，一次拖动就会把键盘甩掉。
            int pad = (int) (DRAG_MARGIN_DP * dm.density);
            touchRect.set(loc[0] - pad, loc[1] - pad,
                    loc[0] + panel.getWidth() + pad, loc[1] + panel.getHeight() + pad);
            touchRect.intersect(0, 0, dm.widthPixels, dm.heightPixels);
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
            outInsets.touchableRegion.set(touchRect);
        }
    }

    // ---------------- 拖动 / 缩放 ----------------

    private float downRawX, downRawY;
    private int startX, startY, startW, startH;

    private boolean onDrag(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                startX = px;
                startY = py;
                return true;
            case MotionEvent.ACTION_MOVE:
                userMoved = true;
                px = (int) (startX + (e.getRawX() - downRawX));
                py = (int) (startY + (e.getRawY() - downRawY));
                applyLayout();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                saveGeometry();
                return true;
            default:
                return false;
        }
    }

    private boolean onResize(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                startW = panelW;
                startH = panelH;
                return true;
            case MotionEvent.ACTION_MOVE:
                userMoved = true;
                panelW = (int) (startW + (e.getRawX() - downRawX));
                panelH = (int) (startH + (e.getRawY() - downRawY));
                applyLayout();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                saveGeometry();
                return true;
            default:
                return false;
        }
    }

    private void saveGeometry() {
        Prefs.savePanel(this, floating, px, py, panelW, panelH);
    }

    // ---------------- 发送 ----------------

    private void sendImage() {
        if (pad == null || pad.isEmpty()) {
            toast("先写点东西");
            return;
        }

        // 先体检：没有输入连接就根本发不出去。
        // 以前这里照样显示“已发送”，是假成功。
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            status.setText("发送失败：输入框已失焦，点一下输入框再发");
            toast("输入框已失焦，笔迹已保留");
            return;   // 不清空，笔迹留着重发
        }

        Bitmap bmp = pad.render();
        if (bmp == null) {
            status.setText("图片生成失败，笔迹已保留");
            toast("无法生成图片，笔迹还在");
            return;
        }
        Uri uri = Sender.saveNew(this, bmp);
        if (uri == null) {
            toast("存图失败");
            return;
        }
        if (Sender.commitFirst(targetPkg)) {
            boolean ok = false;
            try {
                ok = Sender.commitContent(ic, uri);
            } catch (Throwable ignored) {
            }
            if (ok) {
                status.setText("已直传 → " + targetPkg);
                maybeArchive(bmp);
                pad.clear();
                return;
            }
            status.setText("直传被拒 → 改发 Ctrl+V");
        }

        if (!Sender.putClipboard(this, uri)) {
            status.setText("发送失败：无法写入剪贴板，笔迹已保留");
            toast("无法写入剪贴板，笔迹还在");
            return;
        }

        final android.graphics.Bitmap shot = bmp;
        ui.postDelayed(() -> {
            InputConnection c2 = getCurrentInputConnection();
            if (c2 == null) {
                // 从按下到真正发送之间连接断了：不发，笔迹保留
                status.setText("发送失败：连接已断，笔迹已保留");
                toast("没发出去，笔迹还在");
                return;
            }
            Sender.sendCtrlV(c2);
            status.setText("粘贴已触发 → " + targetPkg
                    + "；请确认附件，未更新可点撤销恢复");
            maybeArchive(shot);
            if (pad != null) pad.clear();

            // 发完之后再看一眼：连接如果立刻没了，大概率被 App 忽略了
            ui.postDelayed(() -> {
                if (getCurrentInputConnection() == null) {
                    status.setText("粘贴后输入框失焦 —— 请确认附件是否送达");
                }
            }, 800);
        }, 120);
    }

    // ---------------- 小工具 ----------------

    private Button button(String text, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundColor(color);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams fixLp(float d, int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                (int) (dp * d), (int) (34 * d));
        p.rightMargin = (int) (2 * d);
        return p;
    }

    private LinearLayout.LayoutParams rowLp(float d, int weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                weight > 0 ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, (int) (34 * d));
        if (weight > 0) p.weight = weight;
        p.rightMargin = (int) (2 * d);
        return p;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}


























