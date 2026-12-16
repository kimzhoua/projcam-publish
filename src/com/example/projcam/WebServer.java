package com.example.projcam;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.wifi.WifiManager;
import android.text.TextUtils;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 局域网 Web 端：电脑浏览器打开，按 App 里同样的项目/文件夹结构浏览照片、看备注、直接下载。
 * 纯 ServerSocket 实现，不依赖第三方库；只在 App 进程存活期间有效。
 */
final class WebServer {

    private static volatile WebServer running;
    private static volatile int port = 0;

    private final Context ctx;
    private final ServerSocket server;
    private volatile boolean stopped;

    private WebServer(Context c, ServerSocket s) {
        this.ctx = c.getApplicationContext();
        this.server = s;
    }

    static boolean isRunning() {
        return running != null;
    }

    static String url(Context c) {
        int p = port;
        if (p <= 0) p = 8080;
        String ip = lanIp(c);
        return "http://" + (ip == null ? "手机IP" : ip) + ":" + p + "/";
    }

    static synchronized String start(Context c) throws IOException {
        if (running != null) return url(c);
        ServerSocket ss = null;
        int p = 0;
        for (int i = 8080; i <= 8090; i++) {
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(i));
                p = i;
                break;
            } catch (IOException e) {
                try {
                    if (ss != null) ss.close();
                } catch (Throwable ignored) {
                }
                ss = null;
            }
        }
        if (ss == null) throw new IOException("8080-8090 端口都被占用");
        port = p;
        final WebServer ws = new WebServer(c, ss);
        running = ws;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                ws.loop();
            }
        }, "projcam-web");
        t.setDaemon(true);
        t.start();
        return url(c);
    }

    static synchronized void stop() {
        WebServer ws = running;
        running = null;
        if (ws != null) ws.shutdown();
    }

    private void shutdown() {
        stopped = true;
        try {
            server.close();
        } catch (Throwable ignored) {
        }
    }

    private void loop() {
        while (!stopped) {
            try {
                final Socket s = server.accept();
                Thread th = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(s);
                    }
                }, "projcam-web-conn");
                th.setDaemon(true);
                th.start();
            } catch (Throwable t) {
                if (stopped) break;
            }
        }
    }

    // ===================== 请求处理 =====================

    private void handle(Socket s) {
        try {
            s.setSoTimeout(15000);
            InputStream in = s.getInputStream();
            String head = readHead(in);
            if (head == null) {
                s.close();
                return;
            }
            String firstLine = head.split("\r\n")[0];
            String[] parts = firstLine.split(" ");
            if (parts.length < 2) {
                s.close();
                return;
            }
            String target = parts[1];
            String path = target;
            Map<String, String> q = new HashMap<String, String>();
            int qi = target.indexOf('?');
            if (qi >= 0) {
                path = target.substring(0, qi);
                q = parseQuery(target.substring(qi + 1));
            }

            OutputStream out = new BufferedOutputStream(s.getOutputStream());
            if (path.equals("/") || path.equals("/index.html")) {
                sendHtml(out, pageProjects());
            } else if (path.equals("/p")) {
                sendHtml(out, pageProject(q.get("d"), q.get("f")));
            } else if (path.equals("/img")) {
                sendImage(out, q.get("d"), q.get("f"), false);
            } else if (path.equals("/dl")) {
                sendImage(out, q.get("d"), q.get("f"), true);
            } else if (path.equals("/zip")) {
                sendZip(out, q.get("d"), q.get("f"));
            } else if (path.equals("/doc")) {
                sendHtml(out, pageDoc(q.get("d"), q.get("id")));
            } else if (path.equals("/docfile")) {
                sendDocFile(out, q.get("d"), q.get("id"));
            } else if (path.equals("/favicon.ico")) {
                out.write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n").getBytes("UTF-8"));
            } else {
                sendText(out, 404, "Not Found", "没有这个地址");
            }
            out.flush();
            s.close();
        } catch (Throwable t) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int b;
        int state = 0;
        while ((b = in.read()) >= 0) {
            bo.write(b);
            if (b == '\r') state = 1;
            else if (b == '\n' && state == 1) {
                state = 2;
                break;
            } else state = 0;
            if (bo.size() > 16384) break;
        }
        if (bo.size() == 0) return null;
        return new String(bo.toByteArray(), "UTF-8");
    }

    private Map<String, String> parseQuery(String qs) {
        Map<String, String> m = new HashMap<String, String>();
        for (String kv : qs.split("&")) {
            if (kv.length() == 0) continue;
            int i = kv.indexOf('=');
            try {
                if (i < 0) m.put(URLDecoder.decode(kv, "UTF-8"), "");
                else m.put(URLDecoder.decode(kv.substring(0, i), "UTF-8"),
                        URLDecoder.decode(kv.substring(i + 1), "UTF-8"));
            } catch (Throwable ignored) {
            }
        }
        return m;
    }

    private void sendHtml(OutputStream out, String html) throws IOException {
        byte[] body = html.getBytes("UTF-8");
        String h = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\nCache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        out.write(body);
    }

    private void sendText(OutputStream out, int code, String reason, String text) throws IOException {
        byte[] body = text.getBytes("UTF-8");
        String h = "HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        out.write(body);
    }

    // ===================== 文件定位 =====================

    private File projectDir(String d) {
        if (TextUtils.isEmpty(d)) return null;
        if (d.contains("/") || d.contains("\\") || d.contains("..")) return null;
        File dir = new File(Store.root(ctx), d);
        return dir.isDirectory() ? dir : null;
    }

    /** f 是相对项目根的路径，允许带一层或多层事件文件夹 */
    private File photoFile(File project, String f) {
        if (TextUtils.isEmpty(f) || project == null) return null;
        if (f.contains("..")) return null;
        File p = new File(project, f.replace('/', File.separatorChar));
        try {
            String base = project.getCanonicalPath() + File.separator;
            String full = p.getCanonicalPath();
            if (!full.startsWith(base)) return null;
        } catch (Throwable t) {
            return null;
        }
        if (!p.isFile()) return null;
        String n = p.getName().toLowerCase(Locale.US);
        if (!(n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"))) return null;
        return p;
    }

    private void sendImage(OutputStream out, String d, String f, boolean download) throws IOException {
        File project = projectDir(d);
        File file = photoFile(project, f);
        if (file == null) {
            sendText(out, 404, "Not Found", "照片不存在");
            return;
        }
        byte[] data;
        if (download) {
            data = readAll(file);
        } else {
            data = thumb(file, 900);
        }
        String mime = file.getName().toLowerCase(Locale.US).endsWith(".png")
                ? "image/png" : "image/jpeg";
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 200 OK\r\nContent-Type: ").append(mime).append("\r\n");
        h.append("Content-Length: ").append(data.length).append("\r\n");
        h.append("Cache-Control: max-age=60\r\n");
        if (download) {
            h.append("Content-Disposition: attachment; filename=\"")
                    .append("photo").append(file.getName().toLowerCase(Locale.US).endsWith(".png") ? ".png" : ".jpg")
                    .append("\"; filename*=UTF-8''")
                    .append(URLEncoder.encode(file.getName(), "UTF-8")).append("\r\n");
        }
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes("UTF-8"));
        out.write(data);
    }

    private byte[] thumb(File f, int maxW) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int scale = 1;
            while (o.outWidth / scale > maxW * 2) scale *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = scale;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (b == null) return readAll(f);
            if (b.getWidth() > maxW) {
                b = Bitmap.createScaledBitmap(b, maxW, Math.max(1, b.getHeight() * maxW / b.getWidth()), true);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 82, bo);
            b.recycle();
            return bo.toByteArray();
        } catch (Throwable t) {
            return readAll(f);
        }
    }

    private byte[] readAll(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(1024, f.length()));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toByteArray();
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    // ===================== 文件夹 / 照片枚举 =====================

    private static final class Shot {
        File file;
        String rel;
        String note;
        long time;
    }

    private List<Shot> shots(File project, String sub) {
        List<Shot> out = new ArrayList<Shot>();
        File base = project;
        if (!TextUtils.isEmpty(sub) && !sub.equals("/")) {
            if (sub.contains("..")) return out;
            File s = new File(project, sub.replace('/', File.separatorChar));
            if (!s.isDirectory()) return out;
            base = s;
        }
        collect(project, base, out);
        Collections.sort(out, new Comparator<Shot>() {
            @Override
            public int compare(Shot a, Shot b) {
                return Long.compare(b.time, a.time);
            }
        });
        return out;
    }

    private void collect(File project, File dir, List<Shot> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                String n = f.getName();
                if (n.startsWith(".") || n.equals("trash") || n.equals("docs")) continue;
                collect(project, f, out);
            } else {
                String n = f.getName().toLowerCase(Locale.US);
                if (!(n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"))) continue;
                Shot s = new Shot();
                s.file = f;
                s.rel = rel(project, f);
                // 备注按「照片所在文件夹」的 notes.json 存，不是项目根目录
                s.note = Notes.get(f.getParentFile(), f);
                s.time = f.lastModified();
                out.add(s);
            }
        }
    }

    private String rel(File project, File f) {
        String base = project.getAbsolutePath();
        String full = f.getAbsolutePath();
        String r = full.startsWith(base) ? full.substring(base.length()) : f.getName();
        if (r.startsWith(File.separator)) r = r.substring(1);
        return r.replace(File.separatorChar, '/');
    }

    private List<File> folders(File project) {
        List<File> out = new ArrayList<File>();
        File[] fs = project.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            if (!f.isDirectory()) continue;
            String n = f.getName();
            if (n.startsWith(".") || n.equals("trash") || n.equals("docs")) continue;
            out.add(f);
        }
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return out;
    }

    // ===================== 页面 =====================

    private String css() {
        return "<style>"
                + "*{box-sizing:border-box}"
                + "body{margin:0;background:#f5f7fb;color:#1b2230;font:15px/1.6 -apple-system,"
                + "'Segoe UI','Noto Sans CJK SC',sans-serif}"
                + "header{position:sticky;top:0;background:#fff;border-bottom:1px solid #e6ebf4;"
                + "padding:14px 20px;display:flex;align-items:center;gap:12px;z-index:5}"
                + "header h1{font-size:17px;margin:0;font-weight:700}"
                + "header .sub{color:#7a8494;font-size:12px}"
                + "main{max-width:1180px;margin:0 auto;padding:18px 20px 60px}"
                + "a{color:#2f6bff;text-decoration:none}"
                + ".grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(210px,1fr));gap:14px}"
                + ".card{background:#fff;border:1px solid #e8edf6;border-radius:14px;overflow:hidden}"
                + ".card img{width:100%;height:160px;object-fit:cover;display:block;background:#eef2f8}"
                + ".card .meta{padding:8px 10px 10px}"
                + ".card .name{font-size:12px;color:#5c6675;word-break:break-all}"
                + ".note{margin-top:6px;font-size:12.5px;color:#1b2230;background:#fff8e6;"
                + "border-left:3px solid #f0b429;padding:6px 8px;border-radius:6px;white-space:pre-wrap}"
                + ".projects{display:grid;grid-template-columns:repeat(auto-fill,minmax(240px,1fr));gap:14px}"
                + ".proj{background:#fff;border:1px solid #e8edf6;border-radius:14px;padding:14px}"
                + ".proj h3{margin:0 0 4px;font-size:16px}"
                + ".proj .n{color:#7a8494;font-size:12px}"
                + ".tabs{display:flex;flex-wrap:wrap;gap:8px;margin:0 0 14px}"
                + ".tab{padding:6px 12px;border-radius:999px;background:#fff;border:1px solid #e2e8f4;"
                + "font-size:13px;color:#3c4656}"
                + ".tab.on{background:#2f6bff;border-color:#2f6bff;color:#fff}"
                + ".tools{display:flex;gap:10px;margin:0 0 16px;flex-wrap:wrap}"
                + ".btn{display:inline-block;padding:8px 14px;border-radius:10px;background:#2f6bff;"
                + "color:#fff;font-size:13px}"
                + ".btn.ghost{background:#fff;color:#2f6bff;border:1px solid #cddcff}"
                + ".empty{color:#8a94a6;padding:40px 0;text-align:center}"
                + ".cap{color:#8a94a6;font-size:12px;margin-top:4px}"
                + ".sec{font-size:15px;font-weight:700;margin:6px 0 10px}"
                + ".docs{display:grid;grid-template-columns:repeat(auto-fill,minmax(260px,1fr));gap:12px;margin-bottom:18px}"
                + ".doc{background:#fff;border:1px solid #e8edf6;border-radius:12px;padding:12px}"
                + ".doc .dname{font-size:14px;font-weight:600;word-break:break-all}"
                + ".doc .dact{margin-top:8px;font-size:13px;display:flex;gap:14px}"
                + ".article{background:#fff;border:1px solid #e8edf6;border-radius:14px;padding:22px 24px}"
                + ".article img{max-width:100%;height:auto;border-radius:10px}"
                + ".article h1,.article h2,.article h3{line-height:1.35}"
                + "</style>";
    }

    private String pageProjects() {
        List<Store.Project> list = Store.list(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>分类相机 · 照片</title>").append(css()).append("</head><body>")
                .append("<header><h1>分类相机</h1><span class=\"sub\">")
                .append(list.size()).append(" 个项目 · 电脑上右键或点下载即可保存</span></header><main>");
        if (list.isEmpty()) {
            sb.append("<div class=\"empty\">还没有项目</div>");
        } else {
            sb.append("<div class=\"projects\">");
            for (Store.Project p : list) {
                List<Shot> all = shots(p.dir, null);
                sb.append("<div class=\"proj\"><h3><a href=\"/p?d=").append(enc(p.dir.getName()))
                        .append("\">").append(esc(p.name)).append("</a></h3>")
                        .append("<div class=\"n\">").append(all.size()).append(" 张照片</div>")
                        .append("<div class=\"cap\">").append(fmtDate(p.created)).append("</div>")
                        .append("</div>");
            }
            sb.append("</div>");
        }
        sb.append("</main></body></html>");
        return sb.toString();
    }

    private String pageProject(String d, String sub) {
        File project = projectDir(d);
        if (project == null) return errPage("项目不存在");
        String name = Store.nameOf(project);
        List<File> dirs = folders(project);
        List<Shot> all = shots(project, null);
        List<Shot> list = shots(project, sub);
        boolean allTab = TextUtils.isEmpty(sub);
        String subName = allTab ? "全部" : sub;

        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(name)).append("</title>").append(css())
                .append("</head><body><header><h1><a href=\"/\">←</a> ").append(esc(name))
                .append("</h1><span class=\"sub\">").append(all.size()).append(" 张 · 当前 ")
                .append(list.size()).append(" 张</span></header><main>");

        // 文件夹标签：全部 + 每个事件文件夹
        sb.append("<div class=\"tabs\">");
        sb.append("<a class=\"tab").append(allTab ? " on" : "").append("\" href=\"/p?d=")
                .append(enc(d)).append("\">全部 ").append(all.size()).append("</a>");
        for (File f : dirs) {
            int n = shots(project, f.getName()).size();
            sb.append("<a class=\"tab").append(f.getName().equals(sub) ? " on" : "")
                    .append("\" href=\"/p?d=").append(enc(d)).append("&amp;f=")
                    .append(enc(f.getName())).append("\">").append(esc(f.getName()))
                    .append(" ").append(n).append("</a>");
        }
        sb.append("</div>");

        sb.append("<div class=\"tools\">")
                .append("<a class=\"btn\" href=\"/zip?d=").append(enc(d))
                .append(allTab ? "" : "&amp;f=" + enc(sub))
                .append("\">下载这个").append(allTab ? "项目" : "文件夹").append("（ZIP，含备注）</a>")
                .append("</div>");

        // 文档
        List<Docs.Doc> docs = Docs.list(project);
        if (!docs.isEmpty()) {
            sb.append("<div class=\"sec\">文档 ").append(docs.size()).append("</div>")
                    .append("<div class=\"docs\">");
            for (Docs.Doc doc : docs) {
                sb.append("<div class=\"doc\"><div class=\"dname\">")
                        .append(esc(doc.name)).append("</div><div class=\"cap\">")
                        .append(esc(Docs.describe(doc))).append("</div>")
                        .append("<div class=\"dact\">");
                if (doc.isHtml()) {
                    sb.append("<a href=\"/doc?d=").append(enc(d)).append("&amp;id=")
                            .append(enc(doc.id)).append("\" target=\"_blank\">阅读</a>");
                } else {
                    sb.append("<a href=\"/docfile?d=").append(enc(d)).append("&amp;id=")
                            .append(enc(doc.id)).append("\">下载</a>");
                }
                sb.append(" <a href=\"/docfile?d=").append(enc(d)).append("&amp;id=")
                        .append(enc(doc.id)).append("\">下载原件</a>")
                        .append("</div></div>");
            }
            sb.append("</div>");
        }

        if (list.isEmpty()) {
            sb.append("<div class=\"empty\">这个").append(allTab ? "项目" : "文件夹")
                    .append("里还没有照片</div>");
        } else {
            sb.append("<div class=\"grid\">");
            for (Shot s : list) {
                String relEnc = enc(s.rel);
                sb.append("<div class=\"card\"><a href=\"/img?d=").append(enc(d))
                        .append("&amp;f=").append(relEnc).append("\" target=\"_blank\">")
                        .append("<img loading=\"lazy\" src=\"/img?d=").append(enc(d))
                        .append("&amp;f=").append(relEnc).append("\"></a>")
                        .append("<div class=\"meta\"><div class=\"name\">").append(esc(s.rel))
                        .append("</div><div class=\"cap\">").append(fmtDate(s.time)).append("</div>");
                if (!TextUtils.isEmpty(s.note)) {
                    sb.append("<div class=\"note\">").append(esc(s.note)).append("</div>");
                }
                sb.append("<div class=\"cap\"><a href=\"/dl?d=").append(enc(d))
                        .append("&amp;f=").append(relEnc).append("\">下载原图</a></div>");
                sb.append("</div></div>");
            }
            sb.append("</div>");
        }
        sb.append("</main></body></html>");
        return sb.toString();
    }

    private Docs.Doc findDoc(File project, String id) {
        if (project == null || TextUtils.isEmpty(id)) return null;
        for (Docs.Doc d : Docs.list(project)) {
            if (id.equals(d.id)) return d;
        }
        return null;
    }

    private String pageDoc(String d, String id) {
        File project = projectDir(d);
        Docs.Doc doc = findDoc(project, id);
        if (doc == null || !doc.isHtml()) return errPage("文档不存在");
        String body = Docs.read(doc.file);
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + esc(doc.name) + "</title>" + css() + "</head><body>"
                + "<header><h1><a href=\"/p?d=" + enc(d) + "\">←</a> " + esc(doc.name)
                + "</h1><span class=\"sub\"><a href=\"/docfile?d=" + enc(d) + "&amp;id="
                + enc(doc.id) + "\">下载原件</a></span></header>"
                + "<main><div class=\"article\">" + body + "</div></main></body></html>";
    }

    private void sendDocFile(OutputStream out, String d, String id) throws IOException {
        File project = projectDir(d);
        Docs.Doc doc = findDoc(project, id);
        if (doc == null || doc.file == null || !doc.file.exists()) {
            sendText(out, 404, "Not Found", "文档不存在");
            return;
        }
        byte[] data = readAll(doc.file);
        String mime = "application/octet-stream";
        String ext = doc.ext == null ? "" : doc.ext.toLowerCase(Locale.US);
        if (ext.equals("pdf")) mime = "application/pdf";
        else if (ext.equals("html") || ext.equals("htm")) mime = "text/html; charset=utf-8";
        else if (ext.equals("png")) mime = "image/png";
        else if (ext.equals("jpg") || ext.equals("jpeg")) mime = "image/jpeg";
        String h = "HTTP/1.1 200 OK\r\nContent-Type: " + mime + "\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Content-Disposition: attachment; filename=\"document." + (ext.length() == 0 ? "bin" : ext)
                + "\"; filename*=UTF-8''" + URLEncoder.encode(doc.name + "." + ext, "UTF-8")
                + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        out.write(data);
    }

    private String errPage(String msg) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" + css()
                + "</head><body><main><div class=\"empty\">" + esc(msg) + "</div></main></body></html>";
    }

    // ===================== ZIP =====================

    private void sendZip(OutputStream out, String d, String sub) throws IOException {
        File project = projectDir(d);
        if (project == null) {
            sendText(out, 404, "Not Found", "项目不存在");
            return;
        }
        List<Shot> list = shots(project, sub);
        String base = Store.nameOf(project) + (TextUtils.isEmpty(sub) ? "" : "-" + sub);
        String fname = base + ".zip";

        File tmp = new File(ctx.getCacheDir(), "web_" + System.currentTimeMillis() + ".zip");
        ZipOutputStream zos = new ZipOutputStream(new java.io.FileOutputStream(tmp));
        StringBuilder notes = new StringBuilder();
        for (Shot s : list) {
            zos.putNextEntry(new ZipEntry("照片/" + s.rel));
            byte[] data = readAll(s.file);
            zos.write(data);
            zos.closeEntry();
            if (!TextUtils.isEmpty(s.note)) {
                notes.append(s.rel).append("\t").append(s.note).append("\r\n");
            }
        }
        if (notes.length() > 0) {
            zos.putNextEntry(new ZipEntry("备注.txt"));
            zos.write("\ufeff".getBytes("UTF-8"));
            zos.write(notes.toString().getBytes("UTF-8"));
            zos.closeEntry();
        }
        zos.close();

        long len = tmp.length();
        String h = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\n"
                + "Content-Length: " + len + "\r\n"
                + "Content-Disposition: attachment; filename=\"export.zip\"; filename*=UTF-8''"
                + URLEncoder.encode(fname, "UTF-8") + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        FileInputStream in = new FileInputStream(tmp);
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        tmp.delete();
    }

    // ===================== 工具 =====================

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    private static String fmtDate(long t) {
        if (t <= 0) return "";
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new java.util.Date(t));
    }

    static String lanIp(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                int ip = wm.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    return String.format(Locale.US, "%d.%d.%d.%d",
                            ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String s = a.getHostAddress();
                        if (s != null && !s.startsWith("127.")) return s;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
