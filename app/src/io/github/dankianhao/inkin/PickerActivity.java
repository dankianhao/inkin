package io.github.dankianhao.inkin;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.inputmethod.InputMethodManager;

/**
 * 一个透明的空壳，只干一件事：弹出系统输入法选择器。
 *
 * 为什么需要它：InputMethodManager.showInputMethodPicker() 从 Service（磁贴）里调用
 * 既不报错也不显示，它需要有窗口的前台 Activity。所以磁贴先拉起这个透明页，
 * 等选择器弹出来（窗口失焦），关闭后再自己结束。
 */
public class PickerActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean lostFocus = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handler.postDelayed(() -> {
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
            } catch (Throwable t) {
                android.util.Log.e("IMTEST", "PickerActivity failed: " + t);
            }
            // 兜底：如果迟迟没有失焦事件，5 秒后自己退出
            handler.postDelayed(this::finish, 5000);
        }, 250);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            lostFocus = true;      // 选择器弹出来了
        } else if (lostFocus) {
            finish();              // 选择器关掉了
        }
    }
}

