package io.github.dankianhao.inkin;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * 设置页，两件事：
 *   1. 存档目录（选一次，之后自动存档）
 *   2. 键盘切换：指定「打字键盘」，并提供一个切回手写板的入口
 */
public class SettingsActivity extends Activity {

    private static final int REQ_TREE = 1001;
    private static final String OUR_ID = "io.github.dankianhao.inkin/.InkImeService";

    private TextView pathText;
    private CheckBox enableBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTheme(android.R.style.Theme_DeviceDefault_Light);

        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (20 * d), (int) (24 * d), (int) (20 * d), (int) (24 * d));

        // ---------------- 键盘 ----------------
        TextView title = new TextView(this);
        title.setText("键盘切换");
        title.setTextSize(20);
        root.addView(title);

        TextView kbDesc = new TextView(this);
        kbDesc.setText("手写板是输入法，接管了系统键盘。打字时点手写板上的「⌨」一键切走；"
                + "要切回来，用下面的按钮。\n选一个你平时打字的键盘：");
        kbDesc.setTextSize(13);
        kbDesc.setPadding(0, (int) (8 * d), 0, (int) (10 * d));
        root.addView(kbDesc);

        addImeList(root, d);

        Button back = new Button(this);
        back.setText("切回手写板");
        back.setOnClickListener(v -> switchBack());
        root.addView(back, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---------------- 存档 ----------------
        TextView title2 = new TextView(this);
        title2.setText("\n手写存档");
        title2.setTextSize(20);
        root.addView(title2);

        TextView desc = new TextView(this);
        desc.setText("每次把手写发给 AI 之后，在这里留一份原件，并记录到当天的笔记。");
        desc.setTextSize(13);
        desc.setPadding(0, (int) (8 * d), 0, (int) (10 * d));
        root.addView(desc);

        TextView label = new TextView(this);
        label.setText("当前目录");
        label.setTextSize(13);
        root.addView(label);

        pathText = new TextView(this);
        pathText.setTextSize(13);
        pathText.setPadding(0, (int) (4 * d), 0, (int) (10 * d));
        root.addView(pathText);

        Button pick = new Button(this);
        pick.setText("选择目录…");
        pick.setOnClickListener(v -> pickTree());
        root.addView(pick, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        enableBox = new CheckBox(this);
        enableBox.setText("发送后自动存档");
        enableBox.setTextSize(14);
        enableBox.setOnCheckedChangeListener((b, checked) -> {
            if (checked && Archiver.treeUri(this) == null) {
                b.setChecked(false);
                Toast.makeText(this, "先选一个目录", Toast.LENGTH_SHORT).show();
                return;
            }
            Archiver.setEnabled(this, checked);
        });
        root.addView(enableBox);

        TextView hint = new TextView(this);
        hint.setText("\n存下来的结构：\n  你选的目录 / 手写练习 / 2026-12 / 20261211-203015.png\n"
                + "  每天一个笔记：2026-12-11.md，新条目自动追加在后面");
        hint.setTextSize(12);
        hint.setGravity(Gravity.START);
        root.addView(hint);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        refresh();

        // 磁贴没有切换权限时拉起的：弹系统选择器，不留界面
        Intent it0 = getIntent();
        if (it0 != null && "picker".equals(it0.getStringExtra("do"))) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showInputMethodPicker();
                } catch (Throwable ignored) {
                }
                finish();
            }, 200);
            return;
        }

        // 从桌面快捷方式进来：直接切换，不留界面
        Intent it = getIntent();
        if (it != null && "back_to_pad".equals(it.getStringExtra("do"))) {
            boolean ok = ImeSwitch.set(this, OUR_ID);
            Toast.makeText(this, ok ? "已切回手写板" : "没有切换权限（需要用 adb 授权）",
                    Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    /** 列出除我们以外的已启用输入法，点一下设为打字键盘。 */
    private void addImeList(LinearLayout root, float d) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null) return;
        List<InputMethodInfo> list = imm.getEnabledInputMethodList();
        String current = Prefs.typingIme(this);

        for (InputMethodInfo info : list) {
            String id = info.getId();
            if (OUR_ID.equals(id)) continue;

            String label = info.loadLabel(getPackageManager()).toString();

            Button b = new Button(this);
            b.setText((id.equals(current) ? "✓ " : "　") + label);
            b.setAllCaps(false);
            b.setTextSize(14);
            b.setOnClickListener(v -> {
                Prefs.setTypingIme(this, id);
                Toast.makeText(this, "打字键盘设为：" + label, Toast.LENGTH_SHORT).show();
                recreate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = (int) (4 * d);
            root.addView(b, lp);
        }
    }

    /**
     * 切回手写板。
     * 非当前输入法未必有权直接设置，所以先试 setInputMethod，失败再弹系统选择器。
     */
    private void switchBack() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null) return;

        boolean triedNow = ImeSwitch.set(this, OUR_ID);
        if (!triedNow) {
            try {
                android.os.IBinder token = getWindow().getDecorView().getWindowToken();
                imm.setInputMethod(token, OUR_ID);
                triedNow = true;
            } catch (Throwable t) {
                android.util.Log.e("IMTEST", "setInputMethod from activity failed: " + t);
            }
        }
        final boolean tried = triedNow;

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            String cur = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            if (!OUR_ID.equals(cur)) {
                if (!tried) {
                    Toast.makeText(this, "直接切换被拒绝，请在选择器里选「IME测试」",
                            Toast.LENGTH_LONG).show();
                }
                try {
                    imm.showInputMethodPicker();
                } catch (Throwable ignored) {
                }
            } else {
                Toast.makeText(this, "已切回手写板", Toast.LENGTH_SHORT).show();
            }
        }, 400);
    }

    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_TREE);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开目录选择器: " + t, Toast.LENGTH_LONG).show();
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
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        Archiver.setTreeUri(this, uri);
        Archiver.setEnabled(this, true);
        refresh();
        Toast.makeText(this, "目录已设置，之后发图会自动存档", Toast.LENGTH_SHORT).show();
    }

    private void refresh() {
        pathText.setText(Archiver.describe(this));
        enableBox.setChecked(Archiver.enabled(this));
    }
}





