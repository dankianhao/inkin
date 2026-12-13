package io.github.dankianhao.inkin;

import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.text.InputType;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.util.DisplayMetrics;
import android.view.animation.DecelerateInterpolator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 手写输入法。贴底形态占住系统键盘位置；悬浮形态使用满屏窗口，
 * 由内容面板自己报告可见区和可触摸区。
 */
public class InkImeService extends InputMethodService {

    private static final int PANEL_W_MAX_DP = 560;
    private static final int PANEL_H_MAX_DP = 440;
    private static final int PANEL_W_MIN_DP = 240;
    private static final int PANEL_H_MIN_DP = 180;
    private static final int DOCK_H_MAX_DP = 350;
    private static final int CORNER_DP = 44;
    private static final int DRAG_MARGIN_DP = 56;
    private static final int OPTION_NONE = 0;
    private static final int OPTION_STYLE = 1;
    private static final int OPTION_MORE = 2;

    private FrameLayout root;
    private LinearLayout panel;
    private LinearLayout toolBlock;
    private LinearLayout toolRow;
    private LinearLayout selectionRow;
    private LinearLayout stylePanel;
    private HorizontalScrollView styleScroll;
    private LinearLayout morePanel;
    private HorizontalScrollView moreScroll;
    private FrameLayout optionHost;
    private ValueAnimator optionAnimator;
    private ValueAnimator modeAnimator;
    private TextView handle;
    private final TextView[] resizeHandles = new TextView[4];
    private TextView status;
    private TextView selectionText;
    private InkPad pad;

    private Button sendBtn;
    private Button modeButton;
    private ImageButton drawBtn;
    private ImageButton selectBtn;
    private ImageButton eraserBtn;
    private ImageButton undoBtn;
    private ImageButton redoBtn;
    private ImageButton styleBtn;
    private ImageButton moreBtn;

    private boolean floating = false;
    private boolean userMoved = false;
    private boolean styleOpen = false;
    private boolean moreOpen = false;
    private boolean modeChanging = false;
    private int modeContentTop;
    private int optionMode = 0;
    private int px = -1, py = -1;
    private int panelW = -1, panelH = -1;
    private final Rect touchRect = new Rect();
    private String targetPkg = "?";
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public View onCreateInputView() {
        root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackgroundColor(Color.TRANSPARENT);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(InkUi.dp(this, 8), InkUi.dp(this, 6),
                InkUi.dp(this, 8), InkUi.dp(this, 8));
        panel.setBackground(InkUi.shape(InkUi.SURFACE, 18,
                InkUi.LINE, 1, this));
        panel.setElevation(InkUi.dp(this, 5));

        handle = InkUi.text(this, "━━━━", 11, InkUi.FAINT);
        handle.setGravity(Gravity.CENTER);
        handle.setContentDescription("拖动面板");
        handle.setElevation(InkUi.dp(this, 10));
        handle.setOnTouchListener(this::onDrag);
        panel.addView(handle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 22)));

        status = InkUi.text(this, "", 11, InkUi.DANGER);
        status.setPadding(InkUi.dp(this, 5), InkUi.dp(this, 2),
                InkUi.dp(this, 5), InkUi.dp(this, 4));
        status.setVisibility(View.GONE);
        panel.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        toolRow.setPadding(0, InkUi.dp(this, 2), 0, InkUi.dp(this, 4));

        sendBtn = primaryButton("贴入", R.drawable.ic_send, v -> sendImage());
        drawBtn = iconButton(R.drawable.ic_pencil, "书写",
                v -> selectTool(InkPad.TOOL_DRAW));
        selectBtn = iconButton(R.drawable.ic_lasso, "框选",
                v -> selectTool(InkPad.TOOL_SELECT));
        eraserBtn = iconButton(R.drawable.ic_eraser, "橡皮",
                v -> selectTool(InkPad.TOOL_ERASE));
        undoBtn = iconButton(R.drawable.ic_undo, "撤销", v -> {
            if (pad != null) pad.undo();
            updateHistoryButtons();
        });
        redoBtn = iconButton(R.drawable.ic_redo, "重做", v -> {
            if (pad != null) pad.redo();
            updateHistoryButtons();
        });
        styleBtn = iconButton(R.drawable.ic_style, "笔迹样式", v -> toggleStyle());
        moreBtn = iconButton(R.drawable.ic_more, "更多操作", v -> toggleMore());

        toolRow.addView(sendBtn, weightLp(1.25f, 6));
        toolRow.addView(new Space(this), weightLp(0.2f, 0));
        toolRow.addView(drawBtn, weightLp(1f, 2));
        toolRow.addView(selectBtn, weightLp(1f, 2));
        toolRow.addView(eraserBtn, weightLp(1f, 0));

        LinearLayout editRow = new LinearLayout(this);
        editRow.setOrientation(LinearLayout.HORIZONTAL);
        editRow.setGravity(Gravity.CENTER_VERTICAL);
        editRow.addView(undoBtn, weightLp(0.9f, 3));
        editRow.addView(redoBtn, weightLp(0.9f, 3));
        editRow.addView(new Space(this), weightLp(0.6f, 0));
        editRow.addView(styleBtn, weightLp(1f, 2));
        editRow.addView(moreBtn, weightLp(1f, 0));

        toolBlock = new LinearLayout(this);
        toolBlock.setOrientation(LinearLayout.VERTICAL);
        toolBlock.addView(toolRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 42)));
        toolBlock.addView(editRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 38)));
        panel.addView(toolBlock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        selectionRow = new LinearLayout(this);
        selectionRow.setOrientation(LinearLayout.HORIZONTAL);
        selectionRow.setGravity(Gravity.CENTER_VERTICAL);
        selectionRow.setPadding(InkUi.dp(this, 6), 0,
                InkUi.dp(this, 2), InkUi.dp(this, 4));
        selectionRow.setBackground(InkUi.shape(InkUi.ACCENT_SOFT, 12, this));
        selectionText = InkUi.text(this, "", 13, InkUi.ACCENT);
        selectionText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        selectionRow.addView(selectionText, weightLp(1.4f, 6));
        Button delete = toolButton("删除", InkUi.SURFACE, InkUi.DANGER,
                v -> pad.deleteSelection());
        Button duplicate = toolButton("复制", InkUi.SURFACE, InkUi.INK,
                v -> pad.duplicateSelection());
        Button done = toolButton("完成", InkUi.ACCENT, 0xFFFFFFFF, v -> {
            pad.clearSelection();
            selectTool(InkPad.TOOL_DRAW);
        });
        selectionRow.addView(delete, weightLp(1f, 4));
        selectionRow.addView(duplicate, weightLp(1f, 4));
        selectionRow.addView(done, weightLp(1f, 0));
        selectionRow.setVisibility(View.GONE);
        panel.addView(selectionRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 42)));

        optionHost = new FrameLayout(this);
        panel.addView(optionHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0));

        stylePanel = new LinearLayout(this);
        stylePanel.setOrientation(LinearLayout.HORIZONTAL);
        stylePanel.setGravity(Gravity.CENTER_VERTICAL);
        stylePanel.setPadding(InkUi.dp(this, 5), InkUi.dp(this, 4),
                InkUi.dp(this, 5), InkUi.dp(this, 4));
        stylePanel.setBackground(InkUi.shape(0xFFF4F3EF, 12, this));
        styleScroll = new HorizontalScrollView(this);
        styleScroll.setHorizontalScrollBarEnabled(false);
        styleScroll.addView(stylePanel);
        styleScroll.setVisibility(View.GONE);
        optionHost.addView(styleScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        morePanel = new LinearLayout(this);
        morePanel.setOrientation(LinearLayout.VERTICAL);
        morePanel.setPadding(InkUi.dp(this, 8), InkUi.dp(this, 6),
                InkUi.dp(this, 8), InkUi.dp(this, 6));
        morePanel.setBackground(InkUi.shape(0xFFF4F3EF, 12, this));

        LinearLayout moreRow1 = new LinearLayout(this);
        moreRow1.setOrientation(LinearLayout.HORIZONTAL);
        moreRow1.setGravity(Gravity.CENTER_VERTICAL);
        moreRow1.addView(fixedButton("网格", R.drawable.ic_grid, v -> {
            boolean on = pad.toggleGrid();
            toast(on ? "网格已开" : "网格已关");
        }), moreWeightLp(1, 6));
        moreRow1.addView(fixedButton("键盘", R.drawable.ic_keyboard,
                v -> switchToTypingKeyboard()), moreWeightLp(1, 6));
        moreRow1.addView(fixedButton("存档", R.drawable.ic_archive,
                v -> openSettings()), moreWeightLp(1, 0));

        LinearLayout moreRow2 = new LinearLayout(this);
        moreRow2.setOrientation(LinearLayout.HORIZONTAL);
        moreRow2.setGravity(Gravity.CENTER_VERTICAL);
        modeButton = fixedButton("贴底", R.drawable.ic_panel_bottom,
                v -> toggleMode());
        moreRow2.addView(modeButton, moreWeightLp(1, 6));
        moreRow2.addView(fixedButton("清空", R.drawable.ic_trash, v -> {
            pad.clear();
            updateHistoryButtons();
        }), moreWeightLp(1, 6));
        moreRow2.addView(fixedButton("收起", R.drawable.ic_chevron_down,
                v -> requestHideSelf(0)), moreWeightLp(1, 0));
        morePanel.addView(moreRow1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 42)));
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 42));
        row2Lp.topMargin = InkUi.dp(this, 6);
        morePanel.addView(moreRow2, row2Lp);
        moreScroll = new HorizontalScrollView(this);
        moreScroll.setHorizontalScrollBarEnabled(false);
        moreScroll.setFillViewport(true);
        moreScroll.addView(morePanel, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        moreScroll.setVisibility(View.GONE);
        optionHost.addView(moreScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pad = new InkPad(this);
        pad.setSelectionListener(this::onSelectionChanged);
        pad.setEditListener(() -> ui.post(this::updateHistoryButtons));
        panel.addView(pad, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        String[] cornerText = {"◤", "◥", "◣", "◢"};
        int[] cornerMask = {3, 2, 1, 0}; // LEFT=1, TOP=2
        for (int i = 0; i < resizeHandles.length; i++) {
            TextView handle = InkUi.text(this, cornerText[i], 14, InkUi.ACCENT);
            handle.setGravity(Gravity.CENTER);
            handle.setContentDescription("缩放面板");
            handle.setBackground(InkUi.shape(0xCCFFFFFF, 10,
                    InkUi.LINE, 1, this));
            handle.setClickable(true);
            handle.setElevation(InkUi.dp(this, 10));
            handle.setTag(cornerMask[i]);
            handle.setOnTouchListener(this::onResize);
            handle.setVisibility(View.GONE);
            resizeHandles[i] = handle;
            root.addView(handle, new FrameLayout.LayoutParams(
                    InkUi.dp(this, CORNER_DP), InkUi.dp(this, CORNER_DP)));
        }

        floating = Prefs.floating(this);
        px = Prefs.panelX(this);
        py = Prefs.panelY(this);
        panelW = Prefs.panelW(this);
        panelH = Prefs.panelH(this);
        userMoved = px >= 0 && py >= 0;
        updateModeButton();
        rebuildStylePanel();
        updateToolButtons();
        updateHistoryButtons();
        ui.post(this::applyLayout);
        return root;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (info != null && info.packageName != null) targetPkg = info.packageName;
        setStatus("");
        if (isSensitiveInput(info)) {
            if (pad != null) pad.setEnabled(false);
            setStatus("密码输入：已禁用手写");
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

    private void leaveSensitiveInput() {
        String typing = Prefs.typingIme(this);
        if (typing != null && !typing.equals(ImeSwitch.OUR_ID)
                && ImeSwitch.set(this, typing)) {
            toast("密码输入已切到打字键盘");
            requestHideSelf(0);
            return;
        }
        requestHideSelf(0);
        toast("密码输入已禁用手写，请切换键盘");
    }

    private void selectTool(int tool) {
        if (pad == null) return;
        animatePanelChange();
        setOption(OPTION_NONE);
        if (tool == InkPad.TOOL_SELECT) {
            pad.setTool(tool);
        } else {
            pad.setTool(tool);
            if (selectionRow.getVisibility() == View.VISIBLE) {
                selectionRow.setVisibility(View.GONE);
                toolBlock.setVisibility(View.VISIBLE);
            }
        }
        updateToolButtons();
    }

    private void onSelectionChanged(int count) {
        if (pad == null) return;
        animatePanelChange();
        if (count > 0 && pad.tool() == InkPad.TOOL_SELECT) {
            setOption(OPTION_NONE);
            selectionText.setText("已选 " + count + " 笔");
            toolBlock.setVisibility(View.GONE);
            selectionRow.setVisibility(View.VISIBLE);
        } else {
            selectionRow.setVisibility(View.GONE);
            toolBlock.setVisibility(View.VISIBLE);
        }
    }

    private void updateToolButtons() {
        if (pad == null) return;
        paintTool(drawBtn, pad.tool() == InkPad.TOOL_DRAW);
        paintTool(selectBtn, pad.tool() == InkPad.TOOL_SELECT);
        paintTool(eraserBtn, pad.tool() == InkPad.TOOL_ERASE);
        paintTool(styleBtn, styleOpen);
        paintTool(moreBtn, moreOpen);
        styleBtn.setContentDescription("笔迹样式，当前" + pad.colorName()
                + "，粗细" + pad.sizeName());
    }

    private void paintTool(ImageButton button, boolean selected) {
        button.setImageTintList(ColorStateList.valueOf(
                selected ? InkUi.ACCENT : InkUi.INK));
        button.setBackground(InkUi.ripple(InkUi.shape(
                selected ? InkUi.ACCENT_SOFT : Color.TRANSPARENT, 10, this),
                0x22000000));
    }

    private void updateHistoryButtons() {
        if (pad == null) return;
        undoBtn.setAlpha(pad.canUndo() ? 1f : 0.48f);
        redoBtn.setAlpha(pad.canRedo() ? 1f : 0.48f);
    }

    private void toggleStyle() {
        if (pad == null) return;
        if (optionMode == OPTION_STYLE) {
            setOption(OPTION_NONE);
        } else {
            rebuildStylePanel();
            setOption(OPTION_STYLE);
        }
    }

    private void rebuildStylePanel() {
        if (stylePanel == null || pad == null) return;
        stylePanel.removeAllViews();
        stylePanel.addView(InkUi.text(this, "颜色", 11, InkUi.MUTED));
        for (int i = 0; i < InkPad.COLORS.length; i++) {
            final int index = i;
            View dot = colorDot(InkPad.COLORS[i], 26,
                    pad.colorIndex() == i, v -> {
                        pad.selectColor(index);
                        rebuildStylePanel();
                        updateToolButtons();
                    });
            stylePanel.addView(dot);
        }
        TextView gap = InkUi.text(this, "   粗细", 11, InkUi.MUTED);
        stylePanel.addView(gap);
        for (int i = 0; i < InkPad.SIZES.length; i++) {
            final int index = i;
            View dot = sizeDot(8 + i * 4, pad.sizeIndex() == i, v -> {
                pad.selectSize(index);
                rebuildStylePanel();
                updateToolButtons();
            });
            stylePanel.addView(dot);
        }
    }

    private View colorDot(int color, int diameterDp, boolean selected,
                          View.OnClickListener listener) {
        FrameLayout holder = new FrameLayout(this);
        View dot = new View(this);
        dot.setBackground(InkUi.shape(color, diameterDp / 2f,
                selected ? InkUi.ACCENT : InkUi.LINE, selected ? 3 : 1, this));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                InkUi.dp(this, diameterDp), InkUi.dp(this, diameterDp));
        lp.gravity = Gravity.CENTER;
        holder.addView(dot, lp);
        holder.setOnClickListener(listener);
        holder.setLayoutParams(new LinearLayout.LayoutParams(
                InkUi.dp(this, 38), InkUi.dp(this, 38)));
        return holder;
    }

    private View sizeDot(int diameterDp, boolean selected, View.OnClickListener listener) {
        FrameLayout holder = new FrameLayout(this);
        View dot = new View(this);
        dot.setBackground(InkUi.shape(InkUi.INK, diameterDp / 2f, this));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                InkUi.dp(this, diameterDp), InkUi.dp(this, diameterDp));
        lp.gravity = Gravity.CENTER;
        holder.addView(dot, lp);
        holder.setBackground(selected
                ? InkUi.shape(InkUi.ACCENT_SOFT, 10, this) : null);
        holder.setOnClickListener(listener);
        holder.setLayoutParams(new LinearLayout.LayoutParams(
                InkUi.dp(this, 38), InkUi.dp(this, 38)));
        return holder;
    }

    private void toggleMore() {
        int next = optionMode == OPTION_MORE ? OPTION_NONE : OPTION_MORE;
        if (next == OPTION_MORE) updateModeButton();
        setOption(next);
    }

    private View optionView(int mode) {
        if (mode == OPTION_STYLE) return styleScroll;
        if (mode == OPTION_MORE) return moreScroll;
        return null;
    }

    private int optionHeight(int mode) {
        if (mode == OPTION_STYLE) return InkUi.dp(this, 48);
        if (mode == OPTION_MORE) return InkUi.dp(this, 100);
        return 0;
    }

    /** 样式与更多共用一个高度容器，切换时交叉淡入并连续改变高度。 */
    private void setOption(int mode) {
        if (optionHost == null || optionMode == mode) return;
        if (optionAnimator != null) optionAnimator.cancel();

        View previous = optionView(optionMode);
        View incoming = optionView(mode);
        optionMode = mode;
        styleOpen = mode == OPTION_STYLE;
        moreOpen = mode == OPTION_MORE;
        updateToolButtons();

        if (incoming != null) {
            incoming.setVisibility(View.VISIBLE);
            incoming.setAlpha(0f);
        }

        int start = optionHost.getLayoutParams().height;
        if (start < 0) start = optionHost.getHeight();
        int end = optionHeight(mode);
        optionHost.setVisibility(View.VISIBLE);

        optionAnimator = ValueAnimator.ofInt(start, end);
        optionAnimator.setDuration(190);
        optionAnimator.setInterpolator(new DecelerateInterpolator());
        optionAnimator.addUpdateListener(a -> {
            int height = (int) a.getAnimatedValue();
            ViewGroup.LayoutParams lp = optionHost.getLayoutParams();
            lp.height = height;
            optionHost.setLayoutParams(lp);
            float fraction = a.getAnimatedFraction();
            if (incoming != null) incoming.setAlpha(fraction);
            if (previous != null && previous != incoming) {
                previous.setAlpha(1f - fraction);
            }
        });
        optionAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (incoming != null) incoming.setAlpha(1f);
                if (previous != null && previous != incoming) {
                    previous.setVisibility(View.GONE);
                    previous.setAlpha(1f);
                }
                if (mode == OPTION_NONE) {
                    if (styleScroll != null) styleScroll.setVisibility(View.GONE);
                    if (moreScroll != null) moreScroll.setVisibility(View.GONE);
                }
            }
        });
        optionAnimator.start();
    }

    private void switchToTypingKeyboard() {
        String target = Prefs.typingIme(this);
        if (target == null) {
            toast("先在设置里选择打字键盘");
            openSettings();
            return;
        }
        boolean enabled = false;
        for (ImeCatalog.Entry entry : ImeCatalog.load(this)) {
            if (target.equals(entry.id)) {
                enabled = entry.enabled && !entry.ours;
                break;
            }
        }
        if (!enabled) {
            toast("目标键盘未启用，请在设置中重新选择");
            openPicker();
            return;
        }

        // 墨入仍是当前输入法时，这是无需 ADB 权限的标准直接切换路径。
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                switchInputMethod(target);
                return;
            } catch (Throwable t) {
                android.util.Log.e("IMTEST", "switchInputMethod failed: " + t);
            }
        }
        if (ImeSwitch.set(this, target)) return;
        try {
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            android.os.IBinder token = getWindow().getWindow().getAttributes().token;
            imm.setInputMethod(token, target);
            return;
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "legacy switch failed: " + t);
        }
        openPicker();
    }

    private void openPicker() {
        try {
            startActivity(new Intent(this, PickerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            toast("无法切换键盘");
        }
    }

    private void openSettings() {
        try {
            startActivity(new Intent(this, SettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            toast("打不开设置");
        }
    }

    private void toggleMode() {
        if (root == null || (modeAnimator != null && modeAnimator.isRunning())) return;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels, sh = dm.heightPixels;
        int dockH = dockHeight(dm);

        Rect start;
        if (floating) {
            int currentW = panel.getWidth() > 0 ? panel.getWidth() : panelW;
            int currentH = panel.getHeight() > 0 ? panel.getHeight() : panelH;
            if (currentW <= 0 || currentH <= 0) {
                start = floatingBounds(sw, sh);
            } else {
                start = new Rect(Math.round(panel.getX()), Math.round(panel.getY()),
                        Math.round(panel.getX()) + currentW,
                        Math.round(panel.getY()) + currentH);
            }
        } else {
            start = new Rect(0, sh - dockH, sw, sh);
        }

        int startContentTop = floating ? sh - 1 : sh - dockH;
        floating = !floating;
        Rect end = floating
                ? floatingBounds(sw, sh)
                : new Rect(0, sh - dockH, sw, sh);
        int endContentTop = floating ? sh - 1 : sh - dockH;
        modeChanging = true;
        modeContentTop = startContentTop;
        updateModeButton();

        // 动画期间让输入法窗口铺满屏幕，结束帧再吸附到目标窗口高度。
        root.setMinimumWidth(sw);
        root.setMinimumHeight(sh);
        setPanelFrame(start);
        for (TextView resizeHandle : resizeHandles) {
            resizeHandle.setVisibility(View.GONE);
        }
        root.requestLayout();
        ui.post(() -> animateModeChange(start, end, startContentTop, endContentTop));
    }

    private void applyLayout() {
        if (root == null) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float d = dm.density;
        int sw = dm.widthPixels, sh = dm.heightPixels;

        if (floating) {
            Rect bounds = floatingBounds(sw, sh);
            int w = bounds.width();
            int h = bounds.height();
            panel.getLayoutParams().width = w;
            panel.getLayoutParams().height = h;
            panel.setX(px);
            panel.setY(py);
            int size = InkUi.dp(this, CORNER_DP);
            int inset = InkUi.dp(this, 18);
            resizeHandles[0].setX(px + inset);
            resizeHandles[0].setY(py + inset);
            resizeHandles[1].setX(px + w - size - inset);
            resizeHandles[1].setY(py + inset);
            resizeHandles[2].setX(px + inset);
            resizeHandles[2].setY(py + h - size - inset);
            resizeHandles[3].setX(px + w - size - inset);
            resizeHandles[3].setY(py + h - size - inset);
            for (TextView resizeHandle : resizeHandles) {
                resizeHandle.setVisibility(View.GONE);
            }
            resizeHandles[2].setVisibility(View.VISIBLE);
            resizeHandles[3].setVisibility(View.VISIBLE);
            updateGestureExclusions(w, h, size, inset);
            handle.setVisibility(View.VISIBLE);
            root.setMinimumWidth(sw);
            root.setMinimumHeight(sh);
            touchRect.set(px, py, px + w, py + h);
        } else {
            int h = dockHeight(dm);
            panel.getLayoutParams().width = sw;
            panel.getLayoutParams().height = h;
            panel.setX(0);
            panel.setY(0);
            for (TextView resizeHandle : resizeHandles) {
                resizeHandle.setVisibility(View.GONE);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                panel.setSystemGestureExclusionRects(Collections.emptyList());
            }
            handle.setVisibility(View.GONE);
            root.setMinimumWidth(sw);
            root.setMinimumHeight(h);
            touchRect.set(0, sh - h, sw, sh);
        }
        panel.requestLayout();
        root.requestLayout();
        updateInputViewShown();
    }

    private int dockHeight(DisplayMetrics dm) {
        return Math.min((int) (dm.heightPixels * 0.46f), InkUi.dp(this, DOCK_H_MAX_DP));
    }

    private Rect floatingBounds(int sw, int sh) {
        int w = panelW > 0 ? panelW
                : Math.min(sw - InkUi.dp(this, 24), InkUi.dp(this, PANEL_W_MAX_DP));
        int h = panelH > 0 ? panelH
                : Math.min((int) (sh * 0.44f), InkUi.dp(this, PANEL_H_MAX_DP));
        w = Math.max(InkUi.dp(this, PANEL_W_MIN_DP),
                Math.min(w, sw - InkUi.dp(this, 8)));
        h = Math.max(InkUi.dp(this, PANEL_H_MIN_DP),
                Math.min(h, (int) (sh * 0.72f)));
        if (!userMoved) {
            px = (sw - w) / 2;
            py = (int) (sh * 0.34f);
        }
        px = Math.max(0, Math.min(px, sw - w));
        py = Math.max(0, Math.min(py, sh - h));
        panelW = w;
        panelH = h;
        return new Rect(px, py, px + w, py + h);
    }

    private void animateModeChange(Rect start, Rect end,
                                   int startContentTop, int endContentTop) {
        if (modeAnimator != null) modeAnimator.cancel();
        modeAnimator = ValueAnimator.ofFloat(0f, 1f);
        modeAnimator.setDuration(280);
        modeAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        modeAnimator.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();
            modeContentTop = lerp(startContentTop, endContentTop, fraction);
            setPanelFrame(new Rect(
                    lerp(start.left, end.left, fraction),
                    lerp(start.top, end.top, fraction),
                    lerp(start.right, end.right, fraction),
                    lerp(start.bottom, end.bottom, fraction)));
            root.requestApplyInsets();
        });
        modeAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                modeAnimator = null;
                modeChanging = false;
                if (!floating) {
                    panelW = -1;
                    panelH = -1;
                    userMoved = false;
                }
                applyLayout();
                saveGeometry();
                toast(floating ? "已切到悬浮" : "已切回贴底");
            }
        });
        modeAnimator.start();
    }

    private void setPanelFrame(Rect frame) {
        ViewGroup.LayoutParams lp = panel.getLayoutParams();
        lp.width = Math.max(1, frame.width());
        lp.height = Math.max(1, frame.height());
        panel.setLayoutParams(lp);
        panel.setX(frame.left);
        panel.setY(frame.top);
    }

    private static int lerp(int start, int end, float fraction) {
        return Math.round(start + (end - start) * fraction);
    }

    private void updateModeButton() {
        if (modeButton != null) modeButton.setText(floating ? "贴底" : "悬浮");
    }

    private void updateGestureExclusions(int width, int height, int size, int inset) {
        if (Build.VERSION.SDK_INT < 29) return;
        int slop = InkUi.dp(this, 8);
        List<Rect> rects = new ArrayList<>();
        rects.add(new Rect(inset - slop, height - inset - size - slop,
                inset + size + slop, height - inset + slop));
        rects.add(new Rect(width - inset - size - slop, height - inset - size - slop,
                width - inset + slop, height - inset + slop));
        panel.setSystemGestureExclusionRects(rects);
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (modeChanging) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            outInsets.contentTopInsets = modeContentTop;
            outInsets.visibleTopInsets = modeContentTop;
            updateTouchableRegion(outInsets, dm);
            return;
        }
        if (!floating) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        outInsets.contentTopInsets = dm.heightPixels - 1;
        outInsets.visibleTopInsets = dm.heightPixels - 1;
        updateTouchableRegion(outInsets, dm);
    }

    private void updateTouchableRegion(Insets outInsets, DisplayMetrics dm) {
        if (panel != null && panel.getWidth() > 0 && panel.getHeight() > 0) {
            int[] loc = new int[2];
            panel.getLocationOnScreen(loc);
            int margin = InkUi.dp(this, DRAG_MARGIN_DP);
            touchRect.set(loc[0] - margin, loc[1] - margin,
                    loc[0] + panel.getWidth() + margin,
                    loc[1] + panel.getHeight() + margin);
            touchRect.intersect(0, 0, dm.widthPixels, dm.heightPixels);
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
            outInsets.touchableRegion.set(touchRect);
        }
    }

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
                px = (int) (startX + e.getRawX() - downRawX);
                py = (int) (startY + e.getRawY() - downRawY);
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
                android.util.Log.e("IMTEST", "resize down tag=" + v.getTag());
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                startX = px;
                startY = py;
                startW = panelW;
                startH = panelH;
                return true;
            case MotionEvent.ACTION_MOVE:
                userMoved = true;
                DisplayMetrics dm = getResources().getDisplayMetrics();
                int dx = (int) (e.getRawX() - downRawX);
                int dy = (int) (e.getRawY() - downRawY);
                int minW = InkUi.dp(this, PANEL_W_MIN_DP);
                int minH = InkUi.dp(this, PANEL_H_MIN_DP);
                int maxW = dm.widthPixels - InkUi.dp(this, 8);
                int maxH = (int) (dm.heightPixels * 0.72f);
                int tag = v.getTag() instanceof Integer ? (Integer) v.getTag() : 0;
                boolean left = (tag & 1) != 0;
                boolean top = (tag & 2) != 0;

                int newW = left ? startW - dx : startW + dx;
                int newH = top ? startH - dy : startH + dy;
                panelW = Math.max(minW, Math.min(maxW, newW));
                panelH = Math.max(minH, Math.min(maxH, newH));
                px = left ? startX + startW - panelW : startX;
                py = top ? startY + startH - panelH : startY;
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
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            setStatus("发送失败：输入框已失焦，笔迹已保留");
            toast("输入框已失焦，笔迹还在");
            return;
        }
        Bitmap bmp = pad.render();
        if (bmp == null) {
            setStatus("图片生成失败，笔迹已保留");
            toast("无法生成图片，笔迹还在");
            return;
        }
        Uri uri = Sender.saveNew(this, bmp);
        if (uri == null) {
            setStatus("存图失败，笔迹已保留");
            toast("存图失败，笔迹还在");
            return;
        }
        if (Sender.commitFirst(targetPkg)) {
            boolean ok = false;
            try {
                ok = Sender.commitContent(ic, uri);
            } catch (Throwable ignored) {
            }
            if (ok) {
                setStatus("已直传 → " + targetPkg);
                maybeArchive(bmp);
                pad.clear();
                updateHistoryButtons();
                return;
            }
            setStatus("直传被拒，改用粘贴");
        }
        if (!Sender.putClipboard(this, uri)) {
            setStatus("发送失败：无法写入剪贴板，笔迹已保留");
            toast("无法写入剪贴板，笔迹还在");
            return;
        }

        final Bitmap shot = bmp;
        ui.postDelayed(() -> {
            InputConnection c2 = getCurrentInputConnection();
            if (c2 == null) {
                setStatus("发送失败：连接已断，笔迹已保留");
                toast("没发出去，笔迹还在");
                return;
            }
            Sender.sendCtrlV(c2);
            setStatus("粘贴已触发，请确认附件；未更新可点撤销恢复");
            maybeArchive(shot);
            if (pad != null) pad.clear();
            updateHistoryButtons();
            ui.postDelayed(() -> {
                if (getCurrentInputConnection() == null) {
                    setStatus("粘贴后输入框失焦，请确认附件是否送达");
                }
            }, 800);
        }, 120);
    }

    private void maybeArchive(Bitmap bmp) {
        if (bmp == null || !Archiver.enabled(this)) return;
        final Bitmap copy = bmp;
        new Thread(() -> {
            String name = Archiver.save(this, copy, friendlyName(targetPkg));
            if (name != null) ui.post(() -> toast("已存档 " + name));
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

    private Button primaryButton(String text, int iconRes,
                                 View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setGravity(Gravity.CENTER);
        b.setPadding(InkUi.dp(this, 6), 0, InkUi.dp(this, 8), 0);
        b.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0);
        b.setCompoundDrawablePadding(InkUi.dp(this, 4));
        b.setCompoundDrawableTintList(ColorStateList.valueOf(Color.WHITE));
        b.setBackground(InkUi.ripple(InkUi.shape(InkUi.ACCENT, 10, this),
                0x33000000));
        b.setStateListAnimator(null);
        b.setOnClickListener(listener);
        return b;
    }

    private ImageButton iconButton(int iconRes, String description,
                                   View.OnClickListener listener) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(iconRes);
        b.setImageTintList(ColorStateList.valueOf(InkUi.INK));
        b.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(InkUi.dp(this, 9), InkUi.dp(this, 9),
                InkUi.dp(this, 9), InkUi.dp(this, 9));
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        b.setContentDescription(description);
        b.setTooltipText(description);
        b.setBackground(InkUi.ripple(InkUi.shape(Color.TRANSPARENT, 10, this),
                0x22000000));
        b.setStateListAnimator(null);
        b.setOnClickListener(listener);
        return b;
    }

    private Button toolButton(String text, int fill, int textColor,
                              View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(textColor);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(InkUi.dp(this, 2), 0, InkUi.dp(this, 2), 0);
        b.setBackground(InkUi.ripple(InkUi.shape(fill, 10, this), 0x22000000));
        b.setStateListAnimator(null);
        b.setOnClickListener(listener);
        return b;
    }

    private Button fixedButton(String text, int iconRes,
                               View.OnClickListener listener) {
        Button b = toolButton(text, InkUi.SURFACE, InkUi.INK, listener);
        b.setTextSize(11);
        b.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0);
        b.setCompoundDrawableTintList(ColorStateList.valueOf(InkUi.INK));
        b.setCompoundDrawablePadding(InkUi.dp(this, 4));
        return b;
    }

    private LinearLayout.LayoutParams moreWeightLp(int weight, int endDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.setMarginEnd(InkUi.dp(this, endDp));
        return lp;
    }

    private LinearLayout.LayoutParams weightLp(float weight, int endDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.setMarginEnd(InkUi.dp(this, endDp));
        return lp;
    }

    private void setStatus(String text) {
        if (status == null) return;
        status.setText(text == null ? "" : text);
        boolean error = text != null && (text.contains("失败")
                || text.contains("无法") || text.contains("失焦")
                || text.contains("禁用"));
        status.setTextColor(error ? InkUi.DANGER : InkUi.ACCENT);
        status.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void animatePanelChange() {
        if (panel == null) return;
        TransitionSet set = new TransitionSet();
        set.setOrdering(TransitionSet.ORDERING_TOGETHER);
        set.setInterpolator(new DecelerateInterpolator());
        set.addTransition(new Fade(Fade.IN | Fade.OUT).setDuration(140));
        set.addTransition(new ChangeBounds().setDuration(190));
        TransitionManager.beginDelayedTransition(panel, set);
    }
}
