package io.github.dankianhao.inkin;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * 输入法切换。
 *
 * 安卓的输入法选择是全局的，正常应用无权修改默认输入法（需要 WRITE_SECURE_SETTINGS）。
 * 这个权限对普通应用不可用，但可以用 adb 一次性授予：
 *
 *   adb shell pm grant io.github.dankianhao.inkin android.permission.WRITE_SECURE_SETTINGS
 *
 * 授予之后就能直接写系统设置，双向都是一步切换。
 * 没授予时 set() 会失败，调用方退回「弹系统选择器」。
 */
public class ImeSwitch {

    public static final String OUR_ID = "io.github.dankianhao.inkin/.InkImeService";

    /** 是否拥有直接修改系统默认输入法的权限。 */
    public static boolean canWrite(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 直接切到指定输入法，并确认系统设置真的发生变化。 */
    public static boolean set(Context c, String id) {
        if (!canWrite(c)) {
            android.util.Log.e("IMTEST", "ImeSwitch.set: no WRITE_SECURE_SETTINGS");
            return false;
        }
        try {
            boolean written = Settings.Secure.putString(c.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD, id);
            String actual = current(c);
            boolean ok = written && id.equals(actual);
            android.util.Log.e("IMTEST", "ImeSwitch.set target=" + id
                    + " written=" + written + " actual=" + actual + " ok=" + ok);
            return ok;
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "ImeSwitch.set failed: " + t);
            return false;
        }
    }

    public static String current(Context c) {
        try {
            return Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isOurs(Context c) {
        return OUR_ID.equals(current(c));
    }
}

