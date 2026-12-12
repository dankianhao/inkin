package io.github.dankianhao.inkin;

import android.content.Context;
import android.content.SharedPreferences;

/** 一点全局设置，和存档分开存。 */
public class Prefs {

    private static final String FILE = "app";
    private static final String KEY_TYPING_IME = "typing_ime";

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 用户指定的「打字键盘」id，比如 com.iflytek.inputmethod.miui/.FlyIME */
    public static String typingIme(Context c) {
        return p(c).getString(KEY_TYPING_IME, null);
    }

    public static void setTypingIme(Context c, String id) {
        p(c).edit().putString(KEY_TYPING_IME, id).apply();
    }

    // ---------------- 面板形态与位置 ----------------

    /** 记住悬浮还是贴底、以及悬浮面板的位置和大小。 */
    public static void savePanel(Context c, boolean floating, int x, int y, int w, int h) {
        p(c).edit()
                .putBoolean("floating", floating)
                .putInt("px", x)
                .putInt("py", y)
                .putInt("pw", w)
                .putInt("ph", h)
                .apply();
    }

    public static boolean floating(Context c) {
        return p(c).getBoolean("floating", false);
    }

    public static int panelX(Context c) {
        return p(c).getInt("px", -1);
    }

    public static int panelY(Context c) {
        return p(c).getInt("py", -1);
    }

    public static int panelW(Context c) {
        return p(c).getInt("pw", -1);
    }

    public static int panelH(Context c) {
        return p(c).getInt("ph", -1);
    }
}


