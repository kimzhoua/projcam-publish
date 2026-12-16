package com.example.projcam;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.WebView;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/** 项目内页：照片网格 + 拍照入口 */
public class ProjectActivity extends Activity {

    private File dir;                 // 项目根目录：文档、回收站、备份都以它为界
    private File rootDir;
    private File currentDir;          // 当前正在看的文件夹（项目根或事件子文件夹）
    private TextView titleView;
    private View folderScroll;
    private LinearLayout folderRow;
    private TextView pasteBtn;
    private final List<File> clipFiles = new ArrayList<>();
    private boolean clipCut;
    private GridView grid;
    private TextView countText;
    private final List<File> photos = new ArrayList<>();
    private boolean newestFirst = true;
    private ThumbAdapter adapter;
    private File pendingShot;
    private android.net.Uri pendingUri;
    private static final int REQ_SYS_CAMERA = 4101;
    private static final int REQ_IMPORT = 4102;
    private static final int REQ_DOC_IMPORT = 4103;

    // 多选
    private boolean selecting;
    private final java.util.Set<File> selected = new java.util.HashSet<>();
    private TextView selAll, selDelete, selCancel, actExport, actSelect, shootBtn;
    private TextView selPin;
    private LinearLayout photoBtnBar;
    private TextView modePhoto, modeDoc, sortBtnRef;
    private LinearLayout docPanel;
    private LinearLayout docList;
    private boolean docMode;
    private LinearLayout selectBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Night.init(this);
        String path = getIntent().getStringExtra("dir");
        if (path == null) {
            finish();
            return;
        }
        dir = new File(path);
        rootDir = dir;
        currentDir = dir;
        applyImmersive();
        build();
        reload();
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

    @Override
    protected void onResume() {
        super.onResume();
        Life.onResume();
        // 如果是从后台真正回到 App，先退回主页做指纹验证
        if (Life.pending && MainActivity.lockOn(this)) {
            Life.pending = false;
            MainActivity.resetLock();
            Intent mi = new Intent(this, MainActivity.class);
            mi.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(mi);
            finish();
            return;
        }
        reload();
        if (docMode) reloadDocs();

        // App 内相机回来：只新增了 1 张就顺手问一句备注
        if (cameraCountBefore >= 0) {
            if (photos.size() == cameraCountBefore + 1) {
                File latest = photos.get(photos.size() - 1);
                cameraCountBefore = -1;
                if (Notes.get(currentDir, latest).length() == 0) askQuickNote(latest);
            } else {
                cameraCountBefore = -1;
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        Life.onPause();
    }

    private int dp(int v) {
        return (int) android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp((int) radiusDp));
        return d;
    }

    private void build() {
        FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundColor(Night.page);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.TOP);
        root.setPadding(dp(16), statusBarHeight() + dp(10), dp(16), 0);

        // 顶栏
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
                if (!currentDir.equals(rootDir) && currentDir.getParentFile() != null) {
                    currentDir = currentDir.getParentFile();
                    setSelecting(false);
                    reload();
                } else {
                    finish();
                }
            }
        });
        bar.addView(back);

        TextView title = new TextView(this);
        titleView = title;
        title.setText(Store.nameOf(dir));
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Night.main);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);

        countText = new TextView(this);
        countText.setTextSize(11);
        countText.setTextColor(Night.faint);
        countText.setPadding(0, 0, dp(8), 0);
        bar.addView(countText);

        final TextView sortBtn = new TextView(this);
        sortBtn.setText("时间↓");
        sortBtn.setTextSize(12);
        sortBtn.setTextColor(Night.sub);
        sortBtn.setPadding(dp(4), dp(6), dp(8), dp(6));
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                newestFirst = !newestFirst;
                getSharedPreferences("projcam", MODE_PRIVATE).edit()
                        .putBoolean("newest_first", newestFirst).apply();
                sortBtn.setText(newestFirst ? "时间↓" : "时间↑");
                reload();
                grid.setSelection(0);
            }
        });
        bar.addView(sortBtn);

        TextView trashBtn = new TextView(this);
        trashBtn.setText("回收站");
        trashBtn.setTextSize(12);
        trashBtn.setTextColor(Night.sub);
        trashBtn.setPadding(dp(8), dp(6), dp(6), dp(6));
        trashBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTrash();
            }
        });
        bar.addView(trashBtn);

        actExport = new TextView(this);
        actExport.setText("导出");
        actExport.setTextSize(12);
        actExport.setTextColor(Night.accent);
        actExport.setPadding(dp(8), dp(6), dp(8), dp(6));
        actExport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askExport();
            }
        });
        bar.addView(actExport);

        actSelect = new TextView(this);
        actSelect.setText("选择");
        actSelect.setTextSize(12);
        actSelect.setTextColor(Night.accent);
        actSelect.setPadding(dp(8), dp(6), dp(4), dp(6));
        actSelect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setSelecting(true);
            }
        });
        bar.addView(actSelect);
        root.addView(bar);
        sortBtnRef = sortBtn;

        // 照片 / 文档 切换
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(0, dp(8), 0, dp(2));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seg.setLayoutParams(segLp);

        modePhoto = new TextView(this);
        modePhoto.setText("照片");
        modeDoc = new TextView(this);
        modeDoc.setText("文档");
        TextView[] chips = new TextView[]{modePhoto, modeDoc};
        for (int i = 0; i < chips.length; i++) {
            TextView t = chips[i];
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(16), dp(7), dp(16), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            t.setLayoutParams(lp);
            seg.addView(t);
        }
        modePhoto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setDocMode(false);
            }
        });
        modeDoc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setDocMode(true);
            }
        });
        TextView segSpacer = new TextView(this);
        segSpacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        seg.addView(segSpacer);

        pasteBtn = new TextView(this);
        pasteBtn.setTextSize(12.5f);
        pasteBtn.setGravity(Gravity.CENTER);
        pasteBtn.setTextColor(0xFFFFFFFF);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(Night.dark ? 0xFF3E63D8 : 0xFF2F6BFF);
        pbg.setCornerRadius(dp(16));
        pasteBtn.setBackground(pbg);
        pasteBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
        pasteBtn.setVisibility(View.GONE);
        pasteBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteClipboard();
            }
        });
        seg.addView(pasteBtn);

        root.addView(seg);

        // 事件文件夹条：进入项目后仍可新建文件夹，点名字进去，照片可在文件夹间移动/复制/粘贴
        folderRow = new LinearLayout(this);
        folderRow.setOrientation(LinearLayout.VERTICAL);
        folderRow.setPadding(0, dp(4), 0, dp(2));
        folderScroll = folderRow;
        root.addView(folderRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 多选工具条（默认隐藏）
        selectBar = new LinearLayout(this);
        selectBar.setOrientation(LinearLayout.HORIZONTAL);
        selectBar.setGravity(Gravity.CENTER_VERTICAL);
        selectBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        selectBar.setLayoutParams(sbLp);

        selAll = new TextView(this);
        selAll.setText("全选");
        selAll.setTextSize(13);
        selAll.setTextColor(Night.accent);
        selAll.setPadding(dp(4), dp(8), dp(16), dp(8));
        selAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selected.size() == photos.size()) selected.clear();
                else selected.addAll(photos);
                updateSelectBar();
                adapter.notifyDataSetChanged();
            }
        });
        selectBar.addView(selAll);

        TextView spacer = new TextView(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        selectBar.addView(spacer);

        TextView selMove = new TextView(this);
        selMove.setText("移动");
        selMove.setTextSize(13);
        selMove.setTextColor(Night.accent);
        selMove.setPadding(dp(8), dp(8), dp(8), dp(8));
        selMove.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                putClipboard(true);
            }
        });
        selectBar.addView(selMove);

        TextView selCopy = new TextView(this);
        selCopy.setText("复制");
        selCopy.setTextSize(13);
        selCopy.setTextColor(Night.accent);
        selCopy.setPadding(dp(8), dp(8), dp(8), dp(8));
        selCopy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                putClipboard(false);
            }
        });
        selectBar.addView(selCopy);

        selPin = new TextView(this);
        selPin.setTextSize(13);
        selPin.setTextColor(0xFFE59A1E);
        selPin.setPadding(dp(12), dp(8), dp(8), dp(8));
        selPin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selected.isEmpty()) return;
                String scope = Pins.photoScope(dir.getName());
                boolean allPinned = true;
                for (File f : selected) {
                    if (!Pins.has(ProjectActivity.this, scope, f.getName())) {
                        allPinned = false;
                        break;
                    }
                }
                for (File f : selected) {
                    Pins.set(ProjectActivity.this, scope, f.getName(), !allPinned);
                }
                Toast.makeText(ProjectActivity.this, allPinned ? "已取消置顶" : "已置顶",
                        Toast.LENGTH_SHORT).show();
                selected.clear();
                setSelecting(false);
                reload();
            }
        });
        selectBar.addView(selPin);

        selDelete = new TextView(this);
        selDelete.setTextSize(13);
        selDelete.setTextColor(Night.danger);
        selDelete.setPadding(dp(12), dp(8), dp(12), dp(8));
        selDelete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askDeleteSelected();
            }
        });
        selectBar.addView(selDelete);

        selCancel = new TextView(this);
        selCancel.setText("取消");
        selCancel.setTextSize(13);
        selCancel.setTextColor(Night.sub);
        selCancel.setPadding(dp(12), dp(8), dp(4), dp(8));
        selCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setSelecting(false);
            }
        });
        selectBar.addView(selCancel);
        root.addView(selectBar);

        // 照片网格
        grid = new GridView(this);
        grid.setNumColumns(3);
        int gap = dp(4);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(gap);
        grid.setPadding(0, dp(8), 0, dp(96));
        grid.setClipToPadding(false);
        adapter = new ThumbAdapter();
        grid.setAdapter(adapter);
        // 滑动多选：多选模式下按住并拖动，手指划过的整段都会被选中/取消
        grid.setOnTouchListener(new View.OnTouchListener() {
            private int anchor = -1;
            private boolean addMode = true;
            private int lastPos = -1;

            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                if (!selecting) return false;
                int pos = grid.pointToPosition((int) e.getX(), (int) e.getY());
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        anchor = pos;
                        lastPos = pos;
                        if (pos >= 0 && pos < photos.size()) {
                            addMode = !selected.contains(photos.get(pos));
                            applyTo(pos, addMode);
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (pos >= 0 && pos != lastPos && anchor >= 0) {
                            lastPos = pos;
                            int from = Math.min(anchor, pos);
                            int to = Math.max(anchor, pos);
                            for (int i = from; i <= to && i < photos.size(); i++) {
                                applyTo(i, addMode);
                            }
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        anchor = -1;
                        lastPos = -1;
                        return true;
                }
                return false;
            }

            private void applyTo(int index, boolean add) {
                if (index < 0 || index >= photos.size()) return;
                File f = photos.get(index);
                if (add) {
                    if (!selected.contains(f)) selected.add(f);
                    else return; // 状态没变就不刷新，减少重绘
                } else {
                    if (!selected.remove(f)) return;
                }
                updateSelectBar();
                adapter.refreshCell(index);
            }
        });

        grid.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                File f = photos.get(position);
                if (selecting) {
                    if (selected.contains(f)) selected.remove(f);
                    else selected.add(f);
                    updateSelectBar();
                    adapter.refreshCell(position);
                } else {
                    showPhoto(f);
                }
            }
        });
        grid.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (!selecting) {
                    setSelecting(true);
                    selected.add(photos.get(position));
                    updateSelectBar();
                    adapter.notifyDataSetChanged();
                }
                return true;
            }
        });
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(grid, gridLp);

        // 文档面板（与照片网格互斥显示）
        docPanel = new LinearLayout(this);
        docPanel.setOrientation(LinearLayout.VERTICAL);
        docPanel.setVisibility(View.GONE);
        docPanel.setPadding(0, dp(6), 0, dp(90));
        docPanel.setClipToPadding(false);

        LinearLayout docHead = new LinearLayout(this);
        docHead.setOrientation(LinearLayout.HORIZONTAL);
        docHead.setGravity(Gravity.CENTER_VERTICAL);

        TextView docHint = new TextView(this);
        docHint.setText("项目文档：新建，或导入 PDF / Word / Excel / PPT");
        docHint.setTextSize(11);
        docHint.setTextColor(Night.faint);
        docHint.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        docHead.addView(docHint);

        TextView importDoc = new TextView(this);
        importDoc.setText("＋ 导入");
        importDoc.setTextSize(13);
        importDoc.setTextColor(Night.accent);
        importDoc.setPadding(dp(10), dp(8), dp(4), dp(8));
        importDoc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickDocs();
            }
        });
        docHead.addView(importDoc);

        TextView newDoc = new TextView(this);
        newDoc.setText("＋ 新建");
        newDoc.setTextSize(13);
        newDoc.setTextColor(Night.accent);
        newDoc.setPadding(dp(10), dp(8), dp(4), dp(8));
        newDoc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askNewDoc();
            }
        });
        docHead.addView(newDoc);
        docPanel.addView(docHead);

        android.widget.ScrollView docScroll = new android.widget.ScrollView(this);
        docList = new LinearLayout(this);
        docList.setOrientation(LinearLayout.VERTICAL);
        docList.setPadding(0, dp(6), 0, 0);
        docScroll.addView(docList);
        docPanel.addView(docScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams docLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(docPanel, docLp);

        outer.addView(root);
        paintModeChips();

        // 悬浮拍照按钮
        TextView shoot = new TextView(this);
        shootBtn = shoot;
        shoot.setText("📷  拍照");
        shoot.setTextSize(15);
        shoot.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        shoot.setTextColor(0xFFFFFFFF);
        shoot.setGravity(Gravity.CENTER);
        GradientDrawable sb = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                Night.dark ? new int[]{0xFF3E63D8, 0xFF5C86FF} : new int[]{0xFF2F6BFF, 0xFF4F8DFF});
        sb.setCornerRadius(dp(28));
        shoot.setBackground(sb);
        LinearLayout.LayoutParams shootLp = new LinearLayout.LayoutParams(dp(136), dp(54));
        shoot.setLayoutParams(shootLp);
        shoot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (useSystemCamera()) {
                    shootWithSystemCamera();
                } else {
                    Intent it = new Intent(ProjectActivity.this, CameraActivity.class);
                    it.putExtra("dir", currentDir.getAbsolutePath());
                    startActivity(it);
                }
            }
        });
        // 相册导入（次要按钮）
        TextView importBtn = new TextView(this);
        importBtn.setText("相册导入");
        importBtn.setTextSize(14);
        importBtn.setTextColor(Night.dark ? 0xFFD6E0FF : 0xFF2F6BFF);
        importBtn.setGravity(Gravity.CENTER);
        GradientDrawable ibg = new GradientDrawable();
        ibg.setColor(Night.dark ? 0xFF232C3E : 0xFFEDF2FF);
        ibg.setCornerRadius(dp(28));
        ibg.setStroke(dp(1), Night.dark ? 0xFF3A4763 : 0xFFD8E3FF);
        importBtn.setBackground(ibg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(112), dp(54));
        ilp.rightMargin = dp(12);
        importBtn.setLayoutParams(ilp);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFromGallery();
            }
        });

        LinearLayout photoBar = new LinearLayout(this);
        photoBar.setOrientation(LinearLayout.HORIZONTAL);
        photoBar.setGravity(Gravity.CENTER);
        photoBar.addView(importBtn);
        photoBar.addView(shoot);
        FrameLayout.LayoutParams pblp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pblp.bottomMargin = dp(22);
        photoBar.setLayoutParams(pblp);
        outer.addView(photoBar);
        photoBtnBar = photoBar;

        setContentView(outer);
    }

    private void showTrash() {
        final List<Trash.Item> items = Trash.list(dir);
        if (items.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("回收站")
                    .setMessage("回收站是空的。删除的照片和文档会先到这里，永久保留，可随时恢复。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        box.setPadding(pad, dp(6), pad, dp(6));

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        int h = Math.min(items.size() * dp(64), dp(420));
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h));
        sv.addView(listBox);
        box.addView(sv);

        java.text.SimpleDateFormat fmt =
                new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
        final AlertDialog[] holder = new AlertDialog[1];

        for (int i = 0; i < items.size(); i++) {
            final Trash.Item it = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView t1 = new TextView(this);
            t1.setText(("photo".equals(it.type) ? "照片 · " : "文档 · ") + it.name);
            t1.setTextSize(13);
            t1.setTextColor(Night.main);
            t1.setSingleLine(true);
            t1.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText("删除于 " + fmt.format(new java.util.Date(it.deletedAt)));
            t2.setTextSize(10);
            t2.setTextColor(Night.faint);
            texts.addView(t2);
            row.addView(texts);

            TextView previewBtn = new TextView(this);
            previewBtn.setText("预览");
            previewBtn.setTextSize(12);
            previewBtn.setTextColor(Night.sub);
            previewBtn.setPadding(dp(6), dp(6), dp(8), dp(6));
            previewBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if ("photo".equals(it.type)) previewTrashPhoto(it);
                    else previewTrashDoc(it);
                }
            });
            row.addView(previewBtn);

            TextView restore = new TextView(this);
            restore.setText("恢复");
            restore.setTextSize(12);
            restore.setTextColor(Night.accent);
            restore.setPadding(dp(8), dp(6), dp(8), dp(6));
            restore.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean ok = Trash.restore(dir, it);
                    Toast.makeText(ProjectActivity.this,
                            ok ? "已恢复到项目" : "恢复失败", Toast.LENGTH_SHORT).show();
                    reload();
                    if (docMode) reloadDocs();
                    if (holder[0] != null) holder[0].dismiss();
                    showTrash();
                }
            });
            row.addView(restore);

            TextView del = new TextView(this);
            del.setText("彻底删除");
            del.setTextSize(11);
            del.setTextColor(Night.danger);
            del.setPadding(dp(6), dp(6), 0, dp(6));
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new AlertDialog.Builder(ProjectActivity.this)
                            .setTitle("彻底删除")
                            .setMessage("「" + it.name + "」将被永久删除，无法恢复。")
                            .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    Trash.purge(dir, it);
                                    if (holder[0] != null) holder[0].dismiss();
                                    showTrash();
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }
            });
            row.addView(del);
            listBox.addView(row);
        }

        TextView clearAll = new TextView(this);
        clearAll.setText("清空回收站（永久删除）");
        clearAll.setTextSize(11);
        clearAll.setTextColor(Night.danger);
        clearAll.setPadding(0, dp(10), 0, 0);
        clearAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(ProjectActivity.this)
                        .setTitle("清空回收站")
                        .setMessage("回收站内 " + items.size() + " 个文件将被永久删除。")
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                Trash.clear(dir);
                                showTrash();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        box.addView(clearAll);

        holder[0] = new AlertDialog.Builder(this)
                .setTitle("回收站（" + items.size() + "）")
                .setView(box)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 预览回收站里的文档：直接用 WebView 渲染 HTML，只读、不执行脚本 */
    private void previewTrashDoc(final Trash.Item it) {
        final File f = new File(Trash.dirOf(dir), it.stored);
        if (!f.exists()) {
            Toast.makeText(this, "文档已不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(0xFFFFFFFF);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFFF3F6FB);
        bar.setPadding(dp(14), dp(8), dp(10), dp(8));

        TextView title = new TextView(this);
        title.setText("回收站 · " + it.name);
        title.setTextSize(13);
        title.setTextColor(0xFF1F2937);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);

        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(17);
        close.setTextColor(0xFF4B5563);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(12), dp(4), dp(6), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        bar.addView(close);
        page.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        WebView web = new WebView(this);
        web.setBackgroundColor(0xFFFFFFFF);
        android.webkit.WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(false);
        ws.setAllowFileAccess(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        // 文档保存的是正文片段，直接按文件加载没有排版，字号会按桌面宽度缩得很小；
        // 这里套一层手机排版，正文 20px，图片自适应宽度。
        ws.setTextZoom(100);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        String ink = Night.dark ? "#E8ECF3" : "#1B2230";
        String bg = Night.dark ? "#1A2028" : "#FFFFFF";
        String html = "<!DOCTYPE html><html><head><meta name=\"viewport\" "
                + "content=\"width=device-width,initial-scale=1\">"
                + "<style>body{margin:0;padding:18px 18px 40px;background:" + bg + ";color:" + ink
                + ";font-family:-apple-system,'Noto Sans CJK SC',sans-serif;font-size:20px;"
                + "line-height:1.8;}"
                + "img{max-width:100%;height:auto;border-radius:10px;margin:10px 0;display:block;}"
                + "h2{font-size:24px;margin:20px 0 10px;}h3{font-size:21px;margin:16px 0 8px;}"
                + "hr{border:none;border-top:1px solid " + (Night.dark ? "#2E3A47" : "#E3E8F2")
                + ";margin:16px 0;}ul,ol{padding-left:24px;}"
                + "</style></head><body>" + Docs.read(f) + "</body></html>";
        web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
        page.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setContentView(page);
        dialog.show();
    }

    /** 预览回收站里的照片：与项目内看大图一致，支持双指缩放和放大后拖动 */
    private void previewTrashPhoto(final Trash.Item it) {
        final File f = new File(Trash.dirOf(dir), it.stored);
        if (!f.exists()) {
            Toast.makeText(this, "照片已不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(0xFF000000);

        final ZoomImageView ziv = new ZoomImageView(this);
        page.addView(ziv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ziv.setBitmap(loadForView(f));

        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(0xFFFFFFFF);
        close.setGravity(Gravity.CENTER);
        close.setBackground(rounded(0x99000000, 18));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(36), dp(36),
                Gravity.TOP | Gravity.END);
        clp.topMargin = dp(32);
        clp.rightMargin = dp(16);
        page.addView(close, clp);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        TextView title = new TextView(this);
        title.setText("回收站 · " + it.name);
        title.setTextSize(11);
        title.setTextColor(0xCCFFFFFF);
        title.setPadding(0, 0, 0, dp(28));
        title.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        page.addView(title, tlp);

        dialog.setContentView(page);
        dialog.show();
    }

    private void setDocMode(boolean on) {
        docMode = on;
        if (on && selecting) setSelecting(false);
        if (grid != null) grid.setVisibility(on ? View.GONE : View.VISIBLE);
        if (docPanel != null) docPanel.setVisibility(on ? View.VISIBLE : View.GONE);
        if (photoBtnBar != null) photoBtnBar.setVisibility(on ? View.GONE : View.VISIBLE);
        else if (shootBtn != null) shootBtn.setVisibility(on ? View.GONE : View.VISIBLE);
        if (sortBtnRef != null) sortBtnRef.setVisibility(on ? View.GONE : View.VISIBLE);
        if (folderScroll != null) folderScroll.setVisibility(on ? View.GONE : View.VISIBLE);
        if (actExport != null) actExport.setVisibility(on ? View.GONE : View.VISIBLE);
        if (actSelect != null) actSelect.setVisibility(on ? View.GONE : View.VISIBLE);
        paintModeChips();
        if (on) reloadDocs();
    }

    private void paintModeChips() {
        TextView[] chips = new TextView[]{modePhoto, modeDoc};
        for (int i = 0; i < chips.length; i++) {
            boolean active = (i == 1) == docMode;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active
                    ? (Night.dark ? 0xFF2B3A55 : 0xFFE3ECFF)
                    : Night.soft);
            bg.setCornerRadius(dp(14));
            chips[i].setBackground(bg);
            chips[i].setTextColor(active ? Night.accent : Night.sub);
        }
    }

    private void reloadDocs() {
        if (docList == null) return;
        docList.removeAllViews();
        List<Docs.Doc> docs = Docs.list(dir);
        final String dScope = Pins.docScope(dir.getName());
        java.util.Collections.sort(docs, new java.util.Comparator<Docs.Doc>() {
            @Override
            public int compare(Docs.Doc a, Docs.Doc b) {
                boolean pa = Pins.has(ProjectActivity.this, dScope, a.id);
                boolean pb = Pins.has(ProjectActivity.this, dScope, b.id);
                if (pa != pb) return pa ? -1 : 1;
                return Long.compare(b.updated, a.updated);
            }
        });
        if (docs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有文档。点右上「＋ 新建」写第一篇。");
            empty.setTextSize(12);
            empty.setTextColor(Night.faint);
            empty.setPadding(0, dp(24), 0, dp(8));
            empty.setGravity(Gravity.CENTER);
            docList.addView(empty);
            return;
        }
        java.text.SimpleDateFormat fmt =
                new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
        for (int i = 0; i < docs.size(); i++) {
            final Docs.Doc d = docs.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = rounded(Night.card, 18);
            bg.setStroke(dp(1), Night.hair);
            row.setBackground(bg);
            row.setPadding(dp(16), dp(14), dp(14), dp(14));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(10);
            row.setLayoutParams(rlp);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            name.setText(d.name);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(Night.main);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name);

            TextView meta = new TextView(this);
            String pv = Docs.describe(d);
            boolean dpin = Pins.has(ProjectActivity.this, Pins.docScope(dir.getName()), d.id);
            meta.setText((dpin ? "★ 置顶　·　" : "")
                    + fmt.format(new java.util.Date(d.updated))
                    + (pv.length() > 0 ? "　·　" + pv : ""));
            meta.setTextColor(dpin ? 0xFFE59A1E : Night.sub);
            meta.setTextSize(11);
            meta.setTextColor(Night.sub);
            meta.setPadding(0, dp(5), 0, 0);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(meta);

            row.addView(texts);

            TextView arrow = new TextView(this);
            arrow.setText("›");
            arrow.setTextSize(19);
            arrow.setTextColor(Night.faint);
            arrow.setPadding(dp(4), 0, dp(2), 0);
            row.addView(arrow);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (d.isHtml()) {
                        Intent it = new Intent(ProjectActivity.this, DocActivity.class);
                        it.putExtra("dir", dir.getAbsolutePath());
                        it.putExtra("docId", d.id);
                        startActivity(it);
                    } else {
                        Intent it = new Intent(ProjectActivity.this, OfficeViewActivity.class);
                        it.putExtra("path", d.file.getAbsolutePath());
                        startActivity(it);
                    }
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    final String scope = Pins.docScope(dir.getName());
                    boolean on = Pins.has(ProjectActivity.this, scope, d.id);
                    String[] items = new String[]{
                            on ? "取消置顶" : "置顶", "重命名", "删除文档"};
                    Sheet.show(ProjectActivity.this, d.name, items, new Sheet.OnPick() {
                        @Override
                        public void onPick(int which) {
                            if (which == 0) {
                                boolean pinOn = !Pins.has(ProjectActivity.this, scope, d.id);
                                Pins.set(ProjectActivity.this, scope, d.id, pinOn);
                                Toast.makeText(ProjectActivity.this,
                                        pinOn ? "已置顶" : "已取消置顶",
                                        Toast.LENGTH_SHORT).show();
                                reloadDocs();
                            } else if (which == 1) {
                                askRenameDoc(d);
                            } else {
                                askDeleteDoc(d);
                            }
                        }
                    });
                    return true;
                }
            });
            docList.addView(row);
        }
    }

    /** 选择 PDF / Word / Excel / PPT 等文件导入当前项目 */
    private void pickDocs() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            it.addCategory(Intent.CATEGORY_OPENABLE);
            it.setType("*/*");
            it.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            it.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/pdf",
                    "application/msword",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.ms-excel",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.ms-powerpoint",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "text/plain", "text/csv", "application/rtf",
                    "application/vnd.oasis.opendocument.text",
                    "application/vnd.oasis.opendocument.spreadsheet",
                    "application/vnd.oasis.opendocument.presentation"});
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (it.resolveActivity(getPackageManager()) != null) {
                startActivityForResult(it, REQ_DOC_IMPORT);
                return;
            }
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.setType("*/*");
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            g.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(g, REQ_DOC_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开文件选择器：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void importDocs(Intent data) {
        Map<String, Uri> uris = new LinkedHashMap<>();
        if (data != null) {
            android.content.ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) uris.put(u.toString(), u);
                }
            }
            if (data.getData() != null) uris.put(data.getData().toString(), data.getData());
        }
        if (uris.isEmpty()) {
            Toast.makeText(this, "没有拿到文件", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<Uri> list = new ArrayList<Uri>(uris.values());
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在导入 " + list.size() + " 个文件…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                String bad = "";
                for (Uri u : list) {
                    try {
                        String name = docDisplayName(u);
                        String ext = Docs.extOf(name);
                        if ("bin".equals(ext)) ext = docExtFromMime(getContentResolver().getType(u));
                        java.io.InputStream in = getContentResolver().openInputStream(u);
                        Docs.importFile(dir, name, ext, in);
                        ok++;
                    } catch (Throwable t) {
                        bad = t.getMessage() == null ? "未知错误" : t.getMessage();
                    }
                }
                final int done = ok;
                final String err = bad;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try { pd.dismiss(); } catch (Throwable ignored) {}
                        if (done > 0) {
                            Toast.makeText(ProjectActivity.this,
                                    "已导入 " + done + " 个文件", Toast.LENGTH_SHORT).show();
                            reloadDocs();
                        } else {
                            Toast.makeText(ProjectActivity.this,
                                    "导入失败：" + err, Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private String docDisplayName(Uri uri) {
        String name = null;
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && c.moveToFirst()) name = c.getString(i);
                c.close();
            }
        } catch (Throwable ignored) {}
        if (name == null || name.length() == 0) {
            name = uri.getLastPathSegment();
        }
        if (name == null || name.length() == 0) name = "办公文件";
        return name;
    }

    private String docExtFromMime(String mime) {
        if (mime == null) return "bin";
        if (mime.equals("application/pdf")) return "pdf";
        if (mime.contains("wordprocessingml")) return "docx";
        if (mime.equals("application/msword")) return "doc";
        if (mime.contains("spreadsheetml")) return "xlsx";
        if (mime.equals("application/vnd.ms-excel")) return "xls";
        if (mime.contains("presentationml")) return "pptx";
        if (mime.equals("application/vnd.ms-powerpoint")) return "ppt";
        if (mime.startsWith("text/")) return "txt";
        if (mime.contains("opendocument.text")) return "odt";
        if (mime.contains("opendocument.spreadsheet")) return "ods";
        if (mime.contains("opendocument.presentation")) return "odp";
        return "bin";
    }

    /** 用系统里已装的 WPS / Office / PDF 阅读器打开导入的文件 */
    private void openOfficeDoc(File f) {
        if (f == null || !f.exists()) {
            Toast.makeText(this, "文件不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(PhotoProvider.uriFor(f), PhotoProvider.mimeOf(f));
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(view);
        } catch (Throwable t) {
            Toast.makeText(this, "没有能打开 " + f.getName() + " 的应用，装个 WPS 或 Office 再试",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void askNewDoc() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("文档名称");
        input.setTextColor(Night.main);
        input.setHintTextColor(Night.faint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("新建文档")
                .setView(input)
                .setPositiveButton("创建", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String n = input.getText().toString().trim();
                        if (n.length() == 0) n = "未命名文档";
                        Docs.Doc d = Docs.create(dir, n);
                        reloadDocs();
                        Intent it = new Intent(ProjectActivity.this, DocActivity.class);
                        it.putExtra("dir", dir.getAbsolutePath());
                        it.putExtra("docId", d.id);
                        startActivity(it);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askRenameDoc(final Docs.Doc d) {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setText(d.name);
        input.setSelection(input.getText().length());
        input.setTextColor(Night.main);
        input.setHintTextColor(Night.faint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String n = input.getText().toString().trim();
                        if (n.length() == 0) return;
                        Docs.rename(dir, d, n);
                        reloadDocs();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askDeleteDoc(final Docs.Doc d) {
        new AlertDialog.Builder(this)
                .setTitle("删除文档")
                .setMessage("「" + d.name + "」会移到回收站，可随时恢复。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Trash.moveDoc(dir, d);
                        reloadDocs();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void setSelecting(boolean on) {
        selecting = on;
        if (!on) selected.clear();
        if (selectBar != null) selectBar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (actExport != null) actExport.setVisibility(on ? View.GONE : View.VISIBLE);
        if (actSelect != null) actSelect.setVisibility(on ? View.GONE : View.VISIBLE);
        if (photoBtnBar != null) photoBtnBar.setVisibility(on ? View.GONE : View.VISIBLE);
        else if (shootBtn != null) shootBtn.setVisibility(on ? View.GONE : View.VISIBLE);
        updateSelectBar();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void updateSelectBar() {
        if (selDelete != null) selDelete.setText("删除 (" + selected.size() + ")");
        if (selPin != null) {
            boolean allPinned = !selected.isEmpty();
            String scope = Pins.photoScope(dir.getName());
            for (File f : selected) {
                if (!Pins.has(this, scope, f.getName())) {
                    allPinned = false;
                    break;
                }
            }
            selPin.setText(allPinned && !selected.isEmpty() ? "取消置顶" : "置顶");
        }
    }

    private void askDeleteSelected() {
        if (selected.isEmpty()) {
            Toast.makeText(this, "先选几张要删的照片", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除 " + selected.size() + " 张照片")
                .setMessage("照片会移到回收站，可随时恢复。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        for (File f : new java.util.ArrayList<>(selected)) {
                            Trash.movePhoto(dir, f);
                            Notes.remove(currentDir, f);
                        }
                        selected.clear();
                        setSelecting(false);
                        reload();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 批量导出到系统相册（App 内存储不变，属于主动复制出来） */
    /** 导出项目：美化版选项面板 */
    private void askExport() {
        final int docCount = Docs.list(dir).size();

        final String[] titles = new String[]{
                "打包 ZIP", "单文件 HTML", "合成 PDF", "导出照片到相册"
        };
        final String[] descs = new String[]{
                "照片原图 + 文档网页，解压即看，无损存档",
                "一个文件看全部，微信/QQ 直接发",
                "照片 + 文档合成一份，方便发送与打印",
                "只把 JPG 复制到系统相册 Pictures/分类相机"
        };
        final String[] badges = new String[]{"ZIP", "HTML", "PDF", "JPG"};
        final int[] tints = new int[]{0xFF2F6BFF, 0xFF1FA97D, 0xFFE3574F, 0xFFE59A1E};

        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(18), dp(24), dp(18), dp(24));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(Night.card, 22));
        card.setPadding(0, dp(18), 0, dp(10));

        TextView title = new TextView(this);
        title.setText("导出项目");
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Night.main);
        title.setPadding(dp(20), 0, dp(20), dp(4));
        card.addView(title);

        final int allCount = Store.allPhotos(dir).size();
        final int hereCount = photos.size();
        final boolean inSub = !currentDir.equals(rootDir);

        TextView sub = new TextView(this);
        sub.setText(Store.nameOf(dir) + "　·　" + allCount + " 张照片　·　"
                + docCount + " 篇文档");
        sub.setTextSize(12.5f);
        sub.setTextColor(Night.sub);
        sub.setPadding(dp(20), 0, dp(20), dp(10));
        card.addView(sub);

        // 导出范围：整个项目（含所有文件夹）/ 仅当前文件夹
        final boolean[] wholeProject = new boolean[]{true};
        final TextView scopeTip = new TextView(this);
        final TextView chipAll = new TextView(this);
        final TextView chipHere = new TextView(this);

        if (inSub) {
            LinearLayout scopeRow = new LinearLayout(this);
            scopeRow.setOrientation(LinearLayout.HORIZONTAL);
            scopeRow.setPadding(dp(20), 0, dp(20), dp(6));

            chipAll.setText("整个项目 " + allCount);
            chipHere.setText("仅本文件夹 " + hereCount);

            TextView[] chips = new TextView[]{chipAll, chipHere};
            for (int i = 0; i < chips.length; i++) {
                final boolean whole = i == 0;
                TextView chip = chips[i];
                chip.setTextSize(12.5f);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(12), dp(8), dp(12), dp(8));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                clp.rightMargin = i == 0 ? dp(8) : 0;
                chip.setLayoutParams(clp);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        wholeProject[0] = whole;
                        paintScope.run();
                    }
                });
                scopeRow.addView(chip);
            }
            paintScope = new Runnable() {
                @Override
                public void run() {
                    paintChip(chipAll, wholeProject[0]);
                    paintChip(chipHere, !wholeProject[0]);
                    scopeTip.setText(wholeProject[0]
                            ? "将打包整个项目（含 " + currentDir.getName() + " 之外的文件夹）"
                            : "只打包「" + currentDir.getName() + "」里的 " + hereCount + " 张，不含其它文件夹");
                }
            };
            scopeRow.setTag("scopeRow");
            card.addView(scopeRow);

            scopeTip.setTextSize(11.5f);
            scopeTip.setTextColor(Night.sub);
            scopeTip.setPadding(dp(22), 0, dp(20), dp(10));
            card.addView(scopeTip);
            paintScope.run();
        }

        for (int i = 0; i < titles.length; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(11), dp(12), dp(11));
            row.setBackground(rowBackground(i == titles.length - 1));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = dp(10);
            rlp.rightMargin = dp(10);
            rlp.bottomMargin = dp(4);
            row.setLayoutParams(rlp);

            // 左侧圆形徽标
            TextView badge = new TextView(this);
            badge.setText(badges[i]);
            badge.setTextSize(10.5f);
            badge.setLetterSpacing(0.04f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(tints[i]);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor((tints[i] & 0x00FFFFFF) | 0x1A000000);
            badgeBg.setCornerRadius(dp(11));
            badge.setBackground(badgeBg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(46), dp(38));
            blp.rightMargin = dp(12);
            badge.setLayoutParams(blp);
            row.addView(badge);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            texts.setLayoutParams(tlp);

            TextView t = new TextView(this);
            t.setText(titles[i]);
            t.setTextSize(15);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextColor(Night.main);
            texts.addView(t);

            TextView d = new TextView(this);
            d.setText(descs[i]);
            d.setTextSize(11.5f);
            d.setTextColor(Night.sub);
            d.setPadding(0, dp(3), 0, 0);
            texts.addView(d);

            row.addView(texts);

            TextView arrow = new TextView(this);
            arrow.setText("›");
            arrow.setTextSize(20);
            arrow.setTextColor(Night.faint);
            arrow.setPadding(dp(6), 0, dp(2), 0);
            row.addView(arrow);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    exportDismiss();
                    if (which == 3) exportPhotosLegacy();
                    else runExport(which, wholeProject[0]);
                }
            });
            card.addView(row);
        }

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(14.5f);
        cancel.setTextColor(Night.sub);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(12), 0, dp(10));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportDismiss();
            }
        });
        card.addView(cancel);

        wrap.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        exportDialog = new Dialog(this);
        exportDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        exportDialog.setContentView(wrap);
        android.view.Window win = exportDialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        exportDialog.show();
        android.view.Window w2 = exportDialog.getWindow();
        if (w2 != null) {
            w2.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private Dialog exportDialog;
    private Runnable paintScope = new Runnable() {
        @Override
        public void run() {
        }
    };

    private void paintChip(TextView chip, boolean active) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(12));
        d.setColor(active ? 0xFF2F6BFF : Night.soft);
        chip.setBackground(d);
        chip.setTextColor(active ? 0xFFFFFFFF : Night.main);
        chip.setTypeface(Typeface.DEFAULT_BOLD, active ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void exportDismiss() {
        try {
            if (exportDialog != null) exportDialog.dismiss();
        } catch (Throwable ignored) {
        }
        exportDialog = null;
    }

    /** 行背景：普通行浅灰卡片，最后一行为分隔色，点击有水波纹感 */
    private GradientDrawable rowBackground(boolean last) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(last ? (Night.dark ? 0xFF202834 : 0xFFF6F8FC) : Night.soft);
        d.setCornerRadius(dp(14));
        return d;
    }

    private void runExport(final int which, final boolean allFolders) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在导出…");
        pd.setCancelable(false);
        pd.show();

        new Thread(new Runnable() {
            @Override
            public void run() {
                File out = null;
                String mime = "application/zip";
                String name = "";
                try {
                    File scope = allFolders ? rootDir : currentDir;
                    if (which == 0) {
                        out = Exporter.exportZip(ProjectActivity.this, dir, scope, allFolders);
                        mime = "application/zip";
                    } else if (which == 1) {
                        out = Exporter.exportHtml(ProjectActivity.this, dir, scope, allFolders);
                        mime = "text/html";
                    } else {
                        out = Exporter.exportPdf(ProjectActivity.this, dir, scope, allFolders);
                        mime = "application/pdf";
                    }
                    if (out != null) name = out.getName();
                } catch (Throwable t) {
                    final String msg = t.getMessage() == null
                            ? t.getClass().getSimpleName() : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            Toast.makeText(ProjectActivity.this, "导出失败：" + msg,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }

                final File res = out;
                final String resName = name;
                final String resMime = mime;
                final android.net.Uri uri = res == null ? null
                        : Exporter.publish(ProjectActivity.this, res, resMime, resName);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        if (res == null || uri == null) {
                            Toast.makeText(ProjectActivity.this, "导出失败：无法写入下载目录",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        final android.net.Uri shareUri = uri;
                        long kb = res.length() / 1024;
                        new AlertDialog.Builder(ProjectActivity.this)
                                .setTitle("导出完成")
                                .setMessage(resName + "（" + kb + " KB）\n"
                                        + "已保存到 Download/分类相机导出/\n"
                                        + "用文件管理器或浏览器即可打开，也可以直接分享。")
                                .setPositiveButton("分享", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d, int w) {
                                        try {
                                            Intent send = new Intent(Intent.ACTION_SEND);
                                            send.setType(resMime);
                                            send.putExtra(Intent.EXTRA_STREAM, shareUri);
                                            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                            startActivity(Intent.createChooser(send, "分享导出文件"));
                                        } catch (Throwable t) {
                                            Toast.makeText(ProjectActivity.this, "分享失败：" + t.getMessage(),
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                })
                                .setNegativeButton("知道了", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void exportPhotosLegacy() {
        if (photos.isEmpty()) {
            Toast.makeText(this, "这个项目还没有照片", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("导出 " + photos.size() + " 张照片")
                .setMessage("「" + Store.nameOf(dir) + "」的照片会复制到系统相册"
                        + "（Pictures/分类相机），App 里的原件保留。")
                .setPositiveButton("导出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        exportAll();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void exportAll() {
        final List<File> list = new ArrayList<>(photos);
        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                if (Build.VERSION.SDK_INT >= 29) {
                    String folder = "Pictures/分类相机/" + safeName(Store.nameOf(dir));
                    for (File f : list) {
                        try {
                            android.content.ContentValues v = new android.content.ContentValues();
                            v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, f.getName());
                            v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                            v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, folder);
                            android.net.Uri uri = getContentResolver().insert(
                                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                            if (uri == null) continue;
                            java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                            java.io.FileInputStream in = new java.io.FileInputStream(f);
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                            in.close();
                            os.close();
                            ok++;
                        } catch (Throwable ignored) {
                        }
                    }
                }
                final int done = ok;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (done > 0) {
                            Toast.makeText(ProjectActivity.this,
                                    "已导出 " + done + " 张到 相册/Pictures/分类相机",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            // 低版本或导出失败：直接多图分享
                            shareAll(list);
                        }
                    }
                });
            }
        }).start();
    }

    private String safeName(String name) {
        if (name == null || name.length() == 0) return "未命名项目";
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private void shareAll(List<File> list) {
        try {
            ArrayList<android.net.Uri> uris = new ArrayList<>();
            for (File f : list) uris.add(PhotoProvider.uriFor(f));
            Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
            send.setType("image/jpeg");
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "导出照片"));
        } catch (Throwable t) {
            Toast.makeText(this, "导出失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean useSystemCamera() {
        return getSharedPreferences("projcam", MODE_PRIVATE)
                .getBoolean("use_system_camera", true);
    }

    /** 调系统相机拍一张：先借用 MediaStore 临时条目当输出，拍完立刻搬进项目并删掉临时条目 */
    private void shootWithSystemCamera() {
        try {
            pendingShot = Store.newPhoto(currentDir);
            Intent it = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            pendingUri = null;

            if (Build.VERSION.SDK_INT >= 29) {
                // 走 MediaStore：厂商相机对自家媒体库的输出最配合，不容易写出空文件/坏文件
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                        "projcam_tmp_" + System.currentTimeMillis() + ".jpg");
                v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                        "DCIM/.projcam_tmp");
                // 注意：不能设 IS_PENDING=1，一加/OPPO 相机会认为目标不可写而直接不拍
                pendingUri = getContentResolver().insert(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            }
            if (pendingUri == null) {
                pendingUri = PhotoProvider.uriFor(pendingShot);
            }

            it.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, pendingUri);
            it.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);

            if (it.resolveActivity(getPackageManager()) == null) {
                startInnerCamera();
                return;
            }
            startActivityForResult(it, REQ_SYS_CAMERA);
        } catch (Throwable t) {
            Toast.makeText(this, "调不起系统相机：" + t.getMessage(), Toast.LENGTH_SHORT).show();
            pendingShot = null;
            pendingUri = null;
        }
    }

    /** 从系统相册（或文件）里选照片导入项目，支持多选 */
    private void pickFromGallery() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            it.addCategory(Intent.CATEGORY_OPENABLE);
            it.setType("image/*");
            it.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            // 不套 createChooser：部分国产 ROM 套上 chooser 后会丢掉多选与返回数据
            if (it.resolveActivity(getPackageManager()) != null) {
                startActivityForResult(it, REQ_IMPORT);
                return;
            }
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.setType("image/*");
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            g.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(g, REQ_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开相册：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void importFrom(Uri src) {
        Map<String, Uri> uris = new LinkedHashMap<>();
        android.content.ClipData clip = importClip;
        importClip = null;
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.put(u.toString(), u);
            }
        }
        if (src != null) uris.put(src.toString(), src);
        if (uris.isEmpty()) {
            Toast.makeText(this, "没有拿到照片，请重试（换成「文件」里选也可以）",
                    Toast.LENGTH_LONG).show();
            return;
        }

        final List<Uri> list = new ArrayList<>(uris.values());
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在导入 " + list.size() + " 张…");
        pd.setCancelable(false);
        pd.show();

        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                File last = null;
                for (int i = 0; i < list.size(); i++) {
                    File out = new File(currentDir, "img_" + System.currentTimeMillis() + "_" + i + ".jpg");
                    try {
                        java.io.InputStream in = getContentResolver().openInputStream(list.get(i));
                        if (in == null) continue;
                        java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        in.close();
                        fos.close();
                        // 校验能否解码，坏文件直接丢掉
                        android.graphics.BitmapFactory.Options bo = new android.graphics.BitmapFactory.Options();
                        bo.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeFile(out.getAbsolutePath(), bo);
                        if (bo.outWidth <= 0) {
                            // 部分 HEIC/HEIF 走 BitmapFactory 可能失败，用 ImageDecoder 再救一次
                            boolean rescued = false;
                            if (android.os.Build.VERSION.SDK_INT >= 28) {
                                try {
                                    android.graphics.ImageDecoder.Source isrc =
                                            android.graphics.ImageDecoder.createSource(
                                                    getContentResolver(), list.get(i));
                                    android.graphics.Bitmap bm =
                                            android.graphics.ImageDecoder.decodeBitmap(isrc);
                                    if (bm != null) {
                                        java.io.FileOutputStream fos2 = new java.io.FileOutputStream(out);
                                        bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, fos2);
                                        fos2.close();
                                        bm.recycle();
                                        rescued = out.length() > 0;
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                            if (!rescued) {
                                //noinspection ResultOfMethodCallIgnored
                                out.delete();
                                importLog("decode-fail " + list.get(i));
                                continue;
                            }
                        }
                        ok++;
                        last = out;
                    } catch (Throwable t) {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                        importLog(list.get(i) == null ? "null-uri"
                                : list.get(i).toString() + " -> " + t.getClass().getSimpleName()
                                + ": " + t.getMessage());
                    }
                }
                final int done = ok;
                final File lastFile = last;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        reload();
                        if (done == 0) {
                            new AlertDialog.Builder(ProjectActivity.this)
                                    .setTitle("导入失败")
                                    .setMessage("一张都没读进来，可能是不支持的图片格式或没有读取权限。\n\n诊断信息：\n"
                            + importLogTail())
                                    .setPositiveButton("知道了", null)
                                    .show();
                        } else {
                            Toast.makeText(ProjectActivity.this, "已导入 " + done + " 张照片",
                                    Toast.LENGTH_SHORT).show();
                            if (done == 1 && lastFile != null) askQuickNote(lastFile);
                        }
                    }
                });
            }
        }).start();
    }

    private android.content.ClipData importClip;

    private String importLogTail() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "import_log.txt");
            if (!f.exists()) return "（无记录）";
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] buf = new byte[(int) Math.min(f.length(), 400)];
            in.read(buf);
            in.close();
            String t = new String(buf, "UTF-8");
            return t.length() > 0 ? t : "（空）";
        } catch (Throwable t) {
            return "日志读取失败";
        }
    }

    private void importLog(String line) {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "import_log.txt");
            java.io.FileOutputStream os = new java.io.FileOutputStream(f, true);
            os.write((new java.text.SimpleDateFormat("MM-dd HH:mm:ss",
                    java.util.Locale.CHINA).format(new java.util.Date()) + "  " + line + "\n")
                    .getBytes("UTF-8"));
            os.close();
        } catch (Throwable ignored) {
        }
    }

    private void startInnerCamera() {
        cameraCountBefore = photos.size();
        Intent inner = new Intent(ProjectActivity.this, CameraActivity.class);
        inner.putExtra("dir", currentDir.getAbsolutePath());
        startActivity(inner);
    }

    private int cameraCountBefore = -1;

    /** 拍完一张立刻问一句备注，可跳过 */
    private void askQuickNote(final File photo) {
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(true);
        String old = Notes.get(currentDir, photo);
        if (old.length() > 0) {
            edit.setText(old);
            edit.setSelection(old.length());
        }
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(10), dp(20), dp(2));
        wrap.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("给这张照片加个备注")
                .setView(wrap)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Notes.set(currentDir, photo, edit.getText().toString());
                        reload();
                        Toast.makeText(ProjectActivity.this, "备注已保存", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("跳过", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DOC_IMPORT) {
            if (resultCode == RESULT_OK) importDocs(data);
            return;
        }
        if (requestCode == REQ_IMPORT) {
            importClip = data == null ? null : data.getClipData();
            Uri single = data == null ? null : data.getData();
            importLog("RESULT code=" + resultCode + " data=" + (data == null ? "null" : "ok")
                    + " uri=" + single + " clip=" + (importClip == null ? "null"
                    : String.valueOf(importClip.getItemCount())));
            importFrom(single);
            return;
        }
        if (requestCode != REQ_SYS_CAMERA) return;

        final File target = pendingShot;
        final android.net.Uri src = pendingUri;
        pendingShot = null;
        pendingUri = null;

        if (src == null || target == null) {
            Toast.makeText(this, "系统相机没有返回可用的输出，请重试", Toast.LENGTH_SHORT).show();
            return;
        }

        // 用户在系统相机里取消拍摄：直接回到项目页，不再自动跳 App 内相机
        if (resultCode != RESULT_OK) {
            cleanupTemp(src);
            if (target.exists()) target.delete();
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = copyToProject(src, target);
                cleanupTemp(src);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            Toast.makeText(ProjectActivity.this, "已保存到项目",
                                    Toast.LENGTH_SHORT).show();
                            reload();
                            askQuickNote(target);
                        } else {
                            // 相机什么都没写：看看有没有回传缩略图可以救
                            boolean saved = false;
                            if (data != null) {
                                Object extra = data.getParcelableExtra("data");
                                if (extra instanceof android.graphics.Bitmap) {
                                    try {
                                        java.io.FileOutputStream fos = new java.io.FileOutputStream(target);
                                        ((android.graphics.Bitmap) extra)
                                                .compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, fos);
                                        fos.close();
                                        saved = target.length() > 0;
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                            if (saved) {
                                Toast.makeText(ProjectActivity.this,
                                        "已保存到项目（该相机只回传了小图）", Toast.LENGTH_LONG).show();
                            } else {
                                if (target.exists()) target.delete();
                                Toast.makeText(ProjectActivity.this,
                                        "系统相机没有写出照片，请重试",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                        reload();
                    }
                });
            }
        }).start();
    }

    /** 把相机写出的内容搬进项目目录，并确认它真能解码成画面 */
    private boolean copyToProject(android.net.Uri src, File target) {
        try {
            java.io.InputStream in = getContentResolver().openInputStream(src);
            if (in == null) return false;
            java.io.FileOutputStream out = new java.io.FileOutputStream(target);
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            out.close();
            in.close();
            if (total < 1024) return false;

            // 有些相机输出 HEIF/HEVC 却挂在 .jpg 上，先按图片通用方式转成标准 JPEG
            if (!isJpeg(target)) {
                if (!transcodeToJpeg(target)) return false;
            }
            // 真正解码一次，确认不是坏图/全黑占位
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(target.getAbsolutePath(), o);
            return o.outWidth > 0 && o.outHeight > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isJpeg(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] head = new byte[3];
            int n = in.read(head);
            in.close();
            return n == 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8
                    && (head[2] & 0xFF) == 0xFF;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用系统解码器把 HEIF 等格式重新编码成 JPEG（API 28+） */
    private boolean transcodeToJpeg(File f) {
        if (Build.VERSION.SDK_INT < 28) return false;
        try {
            android.graphics.Bitmap bmp = null;
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.Source s = android.graphics.ImageDecoder.createSource(f);
                bmp = android.graphics.ImageDecoder.decodeBitmap(s);
            }
            if (bmp == null) {
                bmp = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            }
            if (bmp == null || bmp.getWidth() <= 0) return false;
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out);
            out.close();
            bmp.recycle();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 删掉借用的 MediaStore 临时条目，让照片只留在项目里 */
    private void cleanupTemp(android.net.Uri uri) {
        if (uri == null) return;
        if (!"content".equals(uri.getScheme())) return;
        try {
            getContentResolver().delete(uri, null, null);
        } catch (Throwable ignored) {
        }
    }

    private void reload() {
        photos.clear();
        photos.addAll(Store.photos(currentDir));
        if (titleView != null) {
            titleView.setText(currentDir.equals(rootDir) ? Store.nameOf(rootDir) : currentDir.getName());
        }
        reloadFolders();
        newestFirst = getSharedPreferences("projcam", MODE_PRIVATE)
                .getBoolean("newest_first", true);
        final String pinScope = Pins.photoScope(dir.getName());
        java.util.Collections.sort(photos, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                boolean pa = Pins.has(ProjectActivity.this, pinScope, a.getName());
                boolean pb = Pins.has(ProjectActivity.this, pinScope, b.getName());
                if (pa != pb) return pa ? -1 : 1;
                int r = Long.compare(a.lastModified(), b.lastModified());
                if (r == 0) r = a.getName().compareTo(b.getName());
                return newestFirst ? -r : r;
            }
        });
        if (adapter != null) adapter.notifyDataSetChanged();
        if (countText != null) countText.setText(photos.isEmpty() ? " 空" : " " + photos.size() + " 张");
    }

    private TextView folderChip(String text, boolean primary, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(primary ? 0xFFFFFFFF : Night.sub);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? (Night.dark ? 0xFF3E63D8 : 0xFF2F6BFF) : Night.soft);
        bg.setCornerRadius(dp(16));
        if (!primary) bg.setStroke(dp(1), Night.hair);
        t.setBackground(bg);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        t.setOnClickListener(click);
        return t;
    }

    /** 事件文件夹按每行 3 个排；名字太长就在格子里省略，不会把整行撑出屏幕 */
    private void layoutFolderChips(java.util.List<TextView> chips) {
        folderRow.removeAllViews();
        // 给文件夹区一个确定高度：行数 × 单行高。避免外层 LinearLayout 把它当成可拉伸区域，
        // 结果文件夹跑到屏幕中间、下面的照片网格被挤成 0 高
        int rows = Math.max(1, (chips.size() + 2) / 3);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rows * dp(46) + dp(6));
        folderRow.setLayoutParams(flp);
        folderRow.setGravity(Gravity.TOP);
        for (int start = 0; start < chips.size(); start += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = dp(6);
            row.setLayoutParams(rowLp);
            for (int k = 0; k < 3; k++) {
                View cell;
                if (start + k < chips.size()) cell = chips.get(start + k);
                else cell = new View(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (k < 2) lp.rightMargin = dp(6);
                cell.setLayoutParams(lp);
                row.addView(cell);
            }
            folderRow.addView(row);
        }
    }

    /** 当前文件夹下的事件文件夹 + 新建入口 + 剪贴板里的粘贴入口 */
    private void reloadFolders() {
        if (folderRow == null) return;
        folderRow.removeAllViews();
        if (folderScroll != null) folderScroll.setVisibility(docMode ? View.GONE : View.VISIBLE);
        // 文件夹条一直按项目根来列：进入某个事件文件夹后，这里仍保留「全部 + 所有事件文件夹」，
        // 点一下就能切换到别的文件夹，不用先退回上一级
        java.util.List<TextView> chips = new java.util.ArrayList<TextView>();
        chips.add(folderChip("全部", currentDir.equals(rootDir),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        currentDir = rootDir;
                        setSelecting(false);
                        reload();
                        grid.setSelection(0);
                    }
                }));
        File[] fs = rootDir.listFiles();
        if (fs != null) {
            java.util.Arrays.sort(fs, new java.util.Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (final File f : fs) {
                String fn = f.getName();
                if (!f.isDirectory() || fn.startsWith(".")) continue;
                // docs / trash 是项目内部数据目录，不能当成事件文件夹露出来
                if (fn.equals("trash") || fn.equals("docs")) continue;
                boolean active = currentDir.equals(f);
                TextView chip = folderChip((active ? "✓ " : "📁 ") + f.getName(), active,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                currentDir = f;
                                setSelecting(false);
                                reload();
                                grid.setSelection(0);
                            }
                        });
                chip.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        showFolderMenu(f);
                        return true;
                    }
                });
                chips.add(chip);
            }
        }
        chips.add(folderChip("＋ 文件夹", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askNewFolder();
            }
        }));
        layoutFolderChips(chips);
        if (pasteBtn != null) {
            if (clipFiles.isEmpty()) {
                pasteBtn.setVisibility(View.GONE);
            } else {
                pasteBtn.setVisibility(View.VISIBLE);
                pasteBtn.setText((clipCut ? "粘贴 " : "复制粘贴 ") + clipFiles.size() + " 张");
            }
        }
    }

    /** 文件夹管理入口：先选一个文件夹，再改名 / 复制 / 删除 */
    private void showFolderManager() {
        File[] fs = rootDir.listFiles();
        java.util.List<File> list = new java.util.ArrayList<File>();
        if (fs != null) {
            java.util.Arrays.sort(fs, new java.util.Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : fs) {
                String fn = f.getName();
                if (!f.isDirectory() || fn.startsWith(".")) continue;
                if (fn.equals("trash") || fn.equals("docs")) continue;
                list.add(f);
            }
        }
        if (list.isEmpty()) {
            Toast.makeText(this, "还没有事件文件夹，先点「＋ 文件夹」建一个", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) names[i] = "📁 " + list.get(i).getName();
        final java.util.List<File> folders = list;
        new AlertDialog.Builder(this)
                .setTitle("管理文件夹")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        showFolderMenu(folders.get(which));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 长按事件文件夹：改名、复制一份、删除（照片先移回收站） */
    private void showFolderMenu(final File folder) {
        new AlertDialog.Builder(this)
                .setTitle("文件夹：" + folder.getName())
                .setItems(new String[]{"改名", "复制一份", "删除文件夹"}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) askRenameFolder(folder);
                        else if (which == 1) copyFolder(folder);
                        else askDeleteFolder(folder);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askRenameFolder(final File folder) {
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(true);
        edit.setText(folder.getName());
        edit.setSelection(edit.getText().length());
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 2);
        wrap.addView(edit);
        new AlertDialog.Builder(this)
                .setTitle("文件夹改名")
                .setView(wrap)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String name = safeName(edit.getText().toString().trim());
                        if (name.length() == 0) name = "未命名文件夹";
                        if (name.equals(folder.getName())) return;
                        File out = new File(rootDir, name);
                        if (out.exists()) {
                            Toast.makeText(ProjectActivity.this, "已经有同名文件夹了",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        boolean ok = folder.renameTo(out);
                        if (!ok) {
                            ok = copyDir(folder, out) && deleteTree(folder);
                        }
                        if (!ok) {
                            Toast.makeText(ProjectActivity.this, "改名失败", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (currentDir.equals(folder)) currentDir = out;
                        reload();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void copyFolder(File folder) {
        String base = folder.getName() + " 副本";
        File out = new File(rootDir, base);
        int i = 2;
        while (out.exists()) out = new File(rootDir, base + " (" + i++ + ")");
        if (!copyDir(folder, out)) {
            Toast.makeText(this, "复制文件夹失败", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "已复制为「" + out.getName() + "」", Toast.LENGTH_SHORT).show();
        reloadFolders();
    }

    private void askDeleteFolder(final File folder) {
        int n = Store.photos(folder).size();
        new AlertDialog.Builder(this)
                .setTitle("删除文件夹「" + folder.getName() + "」")
                .setMessage(n > 0
                        ? "文件夹里的 " + n + " 张照片会先移到回收站，可以恢复；文件夹本身和里面的文档会删除。"
                        : "这个文件夹是空的，确认删除？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        for (File f : Store.photos(folder)) {
                            Trash.movePhoto(rootDir, f);
                            Notes.remove(folder, f);
                        }
                        boolean ok = deleteTree(folder);
                        if (!ok) {
                            Toast.makeText(ProjectActivity.this, "有文件删不掉，稍后再试",
                                    Toast.LENGTH_SHORT).show();
                        }
                        String fp = folder.getAbsolutePath();
                        if (currentDir.getAbsolutePath().equals(fp)
                                || currentDir.getAbsolutePath().startsWith(fp + File.separator)) {
                            currentDir = rootDir;
                        }
                        reload();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean copyDir(File from, File to) {
        if (!to.exists() && !to.mkdirs()) return false;
        File[] fs = from.listFiles();
        if (fs == null) return true;
        for (File f : fs) {
            File dst = new File(to, f.getName());
            if (f.isDirectory()) {
                if (!copyDir(f, dst)) return false;
            } else if (!copyFile(f, dst)) {
                return false;
            }
        }
        return true;
    }

    private boolean deleteTree(File f) {
        if (f == null) return true;
        File[] fs = f.listFiles();
        if (fs != null) {
            for (File c : fs) {
                if (c.isDirectory()) deleteTree(c);
                else c.delete();
            }
        }
        return f.delete();
    }

    private void askNewFolder() {
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(true);
        edit.setHint("例如：婚礼、毕业、2026 年会");
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(20), dp(8), dp(20), 2);
        wrap.addView(edit);
        new AlertDialog.Builder(this)
                .setTitle("新建事件文件夹")
                .setView(wrap)
                .setPositiveButton("创建", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String raw = edit.getText().toString().trim();
                        String name = raw.replaceAll("[\\\\/:*?\"<>|]", "_");
                        if (name.length() == 0) name = "新建文件夹";
                        File out = new File(rootDir, name);
                        int i = 2;
                        while (out.exists()) out = new File(rootDir, name + " (" + i++ + ")");
                        if (out.mkdirs()) {
                            Toast.makeText(ProjectActivity.this, "文件夹已创建", Toast.LENGTH_SHORT).show();
                            reloadFolders();
                        } else {
                            Toast.makeText(ProjectActivity.this, "创建失败，换个名字试试",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void putClipboard(boolean cut) {
        if (selected.isEmpty()) {
            Toast.makeText(this, "先选几张照片", Toast.LENGTH_SHORT).show();
            return;
        }
        clipFiles.clear();
        clipFiles.addAll(selected);
        clipCut = cut;
        selected.clear();
        setSelecting(false);
        reloadFolders();
        Toast.makeText(this, cut ? "已剪切，进入目标文件夹后点「移动粘贴」"
                : "已复制，进入目标文件夹后点「复制粘贴」", Toast.LENGTH_SHORT).show();
    }

    private File uniqueDest(File folder, String name) {
        File out = new File(folder, name);
        if (!out.exists()) return out;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        int i = 2;
        while (out.exists()) out = new File(folder, base + "_" + i++ + ext);
        return out;
    }

    private boolean copyFile(File from, File to) {
        java.io.FileInputStream in = null;
        java.io.FileOutputStream out = null;
        try {
            in = new java.io.FileInputStream(from);
            out = new java.io.FileOutputStream(to);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return true;
        } catch (Throwable t) {
            to.delete();
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
        }
    }

    private void pasteClipboard() {
        if (clipFiles.isEmpty()) return;
        int ok = 0;
        final List<File> done = new ArrayList<>();
        for (File from : new java.util.ArrayList<>(clipFiles)) {
            if (!from.exists()) continue;
            if (from.getParentFile() != null && from.getParentFile().equals(currentDir)) {
                if (clipCut) { done.add(from); continue; }   // 剪到自己所在文件夹：不动
            }
            File to = uniqueDest(currentDir, from.getName());
            boolean good = clipCut ? from.renameTo(to) : copyFile(from, to);
            if (!good && clipCut) {
                good = copyFile(from, to) && from.delete();
            }
            if (!good) continue;
            String note = Notes.get(from.getParentFile(), from);
            if (note.length() > 0) Notes.set(currentDir, to, note);
            if (clipCut) Notes.remove(from.getParentFile(), from);
            done.add(from);
            ok++;
        }
        for (File from : done) clipFiles.remove(from);
        if (clipFiles.isEmpty()) clipCut = false;
        reload();
        if (ok == 0) {
            Toast.makeText(this, "没有可粘贴的照片（可能已经在当前文件夹）", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "已粘贴 " + ok + " 张到「" + currentDir.getName() + "」",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private class ThumbAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return photos.size();
        }

        @Override
        public Object getItem(int position) {
            return photos.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            int size = (getResources().getDisplayMetrics().widthPixels - dp(16) * 2 - dp(8)) / 3;
            Holder h;
            if (convertView == null) {
                FrameLayout cell = new FrameLayout(ProjectActivity.this);
                cell.setLayoutParams(new GridView.LayoutParams(size, size));

                ImageView iv = new ImageView(ProjectActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setLayoutParams(new FrameLayout.LayoutParams(size, size));
                iv.setBackground(rounded(Night.dark ? 0xFF232B36 : 0xFFEDF1F7, 10));
                cell.addView(iv);

                TextView time = new TextView(ProjectActivity.this);
                time.setTextSize(9);
                time.setTextColor(0xFFFFFFFF);
                time.setBackground(rounded(0x99000000, 4));
                time.setPadding(dp(4), dp(1), dp(4), dp(1));
                FrameLayout.LayoutParams tmlp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.START);
                tmlp.leftMargin = dp(4);
                tmlp.bottomMargin = dp(4);
                time.setLayoutParams(tmlp);
                cell.addView(time);

                TextView note = new TextView(ProjectActivity.this);
                note.setTextSize(10);
                note.setTextColor(0xFFFFFFFF);
                note.setMaxLines(2);
                note.setEllipsize(android.text.TextUtils.TruncateAt.END);
                note.setLineSpacing(0, 0.95f);
                note.setGravity(Gravity.BOTTOM | Gravity.START);
                note.setPadding(dp(5), dp(3), dp(5), dp(4));
                note.setBackground(rounded(0xD9000000, 8));
                FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
                nlp.leftMargin = dp(3);
                nlp.rightMargin = dp(3);
                nlp.bottomMargin = dp(3);
                note.setLayoutParams(nlp);
                note.setVisibility(View.GONE);
                cell.addView(note);

                View veil = new View(ProjectActivity.this);
                veil.setBackgroundColor(0x332F6BFF);
                veil.setLayoutParams(new FrameLayout.LayoutParams(size, size));
                veil.setVisibility(View.GONE);
                cell.addView(veil);

                TextView pinTag = new TextView(ProjectActivity.this);
                pinTag.setText("★");
                pinTag.setTextSize(10);
                pinTag.setTextColor(0xFFFFFFFF);
                pinTag.setGravity(Gravity.CENTER);
                pinTag.setBackground(rounded(0xE6E59A1E, 8));
                FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(18), dp(18),
                        Gravity.TOP | Gravity.START);
                plp.leftMargin = dp(4);
                plp.topMargin = dp(4);
                pinTag.setLayoutParams(plp);
                pinTag.setVisibility(View.GONE);
                cell.addView(pinTag);

                TextView tick = new TextView(ProjectActivity.this);
                tick.setText("✓");
                tick.setTextSize(12);
                tick.setTextColor(0xFFFFFFFF);
                tick.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(dp(20), dp(20),
                        Gravity.TOP | Gravity.END);
                tlp.rightMargin = dp(4);
                tlp.topMargin = dp(4);
                tick.setLayoutParams(tlp);
                tick.setVisibility(View.GONE);
                cell.addView(tick);

                h = new Holder();
                h.img = iv;
                h.time = time;
                h.note = note;
                h.veil = veil;
                h.tick = tick;
                h.pin = pinTag;
                h.size = size;
                cell.setTag(h);
                convertView = cell;
            } else {
                h = (Holder) convertView.getTag();
            }

            File f = photos.get(position);
            h.img.setImageBitmap(thumb(f, h.size));
            h.pin.setVisibility(Pins.has(ProjectActivity.this,
                    Pins.photoScope(dir.getName()), f.getName()) ? View.VISIBLE : View.GONE);
            h.time.setText(timeLabel(f));
            h.time.setVisibility(View.VISIBLE);
            String nt = Notes.get(currentDir, f);
            if (nt.length() > 0) {
                h.note.setText(nt);
                h.note.setVisibility(View.VISIBLE);
                h.time.setVisibility(View.GONE);   // 有备注时底部让给备注
            } else {
                h.note.setVisibility(View.GONE);
                h.time.setVisibility(View.VISIBLE);
                h.time.setText(timeLabel(f));
            }
            bindSelection(h, selecting && selected.contains(f), selecting);
            return convertView;
        }

        private void bindSelection(Holder h, boolean on, boolean showTick) {
            h.tick.setVisibility(showTick ? View.VISIBLE : View.GONE);
            h.tick.setBackground(on ? rounded(Night.accent, 9) : rounded(0x66000000, 9));
            h.veil.setVisibility(on ? View.VISIBLE : View.GONE);
        }

        void refreshCell(int index) {
            int child = index - grid.getFirstVisiblePosition();
            View v = grid.getChildAt(child);
            if (v != null && v.getTag() instanceof Holder) {
                Holder h = (Holder) v.getTag();
                File f = photos.get(index);
                bindSelection(h, selecting && selected.contains(f), selecting);
            }
        }
    }

    private static class Holder {
        ImageView img;
        TextView time;
        TextView note;
        View veil;
        TextView tick;
        TextView pin;
        int size;
    }

    /** 拍摄时间标签：当天只显示时分，跨天显示月-日+时分 */
    private String timeLabel(File f) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(f.lastModified());
        java.util.Calendar now = java.util.Calendar.getInstance();
        boolean sameDay = c.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)
                && c.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR);
        String hm = String.format("%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE));
        if (sameDay) return hm;
        return (c.get(java.util.Calendar.MONTH) + 1) + "-" + c.get(java.util.Calendar.DAY_OF_MONTH)
                + " " + hm;
    }

    /** 缩略图缓存：同一张图不重复解码，避免滑动时卡顿 */
    private static android.util.LruCache<String, android.graphics.Bitmap> thumbCache;

    private android.graphics.Bitmap thumb(File f, int size) {
        if (thumbCache == null) {
            int max = (int) (Runtime.getRuntime().maxMemory() / 8);
            thumbCache = new android.util.LruCache<String, android.graphics.Bitmap>(max) {
                @Override
                protected int sizeOf(String key, android.graphics.Bitmap value) {
                    return value.getByteCount();
                }
            };
        }
        String key = f.getAbsolutePath() + "#" + size;
        android.graphics.Bitmap b = thumbCache.get(key);
        if (b != null) return b;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            int min = Math.min(o.outWidth, o.outHeight);
            while (min / sample > size * 1.4f) sample *= 2;

            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            b = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (b != null) {
                // 原图比例不一定是正方形，直接压成 size×size 会变形；
                // 先居中裁成正方形，再等比缩到格子大小。
                int w = b.getWidth();
                int h = b.getHeight();
                int side = Math.min(w, h);
                android.graphics.Bitmap cropped = b;
                if (w != h) {
                    cropped = android.graphics.Bitmap.createBitmap(
                            b, (w - side) / 2, (h - side) / 2, side, side);
                }
                android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(
                        cropped, size, size, true);
                if (cropped != b && scaled != cropped) cropped.recycle();
                if (scaled != b) b.recycle();
                b = scaled;
                thumbCache.put(key, b);
            }
        } catch (Throwable ignored) {
        }
        return b;
    }

    /** 全屏查看：双指缩放、双击放大、左右滑动切换、备注 / 分享 / 删除 */
    private void showPhoto(File start) {
        int index = photos.indexOf(start);
        if (index < 0) index = 0;
        openViewer(index);
    }

    /** 左右切换照片：当前图滑出 → 新图滑入（带轻微缩放与淡入） */
    private void animateSwitch(final int[] cur, final int dir, final Runnable bind,
                               final boolean[] flag, final View ziv, final View counter) {
        flag[0] = true;
        float w = Math.max(ziv.getWidth(), dp(240)) * 0.32f;
        final float outX = -dir * w;
        final float inX = dir * w;

        ziv.animate()
                .translationX(outX)
                .alpha(0.35f)
                .scaleX(0.96f)
                .scaleY(0.96f)
                .setDuration(130)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        cur[0] += dir;
                        bind.run();
                        ziv.setTranslationX(inX);
                        ziv.setAlpha(0.35f);
                        ziv.setScaleX(0.96f);
                        ziv.setScaleY(0.96f);
                        if (counter != null) {
                            counter.animate().alpha(0.4f).translationX(dir * dp(14))
                                    .setDuration(60).start();
                        }
                        ziv.animate()
                                .translationX(0f)
                                .alpha(1f)
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(190)
                                .withEndAction(new Runnable() {
                                    @Override
                                    public void run() {
                                        flag[0] = false;
                                        if (counter != null) {
                                            counter.animate().alpha(1f)
                                                    .translationX(0f).setDuration(110).start();
                                        }
                                    }
                                })
                                .start();
                    }
                })
                .start();
    }

    private void openViewer(final int startIndex) {
        if (photos.isEmpty()) return;
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(0xFF000000);

        final ZoomImageView ziv = new ZoomImageView(this);
        page.addView(ziv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final int[] cur = {Math.max(0, Math.min(photos.size() - 1, startIndex))};

        final TextView counter = new TextView(this);
        counter.setTextSize(12);
        counter.setTextColor(0xFFFFFFFF);
        counter.setBackground(rounded(0x99000000, 8));
        counter.setPadding(dp(8), dp(4), dp(8), dp(4));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clp.topMargin = dp(36);
        clp.rightMargin = dp(16);
        page.addView(counter, clp);

        final TextView noteView = new TextView(this);
        noteView.setTextSize(13);
        noteView.setTextColor(0xFFFFFFFF);
        noteView.setBackgroundColor(0xCC000000);
        noteView.setPadding(dp(16), dp(10), dp(16), dp(10));
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        nlp.bottomMargin = dp(120);
        page.addView(noteView, nlp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(0, 0, 0, dp(14));
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        page.addView(actions, alp);

        final Runnable bind = new Runnable() {
            @Override
            public void run() {
                File f = photos.get(cur[0]);
                ziv.setBitmap(loadForView(f));
                String note = Notes.get(currentDir, f);
                noteView.setText(note);
                noteView.setVisibility(note.length() > 0 ? View.VISIBLE : View.GONE);
                counter.setText((cur[0] + 1) + " / " + photos.size());
            }
        };
        bind.run();

        final boolean[] animating = {false};
        ziv.setOnSwipeListener(new ZoomImageView.OnSwipeListener() {
            @Override
            public void onSwipeLeft() {
                if (animating[0] || cur[0] >= photos.size() - 1) return;
                animateSwitch(cur, 1, bind, animating, ziv, counter);
            }

            @Override
            public void onSwipeRight() {
                if (animating[0] || cur[0] <= 0) return;
                animateSwitch(cur, -1, bind, animating, ziv, counter);
            }
        });

        // 底部操作条：半透明胶囊，三格等宽，图标 + 文字
        actions.setPadding(dp(30), 0, dp(30), dp(52));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(0x0DFFFFFF);
        barBg.setCornerRadius(dp(26));
        bar.setBackground(barBg);
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        bar.setLayoutParams(blp2);
        actions.addView(bar);

        final String[] glyphs = new String[]{"✎", "⤴", "✕"};
        final String[] labels = new String[]{"备注", "分享", "删除"};
        final int[] colors = new int[]{0xFFFFFFFF, 0xFFFFFFFF, 0xFFFF9A92};
        final TextView[] btns = new TextView[3];

        for (int i = 0; i < 3; i++) {
            final int which = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            GradientDrawable cellBg = new GradientDrawable();
            cellBg.setColor(0x00000000);
            cell.setBackground(cellBg);

            TextView icon = new TextView(this);
            icon.setText(glyphs[i] + "  " + labels[i]);
            icon.setTextSize(14);
            icon.setTextColor(colors[i]);
            icon.setShadowLayer(dp(3), 0, dp(1), 0x8A000000);
            icon.setGravity(Gravity.CENTER);
            cell.addView(icon);

            if (i > 0) {
                TextView div = new TextView(this);
                div.setLayoutParams(new LinearLayout.LayoutParams(dp(1),
                        ViewGroup.LayoutParams.MATCH_PARENT));
                div.setBackgroundColor(0x1AFFFFFF);
                bar.addView(div);
            }
            bar.addView(cell);

            cell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    File f = photos.get(cur[0]);
                    if (which == 0) {
                        askNote(f, noteView);
                    } else if (which == 1) {
                        sharePhoto(f);
                    } else {
                        dialog.dismiss();
                        askDelete(f);
                    }
                }
            });
            btns[i] = icon;
        }



        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextSize(14);
        close.setTextColor(0xFF96A0B0);
        close.setPadding(dp(18), dp(10), dp(18), dp(10));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        actions.addView(close);

        // 左右半屏点击也能翻页（手指不方便滑动时）
        dialog.setContentView(page);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xFF000000));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    /** 查看页用更大的采样但仍在后台解码 */
    private android.graphics.Bitmap loadForView(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int max = Math.max(getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels) * 2;
            int sample = 1;
            int big = Math.max(o.outWidth, o.outHeight);
            while (big / sample > max) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 编辑这张照片的备注 */
    private void askNote(final File f, final TextView noteView) {
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setText(Notes.get(currentDir, f));
        edit.setSelection(edit.getText().length());
        edit.setMinLines(2);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(20), dp(6), dp(20), dp(2));
        wrap.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("照片备注")
                .setView(wrap)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String text = edit.getText().toString();
                        Notes.set(currentDir, f, text);
                        String saved = Notes.get(currentDir, f);
                        noteView.setText(saved);
                        noteView.setVisibility(saved.length() > 0 ? View.VISIBLE : View.GONE);
                        if (adapter != null) adapter.notifyDataSetChanged();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void sharePhoto(File f) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/jpeg");
            send.putExtra(Intent.EXTRA_STREAM, PhotoProvider.uriFor(f));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "分享照片"));
        } catch (Throwable t) {
            Toast.makeText(this, "分享失败：" + t, Toast.LENGTH_SHORT).show();
        }
    }

    private void askDelete(final File f) {
        new AlertDialog.Builder(this)
                .setTitle("删除这张照片")
                .setMessage("照片会移到回收站，可随时恢复。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Trash.movePhoto(dir, f);
                        Notes.remove(currentDir, f);
                        reload();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
