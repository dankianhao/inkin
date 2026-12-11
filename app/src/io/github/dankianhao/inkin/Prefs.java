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
}

