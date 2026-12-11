package io.github.dankianhao.inkin;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 把 cacheDir 里的图片以 content:// 形式暴露出去。
 *
 * 重要：**每次发送必须用不同的文件名**。
 * 早期版本固定用 ime-test.png，URI 永远不变，Muse / DeepSeek 会把 URI 当图片标识
 * 缓存起来，于是第二次发送永远拿到第一张图。
 */
public class ImageProvider extends ContentProvider {

    public static final String AUTHORITY = "io.github.dankianhao.inkin.img";

    public static Uri uriFor(String name) {
        return Uri.parse("content://" + AUTHORITY + "/" + name);
    }

    public static File fileFor(Context ctx, String name) {
        return new File(ctx.getCacheDir(), name);
    }

    public static String nameFor(Uri uri) {
        String n = uri.getLastPathSegment();
        return n == null ? "" : n;
    }

    /** 只允许简单文件名，挡住 ../ 之类。 */
    private static boolean safe(String name) {
        return name != null && name.length() > 0 && name.length() < 96
                && name.matches("[A-Za-z0-9._-]+");
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = nameFor(uri);
        if (!safe(name)) throw new FileNotFoundException("bad name: " + name);
        File f = fileFor(getContext(), name);
        if (!f.exists()) throw new FileNotFoundException(f.getAbsolutePath());
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        String name = nameFor(uri);
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        File f = safe(name) ? fileFor(getContext(), name) : null;
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = name;
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f != null && f.exists() ? f.length() : 0;
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}

