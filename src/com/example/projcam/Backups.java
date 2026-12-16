package com.example.projcam;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 整个 App 的数据备份 / 恢复：全部项目（照片、文档、备注、回收站）+ 部分设置 */
final class Backups {

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "backup");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File projectsDir(Context c) {
        return new File(c.getFilesDir(), "projects");
    }

    /** 导出指定项目的数据为一个 zip */
    static File exportAll(Context c, List<File> dirs) throws Exception {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                java.util.Locale.CHINA).format(new java.util.Date());
        File out = new File(dir(c), "分类相机备份-" + stamp + ".zip");
        writeZip(c, out, dirs, new ArrayList<File>());
        return out;
    }

    /** 自动备份：全部在用项目 + 全部归档项目 */
    static File exportFull(Context c, File out) throws Exception {
        List<File> active = new ArrayList<>();
        File[] fs = projectsDir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.isDirectory()) active.add(f);
        List<File> archived = new ArrayList<>();
        File[] as = Store.archiveRoot(c).listFiles();
        if (as != null) for (File f : as) if (f.isDirectory()) archived.add(f);
        writeZip(c, out, active, archived);
        return out;
    }

    private static void writeZip(Context c, File out, List<File> active,
                                 List<File> archived) throws Exception {
        File parent = out.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out));
        zos.setLevel(1); // 照片本身已压缩，低压缩率更快
        int count = 0;
        for (File d : active) {
            if (!d.isDirectory()) continue;
            count++;
            addDir(zos, d, "projects/" + d.getName() + "/");
        }
        int arc = 0;
        for (File d : archived) {
            if (!d.isDirectory()) continue;
            arc++;
            addDir(zos, d, "archive/" + d.getName() + "/");
        }
        zos.putNextEntry(new ZipEntry("prefs.json"));
        zos.write(prefsJson(c).getBytes("UTF-8"));
        zos.closeEntry();

        zos.putNextEntry(new ZipEntry("manifest.json"));
        JSONObject m = new JSONObject();
        m.put("app", "分类相机");
        m.put("time", System.currentTimeMillis());
        m.put("projects", count);
        m.put("archived", arc);
        zos.write(m.toString().getBytes("UTF-8"));
        zos.closeEntry();
        zos.close();
    }

    static File exportAll(Context c) throws Exception {
        List<File> all = new ArrayList<>();
        File[] fs = projectsDir(c).listFiles();
        if (fs != null) {
            for (File f : fs) if (f.isDirectory()) all.add(f);
        }
        return exportAll(c, all);
    }

    private static void addDir(ZipOutputStream zos, File dir, String prefix) throws Exception {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                addDir(zos, f, prefix + f.getName() + "/");
            } else {
                zos.putNextEntry(new ZipEntry(prefix + f.getName()));
                FileInputStream in = new FileInputStream(f);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                in.close();
                zos.closeEntry();
            }
        }
    }

    /** 只备份显示类设置，锁与密码不备份，避免新机被锁住 */
    private static String prefsJson(Context c) {
        SharedPreferences sp = c.getSharedPreferences("projcam", Context.MODE_PRIVATE);
        JSONObject o = new JSONObject();
        try {
            o.put("night_mode", sp.getInt("night_mode", 0));
            o.put("use_system_camera", sp.getBoolean("use_system_camera", false));
            o.put("shutter_sound", sp.getBoolean("shutter_sound", true));
            o.put("newest_first", sp.getBoolean("newest_first", true));
            o.put("finger_lock", false);
        } catch (Throwable ignored) {
        }
        return o.toString();
    }

    /** 恢复：合并导入，已存在的同名项目跳过 */
    static int[] importAll(Context c, InputStream in) throws Exception {
        File tmp = new File(dir(c), "incoming.zip");
        FileOutputStream fos = new FileOutputStream(tmp);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
        fos.close();

        int projects = 0;
        int skipped = 0;
        File proj = projectsDir(c);
        if (!proj.exists()) proj.mkdirs();

        ZipFile zf = new ZipFile(tmp);
        try {
            List<String> roots = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (name.startsWith("projects/")) {
                    String rest = name.substring("projects/".length());
                    int slash = rest.indexOf('/');
                    String id = slash < 0 ? rest : rest.substring(0, slash);
                    if (id.length() > 0 && !roots.contains(id)) roots.add(id);
                }
            }

            if (roots.isEmpty()) throw new Exception("这不是分类相机的备份文件（没有找到项目）");

            for (String id : roots) {
                File target = new File(proj, id);
                if (target.exists()) {
                    skipped++;
                    continue;
                }
                target.mkdirs();
                Enumeration<? extends ZipEntry> e2 = zf.entries();
                String prefix = "projects/" + id + "/";
                while (e2.hasMoreElements()) {
                    ZipEntry e = e2.nextElement();
                    if (!e.getName().startsWith(prefix) || e.isDirectory()) continue;
                    String rel = e.getName().substring(prefix.length());
                    if (rel.contains("..")) continue;   // 防路径穿越
                    File dest = new File(target, rel);
                    File parent = dest.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    InputStream is = zf.getInputStream(e);
                    FileOutputStream os = new FileOutputStream(dest);
                    byte[] b = new byte[8192];
                    int r;
                    while ((r = is.read(b)) > 0) os.write(b, 0, r);
                    is.close();
                    os.close();
                }
                projects++;
            }

            // 设置
            ZipEntry pe = zf.getEntry("prefs.json");
            if (pe != null) {
                InputStream is = zf.getInputStream(pe);
                byte[] b = new byte[(int) Math.min(pe.getSize(), 4096)];
                int len = is.read(b);
                is.close();
                if (len > 0) {
                    JSONObject o = new JSONObject(new String(b, 0, len, "UTF-8"));
                    SharedPreferences.Editor ed = c.getSharedPreferences("projcam",
                            Context.MODE_PRIVATE).edit();
                    if (o.has("night_mode")) ed.putInt("night_mode", o.optInt("night_mode", 0));
                    if (o.has("use_system_camera"))
                        ed.putBoolean("use_system_camera", o.optBoolean("use_system_camera", false));
                    if (o.has("shutter_sound"))
                        ed.putBoolean("shutter_sound", o.optBoolean("shutter_sound", true));
                    if (o.has("newest_first"))
                        ed.putBoolean("newest_first", o.optBoolean("newest_first", true));
                    ed.apply();
                }
            }
        } finally {
            zf.close();
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        return new int[]{projects, skipped};
    }

    /**
     * 补齐式恢复：备份里有的项目/文件，本机缺什么补什么；已存在的文件不覆盖。
     * 返回 {新增项目数, 补回文件数}
     */
    static int[] restoreMissing(Context c, InputStream in) throws Exception {
        File tmp = new File(dir(c), "restore-incoming.zip");
        FileOutputStream fos = new FileOutputStream(tmp);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
        fos.close();

        int addedProjects = 0;
        int restoredFiles = 0;
        File proj = projectsDir(c);
        if (!proj.exists()) proj.mkdirs();
        File arc = Store.archiveRoot(c);

        ZipFile zf = new ZipFile(tmp);
        try {
            List<String> roots = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String name = en.nextElement().getName();
                String type = null;
                String rest = null;
                if (name.startsWith("projects/")) {
                    type = "projects";
                    rest = name.substring("projects/".length());
                } else if (name.startsWith("archive/")) {
                    type = "archive";
                    rest = name.substring("archive/".length());
                }
                if (type == null) continue;
                int slash = rest.indexOf('/');
                String id = slash < 0 ? rest : rest.substring(0, slash);
                if (id.length() == 0 || id.contains("..")) continue;
                String key = type + "/" + id;
                if (!roots.contains(key)) roots.add(key);
            }
            if (roots.isEmpty()) throw new Exception("这不是分类相机的备份文件（没有找到项目）");

            for (String key : roots) {
                int slash = key.indexOf('/');
                String type = key.substring(0, slash);
                String id = key.substring(slash + 1);
                File target = new File("archive".equals(type) ? arc : proj, id);
                File other = new File("archive".equals(type) ? proj : arc, id);
                if (!target.exists() && other.exists()) continue; // 同一个项目已挪到另一边
                boolean fresh = !target.exists();
                if (fresh) {
                    if (!target.mkdirs()) continue;
                    addedProjects++;
                }
                if (!target.isDirectory()) continue;

                String prefix = type + "/" + id + "/";
                Enumeration<? extends ZipEntry> e2 = zf.entries();
                while (e2.hasMoreElements()) {
                    ZipEntry e = e2.nextElement();
                    if (!e.getName().startsWith(prefix) || e.isDirectory()) continue;
                    String rel = e.getName().substring(prefix.length());
                    if (rel.length() == 0 || rel.contains("..")) continue;
                    File dest = new File(target, rel);
                    if (dest.exists()) {
                        // 文档/回收站的目录索引、备注是「增量合并」：补上备份里有、当前缺的条目
                        if ("notes.json".equals(rel) || "docs/meta.json".equals(rel)
                                || "trash/meta.json".equals(rel)) {
                            try {
                                InputStream is = zf.getInputStream(e);
                                mergeJson(dest, is, rel);
                                is.close();
                            } catch (Throwable ignored) {
                            }
                        }
                        continue;
                    }
                    File parent = dest.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    InputStream is = zf.getInputStream(e);
                    FileOutputStream os = new FileOutputStream(dest);
                    byte[] b = new byte[8192];
                    int r;
                    while ((r = is.read(b)) > 0) os.write(b, 0, r);
                    is.close();
                    os.close();
                    restoredFiles++;
                }
            }
        } finally {
            zf.close();
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        return new int[]{addedProjects, restoredFiles};
    }

    private static String readString(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static void mergeJson(File dest, InputStream incoming, String rel)
            throws Exception {
        String curText = readString(new FileInputStream(dest));
        String inText = readString(incoming);
        if ("notes.json".equals(rel)) {
            JSONObject cur = new JSONObject(curText);
            JSONObject in = new JSONObject(inText);
            java.util.Iterator<String> keys = in.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!cur.has(k) && in.optString(k).length() > 0) cur.put(k, in.get(k));
            }
            FileOutputStream out = new FileOutputStream(dest);
            out.write(cur.toString().getBytes("UTF-8"));
            out.close();
        } else {
            JSONArray cur = new JSONArray(curText);
            JSONArray in = new JSONArray(inText);
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < cur.length(); i++) {
                JSONObject o = cur.optJSONObject(i);
                if (o != null) ids.add(o.optString("id"));
            }
            for (int i = 0; i < in.length(); i++) {
                JSONObject o = in.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id");
                if (id.length() > 0 && !ids.contains(id)) {
                    cur.put(o);
                    ids.add(id);
                }
            }
            FileOutputStream out = new FileOutputStream(dest);
            out.write(cur.toString().getBytes("UTF-8"));
            out.close();
        }
    }

    static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
