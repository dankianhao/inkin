package io.github.dankianhao.inkin;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputContentInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

/**
 * 存图 + 发送。键盘壳和悬浮窗壳共用这一份逻辑。
 */
public class Sender {

    /** 存成一张新图，返回它专属的 URI（每次换名字，避免消费方按 URI 缓存旧图）。 */
    public static Uri saveNew(Context ctx, android.graphics.Bitmap bmp) {
        String name = "hw-" + System.currentTimeMillis() + ".png";
        File f = ImageProvider.fileFor(ctx, name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
        } catch (Exception e) {
            return null;
        }
        cleanup(ctx);
        return ImageProvider.uriFor(name);
    }

    private static void cleanup(Context ctx) {
        try {
            File[] all = ctx.getCacheDir().listFiles();
            if (all == null || all.length <= 8) return;
            Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (int i = 0; i < all.length - 8; i++) {
                if (all[i].getName().startsWith("hw-")) all[i].delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean putClipboard(Context ctx, Uri uri) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            ClipData clip = ClipData.newUri(ctx.getContentResolver(), "handwriting", uri);
            cm.setPrimaryClip(clip);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean commitContent(InputConnection ic, Uri uri) {
        if (ic == null) return false;
        ClipDescription desc = new ClipDescription("handwriting", new String[]{"image/png"});
        InputContentInfo info = new InputContentInfo(uri, desc, null);
        return ic.commitContent(info, 0, null);
    }

    public static boolean sendCtrlV(InputConnection ic) {
        if (ic == null) return false;
        long t = android.os.SystemClock.uptimeMillis();
        int meta = KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        ic.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT, 0, meta));
        ic.sendKeyEvent(new KeyEvent(t, t + 5, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0, meta));
        ic.sendKeyEvent(new KeyEvent(t, t + 15, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_V, 0, meta));
        ic.sendKeyEvent(new KeyEvent(t, t + 25, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT, 0, meta));
        return true;
    }

    /** 豆包的直传会谎报成功，其他一律走按键。 */
    public static boolean commitFirst(String pkg) {
        return pkg != null && pkg.startsWith("com.larus");
    }
}

