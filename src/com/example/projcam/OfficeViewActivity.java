package com.example.projcam;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.Xml;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** App 内查看 PDF / Word / Excel / PPT；不依赖外部 Office */
public class OfficeViewActivity extends Activity {

    private File file;
    private String ext;
    private TextView titleView;
    private ScrollView scroll;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PdfView pdfView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Night.init(this);
        String path = getIntent().getStringExtra("path");
        if (path == null) {
            finish();
            return;
        }
        file = new File(path);
        if (!file.exists()) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        ext = Docs.extOf(file.getName());
        applyImmersive();
        build();
        load();
    }

    private void applyImmersive() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        w.setStatusBarColor(0x00000000);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | (Night.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        w.getDecorView().setSystemUiVisibility(flags);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Night.page);
        root.setPadding(dp(12), statusBarHeight() + dp(8), dp(12), 0);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(26);
        back.setTextColor(Night.accent);
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(38)));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        bar.addView(back);

        titleView = new TextView(this);
        titleView.setText(file.getName());
        titleView.setTextSize(16);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        titleView.setTextColor(Night.main);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
        bar.addView(titleView);

        TextView other = new TextView(this);
        other.setText("其他应用");
        other.setTextSize(12);
        other.setTextColor(Night.accent);
        other.setPadding(dp(8), dp(8), dp(2), dp(8));
        other.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openExternal();
            }
        });
        bar.addView(other);
        root.addView(bar);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void load() {
        if ("pdf".equals(ext)) {
            try {
                pdfView = new PdfView(this, file);
                scroll.addView(pdfView);
                titleView.setText(file.getName() + "　·　" + pdfView.pageCount + " 页");
            } catch (Throwable t) {
                showMessage("PDF 打开失败：" + t.getMessage());
            }
            return;
        }
        if ("doc".equals(ext) || "xls".equals(ext) || "ppt".equals(ext)) {
            showMessage("旧版 Office 格式（." + ext + "）App 内暂不支持直接预览。\n\n"
                    + "可以点右上角「其他应用」用 WPS 打开，或在电脑上另存为 ."
                    + ("doc".equals(ext) ? "docx" : "xls".equals(ext) ? "xlsx" : "pptx")
                    + " 后再导入。");
            return;
        }
        if ("txt".equals(ext) || "csv".equals(ext) || "md".equals(ext)) {
            showText(readText(file), "txt".equals(ext) || "csv".equals(ext));
            return;
        }
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在解析…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text = null;
                String err = null;
                boolean mono = false;
                try {
                    if ("docx".equals(ext)) text = readDocx(file);
                    else if ("xlsx".equals(ext) || "ods".equals(ext)) {
                        text = readXlsx(file);
                        mono = true;
                    } else if ("pptx".equals(ext) || "odp".equals(ext)) text = readPptx(file);
                    else text = "这个格式暂不支持 App 内预览，点右上角用其他应用打开。";
                } catch (Throwable t) {
                    err = t.getMessage() == null ? t.toString() : t.getMessage();
                }
                final String out = text;
                final String bad = err;
                final boolean m = mono;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        try { pd.dismiss(); } catch (Throwable ignored) {}
                        if (bad != null) showMessage("解析失败：" + bad);
                        else if (out == null || out.trim().length() == 0)
                            showMessage("这个文件里没有读到文字内容。");
                        else showText(out, m);
                    }
                });
            }
        }).start();
    }

    private void showText(String text, boolean mono) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(2), dp(8), dp(2), dp(24));

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(mono ? 12 : 15);
        tv.setTextColor(Night.main);
        tv.setTextIsSelectable(true);
        tv.setLineSpacing(dp(4), 1f);
        if (mono) tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Night.card);
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);
        tv.setPadding(dp(14), dp(14), dp(14), dp(14));

        if (mono) {
            HorizontalScrollView h = new HorizontalScrollView(this);
            h.setHorizontalScrollBarEnabled(true);
            h.addView(tv);
            wrap.addView(h, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            wrap.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        scroll.removeAllViews();
        scroll.addView(wrap);
    }

    private void showMessage(String msg) {
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextSize(14);
        tv.setTextColor(Night.sub);
        tv.setLineSpacing(dp(4), 1f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(24), dp(40), dp(24), dp(40));
        scroll.removeAllViews();
        scroll.addView(tv);
    }

    private void openExternal() {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(PhotoProvider.uriFor(file), PhotoProvider.mimeOf(file));
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(view);
        } catch (Throwable t) {
            Toast.makeText(this, "没有能打开这个文件的应用", Toast.LENGTH_LONG).show();
        }
    }

    private static String readText(File f) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return "读取失败：" + t.getMessage();
        }
    }

    /** 读出 docx 里的段落和表格文字 */
    private static String readDocx(File f) throws Exception {
        ZipFile zip = new ZipFile(f);
        ZipEntry e = zip.getEntry("word/document.xml");
        if (e == null) {
            zip.close();
            throw new Exception("不是有效的 Word 文档");
        }
        InputStream in = zip.getInputStream(e);
        XmlPullParser p = Xml.newPullParser();
        p.setInput(in, "UTF-8");
        StringBuilder sb = new StringBuilder();
        String tag = null;
        int ev = p.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String n = local(p.getName());
                tag = n;
                if ("tab".equals(n)) sb.append('\t');
                else if ("br".equals(n) || "cr".equals(n)) sb.append('\n');
            } else if (ev == XmlPullParser.TEXT) {
                if ("t".equals(tag) || "instrText".equals(tag)) sb.append(p.getText());
            } else if (ev == XmlPullParser.END_TAG) {
                String n = local(p.getName());
                if ("p".equals(n)) sb.append('\n');
                else if ("tc".equals(n)) sb.append('\t');
                else if ("tr".equals(n)) sb.append('\n');
            }
            ev = p.next();
        }
        in.close();
        zip.close();
        return sb.toString().replace("\n\n\n", "\n\n");
    }

    /** 读出 xlsx 的全部工作表，按行拼成制表符分隔的文本 */
    private static String readXlsx(File f) throws Exception {
        ZipFile zip = new ZipFile(f);
        List<String> shared = readSharedStrings(zip);
        List<SheetRef> sheets = readSheets(zip);
        if (sheets.isEmpty()) {
            List<String> names = new ArrayList<String>();
            java.util.Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml")) names.add(n);
            }
            Collections.sort(names);
            for (String n : names) sheets.add(new SheetRef(n, n));
        }
        StringBuilder out = new StringBuilder();
        for (SheetRef s : sheets) {
            out.append("【").append(s.name).append("】\n");
            ZipEntry e = zip.getEntry(s.path);
            if (e == null) {
                out.append("（读取不到这个工作表）\n\n");
                continue;
            }
            out.append(readSheet(zip, e, shared)).append("\n\n");
        }
        zip.close();
        return out.toString();
    }

    private static class SheetRef {
        String name;
        String path;

        SheetRef(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }

    private static List<String> readSharedStrings(ZipFile zip) {
        List<String> list = new ArrayList<String>();
        ZipEntry e = zip.getEntry("xl/sharedStrings.xml");
        if (e == null) return list;
        try {
            InputStream in = zip.getInputStream(e);
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, "UTF-8");
            StringBuilder cur = null;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = local(p.getName());
                    if ("si".equals(n)) cur = new StringBuilder();
                    else if ("t".equals(n) && cur != null) {
                        p.next();
                        if (p.getEventType() == XmlPullParser.TEXT) cur.append(p.getText());
                    }
                } else if (ev == XmlPullParser.END_TAG && "si".equals(local(p.getName()))) {
                    list.add(cur == null ? "" : cur.toString());
                    cur = null;
                }
                ev = p.next();
            }
            in.close();
        } catch (Throwable ignored) {
        }
        return list;
    }

    private static List<SheetRef> readSheets(ZipFile zip) {
        List<SheetRef> out = new ArrayList<SheetRef>();
        Map<String, String> rels = new HashMap<String, String>();
        ZipEntry re = zip.getEntry("xl/_rels/workbook.xml.rels");
        if (re != null) {
            try {
                InputStream in = zip.getInputStream(re);
                XmlPullParser p = Xml.newPullParser();
                p.setInput(in, "UTF-8");
                int ev = p.getEventType();
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && "Relationship".equals(local(p.getName()))) {
                        String id = attr(p, "Id");
                        String target = attr(p, "Target");
                        if (id != null && target != null) {
                            if (target.startsWith("/")) target = target.substring(1);
                            else if (!target.startsWith("xl/")) target = "xl/" + target;
                            rels.put(id, target);
                        }
                    }
                    ev = p.next();
                }
                in.close();
            } catch (Throwable ignored) {}
        }
        ZipEntry we = zip.getEntry("xl/workbook.xml");
        if (we == null) return out;
        try {
            InputStream in = zip.getInputStream(we);
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, "UTF-8");
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && "sheet".equals(local(p.getName()))) {
                    String name = attr(p, "name");
                    String rid = p.getAttributeValue(
                            "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
                    if (rid == null) rid = attr(p, "id");
                    String path = rid == null ? null : rels.get(rid);
                    if (path == null) path = "xl/worksheets/sheet1.xml";
                    out.add(new SheetRef(name == null ? "Sheet" : name, path));
                }
                ev = p.next();
            }
            in.close();
        } catch (Throwable ignored) {}
        return out;
    }

    private static String readSheet(ZipFile zip, ZipEntry e, List<String> shared) throws Exception {
        InputStream in = zip.getInputStream(e);
        XmlPullParser p = Xml.newPullParser();
        p.setInput(in, "UTF-8");
        StringBuilder out = new StringBuilder();
        String cellType = null;
        String cellRef = null;
        StringBuilder value = null;
        StringBuilder inline = null;
        int row = 0;
        int maxCol = 0;
        Map<Integer, String> cells = new LinkedHashMap<Integer, String>();
        int ev = p.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String n = local(p.getName());
                if ("row".equals(n)) {
                    String r = attr(p, "r");
                    row = r == null ? row + 1 : parseInt(r, row + 1);
                    cells.clear();
                    maxCol = 0;
                } else if ("c".equals(n)) {
                    cellRef = attr(p, "r");
                    cellType = attr(p, "t");
                    value = null;
                    inline = null;
                } else if ("v".equals(n)) {
                    p.next();
                    if (p.getEventType() == XmlPullParser.TEXT) value = new StringBuilder(p.getText());
                } else if ("t".equals(n) && "inlineStr".equals(cellType)) {
                    p.next();
                    if (p.getEventType() == XmlPullParser.TEXT) {
                        if (inline == null) inline = new StringBuilder();
                        inline.append(p.getText());
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = local(p.getName());
                if ("c".equals(n)) {
                    String text = "";
                    if ("s".equals(cellType) && value != null) {
                        int idx = parseInt(value.toString(), -1);
                        if (idx >= 0 && idx < shared.size()) text = shared.get(idx);
                    } else if ("inlineStr".equals(cellType) && inline != null) {
                        text = inline.toString();
                    } else if (value != null) {
                        text = value.toString();
                    }
                    int col = colIndex(cellRef);
                    if (col >= 0) {
                        cells.put(col, text);
                        if (col + 1 > maxCol) maxCol = col + 1;
                    }
                } else if ("row".equals(n)) {
                    for (int c = 0; c < maxCol; c++) {
                        if (c > 0) out.append('\t');
                        String v = cells.get(c);
                        out.append(v == null ? "" : v.replace("\t", " ").replace("\n", " "));
                    }
                    out.append('\n');
                }
            }
            ev = p.next();
        }
        in.close();
        return out.toString();
    }

    /** 按页读出 pptx 的文字 */
    private static String readPptx(File f) throws Exception {
        ZipFile zip = new ZipFile(f);
        List<String> slides = new ArrayList<String>();
        java.util.Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (n.matches("ppt/slides/slide\\d+\\.xml")) slides.add(n);
        }
        Collections.sort(slides, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Integer.compare(slideNo(a), slideNo(b));
            }
        });
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < slides.size(); i++) {
            out.append("— 第 ").append(i + 1).append(" 页 —\n");
            ZipEntry e = zip.getEntry(slides.get(i));
            InputStream in = zip.getInputStream(e);
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, "UTF-8");
            int ev = p.getEventType();
            String tag = null;
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    tag = local(p.getName());
                } else if (ev == XmlPullParser.TEXT && "t".equals(tag)) {
                    out.append(p.getText());
                } else if (ev == XmlPullParser.END_TAG) {
                    String n = local(p.getName());
                    if ("p".equals(n)) out.append('\n');
                }
                ev = p.next();
            }
            in.close();
            out.append('\n');
        }
        zip.close();
        return out.toString();
    }

    private static int slideNo(String path) {
        try {
            String s = path.substring(path.lastIndexOf("slide") + 5);
            s = s.substring(0, s.indexOf('.'));
            return Integer.parseInt(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String local(String name) {
        if (name == null) return "";
        int i = name.indexOf(':');
        return i >= 0 ? name.substring(i + 1) : name;
    }

    private static String attr(XmlPullParser p, String name) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (name.equals(local(p.getAttributeName(i)))) return p.getAttributeValue(i);
        }
        return null;
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    private static int colIndex(String ref) {
        if (ref == null) return -1;
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') col = col * 26 + (c - 'A' + 1);
            else if (c >= 'a' && c <= 'z') col = col * 26 + (c - 'a' + 1);
            else break;
        }
        return col - 1;
    }

    @Override
    protected void onDestroy() {
        if (pdfView != null) pdfView.close();
        super.onDestroy();
    }

    /** 纵向滚动查看 PDF：按页分块渲染，单页再大也不会一次性申请整页内存 */
    static class PdfView extends View {
        private final PdfRenderer renderer;
        private final ParcelFileDescriptor fd;
        final int pageCount;
        private final int[] pageW;
        private final int[] pageH;
        private final int[] tops;
        private int totalH;
        private int contentW;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bg = new Paint();
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final int TILE = 1024;
        private final Map<Integer, Bitmap> cache =
                new LinkedHashMap<Integer, Bitmap>(8, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Integer, Bitmap> eldest) {
                        if (size() > 4) {
                            eldest.getValue().recycle();
                            return true;
                        }
                        return false;
                    }
                };
        private final java.util.Set<Integer> rendering = new java.util.HashSet<Integer>();
        private final java.util.Set<Integer> failed = new java.util.HashSet<Integer>();
        private final ExecutorService pool = Executors.newSingleThreadExecutor();
        private final Handler ui = new Handler(Looper.getMainLooper());
        private boolean closed;

        PdfView(android.content.Context c, File f) throws Exception {
            super(c);
            fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(fd);
            pageCount = renderer.getPageCount();
            pageW = new int[pageCount];
            pageH = new int[pageCount];
            tops = new int[pageCount];
            int gap = (int) (8 * c.getResources().getDisplayMetrics().density);
            int baseW = 1, baseH = 1;
            if (pageCount > 0) {
                PdfRenderer.Page p = renderer.openPage(0);
                baseW = Math.max(1, p.getWidth());
                baseH = Math.max(1, p.getHeight());
                p.close();
            }
            int y = 0;
            for (int i = 0; i < pageCount; i++) {
                pageW[i] = baseW;
                pageH[i] = baseH;
                tops[i] = y;
                y += baseH + gap;
            }
            totalH = Math.max(y, 1);
            bg.setColor(Night.dark ? 0xFF20242E : 0xFFE9ECF2);
            textPaint.setColor(Night.dark ? 0xFF9AA6BC : 0xFF7A879C);
            textPaint.setTextSize(13 * c.getResources().getDisplayMetrics().density);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            contentW = MeasureSpec.getSize(widthSpec);
            if (contentW <= 0) contentW = 1080;
            int w = contentW;
            int y = 0;
            int gap = (int) (8 * getResources().getDisplayMetrics().density);
            for (int i = 0; i < pageCount; i++) {
                tops[i] = y;
                long ph = (long) pageH[i] * w / pageW[i];
                // 极长页面也不让累计高度溢出
                y += (int) Math.min(ph, Integer.MAX_VALUE - y - gap - 1) + gap;
            }
            totalH = Math.max(y, 1);
            setMeasuredDimension(w, totalH);
        }

        private int pageDisplayH(int i) {
            return (int) ((long) pageH[i] * contentW / pageW[i]);
        }

        private int tileKey(int page, int tile) {
            return page * 256 + tile;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(Night.dark ? 0xFF20242E : 0xFFE9ECF2);
            if (contentW <= 0 || pageCount == 0) return;
            // 自己是 ScrollView 的子 View，getScrollY() 永远是 0，必须问外层滚到哪了，
            // 否则会把整本 PDF 所有页都当成“可见”，同时排队渲染导致白屏
            int top = 0;
            int vh = getHeight();
            android.view.ViewParent parent = getParent();
            if (parent instanceof ScrollView) {
                top = ((ScrollView) parent).getScrollY();
                vh = ((ScrollView) parent).getHeight();
            }
            int bottom = top + vh;
            int targetW = Math.min(1600, Math.max(contentW, (int) (contentW * 1.2f)));
            float bwScale = (float) targetW / contentW;
            int tileDisplayH = (int) (TILE / bwScale);

            for (int i = 0; i < pageCount; i++) {
                int ph = pageDisplayH(i);
                if (tops[i] > bottom || tops[i] + ph < top) continue;
                int first = 0, last = 0;
                int visTop = Math.max(top, tops[i]);
                int visBottom = Math.min(bottom, tops[i] + ph);
                first = Math.max(0, (visTop - tops[i]) / Math.max(1, tileDisplayH) - 1);
                last = Math.min(255, (visBottom - tops[i]) / Math.max(1, tileDisplayH) + 1);
                for (int t = first; t <= last; t++) {
                    int dstTop = tops[i] + t * tileDisplayH;
                    if (dstTop >= tops[i] + ph) break;
                    int dstBottom = Math.min(tops[i] + ph, dstTop + tileDisplayH);
                    int key = tileKey(i, t);
                    Bitmap b = cache.get(key);
                    if (b != null && !b.isRecycled()) {
                        canvas.drawBitmap(b, null,
                                new Rect(0, dstTop, contentW, dstBottom), paint);
                    } else {
                        bg.setColor(0xFFFFFFFF);
                        canvas.drawRect(0, dstTop, contentW, dstBottom, bg);
                        bg.setColor(Night.dark ? 0xFF3A4050 : 0xFFD5DBE5);
                        canvas.drawRect(0, dstBottom - 1, contentW, dstBottom, bg);
                        if (failed.contains(key)) {
                            float ty = (dstTop + dstBottom) / 2f;
                            canvas.drawText("第 " + (i + 1) + " 页无法显示", contentW / 2f, ty,
                                    textPaint);
                        } else {
                            request(i, t, targetW);
                        }
                    }
                }
            }
        }

        private void request(final int page, final int tile, final int targetW) {
            final int key = tileKey(page, tile);
            if (closed || rendering.contains(key)) return;
            final float scaleBmp = (float) targetW / pageW[page];
            final int tilePageTop = (int) (tile * TILE / scaleBmp);
            if (tilePageTop >= pageH[page]) return;
            final int tilePageH = Math.min((int) (TILE / scaleBmp), pageH[page] - tilePageTop);
            rendering.add(key);
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap bmp = null;
                    try {
                        if (closed) return;
                        PdfRenderer.Page p = renderer.openPage(page);
                        int h = Math.max(1, (int) (tilePageH * scaleBmp));
                        bmp = Bitmap.createBitmap(targetW, h, Bitmap.Config.ARGB_8888);
                        bmp.eraseColor(Color.WHITE);
                        android.graphics.Matrix m = new android.graphics.Matrix();
                        m.setScale(scaleBmp, scaleBmp);
                        m.postTranslate(0, -tilePageTop * scaleBmp);
                        p.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        p.close();
                    } catch (Throwable ignored) {
                        bmp = null;
                    }
                    final Bitmap out = bmp;
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            rendering.remove(key);
                            if (out != null && !closed) {
                                cache.put(key, out);
                            } else if (!closed) {
                                failed.add(key);
                            }
                            invalidate();
                        }
                    });
                }
            });
        }

        void close() {
            closed = true;
            pool.shutdownNow();
            for (Bitmap b : cache.values()) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
            cache.clear();
            try {
                renderer.close();
            } catch (Throwable ignored) {}
            try {
                fd.close();
            } catch (Throwable ignored) {}
        }
    }

}
