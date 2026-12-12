package io.github.dankianhao.inkin;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * 通知栏磁贴：在手写板和打字键盘之间切换。
 *
 * 优先直接切（需要 WRITE_SECURE_SETTINGS，一条 adb 命令授予）。
 * 没授权时退回弹系统输入法选择器 —— 多一步点选，但不需要任何权限。
 */
public class PadTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();

        boolean ours = ImeSwitch.isOurs(this);
        boolean ok = false;

        if (ImeSwitch.canWrite(this)) {
            if (ours) {
                String typing = Prefs.typingIme(this);
                if (typing == null) {
                    Toast.makeText(this, "先在「墨入」设置里选一个打字键盘",
                            Toast.LENGTH_SHORT).show();
                    showPicker();
                    return;
                }
                ok = ImeSwitch.set(this, typing);
            } else {
                ok = ImeSwitch.set(this, ImeSwitch.OUR_ID);
            }
        }

        if (!ok) {
            // 没有 WRITE_SECURE_SETTINGS：弹系统选择器，让用户自己点一下
            showPicker();
        }
        updateTile();
    }

    private void showPicker() {
        // 从 Service 直接调 showInputMethodPicker() 不会显示，必须经由有窗口的 Activity
        Intent i = new Intent(this, PickerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(i);
            }
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "tile startActivityAndCollapse failed: " + t);
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
        }
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean ours = ImeSwitch.isOurs(this);
        tile.setState(ours ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(ours ? "切换键盘" : "切回墨入");
        tile.setIcon(Icon.createWithResource(this, R.mipmap.ic_pad));
        tile.updateTile();
    }
}




