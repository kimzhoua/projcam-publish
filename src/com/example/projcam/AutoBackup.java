package com.example.projcam;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 定时自动备份：JobScheduler 周期任务，备份全部项目（含归档），按份数轮换 */
final class AutoBackup {

    static final String PREF = "projcam";
    static final String K_ENABLED = "auto_backup_enabled";
    static final String K_DAYS = "auto_backup_days";
    static final String K_KEEP = "auto_backup_keep";
    static final String PREFIX = "分类相机自动备份-";
    static final int JOB_ID = 9201;

    private static final Object LOCK = new Object();

    private AutoBackup() {
    }

    static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(K_ENABLED, false);
    }

    static int periodDays(Context c) {
        int d = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(K_DAYS, 1);
        return (d == 3 || d == 7) ? d : 1;
    }

    static int keepCount(Context c) {
        int k = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(K_KEEP, 5);
        if (k < 1) k = 1;
        if (k > 30) k = 30;
        return k;
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "backups");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            js.cancel(JOB_ID);
            if (!isEnabled(c)) return;

            long days = periodDays(c);
            long interval = days * 24L * 60L * 60L * 1000L;
            long flex = Math.min(6L * 60L * 60L * 1000L, interval / 4);
            if (flex < 5L * 60L * 1000L) flex = 5L * 60L * 1000L;

            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(c, BackupJobService.class))
                    .setPersisted(true)
                    .setPeriodic(interval, flex)
                    .setRequiresCharging(false)
                    .setRequiresDeviceIdle(false)
                    .build();
            js.schedule(job);
        } catch (Throwable ignored) {
        }
    }

    /** 启动时只补排缺失的任务，避免每次打开 App 都把周期重置 */
    static void ensureScheduled(Context c) {
        if (!isEnabled(c)) return;
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            if (js.getPendingJob(JOB_ID) == null) schedule(c);
        } catch (Throwable t) {
            schedule(c);
        }
    }

    static void cancel(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Throwable ignored) {
        }
    }

    static String locationLabel(Context c) {
        Uri tree = BackupStore.tree(c);
        if (tree == null) return "备份位置：App 内部存储（点击选择文件夹）";
        return "备份位置：" + BackupStore.name(c) + "（点击更换）";
    }

    /** 立即备份一份；优先写入用户选择的文件夹，失败则退回 App 内部 */
    static Item runNow(Context c) throws Exception {
        synchronized (LOCK) {
            File d = dir(c);
            File[] olds = d.listFiles();
            if (olds != null) {
                for (File old : olds) {
                    if (old.isFile() && old.getName().endsWith(".part")) {
                        //noinspection ResultOfMethodCallIgnored
                        old.delete();
                    }
                }
            }

            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA)
                    .format(new Date());
            File out = new File(d, PREFIX + stamp + ".zip");
            while (out.exists()) {
                out = new File(d, PREFIX + stamp + "-" + System.currentTimeMillis() + ".zip");
            }
            File part = new File(out.getAbsolutePath() + ".part");
            try {
                Backups.exportFull(c, part);
            } catch (Throwable t) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw t instanceof Exception ? (Exception) t : new Exception(t);
            }

            int[] counts = countsOf(part);
            long size = part.length();
            Item it = new Item();
            it.name = out.getName();
            it.size = size;
            it.time = timeFromName(out.getName(), System.currentTimeMillis());
            it.projects = counts[0];
            it.archived = counts[1];

            if (BackupStore.tree(c) != null) {
                Uri dest = null;
                try {
                    String name = BackupStore.uniqueName(c, out.getName());
                    dest = BackupStore.create(c, name);
                    BackupStore.copyTo(c, part, dest);
                    long got = BackupStore.size(c, dest);
                    if (got > 0 && got != size) throw new Exception("写入不完整");
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    it.uri = dest;
                    it.name = name;
                    it.external = true;
                    prune(c, keepCount(c));
                    return it;
                } catch (Throwable t) {
                    if (dest != null) BackupStore.delete(c, dest);
                    it.fallback = true;
                }
            }

            if (!part.renameTo(out)) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw new Exception("无法写入备份文件");
            }
            it.file = out;
            it.size = out.length();
            prune(c, keepCount(c));
            return it;
        }
    }

    /** 内部 + 所选文件夹按时间合并后，只保留最近 keep 份 */
    static void prune(Context c, int keep) {
        List<Item> items = list(c);
        for (int i = keep; i < items.size(); i++) {
            delete(c, items.get(i));
        }
    }

    static void pruneInternal(Context c, int keep) {
        List<Item> items = listInternal(c);
        for (int i = keep; i < items.size(); i++) {
            //noinspection ResultOfMethodCallIgnored
            items.get(i).file.delete();
        }
    }

    static void pruneExternal(Context c, int keep) {
        List<BackupStore.Entry> items = BackupStore.list(c);
        for (int i = keep; i < items.size(); i++) {
            BackupStore.delete(c, items.get(i).uri);
        }
    }

    static final class Item {
        File file;          // App 内部备份
        Uri uri;            // 用户文件夹里的备份
        String name;
        long size;
        long time;
        int projects = -1;
        int archived;
        boolean external;
        boolean fallback;   // 选了文件夹但写入失败，已退回内部
    }

    static List<Item> list(Context c) {
        List<Item> out = listInternal(c);
        for (BackupStore.Entry e : BackupStore.list(c)) {
            Item it = new Item();
            it.uri = e.uri;
            it.name = e.name;
            it.size = e.size;
            it.time = e.time;
            it.external = true;
            out.add(it);
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return Long.compare(b.time, a.time);
            }
        });
        return out;
    }

    static List<Item> listInternal(Context c) {
        List<Item> out = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            if (!f.isFile() || !f.getName().endsWith(".zip")) continue;
            Item it = new Item();
            it.file = f;
            it.name = f.getName();
            it.size = f.length();
            it.time = timeFromName(f.getName(), f.lastModified());
            int[] counts = countsOf(f);
            it.projects = counts[0];
            it.archived = counts[1];
            out.add(it);
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return Long.compare(b.time, a.time);
            }
        });
        return out;
    }

    static long timeFromName(String name, long fallback) {
        try {
            String s = name.substring(PREFIX.length());
            if (s.length() >= 15) s = s.substring(0, 15);
            return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).parse(s).getTime();
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static int[] countsOf(File f) {
        int[] r = new int[]{0, 0};
        try {
            ZipFile zf = new ZipFile(f);
            try {
                ZipEntry e = zf.getEntry("manifest.json");
                if (e == null) return r;
                InputStream in = zf.getInputStream(e);
                byte[] b = new byte[(int) Math.min(Math.max(e.getSize(), 0), 4096)];
                int len = in.read(b);
                in.close();
                if (len <= 0) return r;
                JSONObject o = new JSONObject(new String(b, 0, len, "UTF-8"));
                r[0] = o.optInt("projects", 0);
                r[1] = o.optInt("archived", 0);
            } finally {
                zf.close();
            }
        } catch (Throwable ignored) {
        }
        return r;
    }

    static InputStream open(Context c, Item it) throws Exception {
        if (it.uri != null) return BackupStore.open(c, it.uri);
        return new FileInputStream(it.file);
    }

    /** 分享前把外部备份复制到缓存，交给 PhotoProvider */
    static File materialize(Context c, Item it) throws Exception {
        if (it.file != null) return it.file;
        File tmp = new File(c.getCacheDir(), "share-" + it.name);
        InputStream in = open(c, it);
        FileOutputStream out = new FileOutputStream(tmp);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
        return tmp;
    }

    static boolean delete(Context c, Item it) {
        if (it.uri != null) return BackupStore.delete(c, it.uri);
        return it.file != null && it.file.delete();
    }

    /** 设置页副标题：最近一次备份 + 份数 */
    static String summary(Context c) {
        List<Item> items = list(c);
        if (items.isEmpty()) return "还没有自动备份，开启后系统会在空闲时执行";
        Item it = items.get(0);
        String when = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                .format(new Date(it.time));
        String content;
        if (it.projects >= 0) {
            content = it.projects + " 个项目"
                    + (it.archived > 0 ? " + " + it.archived + " 个归档" : "");
        } else {
            content = sizeText(it.size);
        }
        return "最近 " + when + " · " + content + " · 共 " + items.size() + " 份";
    }

    private static String sizeText(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.CHINA, "%.1f MB", bytes / 1024.0 / 1024.0);
        }
        return Math.max(1, bytes / 1024) + " KB";
    }
}
