package io.github.dankianhao.inkin;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** 墨入设置：输入法选择、切换权限和 SAF 存档。 */
public class SettingsActivity extends Activity {

    private static final int REQ_TREE = 1001;

    private LinearLayout imeContainer;
    private TextView currentText;
    private TextView permissionText;
    private TextView pathText;
    private CheckBox enableBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTheme(android.R.style.Theme_DeviceDefault_Light_NoActionBar);

        Intent intent = getIntent();
        if (intent != null && "picker".equals(intent.getStringExtra("do"))) {
            openPicker();
            finish();
            return;
        }
        if (intent != null && "back_to_pad".equals(intent.getStringExtra("do"))) {
            boolean ok = ImeSwitch.set(this, ImeSwitch.OUR_ID);
            Toast.makeText(this, ok ? "已切回墨入" : "没有直接切换权限",
                    Toast.LENGTH_SHORT).show();
            if (!ok) openPicker();
            finish();
            return;
        }

        setContentView(buildScreen());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (imeContainer != null) refresh();
    }

    private View buildScreen() {
        float d = getResources().getDisplayMetrics().density;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(InkUi.PAPER);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(InkUi.dp(this, 22), InkUi.dp(this, 26),
                InkUi.dp(this, 22), InkUi.dp(this, 32));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = InkUi.text(this, "墨入", 28, InkUi.INK);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(title);

        TextView subtitle = InkUi.text(this,
                "手写、图片与输入法的安静工具箱", 13, InkUi.MUTED);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = InkUi.dp(this, 20);
        root.addView(subtitle, subLp);

        LinearLayout hero = card();
        TextView heroLabel = InkUi.text(this, "当前输入状态", 12, InkUi.MUTED);
        hero.addView(heroLabel);
        currentText = InkUi.text(this, "", 19, InkUi.INK);
        currentText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        currentText.setPadding(0, InkUi.dp(this, 4), 0, InkUi.dp(this, 12));
        hero.addView(currentText);

        LinearLayout heroActions = new LinearLayout(this);
        heroActions.setOrientation(LinearLayout.HORIZONTAL);
        Button back = actionButton("切回墨入", true);
        back.setOnClickListener(v -> switchBackToInk());
        heroActions.addView(back, weightLp(1));
        Button pick = actionButton("选择输入法", false);
        pick.setOnClickListener(v -> openPicker());
        heroActions.addView(pick, weightLp(1));
        hero.addView(heroActions);
        root.addView(hero, cardLp());

        root.addView(sectionTitle("打字键盘", "选择从墨入切出去时使用的键盘"));
        LinearLayout imeCard = card();
        imeContainer = new LinearLayout(this);
        imeContainer.setOrientation(LinearLayout.VERTICAL);
        imeCard.addView(imeContainer);
        permissionText = InkUi.text(this, "", 12, InkUi.MUTED);
        permissionText.setPadding(0, InkUi.dp(this, 10), 0, 0);
        imeCard.addView(permissionText);
        Button systemSettings = actionButton("打开系统输入法设置", false);
        systemSettings.setOnClickListener(v -> openSystemImeSettings());
        LinearLayout.LayoutParams sysLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 44));
        sysLp.topMargin = InkUi.dp(this, 10);
        imeCard.addView(systemSettings, sysLp);
        root.addView(imeCard, cardLp());

        root.addView(sectionTitle("手写存档", "发送后保留原件，并追加到当天笔记"));
        LinearLayout archiveCard = card();
        TextView pathLabel = InkUi.text(this, "当前目录", 12, InkUi.MUTED);
        archiveCard.addView(pathLabel);
        pathText = InkUi.text(this, "", 13, InkUi.INK);
        pathText.setPadding(0, InkUi.dp(this, 4), 0, InkUi.dp(this, 10));
        pathText.setTextIsSelectable(true);
        archiveCard.addView(pathText);

        Button choose = actionButton("选择目录…", false);
        choose.setOnClickListener(v -> pickTree());
        archiveCard.addView(choose, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, InkUi.dp(this, 44)));

        enableBox = new CheckBox(this);
        enableBox.setText("发送后自动存档");
        enableBox.setTextSize(14);
        enableBox.setTextColor(InkUi.INK);
        enableBox.setPadding(0, InkUi.dp(this, 8), 0, 0);
        enableBox.setOnCheckedChangeListener((b, checked) -> {
            if (checked && Archiver.treeUri(this) == null) {
                b.setChecked(false);
                Toast.makeText(this, "先选择一个目录", Toast.LENGTH_SHORT).show();
                return;
            }
            Archiver.setEnabled(this, checked);
        });
        archiveCard.addView(enableBox);

        TextView hint = InkUi.text(this,
                "目录 / 手写练习 / 年-月 /\n每天一个 Markdown 笔记",
                12, InkUi.FAINT);
        hint.setPadding(0, InkUi.dp(this, 8), 0, 0);
        archiveCard.addView(hint);
        root.addView(archiveCard, cardLp());

        TextView footer = InkUi.text(this,
                "墨入 " + versionName() + " · 本地处理，不读取目标 App 内容",
                11, InkUi.FAINT);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = InkUi.dp(this, 24);
        root.addView(footer, footerLp);

        return scroll;
    }

    private void refresh() {
        List<ImeCatalog.Entry> entries = ImeCatalog.load(this);
        String target = Prefs.typingIme(this);
        String currentId = ImeSwitch.current(this);
        String currentLabel = labelFor(entries, currentId);
        currentText.setText("当前：" + (currentLabel == null ? "未知键盘" : currentLabel));

        imeContainer.removeAllViews();
        boolean hasTarget = false;
        for (ImeCatalog.Entry entry : entries) {
            if (entry.ours) continue;
            if (entry.id.equals(target)) hasTarget = true;
            imeContainer.addView(imeRow(entry, entry.id.equals(target)));
        }
        if (!hasTarget) {
            View row = imeRow(new ImeCatalog.Entry("", "尚未选择打字键盘",
                    true, false), false);
            row.setClickable(false);
            imeContainer.addView(row, 0);
        }

        permissionText.setText(ImeSwitch.canWrite(this)
                ? "一键切换权限：已授权"
                : "一键切换权限：未授权，将使用系统选择器");
        pathText.setText(Archiver.describe(this));
        enableBox.setChecked(Archiver.enabled(this));
    }

    private View imeRow(ImeCatalog.Entry entry, boolean selected) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(InkUi.dp(this, 12), InkUi.dp(this, 10),
                InkUi.dp(this, 12), InkUi.dp(this, 10));
        row.setBackground(InkUi.ripple(
                InkUi.shape(selected ? InkUi.ACCENT_SOFT : InkUi.SURFACE,
                        12, selected ? InkUi.ACCENT : InkUi.LINE, 1, this),
                0x22000000));
        row.setClickable(true);
        row.setOnClickListener(v -> {
            if (entry.id.isEmpty()) return;
            if (entry.enabled) {
                Prefs.setTypingIme(this, entry.id);
                refresh();
            } else {
                openSystemImeSettings();
            }
        });

        TextView mark = InkUi.text(this, selected ? "✓" : "·", 18,
                selected ? InkUi.ACCENT : InkUi.FAINT);
        mark.setGravity(Gravity.CENTER);
        row.addView(mark, new LinearLayout.LayoutParams(
                InkUi.dp(this, 30), InkUi.dp(this, 34)));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = InkUi.text(this, entry.label, 15, InkUi.INK);
        text.addView(name);
        String state;
        if (!entry.enabled) state = "未启用 · 点按前往系统设置";
        else if (selected) state = "已设为从墨入切出的键盘";
        else state = "已启用";
        text.addView(InkUi.text(this, state, 11,
                entry.enabled ? InkUi.MUTED : InkUi.DANGER));
        row.addView(text, weightLp(1));
        return row;
    }

    private String labelFor(List<ImeCatalog.Entry> entries, String id) {
        for (ImeCatalog.Entry entry : entries) {
            if (entry.id.equals(id)) return entry.label;
        }
        return null;
    }

    private void switchBackToInk() {
        if (ImeSwitch.set(this, ImeSwitch.OUR_ID)) {
            Toast.makeText(this, "已切回墨入", Toast.LENGTH_SHORT).show();
            finish();
        } else {
            openPicker();
        }
    }

    private void openPicker() {
        startActivity(new Intent(this, PickerActivity.class));
    }

    private void openSystemImeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开系统输入法设置", Toast.LENGTH_SHORT).show();
        }
    }

    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_TREE);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开目录选择器", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_TREE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        Archiver.setTreeUri(this, uri);
        Archiver.setEnabled(this, true);
        refresh();
        Toast.makeText(this, "目录已设置", Toast.LENGTH_SHORT).show();
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(InkUi.dp(this, 16), InkUi.dp(this, 16),
                InkUi.dp(this, 16), InkUi.dp(this, 16));
        card.setBackground(InkUi.shape(InkUi.SURFACE, 18,
                InkUi.LINE, 1, this));
        card.setElevation(InkUi.dp(this, 1));
        return card;
    }

    private View sectionTitle(String title, String hint) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, InkUi.dp(this, 24), 0, InkUi.dp(this, 9));
        TextView t = InkUi.text(this, title, 17, InkUi.INK);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        block.addView(t);
        block.addView(InkUi.text(this, hint, 12, InkUi.MUTED));
        return block;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = InkUi.dp(this, 8);
        return lp;
    }

    private Button actionButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(primary ? 0xFFFFFFFF : InkUi.INK);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(InkUi.dp(this, 10), 0, InkUi.dp(this, 10), 0);
        int fill = primary ? InkUi.ACCENT : 0xFFF3F4F1;
        b.setBackground(InkUi.ripple(InkUi.shape(fill, 12, this), 0x22000000));
        return b;
    }

    private LinearLayout.LayoutParams weightLp(int weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMarginEnd(InkUi.dp(this, 6));
        return lp;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }
}
