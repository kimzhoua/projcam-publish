package com.example.projcam;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 用户自选的备份文件夹（SAF 目录），负责写入、列出、删除 */
final class BackupStore {

    static final String K_TREE = "auto_backup_tree";
    static final String K_NAME = "auto_backup_tree_name";

    private BackupStore() {
    }

    static Uri tree(Context c) {
        String s = c.getSharedPreferences(AutoBackup.PREF, Context.MODE_PRIVATE)
                .getString(K_TREE, "");
        if (s == null || s.length() == 0) return null;
        try {
            return Uri.parse(s);
        } catch (Throwable t) {
            return null;
        }
    }

    static String name(Context c) {
        String n = c.getSharedPreferences(AutoBackup.PREF, Context.MODE_PRIVATE)
                .getString(K_NAME, "");
        return n == null || n.length() == 0 ? "已选文件夹" : n;
    }

    static void setTree(Context c, Uri tree) {
        String display = "已选文件夹";
        try {
            display = displayName(c, tree);
        } catch (Throwable ignored) {
        }
        c.getSharedPreferences(AutoBackup.PREF, Context.MODE_PRIVATE).edit()
                .putString(K_TREE, tree.toString())
                .putString(K_NAME, display)
                .apply();
    }

    static void clear(Context c) {
        c.getSharedPreferences(AutoBackup.PREF, Context.MODE_PRIVATE).edit()
                .remove(K_TREE).remove(K_NAME).apply();
    }

    private static Uri docUri(Context c) throws Exception {
        Uri tree = tree(c);
        if (tree == null) throw new Exception("未选择文件夹");
        String id = DocumentsContract.getTreeDocumentId(tree);
        return DocumentsContract.buildDocumentUriUsingTree(tree, id);
    }

    private static String displayName(Context c, Uri uri) {
        Cursor cur = null;
        try {
            ContentResolver cr = c.getContentResolver();
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(
                    uri, DocumentsContract.getTreeDocumentId(uri));
            cur = cr.query(doc, new String[]{
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) {
                String n = cur.getString(0);
                if (n != null && n.length() > 0) return n;
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return "已选文件夹";
    }

    static final class Entry {
        Uri uri;
        String name;
        long size;
        long time;
    }

    static List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<>();
        Uri tree = tree(c);
        if (tree == null) return out;
        Cursor cur = null;
        try {
            ContentResolver cr = c.getContentResolver();
            String docId = DocumentsContract.getTreeDocumentId(tree);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
            cur = cr.query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null);
            if (cur == null) return out;
            while (cur.moveToNext()) {
                String id = cur.getString(0);
                String name = cur.getString(1);
                if (name == null || !name.startsWith(AutoBackup.PREFIX)
                        || !name.toLowerCase().endsWith(".zip")) continue;
                Entry e = new Entry();
                e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                e.name = name;
                e.size = cur.isNull(2) ? 0 : cur.getLong(2);
                e.time = AutoBackup.timeFromName(name, cur.isNull(3) ? 0 : cur.getLong(3));
                out.add(e);
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        for (Entry e : out) {
            if (e.size <= 0) {
                long s = size(c, e.uri);
                if (s > 0) e.size = s;
            }
        }
        Collections.sort(out, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return Long.compare(b.time, a.time);
            }
        });
        return out;
    }

    static String uniqueName(Context c, String base) {
        String name = base;
        int i = 1;
        List<Entry> items = list(c);
        while (hasName(items, name)) {
            i++;
            int dot = base.toLowerCase().lastIndexOf(".zip");
            name = (dot > 0 ? base.substring(0, dot) : base) + "-" + i + ".zip";
        }
        return name;
    }

    private static boolean hasName(List<Entry> items, String name) {
        for (Entry e : items) if (e.name.equals(name)) return true;
        return false;
    }

    static Uri create(Context c, String name) throws Exception {
        ContentResolver cr = c.getContentResolver();
        Uri dest = DocumentsContract.createDocument(cr, docUri(c), "application/zip", name);
        if (dest == null) throw new Exception("文件夹不允许写入");
        return dest;
    }

    static void copyTo(Context c, File src, Uri dest) throws Exception {
        ContentResolver cr = c.getContentResolver();
        OutputStream os = cr.openOutputStream(dest, "w");
        if (os == null) throw new Exception("无法写入所选文件夹");
        FileInputStream in = new FileInputStream(src);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        in.close();
        os.flush();
        os.close();
    }

    static long size(Context c, Uri uri) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri, new String[]{
                    DocumentsContract.Document.COLUMN_SIZE}, null, null, null);
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) return cur.getLong(0);
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return -1;
    }

    static InputStream open(Context c, Uri uri) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法读取备份文件");
        return in;
    }

    static boolean delete(Context c, Uri uri) {
        try {
            return DocumentsContract.deleteDocument(c.getContentResolver(), uri);
        } catch (Throwable t) {
            return false;
        }
    }
}
