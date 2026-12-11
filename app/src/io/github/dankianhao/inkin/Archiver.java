package io.github.dankianhao.inkin;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.TextUtils;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 把发送出去的图片留一份到用户选的目录（一般是 Obsidian vault），
 * 同时生成一个同名 markdown，带图片嵌入和一行元数据。
 *
 * 用 SAF（Storage Access Framework）：用户选一次目录，之后一直能写，不需要存储权限。
 * 只用系统 API（DocumentsContract），不依赖 AndroidX。
 */
public class Archiver {

    private static final String PREF = "archiver";
    private static final String KEY_TREE = "tree_uri";
    private static final String KEY_ENABLED = "enabled";

    /** 存档根目录名，比如 vault/手写练习/2026-12/xxx.png */
    private static final String ROOT_NAME = "手写练习";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static Uri treeUri(Context c) {
        String s = prefs(c).getString(KEY_TREE, null);
        return TextUtils.isEmpty(s) ? null : Uri.parse(s);
    }

    public static void setTreeUri(Context c, Uri uri) {
        prefs(c).edit().putString(KEY_TREE, uri == null ? null : uri.toString()).apply();
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, false) && treeUri(c) != null;
    }

    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_ENABLED, on).apply();
    }

    /**
     * 存档。必须在后台线程调用。
     *
     * @return 成功时返回生成的文件名（不含扩展名），失败返回 null
     */
    public static String save(Context ctx, Bitmap bmp, String targetApp) {
        Uri tree = treeUri(ctx);
        if (tree == null || bmp == null) return null;

        try {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            Uri rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, rootId);

            Date now = new Date();
            String month = new SimpleDateFormat("yyyy-MM", Locale.US).format(now);
            String name = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now);

            // 用户选的目录如果本身就叫「手写练习」，就直接用它，避免套出两层同名目录
            String picked = displayName(ctx, rootDoc);
            android.util.Log.e("IMTEST", "archive: picked=" + picked + " rootDoc=" + rootDoc);
            Uri dir;
            if (ROOT_NAME.equals(picked)) {
                dir = rootDoc;
            } else {
                dir = ensureDir(ctx, tree, rootDoc, ROOT_NAME);
                if (dir == null) {
                    // 有的文件管理器不让在选中目录下建子目录，退回直接写选中的目录
                    android.util.Log.e("IMTEST", "archive: create ROOT_NAME failed, fallback to picked dir");
                    dir = rootDoc;
                }
            }
            Uri monthDir = ensureDir(ctx, tree, dir, month);
            if (monthDir == null) {
                android.util.Log.e("IMTEST", "archive: create month dir failed, fallback to parent");
                monthDir = dir;
            }

            Uri png = DocumentsContract.createDocument(ctx.getContentResolver(), monthDir, "image/png", name + ".png");
            if (png == null) return null;
            try (OutputStream out = ctx.getContentResolver().openOutputStream(png)) {
                if (out == null) return null;
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            }

            appendToDailyNote(ctx, tree, monthDir, now, name, targetApp);
            return name;
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "archive failed: " + t);
            return null;
        }
    }

    /**
     * 追加到当天笔记（一天一个 md）。
     * 没有就新建，有就把新条目接在后面。
     */
    private static void appendToDailyNote(Context ctx, Uri tree, Uri monthDir, Date now,
                                          String imageName, String targetApp) {
        try {
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now);
            String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(now);
            String noteName = day + ".md";

            String block = "![[" + imageName + ".png]]\n\n"
                    + stamp + " · 发给 " + (targetApp == null ? "?" : targetApp) + "\n";

            Uri note = findChild(ctx, tree, monthDir, noteName);
            String body;
            if (note == null) {
                note = DocumentsContract.createDocument(ctx.getContentResolver(),
                        monthDir, "text/markdown", noteName);
                if (note == null) {
                    android.util.Log.e("IMTEST", "archive: create daily note failed");
                    return;
                }
                body = "# " + day + "\n\n" + block;
            } else {
                String old = readAll(ctx, note);
                body = (old == null ? "" : old) + "\n" + block;
            }

            try (OutputStream out = ctx.getContentResolver().openOutputStream(note, "wt")) {
                if (out != null) out.write(body.getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "archive: daily note failed: " + t);
        }
    }

    private static String readAll(Context ctx, Uri doc) {
        try (java.io.InputStream in = ctx.getContentResolver().openInputStream(doc)) {
            if (in == null) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static Uri ensureDir(Context ctx, Uri tree, Uri parent, String name) {
        Uri found = findChild(ctx, tree, parent, name);
        if (found != null) return found;
        try {
            return DocumentsContract.createDocument(
                    ctx.getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
        } catch (Throwable t) {
            android.util.Log.e("IMTEST", "createDir failed: " + t);
            return null;
        }
    }

    private static String displayName(Context ctx, Uri doc) {
        try (Cursor c = ctx.getContentResolver().query(doc,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Uri findChild(Context ctx, Uri tree, Uri parent, String name) {
        String parentId = DocumentsContract.getDocumentId(parent);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        try (Cursor c = ctx.getContentResolver().query(children,
                new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                null, null, null)) {
            while (c != null && c.moveToNext()) {
                if (name.equals(c.getString(1))) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 当前存档目录的可读描述，给设置页显示。 */
    public static String describe(Context c) {
        Uri tree = treeUri(c);
        if (tree == null) return "未选择目录";
        try {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            return rootId + "/" + ROOT_NAME;
        } catch (Throwable t) {
            return tree.toString();
        }
    }
}





