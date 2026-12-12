package io.github.dankianhao.inkin;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 无 ADB 权限时的可见兜底页：弹出系统输入法选择器。
 *
 * 不能使用透明空 Activity：系统可能静默拒绝 showInputMethodPicker()，
 * 用户只会看到输入框失焦、键盘消失，像页面卡死。这里始终显示可见状态，
 * 选择器没有打开时提供重试和系统设置入口。
 */
public class PickerActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean requested = false;
    private boolean pickerShown = false;
    private boolean fallbackShown = false;
    private TextView message;
    private LinearLayout actions;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding((int) (32 * d), (int) (32 * d),
                (int) (32 * d), (int) (32 * d));
        root.setBackgroundColor(Color.rgb(247, 246, 242));

        TextView title = new TextView(this);
        title.setText("选择输入法");
        title.setTextSize(24);
        title.setTextColor(Color.rgb(31, 35, 34));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        message = new TextView(this);
        message.setText("正在打开系统输入法选择器…");
        message.setTextSize(14);
        message.setTextColor(Color.rgb(92, 100, 98));
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, (int) (10 * d), 0, (int) (18 * d));
        root.addView(message);

        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setVisibility(android.view.View.GONE);

        actions.addView(button("重新打开选择器", v -> requestPicker()));
        actions.addView(button("打开系统输入法设置", v -> openImeSettings()));
        actions.addView(button("取消", v -> finish()));
        root.addView(actions, new LinearLayout.LayoutParams(
                (int) (280 * d), ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            if (!requested) {
                requested = true;
                handler.postDelayed(this::requestPicker, 180);
            } else if (pickerShown) {
                finish();
            }
        } else if (requested) {
            pickerShown = true;
        }
    }

    private void requestPicker() {
        actions.setVisibility(android.view.View.GONE);
        message.setText("正在打开系统输入法选择器…");
        pickerShown = false;
        fallbackShown = false;
        try {
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "PickerActivity failed: " + t);
        }
        handler.postDelayed(() -> {
            if (!pickerShown) showFallback();
        }, 1200);
    }

    private void showFallback() {
        if (pickerShown || fallbackShown || isFinishing()) return;
        fallbackShown = true;
        message.setText("系统选择器没有打开。可以重试，或先到系统设置中启用键盘。");
        actions.setVisibility(android.view.View.VISIBLE);
    }

    private void openImeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            finish();
        } catch (Throwable t) {
            message.setText("无法打开系统输入法设置");
        }
    }

    private Button button(String text, android.view.View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setOnClickListener(listener);
        return b;
    }
}

