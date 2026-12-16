package com.example.projcam;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.app.Dialog;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 分类相机 · 首页：项目管理 */
public class MainActivity extends Activity {

    private static final String PREF = "projcam";

    private LinearLayout listBox;
    private TextView emptyView;
    private TextView autoBackupWhereView;
    private TextView autoBackupSummaryView;
    private ScrollView scroll;

    // 指纹锁
    private boolean locked;
    private TextView lockHint;
    private OtaManager ota;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashHandler();
        showLastCrashIfAny();
        try {
            if (AutoBackup.isEnabled(this)) AutoBackup.ensureScheduled(this);
        } catch (Throwable ignored) {
        }
        try {
            Night.init(this);
            applyImmersive();
            if (lockEnabled() && !fingerUnlocked) {
                showLockScreen("");
            } else {
                build();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "启动出错：" + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 崩溃堆栈落盘，下次启动弹窗显示，便于定位 */
    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.StringWriter sw = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(sw));
                    java.io.FileOutputStream fos = openFileOutput("crash.txt", MODE_PRIVATE);
                    fos.write(sw.toString().getBytes("UTF-8"));
                    fos.close();
                } catch (Throwable ignored) {
                }
                if (old != null) old.uncaughtException(t, e);
                else android.os.Process.killProcess(android.os.Process.myPid());
            }
        });
    }

    private void showLastCrashIfAny() {
        try {
            File f = new File(getFilesDir(), "crash.txt");
            if (!f.exists()) return;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int n = in.read(buf);
            in.close();
            f.delete();
            String trace = n > 0 ? new String(buf, 0, n, "UTF-8") : "";
            if (trace.length() == 0) return;
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            TextView tv = new TextView(this);
            tv.setTextSize(11);
            tv.setTextIsSelectable(true);
            tv.setText(trace.length() > 1500 ? trace.substring(0, 1500) + "\n…（已截断）" : trace);
            tv.setPadding(dp(16), dp(12), dp(16), dp(12));
            sv.addView(tv);
            new AlertDialog.Builder(this)
                    .setTitle("上次崩溃记录")
                    .setView(sv)
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {
        }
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
        try {
            // 只有真正退出过 App（切到别的 App / 回桌面）才重新验证指纹；
            // 在 App 内部页面之间来回切换不算
            if (Life.consumeBack() && lockEnabled()) {
                fingerUnlocked = false;
            }
            if (Life.pending && lockEnabled()) {
                Life.pending = false;
                fingerUnlocked = false;
            }
            if (lockEnabled() && !fingerUnlocked && !locked) {
                showLockScreen("");
                return;
            }
            if (!locked && scroll != null) render();
        } catch (Throwable t) {
            Toast.makeText(this, "界面出错：" + t, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // 注意：这里不再重置解锁状态。onUserLeaveHint 在 App 内部启动其他 Activity 时
        // 也会触发（例如进入项目），会导致「项目返回主页就要再验一次指纹」。
        // 真正的后台判断交给 Life（以全进程可见页面数为 0 为准）。
    }

    @Override
    protected void onPause() {
        super.onPause();
        Life.onPause();
    }

    // ============ 指纹锁 ============

    private boolean lockEnabled() {
        return getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("finger_lock", false);
    }

    private TextView pinSub;

    void showPinBoxSub() {
        if (pinSub != null) pinSub.setText(hasPin() ? "已设置，指纹失灵时可用" : "未设置");
    }

    /** 本次进程内是否已解锁 */
    private static boolean fingerUnlocked = false;

    /** 其他页面判断是否开了指纹锁（供从后台回来时退回主页解锁） */
    static boolean lockOn(android.content.Context c) {
        return c.getSharedPreferences(PREF, MODE_PRIVATE).getBoolean("finger_lock", false);
    }

    static void resetLock() {
        fingerUnlocked = false;
    }

    private static final int PIN_LEN = 6;

    /** 6 个输入框的密码输入行 */
    private android.widget.HorizontalScrollView sixPinRow(final android.widget.EditText[] pins) {
        return sixPinRow(pins, null);
    }

    private android.widget.HorizontalScrollView sixPinRow(final android.widget.EditText[] pins,
                                                          final Runnable onComplete) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setFillViewport(true);
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(6), dp(12), dp(6), dp(6));
        for (int i = 0; i < PIN_LEN; i++) {
            final android.widget.EditText e = new android.widget.EditText(this);
            e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            e.setFilters(new android.text.InputFilter[]{
                    new android.text.InputFilter.LengthFilter(1)});
            e.setGravity(Gravity.CENTER);
            e.setTextSize(20);
            e.setTextColor(Night.main);
            e.setPadding(0, 0, 0, 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Night.soft);
            bg.setCornerRadius(dp(12));
            bg.setStroke(dp(1), Night.hair);
            e.setBackground(bg);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    dp(38), dp(46));
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            e.setLayoutParams(lp);
            pins[i] = e;
            final int idx = i;
            e.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s1, int a, int b, int c) {
                }

                @Override
                public void onTextChanged(CharSequence s1, int a, int b, int c) {
                }

                @Override
                public void afterTextChanged(android.text.Editable ed) {
                    if (ed.length() == 1 && idx < PIN_LEN - 1) {
                        pins[idx + 1].requestFocus();
                    } else if (ed.length() == 0 && idx > 0) {
                        pins[idx - 1].requestFocus();
                    } else if (idx == PIN_LEN - 1 && ed.length() == 1 && onComplete != null) {
                        // 输满 6 位自动提交
                        e.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (pinValue(pins).length() == PIN_LEN) onComplete.run();
                            }
                        }, 120);
                    }
                }
            });
            row.addView(e);
        }
        hs.addView(row);
        return hs;
    }

    private String pinValue(android.widget.EditText[] pins) {
        StringBuilder sb = new StringBuilder();
        for (android.widget.EditText e : pins) sb.append(e.getText().toString().trim());
        return sb.toString();
    }

    private void clearPinRow(android.widget.EditText[] pins) {
        for (android.widget.EditText e : pins) e.setText("");
        pins[0].requestFocus();
    }

    private void askSetPin() {
        askSetPin(null);
    }

    /** 设置 / 修改解锁密码（6 位数字） */
    private void askSetPin(final Runnable onSaved) {
        final android.widget.EditText[] pins = new android.widget.EditText[PIN_LEN];
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(dp(20), 0, dp(20), 0);
        android.widget.TextView tip = new android.widget.TextView(this);
        tip.setText(hasPin() ? "输入新的 6 位解锁密码" : "设置 6 位解锁密码，指纹失灵时用它进入");
        tip.setTextSize(12);
        tip.setTextColor(Night.sub);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(12), 0, 0);
        box.addView(tip);
        box.addView(sixPinRow(pins));

        new AlertDialog.Builder(this)
                .setTitle(hasPin() ? "修改解锁密码" : "设置解锁密码")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String pin = pinValue(pins);
                        if (pin.length() != PIN_LEN) {
                            Toast.makeText(MainActivity.this, "请输入完整的 6 位数字",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                                .putString("lock_pin", pin).apply();
                        showPinBoxSub();
                        Toast.makeText(MainActivity.this, "解锁密码已保存",
                                Toast.LENGTH_SHORT).show();
                        if (onSaved != null) onSaved.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 锁屏页：密码解锁（输满 6 位自动校验，无需点按钮） */
    private void askPinUnlock() {
        final android.widget.EditText[] pins = new android.widget.EditText[PIN_LEN];
        final AlertDialog[] holder = new AlertDialog[1];
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(dp(20), 0, dp(20), 0);
        android.widget.TextView tip = new android.widget.TextView(this);
        tip.setText("输入 6 位解锁密码");
        tip.setTextSize(12);
        tip.setTextColor(Night.sub);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(12), 0, 0);
        box.addView(tip);
        box.addView(sixPinRow(pins, new Runnable() {
            @Override
            public void run() {
                String saved = getSharedPreferences(PREF, MODE_PRIVATE).getString("lock_pin", "");
                String pin = pinValue(pins);
                if (saved != null && saved.equals(pin)) {
                    if (holder[0] != null) holder[0].dismiss();
                    onUnlocked();
                } else {
                    Toast.makeText(MainActivity.this, "密码不正确", Toast.LENGTH_SHORT).show();
                    if (lockHint != null) lockHint.setText("密码不正确");
                    clearPinRow(pins);
                }
            }
        }));

        holder[0] = new AlertDialog.Builder(this)
                .setTitle("密码解锁")
                .setView(box)
                .setPositiveButton("解锁", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String saved = getSharedPreferences(PREF, MODE_PRIVATE)
                                .getString("lock_pin", "");
                        String pin = pinValue(pins);
                        if (saved != null && saved.equals(pin)) {
                            onUnlocked();
                        } else {
                            Toast.makeText(MainActivity.this, "密码不正确", Toast.LENGTH_SHORT).show();
                            if (lockHint != null) lockHint.setText("密码不正确");
                            clearPinRow(pins);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 先用指纹验证身份，通过后执行 ok（用于重置密码） */
    private void verifyFingerThen(final Runnable ok) {
        if (!hasFingerprintHardware()) {
            Toast.makeText(this, "这台手机没有可用的指纹硬件", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                java.util.concurrent.Executor exec = getMainExecutor();
                android.hardware.biometrics.BiometricPrompt prompt =
                        new android.hardware.biometrics.BiometricPrompt.Builder(this)
                                .setTitle("验证指纹")
                                .setSubtitle("通过后即可重置解锁密码")
                                .setNegativeButton("取消", exec, null)
                                .build();
                prompt.authenticate(new android.os.CancellationSignal(), exec,
                        new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            @Override
                            public void onAuthenticationSucceeded(
                                    android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) {
                                ok.run();
                            }

                            @Override
                            public void onAuthenticationError(int code, CharSequence msg) {
                                Toast.makeText(MainActivity.this, "验证未通过：" + msg,
                                        Toast.LENGTH_SHORT).show();
                            }

                            @Override
                            public void onAuthenticationFailed() {
                                Toast.makeText(MainActivity.this, "指纹不匹配，请重试",
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
            } else {
                android.hardware.fingerprint.FingerprintManager fm =
                        (android.hardware.fingerprint.FingerprintManager)
                                getSystemService(FINGERPRINT_SERVICE);
                if (fm == null) return;
                fm.authenticate(null, null, 0,
                        new android.hardware.fingerprint.FingerprintManager.AuthenticationCallback() {
                            @Override
                            public void onAuthenticationSucceeded(
                                    android.hardware.fingerprint.FingerprintManager.AuthenticationResult r) {
                                ok.run();
                            }

                            @Override
                            public void onAuthenticationError(int code, CharSequence msg) {
                                Toast.makeText(MainActivity.this, "验证未通过：" + msg,
                                        Toast.LENGTH_SHORT).show();
                            }
                        }, null);
                Toast.makeText(this, "请按指纹", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "调起指纹失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean hasPin() {
        String pin = getSharedPreferences(PREF, MODE_PRIVATE).getString("lock_pin", "");
        return pin != null && pin.length() == PIN_LEN;
    }

    private boolean hasFingerprintHardware() {
        try {
            android.hardware.fingerprint.FingerprintManager fm =
                    (android.hardware.fingerprint.FingerprintManager)
                            getSystemService(FINGERPRINT_SERVICE);
            return fm != null && fm.isHardwareDetected();
        } catch (Throwable t) {
            return false;
        }
    }

    private void showLockScreen(String hint) {
        locked = true;
        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(Night.page);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(32), dp(120), dp(32), dp(40));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        page.addView(col, clp);

        TextView icon = new TextView(this);
        icon.setText("🔒");
        icon.setTextSize(46);
        icon.setGravity(Gravity.CENTER);
        col.addView(icon);

        TextView title = new TextView(this);
        title.setText("分类相机已锁定");
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Night.main);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, 0);
        col.addView(title);

        TextView sub = new TextView(this);
        sub.setText("用指纹解锁，或使用解锁密码进入");
        sub.setTextSize(12);
        sub.setTextColor(Night.sub);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(8), 0, 0);
        col.addView(sub);

        lockHint = new TextView(this);
        lockHint.setText(hint);
        lockHint.setTextSize(12);
        lockHint.setTextColor(Night.danger);
        lockHint.setGravity(Gravity.CENTER);
        lockHint.setPadding(0, dp(12), 0, 0);
        col.addView(lockHint);

        TextView btn = new TextView(this);
        btn.setText("指纹解锁");
        btn.setTextSize(15);
        btn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                Night.dark ? new int[]{0xFF3E63D8, 0xFF5C86FF} : new int[]{0xFF2F6BFF, 0xFF4F8DFF});
        bg.setCornerRadius(dp(14));
        btn.setBackground(bg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        blp.topMargin = dp(28);
        btn.setLayoutParams(blp);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startAuth();
            }
        });
        col.addView(btn);

        {
            TextView pinBtn = new TextView(this);
            pinBtn.setText("用密码解锁");
            pinBtn.setTextSize(14);
            pinBtn.setTextColor(Night.accent);
            pinBtn.setGravity(Gravity.CENTER);
            GradientDrawable pbg = new GradientDrawable();
            pbg.setColor(Night.soft);
            pbg.setCornerRadius(dp(14));
            pinBtn.setBackground(pbg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
            plp.topMargin = dp(10);
            pinBtn.setLayoutParams(plp);
            pinBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!hasPin()) {
                        Toast.makeText(MainActivity.this,
                                "还没有解锁密码：请在设置里开启指纹锁时会要求设置",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    askPinUnlock();
                }
            });
            col.addView(pinBtn);
        }

        TextView tip = new TextView(this);
        tip.setText(hasPin()
                ? "指纹失灵时可用解锁密码；忘记密码只能重装 App"
                : "没录指纹？到「设置 → 指纹/生物识别」里添加后即可解锁");
        tip.setTextSize(11);
        tip.setTextColor(Night.faint);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(16), 0, 0);
        col.addView(tip);

        setContentView(page);
        if (hasFingerprintHardware()) startAuth();
        else if (lockHint != null) lockHint.setText(
                hasPin() ? "这台手机没有可用指纹，请用密码解锁" : "这台手机没有可用的指纹硬件");
    }

    /** 调系统指纹验证：28+ 用 BiometricPrompt，24-27 用 FingerprintManager */
    private void startAuth() {
        if (!hasFingerprintHardware()) {
            if (lockHint != null) lockHint.setText("这台手机没有可用的指纹硬件");
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                java.util.concurrent.Executor exec = getMainExecutor();
                android.hardware.biometrics.BiometricPrompt prompt =
                        new android.hardware.biometrics.BiometricPrompt.Builder(this)
                                .setTitle("解锁分类相机")
                                .setSubtitle("请验证指纹")
                                .setNegativeButton("取消", exec,
                                        new android.content.DialogInterface.OnClickListener() {
                                            @Override
                                            public void onClick(android.content.DialogInterface d, int w) {
                                                if (lockHint != null) lockHint.setText("已取消，需要指纹才能进入");
                                            }
                                        })
                                .build();
                prompt.authenticate(new android.os.CancellationSignal(), exec,
                        new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            @Override
                            public void onAuthenticationSucceeded(
                                    android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                                onUnlocked();
                            }

                            @Override
                            public void onAuthenticationError(int code, CharSequence msg) {
                                if (lockHint != null) lockHint.setText("验证未通过：" + msg);
                            }

                            @Override
                            public void onAuthenticationFailed() {
                                if (lockHint != null) lockHint.setText("指纹不匹配，请再试一次");
                            }
                        });
            } else {
                android.hardware.fingerprint.FingerprintManager fm =
                        (android.hardware.fingerprint.FingerprintManager)
                                getSystemService(FINGERPRINT_SERVICE);
                if (fm == null) {
                    if (lockHint != null) lockHint.setText("系统不支持指纹验证");
                    return;
                }
                if (!fm.isHardwareDetected()) {
                    if (lockHint != null) lockHint.setText("这台手机没有指纹硬件");
                    return;
                }
                if (!fm.hasEnrolledFingerprints()) {
                    if (lockHint != null) lockHint.setText("系统里还没有录入指纹，请先到设置里添加指纹");
                    return;
                }
                fm.authenticate(null, null, 0, new android.hardware.fingerprint.FingerprintManager.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(
                            android.hardware.fingerprint.FingerprintManager.AuthenticationResult result) {
                        onUnlocked();
                    }

                    @Override
                    public void onAuthenticationFailed() {
                        if (lockHint != null) lockHint.setText("指纹不匹配，请再试一次");
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence msg) {
                        if (lockHint != null) lockHint.setText(fingerprintError(code, msg));
                    }
                }, null);
            }
        } catch (Throwable t) {
            if (lockHint != null) lockHint.setText("调不起指纹验证：" + t.getMessage());
        }
    }

    /** 危险操作前的指纹验证（没有指纹硬件时退回二次确认） */
    private void authThen(final String title, final Runnable action) {
        if (hasFingerprintHardware()) {
            try {
                if (Build.VERSION.SDK_INT >= 28) {
                    java.util.concurrent.Executor exec = getMainExecutor();
                    new android.hardware.biometrics.BiometricPrompt.Builder(this)
                            .setTitle(title)
                            .setSubtitle("验证指纹后才会执行")
                            .setNegativeButton("取消", exec, null)
                            .build()
                            .authenticate(new android.os.CancellationSignal(), exec,
                                    new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                                        @Override
                                        public void onAuthenticationSucceeded(
                                                android.hardware.biometrics.BiometricPrompt.AuthenticationResult result) {
                                            runOnUiThread(action);
                                        }

                                        @Override
                                        public void onAuthenticationError(int code, CharSequence msg) {
                                            runOnUiThread(new Runnable() {
                                                @Override
                                                public void run() {
                                                    Toast.makeText(MainActivity.this,
                                                            "验证未通过，未执行", Toast.LENGTH_SHORT).show();
                                                }
                                            });
                                        }
                                    });
                    return;
                }
                android.hardware.fingerprint.FingerprintManager fm =
                        (android.hardware.fingerprint.FingerprintManager)
                                getSystemService(FINGERPRINT_SERVICE);
                if (fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints()) {
                    fm.authenticate(null, null, 0,
                            new android.hardware.fingerprint.FingerprintManager.AuthenticationCallback() {
                                @Override
                                public void onAuthenticationSucceeded(
                                        android.hardware.fingerprint.FingerprintManager.AuthenticationResult result) {
                                    runOnUiThread(action);
                                }

                                @Override
                                public void onAuthenticationError(int code, CharSequence msg) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(MainActivity.this,
                                                    "验证失败：" + msg, Toast.LENGTH_SHORT).show();
                                        }
                                    });
                                }
                            }, null);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        confirmFallback(title, action);
    }

    private void confirmFallback(String title, final Runnable action) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("这台手机没有可用的指纹，确认删除后不可恢复。")
                .setPositiveButton("确认删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        action.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmWipe() {
        new AlertDialog.Builder(this)
                .setTitle("清空全部照片")
                .setMessage("所有项目和照片都会被永久删除，且不会进入系统相册回收，确定吗？")
                .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        authThen("验证指纹以清空照片", new Runnable() {
                            @Override
                            public void run() {
                                wipeAll();
                            }
                        });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void wipeAll() {
        try {
            File dir = new File(getFilesDir(), "projects");
            if (dir.exists()) deleteTree(dir);
            Toast.makeText(this, "已清空全部照片", Toast.LENGTH_SHORT).show();
            build();
        } catch (Throwable t) {
            Toast.makeText(this, "清空失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void deleteTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteTree(k);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private String fingerprintError(int code, CharSequence msg) {
        if (code == android.hardware.fingerprint.FingerprintManager.FINGERPRINT_ERROR_NO_FINGERPRINTS) {
            return "系统里还没有录入指纹";
        }
        return "验证未完成：" + msg;
    }

    private void onUnlocked() {
        fingerUnlocked = true;
        locked = false;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                build();
                Toast.makeText(MainActivity.this, "已解锁", Toast.LENGTH_SHORT).show();
            }
        });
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
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Night.page);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), statusBarHeight() + dp(14), dp(18), dp(26));
        scroll.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bar.setLayoutParams(blp);

        TextView title = new TextView(this);
        title.setText("分类相机");
        title.setTextSize(24);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Night.main);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);

        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(19);
        gear.setTextColor(Night.accent);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(rounded(Night.card, 12));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(38), dp(38));
        gear.setLayoutParams(glp);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettings();
            }
        });
        bar.addView(gear);
        root.addView(bar);

        TextView sub = new TextView(this);
        sub.setText("每个项目单独存照片 · 不写入系统相册");
        sub.setTextSize(11);
        sub.setTextColor(Night.sub);
        sub.setPadding(0, dp(6), 0, dp(16));
        root.addView(sub);

        TextView newBtn = new TextView(this);
        newBtn.setText("＋  新建项目");
        newBtn.setTextSize(15);
        newBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        newBtn.setTextColor(0xFFFFFFFF);
        newBtn.setGravity(Gravity.CENTER);
        GradientDrawable nb = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                Night.dark ? new int[]{0xFF3E63D8, 0xFF5C86FF} : new int[]{0xFF2F6BFF, 0xFF4F8DFF});
        nb.setCornerRadius(dp(14));
        newBtn.setBackground(nb);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        newBtn.setLayoutParams(nlp);
        newBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askNewProject();
            }
        });
        root.addView(newBtn);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(14);
        listBox.setLayoutParams(llp);
        root.addView(listBox);

        emptyView = new TextView(this);
        emptyView.setText("还没有项目\n点上面的「新建项目」，给这次拍的照片起个名字");
        emptyView.setTextSize(13);
        emptyView.setTextColor(Night.faint);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, dp(40), 0, dp(40));
        root.addView(emptyView);

        TextView tip = new TextView(this);
        tip.setText("提示：照片存在 App 内部目录，卸载 App 会一起删除；需要留存请用项目里的「分享」导出。");
        tip.setTextSize(11);
        tip.setTextColor(Night.faint);
        tip.setPadding(dp(2), dp(18), dp(2), 0);
        root.addView(tip);

        setContentView(scroll);
        render();
    }

    private void render() {
        listBox.removeAllViews();
        List<Store.Project> projects = Store.list(this);
        boolean noActive = projects.isEmpty();
        List<Store.Project> archived = Store.listArchived(this);
        emptyView.setVisibility(noActive && archived.isEmpty() ? View.VISIBLE : View.GONE);
        if (noActive && !archived.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("没有进行中的项目（下方是归档项目）");
            none.setTextSize(12);
            none.setTextColor(Night.faint);
            none.setGravity(Gravity.CENTER);
            none.setPadding(0, dp(24), 0, dp(10));
            listBox.addView(none);
        }
        for (final Store.Project p : sortPinned(projects)) {
            listBox.addView(projectRow(p, false));
        }

        if (!archived.isEmpty()) {
            // 归档区：折叠标题 + 列表
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable hbg = rounded(Night.card, 18);
            hbg.setStroke(dp(1), Night.hair);
            head.setBackground(hbg);
            head.setPadding(dp(16), dp(13), dp(14), dp(13));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(16);
            head.setLayoutParams(hlp);

            TextView ht = new TextView(this);
            ht.setText("归档");
            ht.setTextSize(14);
            ht.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            ht.setTextColor(Night.main);
            ht.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            head.addView(ht);

            TextView hc = new TextView(this);
            hc.setText(archived.size() + " 个项目");
            hc.setTextSize(11);
            hc.setTextColor(Night.faint);
            hc.setPadding(0, 0, dp(8), 0);
            head.addView(hc);

            final TextView arrow = new TextView(this);
            arrow.setText("展开");
            arrow.setTextSize(12);
            arrow.setTextColor(Night.accent);
            head.addView(arrow);

            final LinearLayout archBox = new LinearLayout(this);
            archBox.setOrientation(LinearLayout.VERTICAL);
            archBox.setVisibility(View.GONE);
            for (Store.Project p : sortPinned(archived)) {
                archBox.addView(projectRow(p, true));
            }

            head.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean open = archBox.getVisibility() != View.VISIBLE;
                    archBox.setVisibility(open ? View.VISIBLE : View.GONE);
                    arrow.setText(open ? "收起" : "展开");
                }
            });
            listBox.addView(head);
            listBox.addView(archBox);
        }
    }

    /** 名称哈希取一组渐变色，同一项目每次颜色一致 */
    private GradientDrawable coverBg(String name) {
        int[][] palette = new int[][]{
                {0xFF5B7CFA, 0xFF8A5CFF},
                {0xFFFF7A59, 0xFFFF4D8D},
                {0xFF1FB877, 0xFF0FA3B1},
                {0xFF9B6BFF, 0xFFC15BFF},
                {0xFFF2A93B, 0xFFEF6C3B},
                {0xFF3B82F6, 0xFF06B6D4},
                {0xFF6A7B8C, 0xFF93A5B8}
        };
        int idx = name == null ? 0 : Math.abs(name.hashCode()) % palette.length;
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, palette[idx]);
        d.setCornerRadius(dp(16));
        return d;
    }

    private List<Store.Project> sortPinned(List<Store.Project> in) {
        List<Store.Project> pinned = new ArrayList<>();
        List<Store.Project> rest = new ArrayList<>();
        for (Store.Project p : in) {
            if (Pins.has(this, Pins.projectScope(), p.dir.getName())) pinned.add(p);
            else rest.add(p);
        }
        pinned.addAll(rest);
        return pinned;
    }

    private View projectRow(final Store.Project p, final boolean archived) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(10), dp(14), dp(10));
        GradientDrawable bg = rounded(Night.card, 18);
        bg.setStroke(dp(1), Night.hair);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        card.setLayoutParams(lp);

        // 封面：用项目名称做渐变文字块
        FrameLayout coverBox = new FrameLayout(this);
        int size = dp(74);
        coverBox.setBackground(coverBg(p.name));
        coverBox.setClipToOutline(true);
        String label = p.name == null ? "" : p.name.trim();
        TextView coverText = new TextView(this);
        coverText.setText(label);
        coverText.setGravity(Gravity.CENTER);
        coverText.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        coverText.setTextColor(0xFFFFFFFF);
        coverText.setShadowLayer(dp(4), 0, dp(1), 0x40000000);
        coverText.setLetterSpacing(0.02f);
        int len = label.length();
        coverText.setTextSize(len <= 4 ? 16 : (len <= 8 ? 12.5f : 10.5f));
        coverText.setMaxLines(3);
        coverText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        coverText.setPadding(dp(8), dp(6), dp(8), dp(6));
        coverText.setLineSpacing(dp(1), 1f);
        coverBox.addView(coverText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(size, size);
        clp.rightMargin = dp(14);
        coverBox.setLayoutParams(clp);
        card.addView(coverBox);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(p.name);
        name.setTextSize(15);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setTextColor(Night.main);
        if (archived) {
            name.setText(p.name + "　归档");
            name.setTextColor(Night.sub);
        }
        texts.addView(name);

        boolean pinned = Pins.has(this, Pins.projectScope(), p.dir.getName());
        TextView meta = new TextView(this);
        meta.setText((pinned ? "★ 置顶　·　" : "") + p.count + " 张 · "
                + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                .format(new java.util.Date(p.created)));
        meta.setTextSize(11);
        meta.setTextColor(pinned ? 0xFFE59A1E : Night.faint);
        meta.setPadding(0, dp(4), 0, 0);
        texts.addView(meta);
        card.addView(texts);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(20);
        arrow.setTextColor(Night.faint);
        card.addView(arrow);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent it = new Intent(MainActivity.this, ProjectActivity.class);
                it.putExtra("dir", p.dir.getAbsolutePath());
                startActivity(it);
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showProjectMenu(p, archived);
                return true;
            }
        });
        return card;
    }

    private void showProjectMenu(final Store.Project p) {
        showProjectMenu(p, false);
    }

    private void showProjectMenu(final Store.Project p, final boolean archived) {
        boolean pinned = Pins.has(this, Pins.projectScope(), p.dir.getName());
        final String pinLabel = pinned ? "取消置顶" : "置顶";
        final String[] items = archived
                ? new String[]{"取消归档", pinLabel, "导出（ZIP/HTML/PDF）", "备份这个项目", "重命名", "删除项目"}
                : new String[]{pinLabel, "归档项目", "导出（ZIP/HTML/PDF）", "备份这个项目", "重命名", "删除项目"};

        Sheet.show(this, p.name, items, new Sheet.OnPick() {
            @Override
            public void onPick(int which) {
                String action = items[which];
                if (action.equals("置顶") || action.equals("取消置顶")) {
                    Pins.set(MainActivity.this, Pins.projectScope(), p.dir.getName(),
                            action.equals("置顶"));
                    render();
                } else if (action.equals("取消归档")) {
                    if (Store.unarchive(MainActivity.this, p.dir)) {
                        Toast.makeText(MainActivity.this, "已取消归档", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this, "恢复失败", Toast.LENGTH_SHORT).show();
                    }
                    render();
                } else if (action.equals("归档项目")) {
                    if (Store.archive(MainActivity.this, p.dir)) {
                        Toast.makeText(MainActivity.this, "已归档，可在下方「归档」中找到",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this, "归档失败", Toast.LENGTH_SHORT).show();
                    }
                    render();
                } else if (action.equals("导出（ZIP/HTML/PDF）")) {
                    askProjectExportFormat(p);
                } else if (action.equals("备份这个项目")) {
                    backupOneProject(p);
                } else if (action.equals("重命名")) {
                    askRenameProject(p);
                } else {
                    askDeleteProject(p);
                }
            }
        });
    }

    /** 长按菜单里的「导出」：卡片式面板，与项目内导出面板一致 */
    private void askProjectExportFormat(final Store.Project p) {
        final int docCount = Docs.list(p.dir).size();

        final String[] titles = new String[]{"打包 ZIP", "单文件 HTML", "合成 PDF"};
        final String[] descs = new String[]{
                "照片原图 + 文档网页，解压即看，无损存档",
                "一个文件看全部，微信/QQ 直接发",
                "照片 + 文档合成一份，方便发送与打印"
        };
        final String[] badges = new String[]{"ZIP", "HTML", "PDF"};
        final int[] tints = new int[]{0xFF2F6BFF, 0xFF1FA97D, 0xFFE3574F};

        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(18), dp(24), dp(18), dp(24));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(Night.card, 22));
        card.setPadding(0, dp(18), 0, dp(10));

        TextView title = new TextView(this);
        title.setText("导出项目");
        title.setTextSize(19);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(Night.main);
        title.setPadding(dp(20), 0, dp(20), dp(4));
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText(p.name + "　·　" + p.count + " 张照片　·　" + docCount + " 篇文档");
        sub.setTextSize(12.5f);
        sub.setTextColor(Night.sub);
        sub.setPadding(dp(20), 0, dp(20), dp(14));
        card.addView(sub);

        final Dialog[] dlg = new Dialog[1];

        for (int i = 0; i < titles.length; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(11), dp(12), dp(11));
            GradientDrawable rbg = new GradientDrawable();
            rbg.setColor(i == titles.length - 1
                    ? (Night.dark ? 0xFF202834 : 0xFFF6F8FC) : Night.soft);
            rbg.setCornerRadius(dp(14));
            row.setBackground(rbg);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = dp(10);
            rlp.rightMargin = dp(10);
            rlp.bottomMargin = dp(4);
            row.setLayoutParams(rlp);

            TextView badge = new TextView(this);
            badge.setText(badges[i]);
            badge.setTextSize(10.5f);
            badge.setLetterSpacing(0.04f);
            badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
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
            texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView t = new TextView(this);
            t.setText(titles[i]);
            t.setTextSize(15);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setTextColor(Night.main);
            texts.addView(t);

            TextView d2 = new TextView(this);
            d2.setText(descs[i]);
            d2.setTextSize(11.5f);
            d2.setTextColor(Night.sub);
            d2.setPadding(0, dp(3), 0, 0);
            texts.addView(d2);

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
                    try {
                        if (dlg[0] != null) dlg[0].dismiss();
                    } catch (Throwable ignored) {
                    }
                    runExportProject(p.dir, which);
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
                if (dlg[0] != null) dlg[0].dismiss();
            }
        });
        card.addView(cancel);

        wrap.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(wrap);
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            win.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg[0] = dialog;
        dialog.show();
    }

    private void runExportProject(final File dir, final int which) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在导出…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File out = null;
                String mime = "application/zip";
                try {
                    if (which == 0) {
                        out = Exporter.exportZip(MainActivity.this, dir);
                        mime = "application/zip";
                    } else if (which == 1) {
                        out = Exporter.exportHtml(MainActivity.this, dir);
                        mime = "text/html";
                    } else {
                        out = Exporter.exportPdf(MainActivity.this, dir);
                        mime = "application/pdf";
                    }
                } catch (Throwable t) {
                    final String msg = t.getMessage() == null
                            ? t.getClass().getSimpleName() : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            Toast.makeText(MainActivity.this, "导出失败：" + msg,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }
                final File res = out;
                final String resMime = mime;
                final android.net.Uri uri = res == null ? null
                        : Exporter.publish(MainActivity.this, res, resMime, res.getName());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        if (uri == null) {
                            Toast.makeText(MainActivity.this, "导出失败：无法写入下载目录",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("导出完成")
                                .setMessage(res.getName() + "\n已保存到 Download/分类相机导出/")
                                .setPositiveButton("分享", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d, int w) {
                                        try {
                                            Intent send = new Intent(Intent.ACTION_SEND);
                                            send.setType(resMime);
                                            send.putExtra(Intent.EXTRA_STREAM, uri);
                                            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                            startActivity(Intent.createChooser(send, "分享导出文件"));
                                        } catch (Throwable t) {
                                            Toast.makeText(MainActivity.this, "分享失败：" + t.getMessage(),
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

    /** 只备份这一个项目：先确认，避免误触；确认后直接打包 */
    private void backupOneProject(final Store.Project p) {
        new AlertDialog.Builder(this)
                .setTitle("备份这个项目？")
                .setMessage("将把「" + p.name + "」的全部内容（" + p.count + " 张照片、文档、备注）"
                        + "打包成一个备份文件，保存到 Download/分类相机导出/。\n\n"
                        + "不会修改或删除原项目。")
                .setPositiveButton("开始备份", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        doBackupOne(p);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doBackupOne(final Store.Project p) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在备份「" + p.name + "」…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<File> one = new ArrayList<>();
                one.add(p.dir);
                File out;
                try {
                    out = Backups.exportAll(MainActivity.this, one);
                } catch (Throwable t) {
                    final String msg = t.getMessage() == null
                            ? t.getClass().getSimpleName() : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            Toast.makeText(MainActivity.this, "备份失败：" + msg,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }
                final File res = out;
                final android.net.Uri uri = Exporter.publish(MainActivity.this, res,
                        "application/zip", res.getName());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        if (uri == null) {
                            Toast.makeText(MainActivity.this, "备份失败：无法写入下载目录",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        long kb = res.length() / 1024;
                        final String size = kb > 1024 ? (kb / 1024) + " MB" : kb + " KB";
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("备份完成")
                                .setMessage(res.getName() + "（" + size + "）\n\n"
                                        + "保存位置：\nDownload/分类相机导出/"
                                        + res.getName() + "\n\n"
                                        + "换机或存档时，把该文件拷走即可。")
                                .setPositiveButton("分享", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d, int w) {
                                        try {
                                            Intent send = new Intent(Intent.ACTION_SEND);
                                            send.setType("application/zip");
                                            send.putExtra(Intent.EXTRA_STREAM, uri);
                                            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                            startActivity(Intent.createChooser(send, "发送备份文件"));
                                        } catch (Throwable t) {
                                            Toast.makeText(MainActivity.this,
                                                    "分享失败：" + t.getMessage(),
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

    private void askRenameProject(final Store.Project p) {
        askName("重命名项目", p.name, new NameCallback() {
            @Override
            public void onName(String name) {
                Store.rename(p.dir, name);
                render();
            }
        });
    }

    private void askDeleteProject(final Store.Project p) {
        new AlertDialog.Builder(this)
                .setTitle("删除项目")
                .setMessage("会连同 " + p.count + " 张照片一起删除，无法恢复。确定吗？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d2, int w2) {
                        Store.delete(p.dir);
                        render();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showProjectMenuOld(final Store.Project p) {
        new AlertDialog.Builder(this)
                .setTitle(p.name)
                .setItems(new String[]{"重命名", "删除项目"}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            askName("重命名项目", p.name, new NameCallback() {
                                @Override
                                public void onName(String name) {
                                    Store.rename(p.dir, name);
                                    render();
                                }
                            });
                        } else {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("删除项目")
                                    .setMessage("会连同 " + p.count + " 张照片一起删除，无法恢复。确定吗？")
                                    .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d2, int w2) {
                                            Store.delete(p.dir);
                                            render();
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private interface NameCallback {
        void onName(String name);
    }

    private void askName(String title, String preset, final NameCallback cb) {
        final EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_TEXT);
        if (preset != null) {
            edit.setText(preset);
            edit.setSelection(preset.length());
        }
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(20), dp(6), dp(20), dp(2));
        wrap.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String name = edit.getText().toString().trim();
                        if (name.length() == 0) name = "未命名项目";
                        cb.onName(name);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askNewProject() {
        askName("新建项目", null, new NameCallback() {
            @Override
            public void onName(String name) {
                Store.Project p = Store.create(MainActivity.this, name);
                Intent it = new Intent(MainActivity.this, ProjectActivity.class);
                it.putExtra("dir", p.dir.getAbsolutePath());
                startActivity(it);
                render();
            }
        });
    }

    // ---------------- 设置 ----------------

    /** 防误卸载：给用户讲清楚，再跳到系统应用锁 */
    private void askAppLock() {
        new AlertDialog.Builder(this)
                .setTitle("防误卸载")
                .setMessage("开启后，别人卸载「分类相机」时需要验证指纹或隐私密码。\n\n"
                        + "路径：设置 > 权限与隐私 > 应用锁 → 找到「分类相机」打开开关\n"
                        + "（部分 ColorOS 版本是：设置 > 隐私 > 应用锁）\n\n"
                        + "指纹/密码校验由系统提供，App 本身不申请任何管控权限；"
                        + "随时可以在系统设置里关掉。")
                .setPositiveButton("去打开", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        openAppLock();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openAppLock() {
        String[][] cands = new String[][]{
                {"com.coloros.safecenter",
                        "com.coloros.safecenter.privacy.applock.AppLockActivity"},
                {"com.coloros.safecenter",
                        "com.coloros.safecenter.privacy.applock.AppLockSettingsActivity"},
                {"com.oplus.safecenter",
                        "com.oplus.safecenter.privacy.applock.AppLockActivity"},
                {"com.coloros.privacyguard",
                        "com.coloros.privacyguard.applock.AppLockActivity"},
                {"com.coloros.privacyguard",
                        "com.coloros.privacyguard.setup.PrivacyPasswordActivity"}
        };
        for (String[] c : cands) {
            try {
                Intent it = new Intent();
                it.setComponent(new android.content.ComponentName(c[0], c[1]));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (getPackageManager().resolveActivity(it, 0) != null) {
                    startActivity(it);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Intent it = new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            Toast.makeText(this, "请在系统设置里搜索「应用锁」，给分类相机上锁",
                    Toast.LENGTH_LONG).show();
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            it.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(it);
            Toast.makeText(this, "请在系统设置里搜索「应用锁」，给分类相机上锁",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "打不开系统设置，请手动进入：设置 > 权限与隐私 > 应用锁",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showSettings() {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(Night.card, 22));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(18), dp(14), dp(18), dp(4));
        TextView t = new TextView(this);
        t.setText("设置");
        t.setTextSize(17);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Night.main);
        header.addView(t);
        TextView st = new TextView(this);
        st.setText("分类相机 v" + versionName());
        st.setTextSize(10);
        st.setTextColor(Night.faint);
        st.setPadding(0, dp(4), 0, 0);
        header.addView(st);
        card.addView(header);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(6), dp(14), dp(4));

        LinearLayout nightBox = new LinearLayout(this);
        nightBox.setOrientation(LinearLayout.VERTICAL);
        nightBox.setBackground(rounded(Night.soft, 14));
        nightBox.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView nt = new TextView(this);
        nt.setText("夜间模式");
        nt.setTextSize(13);
        nt.setTextColor(Night.main);
        nightBox.addView(nt);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        row.setLayoutParams(rlp);
        nightBox.addView(row);

        final int cur = getSharedPreferences(PREF, MODE_PRIVATE).getInt("night_mode", 0);
        String[] names = {"跟随系统", "浅色", "深色"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(names[i]);
            chip.setTextSize(12);
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
            lp.leftMargin = dp(4);
            lp.rightMargin = dp(4);
            chip.setLayoutParams(lp);
            if (i == cur) {
                chip.setBackground(rounded(Night.accent, 11));
                chip.setTextColor(0xFFFFFFFF);
            } else {
                GradientDrawable bg = rounded(Night.dark ? 0xFF2C3644 : 0xFFFFFFFF, 11);
                bg.setStroke(dp(1), Night.hair);
                chip.setBackground(bg);
                chip.setTextColor(Night.sub);
            }
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    getSharedPreferences(PREF, MODE_PRIVATE).edit()
                            .putInt("night_mode", idx).apply();
                    dialog.dismiss();
                    recreate();
                }
            });
            row.addView(chip);
        }
        body.addView(nightBox);

        // 拍照方式
        LinearLayout shootBox = new LinearLayout(this);
        shootBox.setOrientation(LinearLayout.HORIZONTAL);
        shootBox.setGravity(Gravity.CENTER_VERTICAL);
        shootBox.setBackground(rounded(Night.soft, 14));
        shootBox.setPadding(dp(12), dp(12), dp(10), dp(12));
        LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shlp.topMargin = dp(10);
        shootBox.setLayoutParams(shlp);

        LinearLayout shTexts = new LinearLayout(this);
        shTexts.setOrientation(LinearLayout.VERTICAL);
        shTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView shTitle = new TextView(this);
        shTitle.setText("使用系统相机");
        shTitle.setTextSize(13);
        shTitle.setTextColor(Night.main);
        shTexts.addView(shTitle);
        TextView shSub = new TextView(this);
        shSub.setText("关掉则用 App 内相机，可连续快速拍");
        shSub.setTextSize(10);
        shSub.setTextColor(Night.faint);
        shSub.setPadding(0, dp(2), 0, 0);
        shTexts.addView(shSub);
        shootBox.addView(shTexts);

        final android.widget.Switch shSwitch = new android.widget.Switch(this);
        shSwitch.setChecked(getSharedPreferences(PREF, MODE_PRIVATE)
                .getBoolean("use_system_camera", true));
        shSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putBoolean("use_system_camera", checked).apply();
            }
        });
        shootBox.addView(shSwitch);
        body.addView(shootBox);

        // 快门声
        LinearLayout soundBox = new LinearLayout(this);
        soundBox.setOrientation(LinearLayout.HORIZONTAL);
        soundBox.setGravity(Gravity.CENTER_VERTICAL);
        soundBox.setBackground(rounded(Night.soft, 14));
        soundBox.setPadding(dp(12), dp(12), dp(10), dp(12));
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(10);
        soundBox.setLayoutParams(sblp);

        LinearLayout sTexts = new LinearLayout(this);
        sTexts.setOrientation(LinearLayout.VERTICAL);
        sTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView sTitle = new TextView(this);
        sTitle.setText("快门声音");
        sTitle.setTextSize(13);
        sTitle.setTextColor(Night.main);
        sTexts.addView(sTitle);
        TextView sSub = new TextView(this);
        sSub.setText("仅对 App 内相机有效，部分手机系统强制保留快门声");
        sSub.setTextSize(10);
        sSub.setTextColor(Night.faint);
        sSub.setPadding(0, dp(2), 0, 0);
        sTexts.addView(sSub);
        soundBox.addView(sTexts);

        final android.widget.Switch sSwitch = new android.widget.Switch(this);
        sSwitch.setChecked(getSharedPreferences(PREF, MODE_PRIVATE)
                .getBoolean("shutter_sound", true));
        sSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putBoolean("shutter_sound", checked).apply();
            }
        });
        soundBox.addView(sSwitch);
        body.addView(soundBox);

        // 指纹解锁
        LinearLayout lockBox = new LinearLayout(this);
        lockBox.setOrientation(LinearLayout.HORIZONTAL);
        lockBox.setGravity(Gravity.CENTER_VERTICAL);
        lockBox.setBackground(rounded(Night.soft, 14));
        lockBox.setPadding(dp(12), dp(12), dp(10), dp(12));
        LinearLayout.LayoutParams lklp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lklp.topMargin = dp(10);
        lockBox.setLayoutParams(lklp);

        LinearLayout lTexts = new LinearLayout(this);
        lTexts.setOrientation(LinearLayout.VERTICAL);
        lTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView lTitle = new TextView(this);
        lTitle.setText("指纹解锁");
        lTitle.setTextSize(13);
        lTitle.setTextColor(Night.main);
        lTexts.addView(lTitle);
        TextView lSub = new TextView(this);
        lSub.setText("打开后每次进入 App 需验证系统指纹");
        lSub.setTextSize(10);
        lSub.setTextColor(Night.faint);
        lSub.setPadding(0, dp(2), 0, 0);
        lTexts.addView(lSub);
        lockBox.addView(lTexts);

        final android.widget.Switch lSwitch = new android.widget.Switch(this);
        lSwitch.setChecked(getSharedPreferences(PREF, MODE_PRIVATE)
                .getBoolean("finger_lock", false));
        lSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                if (checked && !hasPin()) {
                    // 开启指纹锁前先强制设置一个解锁密码，保证指纹失灵时能进
                    b.setChecked(false);
                    askSetPin(new Runnable() {
                        @Override
                        public void run() {
                            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                                    .putBoolean("finger_lock", true).apply();
                            fingerUnlocked = false;
                            showPinBoxSub();
                            Toast.makeText(MainActivity.this,
                                    "已开启：指纹或解锁密码可进入", Toast.LENGTH_SHORT).show();
                        }
                    });
                    return;
                }
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putBoolean("finger_lock", checked).apply();
                if (checked) {
                    fingerUnlocked = false;
                    Toast.makeText(MainActivity.this,
                            "已开启，下次进入 App 需要指纹或密码验证", Toast.LENGTH_SHORT).show();
                }
            }
        });
        lockBox.addView(lSwitch);
        body.addView(lockBox);

        // 解锁密码（指纹失效兜底）
        LinearLayout pinBox = new LinearLayout(this);
        pinBox.setOrientation(LinearLayout.HORIZONTAL);
        pinBox.setGravity(Gravity.CENTER_VERTICAL);
        pinBox.setBackground(rounded(Night.soft, 14));
        pinBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams pklp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pklp.topMargin = dp(10);
        pinBox.setLayoutParams(pklp);

        LinearLayout pkTexts = new LinearLayout(this);
        pkTexts.setOrientation(LinearLayout.VERTICAL);
        pkTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pkTitle = new TextView(this);
        pkTitle.setText("解锁密码");
        pkTitle.setTextSize(13);
        pkTitle.setTextColor(Night.main);
        pkTexts.addView(pkTitle);
        TextView pkSub = new TextView(this);
        pinSub = pkSub;
        pkSub.setText(hasPin() ? "已设置，指纹失灵时可用" : "未设置：开启指纹锁时会要求设置");
        pkSub.setTextSize(10);
        pkSub.setTextColor(Night.faint);
        pkSub.setPadding(0, dp(2), 0, 0);
        pkTexts.addView(pkSub);
        pinBox.addView(pkTexts);

        TextView pkAct = new TextView(this);
        pkAct.setText(hasPin() ? "修改" : "设置");
        pkAct.setTextSize(12);
        pkAct.setTextColor(Night.accent);
        pkAct.setPadding(dp(10), dp(8), dp(6), dp(8));
        pkAct.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askSetPin();
            }
        });
        pinBox.addView(pkAct);

        body.addView(pinBox);

        // 防误卸载：引导开启系统应用锁
        LinearLayout appLockBox = new LinearLayout(this);
        appLockBox.setOrientation(LinearLayout.HORIZONTAL);
        appLockBox.setGravity(Gravity.CENTER_VERTICAL);
        appLockBox.setBackground(rounded(Night.soft, 14));
        appLockBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams alblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alblp.topMargin = dp(10);
        appLockBox.setLayoutParams(alblp);

        LinearLayout alTexts = new LinearLayout(this);
        alTexts.setOrientation(LinearLayout.VERTICAL);
        alTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView alTitle = new TextView(this);
        alTitle.setText("防误卸载");
        alTitle.setTextSize(13);
        alTitle.setTextColor(Night.main);
        alTexts.addView(alTitle);
        TextView alSub = new TextView(this);
        alSub.setText("开启系统应用锁后，卸载本 App 需验证指纹或隐私密码");
        alSub.setTextSize(10);
        alSub.setTextColor(Night.faint);
        alSub.setPadding(0, dp(2), 0, 0);
        alTexts.addView(alSub);
        appLockBox.addView(alTexts);

        TextView alAct = new TextView(this);
        alAct.setText("去设置");
        alAct.setTextSize(12);
        alAct.setTextColor(Night.accent);
        alAct.setPadding(dp(10), dp(8), dp(6), dp(8));
        alAct.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askAppLock();
            }
        });
        appLockBox.addView(alAct);
        body.addView(appLockBox);

        // 数据备份：整机迁移
        LinearLayout bkBox = new LinearLayout(this);
        bkBox.setOrientation(LinearLayout.VERTICAL);
        bkBox.setBackground(rounded(Night.soft, 14));
        bkBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams bklp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bklp.topMargin = dp(10);
        bkBox.setLayoutParams(bklp);

        TextView bkTitle = new TextView(this);
        bkTitle.setText("数据备份 / 换机迁移");
        bkTitle.setTextSize(13);
        bkTitle.setTextColor(Night.main);
        bkBox.addView(bkTitle);

        TextView bkSub = new TextView(this);
        bkSub.setText("把全部项目（照片、文档、备注、回收站）打包成一个文件；换新手机时导入即可");
        bkSub.setTextSize(10);
        bkSub.setTextColor(Night.faint);
        bkSub.setPadding(0, dp(2), 0, dp(6));
        bkBox.addView(bkSub);

        LinearLayout bkRow = new LinearLayout(this);
        bkRow.setOrientation(LinearLayout.HORIZONTAL);
        bkRow.setPadding(0, dp(4), 0, 0);

        TextView bkExport = new TextView(this);
        bkExport.setText("导出全部数据");
        bkExport.setTextSize(13);
        bkExport.setTextColor(0xFF2F6BFF);
        bkExport.setGravity(Gravity.CENTER);
        bkExport.setPadding(0, dp(10), 0, dp(10));
        GradientDrawable bkBg = new GradientDrawable();
        bkBg.setColor(Night.dark ? 0xFF232C3E : 0xFFE9EFFF);
        bkBg.setCornerRadius(dp(12));
        bkExport.setBackground(bkBg);
        LinearLayout.LayoutParams bkLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        bkLp.rightMargin = dp(8);
        bkExport.setLayoutParams(bkLp);
        bkExport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportAllData();
            }
        });
        bkRow.addView(bkExport);

        TextView bkImport = new TextView(this);
        bkImport.setText("导入备份");
        bkImport.setTextSize(13);
        bkImport.setTextColor(Night.main);
        bkImport.setGravity(Gravity.CENTER);
        bkImport.setPadding(0, dp(10), 0, dp(10));
        GradientDrawable bkBg2 = new GradientDrawable();
        bkBg2.setColor(Night.dark ? 0xFF2A3346 : 0xFFF1F4F9);
        bkBg2.setCornerRadius(dp(12));
        bkBg2.setStroke(dp(1), Night.hair);
        bkImport.setBackground(bkBg2);
        bkImport.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
        bkImport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickBackup();
            }
        });
        bkRow.addView(bkImport);

        bkBox.addView(bkRow);
        body.addView(bkBox);

        // 电脑浏览器访问（局域网 Web）
        LinearLayout webBox = new LinearLayout(this);
        webBox.setOrientation(LinearLayout.VERTICAL);
        webBox.setBackground(rounded(Night.soft, 14));
        webBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams wblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wblp.topMargin = dp(10);
        webBox.setLayoutParams(wblp);

        TextView wbTitle = new TextView(this);
        wbTitle.setText("电脑浏览器访问");
        wbTitle.setTextSize(13);
        wbTitle.setTextColor(Night.main);
        webBox.addView(wbTitle);

        final TextView wbSub = new TextView(this);
        wbSub.setTextSize(10);
        wbSub.setTextColor(Night.faint);
        wbSub.setPadding(0, dp(2), 0, dp(6));
        webBox.addView(wbSub);

        LinearLayout wbRow = new LinearLayout(this);
        wbRow.setOrientation(LinearLayout.HORIZONTAL);
        wbRow.setPadding(0, dp(4), 0, 0);

        final TextView wbToggle = new TextView(this);
        wbToggle.setTextSize(13);
        wbToggle.setGravity(Gravity.CENTER);
        wbToggle.setPadding(0, dp(10), 0, dp(10));
        GradientDrawable wbBg = new GradientDrawable();
        wbBg.setColor(Night.dark ? 0xFF232C3E : 0xFFE9EFFF);
        wbBg.setCornerRadius(dp(12));
        wbToggle.setBackground(wbBg);
        wbToggle.setTextColor(0xFF2F6BFF);
        LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        wbLp.rightMargin = dp(8);
        wbToggle.setLayoutParams(wbLp);
        wbRow.addView(wbToggle);

        final TextView wbCopy = new TextView(this);
        wbCopy.setText("复制网址");
        wbCopy.setTextSize(13);
        wbCopy.setTextColor(Night.main);
        wbCopy.setGravity(Gravity.CENTER);
        wbCopy.setPadding(0, dp(10), 0, dp(10));
        GradientDrawable wbBg2 = new GradientDrawable();
        wbBg2.setColor(Night.dark ? 0xFF2A3346 : 0xFFF1F4F9);
        wbBg2.setCornerRadius(dp(12));
        wbCopy.setBackground(wbBg2);
        LinearLayout.LayoutParams wbLp2 = new LinearLayout.LayoutParams(dp(96), dp(42));
        wbCopy.setLayoutParams(wbLp2);
        wbRow.addView(wbCopy);

        webBox.addView(wbRow);
        body.addView(webBox);

        final Runnable paintWeb = new Runnable() {
            @Override
            public void run() {
                if (WebServer.isRunning()) {
                    String u = WebServer.url(MainActivity.this);
                    wbToggle.setText("停止访问");
                    wbSub.setText("已开启：" + u + "\n同一 Wi-Fi 下用电脑浏览器打开即可浏览、看备注、下载原图");
                    wbSub.setTextColor(0xFF1F7A4C);
                    wbCopy.setAlpha(1f);
                } else {
                    wbToggle.setText("开启访问");
                    wbSub.setText("在电脑浏览器里浏览这个手机上的项目和照片，按文件夹分组、能看到备注，可直接下载原图");
                    wbSub.setTextColor(Night.faint);
                    wbCopy.setAlpha(0.45f);
                }
            }
        };

        wbToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (WebServer.isRunning()) {
                    WebServer.stop();
                    Toast.makeText(MainActivity.this, "已停止", Toast.LENGTH_SHORT).show();
                } else {
                    try {
                        String u = WebServer.start(MainActivity.this);
                        Toast.makeText(MainActivity.this, "已开启：" + u, Toast.LENGTH_LONG).show();
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this,
                                "开启失败：" + (t.getMessage() == null ? t : t.getMessage()),
                                Toast.LENGTH_LONG).show();
                    }
                }
                paintWeb.run();
            }
        });

        wbCopy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!WebServer.isRunning()) {
                    Toast.makeText(MainActivity.this, "先点「开启访问」", Toast.LENGTH_SHORT).show();
                    return;
                }
                String u = WebServer.url(MainActivity.this);
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("网址", u));
                    Toast.makeText(MainActivity.this, "已复制：" + u, Toast.LENGTH_SHORT).show();
                }
            }
        });
        paintWeb.run();

        // 自动备份
        LinearLayout abBox = new LinearLayout(this);
        abBox.setOrientation(LinearLayout.VERTICAL);
        abBox.setBackground(rounded(Night.soft, 14));
        abBox.setPadding(dp(12), dp(12), dp(12), dp(10));
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ablp.topMargin = dp(10);
        abBox.setLayoutParams(ablp);

        LinearLayout abHead = new LinearLayout(this);
        abHead.setOrientation(LinearLayout.HORIZONTAL);
        abHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout abTexts = new LinearLayout(this);
        abTexts.setOrientation(LinearLayout.VERTICAL);
        abTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView abTitle = new TextView(this);
        abTitle.setText("自动备份");
        abTitle.setTextSize(13);
        abTitle.setTextColor(Night.main);
        abTexts.addView(abTitle);
        final TextView abSub = new TextView(this);
        abSub.setText(AutoBackup.summary(this));
        abSub.setTextSize(10);
        abSub.setTextColor(Night.faint);
        abSub.setPadding(0, dp(2), dp(4), 0);
        abTexts.addView(abSub);
        abHead.addView(abTexts);

        final android.widget.Switch abSwitch = new android.widget.Switch(this);
        abSwitch.setChecked(AutoBackup.isEnabled(this));
        abSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putBoolean(AutoBackup.K_ENABLED, checked).apply();
                if (checked) {
                    AutoBackup.schedule(MainActivity.this);
                } else {
                    AutoBackup.cancel(MainActivity.this);
                }
                abSub.setText(AutoBackup.summary(MainActivity.this));
                Toast.makeText(MainActivity.this, checked
                        ? "已开启自动备份，系统会在空闲时执行"
                        : "已关闭自动备份", Toast.LENGTH_SHORT).show();
            }
        });
        abHead.addView(abSwitch);
        abBox.addView(abHead);

        LinearLayout abRow = new LinearLayout(this);
        abRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams abrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abrlp.topMargin = dp(9);
        abRow.setLayoutParams(abrlp);

        final TextView freqBtn = new TextView(this);
        freqBtn.setTextSize(11.5f);
        freqBtn.setGravity(Gravity.CENTER);
        freqBtn.setTextColor(Night.sub);
        GradientDrawable freqBg = rounded(Night.dark ? 0xFF2C3644 : 0xFFFFFFFF, 10);
        freqBg.setStroke(dp(1), Night.hair);
        freqBtn.setBackground(freqBg);
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        chipLp.rightMargin = dp(6);
        freqBtn.setLayoutParams(chipLp);
        freqBtn.setText(periodLabel(AutoBackup.periodDays(this)));
        freqBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final int[] vals = {1, 3, 7};
                String[] labels = {"每天", "每 3 天", "每周"};
                int cur = AutoBackup.periodDays(MainActivity.this);
                int idx = cur == 3 ? 1 : (cur == 7 ? 2 : 0);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("备份频率")
                        .setSingleChoiceItems(labels, idx, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                                        .putInt(AutoBackup.K_DAYS, vals[which]).apply();
                                freqBtn.setText(periodLabel(vals[which]));
                                AutoBackup.schedule(MainActivity.this);
                                abSub.setText(AutoBackup.summary(MainActivity.this));
                                d.dismiss();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        abRow.addView(freqBtn);

        final TextView keepBtn = new TextView(this);
        keepBtn.setTextSize(11.5f);
        keepBtn.setGravity(Gravity.CENTER);
        keepBtn.setTextColor(Night.sub);
        GradientDrawable keepBg = rounded(Night.dark ? 0xFF2C3644 : 0xFFFFFFFF, 10);
        keepBg.setStroke(dp(1), Night.hair);
        keepBtn.setBackground(keepBg);
        LinearLayout.LayoutParams chipLp2 = new LinearLayout.LayoutParams(0, dp(32), 1f);
        chipLp2.rightMargin = dp(6);
        keepBtn.setLayoutParams(chipLp2);
        keepBtn.setText("保留 " + AutoBackup.keepCount(this) + " 份");
        keepBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final int[] vals = {3, 5, 10, 20};
                String[] labels = {"保留 3 份", "保留 5 份", "保留 10 份", "保留 20 份"};
                int cur = AutoBackup.keepCount(MainActivity.this);
                int idx = cur == 3 ? 0 : (cur == 10 ? 2 : (cur == 20 ? 3 : 1));
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("保留份数")
                        .setSingleChoiceItems(labels, idx, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                                        .putInt(AutoBackup.K_KEEP, vals[which]).apply();
                                keepBtn.setText("保留 " + vals[which] + " 份");
                                AutoBackup.prune(MainActivity.this, vals[which]);
                                abSub.setText(AutoBackup.summary(MainActivity.this));
                                d.dismiss();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        abRow.addView(keepBtn);

        TextView nowBtn = new TextView(this);
        nowBtn.setText("立即备份");
        nowBtn.setTextSize(11.5f);
        nowBtn.setGravity(Gravity.CENTER);
        nowBtn.setTextColor(Night.accent);
        nowBtn.setBackground(rounded(Night.dark ? 0xFF232C3E : 0xFFE9EFFF, 10));
        LinearLayout.LayoutParams chipLp3 = new LinearLayout.LayoutParams(0, dp(32), 1f);
        chipLp3.rightMargin = dp(6);
        nowBtn.setLayoutParams(chipLp3);
        nowBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                backupNow(abSub);
            }
        });
        abRow.addView(nowBtn);

        TextView listBtn = new TextView(this);
        listBtn.setText("查看备份");
        listBtn.setTextSize(11.5f);
        listBtn.setGravity(Gravity.CENTER);
        listBtn.setTextColor(Night.accent);
        listBtn.setBackground(rounded(Night.dark ? 0xFF232C3E : 0xFFE9EFFF, 10));
        listBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(32), 1f));
        listBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAutoBackups(abSub);
            }
        });
        abRow.addView(listBtn);
        abBox.addView(abRow);

        final TextView abWhere = new TextView(this);
        abWhere.setText(AutoBackup.locationLabel(this));
        abWhere.setTextSize(11);
        abWhere.setTextColor(Night.accent);
        abWhere.setGravity(Gravity.CENTER_VERTICAL);
        abWhere.setPadding(dp(2), dp(9), dp(2), dp(2));
        abWhere.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBackupLocationDialog();
            }
        });
        abBox.addView(abWhere);
        autoBackupWhereView = abWhere;
        autoBackupSummaryView = abSub;
        body.addView(abBox);

        // 检查更新
        LinearLayout otaBox = new LinearLayout(this);
        otaBox.setOrientation(LinearLayout.HORIZONTAL);
        otaBox.setGravity(Gravity.CENTER_VERTICAL);
        otaBox.setBackground(rounded(Night.soft, 14));
        otaBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.topMargin = dp(10);
        otaBox.setLayoutParams(olp);

        LinearLayout oTexts = new LinearLayout(this);
        oTexts.setOrientation(LinearLayout.VERTICAL);
        oTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView oTitle = new TextView(this);
        oTitle.setText("检查更新");
        oTitle.setTextSize(13);
        oTitle.setTextColor(Night.main);
        oTexts.addView(oTitle);
        TextView oSub = new TextView(this);
        oSub.setText("当前 v" + versionName());
        oSub.setTextSize(10);
        oSub.setTextColor(Night.faint);
        oSub.setPadding(0, dp(2), 0, 0);
        oTexts.addView(oSub);
        otaBox.addView(oTexts);

        TextView oBtn = new TextView(this);
        oBtn.setText("检查");
        oBtn.setTextSize(12);
        oBtn.setTextColor(Night.accent);
        oBtn.setPadding(dp(10), dp(6), dp(4), dp(6));
        oBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ota == null) ota = new OtaManager(MainActivity.this);
                ota.checkUpdate(true);
            }
        });
        otaBox.addView(oBtn);
        body.addView(otaBox);

        // 下载进度（后台下载后可重新调回前台）
        LinearLayout dlBox = new LinearLayout(this);
        dlBox.setOrientation(LinearLayout.HORIZONTAL);
        dlBox.setGravity(Gravity.CENTER_VERTICAL);
        dlBox.setBackground(rounded(Night.soft, 14));
        dlBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams dllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dllp.topMargin = dp(10);
        dlBox.setLayoutParams(dllp);

        LinearLayout dTexts = new LinearLayout(this);
        dTexts.setOrientation(LinearLayout.VERTICAL);
        dTexts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView dTitle = new TextView(this);
        dTitle.setText("下载进度");
        dTitle.setTextSize(13);
        dTitle.setTextColor(Night.main);
        dTexts.addView(dTitle);
        final TextView dSub = new TextView(this);
        String dlState = (ota != null && ota.isDownloading())
                ? ("正在下载 " + ota.progressPercent() + "%") : "没有进行中的下载";
        dSub.setText(dlState);
        dSub.setTextSize(10);
        dSub.setTextColor(Night.faint);
        dSub.setPadding(0, dp(2), 0, 0);
        dTexts.addView(dSub);
        dlBox.addView(dTexts);

        TextView dBtn = new TextView(this);
        dBtn.setText("查看");
        dBtn.setTextSize(12);
        dBtn.setTextColor(Night.accent);
        dBtn.setPadding(dp(10), dp(6), dp(4), dp(6));
        dBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ota == null) ota = new OtaManager(MainActivity.this);
                ota.reopenProgress();
                dialog.dismiss();
            }
        });
        dlBox.addView(dBtn);
        body.addView(dlBox);

        TextView hint = new TextView(this);
        hint.setText("照片保存在 App 私有目录（files/projects），不会出现在系统相册。"
                + "卸载时若想保留照片，请在系统卸载弹窗里勾选「保留应用数据」；"
                + "不勾选则照片会被系统一并清除。");
        hint.setTextSize(11);
        hint.setTextColor(Night.faint);
        hint.setPadding(dp(6), dp(14), dp(6), dp(6));
        body.addView(hint);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        sv.setClipToPadding(false);
        sv.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView done = new TextView(this);
        done.setText("完成");
        done.setTextSize(14);
        done.setTextColor(Night.accent);
        done.setGravity(Gravity.CENTER);
        done.setBackground(rounded(Night.dark ? 0xFF232C3E : 0xFFF1F5FF, 14));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        dlp.setMargins(dp(14), dp(6), dp(14), dp(14));
        done.setLayoutParams(dlp);
        done.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        card.addView(done);

        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setContentView(card);
        Window w = dialog.getWindow();
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.82f);
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(getResources().getDisplayMetrics().widthPixels - dp(44), maxH);
        }
        dialog.show();
    }

    private void showBackupLocationDialog() {
        boolean external = BackupStore.tree(this) != null;
        String msg = external
                ? "现在备份保存到「" + BackupStore.name(this) + "」。\n\n"
                + "可以换一个文件夹；已经存在里面的历史备份也会出现在「查看备份」里。"
                : "现在备份保存在 App 内部存储。\n\n"
                + "选择一个文件夹后，新备份会直接写进去，也可以从那里恢复。";
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("备份位置")
                .setMessage(msg)
                .setPositiveButton("选择文件夹", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        chooseBackupFolder();
                    }
                })
                .setNegativeButton("取消", null);
        if (external) {
            b.setNeutralButton("改回内部存储", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    BackupStore.clear(MainActivity.this);
                    updateAutoBackupViews();
                    Toast.makeText(MainActivity.this,
                            "以后存到 App 内部；所选文件夹里的旧备份仍保留在文件夹里",
                            Toast.LENGTH_LONG).show();
                }
            });
        }
        b.show();
    }

    private void chooseBackupFolder() {
        try {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(it, REQ_AUTO_BACKUP_DIR);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开文件夹选择器：" + t.getMessage(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void updateAutoBackupViews() {
        if (autoBackupWhereView != null) {
            autoBackupWhereView.setText(AutoBackup.locationLabel(this));
        }
        if (autoBackupSummaryView != null) {
            autoBackupSummaryView.setText(AutoBackup.summary(this));
        }
    }

    /** 选好文件夹后，把 App 内部的历史自动备份搬过去，避免两份列表 */
    private void migrateInternalBackups() {
        final List<AutoBackup.Item> olds = AutoBackup.listInternal(this);
        if (olds.isEmpty()) {
            updateAutoBackupViews();
            Toast.makeText(this, "以后备份会保存到「" + BackupStore.name(this) + "」",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在把旧备份搬到新文件夹…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                int moved = 0;
                int skipped = 0;
                String err = null;
                try {
                    List<BackupStore.Entry> existing = BackupStore.list(MainActivity.this);
                    for (AutoBackup.Item it : olds) {
                        if (it.file == null) continue;
                        boolean exists = false;
                        for (BackupStore.Entry e : existing) {
                            if (e.name.equals(it.name)) {
                                exists = true;
                                break;
                            }
                        }
                        if (exists) {
                            //noinspection ResultOfMethodCallIgnored
                            it.file.delete();
                            skipped++;
                            continue;
                        }
                        android.net.Uri dest = null;
                        try {
                            dest = BackupStore.create(MainActivity.this, it.name);
                            BackupStore.copyTo(MainActivity.this, it.file, dest);
                        } catch (Throwable t) {
                            if (dest != null) BackupStore.delete(MainActivity.this, dest);
                            throw t;
                        }
                        //noinspection ResultOfMethodCallIgnored
                        it.file.delete();
                        moved++;
                    }
                } catch (Throwable t) {
                    err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                }
                final int mv = moved;
                final int sk = skipped;
                final String e = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        updateAutoBackupViews();
                        if (e != null) {
                            Toast.makeText(MainActivity.this,
                                    "有旧备份没搬完：" + e + "\n新备份仍会保存到所选文件夹。",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "已搬 " + mv + " 份旧备份"
                                            + (sk > 0 ? "，跳过 " + sk + " 份已存在的" : ""),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private String periodLabel(int days) {
        if (days == 7) return "每周";
        if (days == 3) return "每 3 天";
        return "每天";
    }

    private String sizeText(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(java.util.Locale.CHINA, "%.1f GB",
                    bytes / 1024.0 / 1024.0 / 1024.0);
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.CHINA, "%.1f MB",
                    bytes / 1024.0 / 1024.0);
        }
        return Math.max(1, bytes / 1024) + " KB";
    }

    /** 立即备份一次（设置页按钮） */
    private void backupNow(final TextView summary) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在备份全部项目…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                AutoBackup.Item out = null;
                String err = null;
                try {
                    out = AutoBackup.runNow(MainActivity.this);
                } catch (Throwable t) {
                    err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                }
                final AutoBackup.Item f = out;
                final String e = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        if (summary != null) summary.setText(AutoBackup.summary(MainActivity.this));
                        if (e != null || f == null) {
                            Toast.makeText(MainActivity.this, "备份失败：" + e,
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        String where = f.external
                                ? "已保存到「" + BackupStore.name(MainActivity.this) + "」文件夹"
                                : (f.fallback
                                ? "所选文件夹写入失败，已保存到 App 内部"
                                : "已保存在 App 内部「自动备份」里");
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("备份完成")
                                .setMessage(f.name + "（" + sizeText(f.size) + "）\n\n"
                                        + where + "，可在「查看备份」里恢复。")
                                .setPositiveButton("查看备份", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d, int w) {
                                        showAutoBackups(summary);
                                    }
                                })
                                .setNegativeButton("知道了", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    /** 自动备份列表 */
    private void showAutoBackups(final TextView summary) {
        final List<AutoBackup.Item> items = AutoBackup.list(this);
        if (items.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("自动备份")
                    .setMessage("还没有备份。可以点「立即备份」，或开启自动备份后等系统空闲时执行。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        final String[] labels = new String[items.size()];
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "MM-dd HH:mm", java.util.Locale.CHINA);
        for (int i = 0; i < items.size(); i++) {
            AutoBackup.Item it = items.get(i);
            String cnt = it.projects >= 0
                    ? it.projects + " 个项目"
                    + (it.archived > 0 ? " + " + it.archived + " 归档" : "")
                    : "备份文件";
            labels[i] = fmt.format(new java.util.Date(it.time)) + "   "
                    + cnt + "   " + sizeText(it.size)
                    + (it.external ? "   · 文件夹" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("自动备份（" + items.size() + " 份）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        showBackupDetail(items.get(which), summary);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showBackupDetail(final AutoBackup.Item it, final TextView summary) {
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA);
        String cnt = it.projects >= 0
                ? it.projects + " 个项目"
                + (it.archived > 0 ? "，另有 " + it.archived + " 个已归档项目" : "")
                : "备份文件";
        String msg = fmt.format(new java.util.Date(it.time)) + "\n"
                + cnt
                + "\n" + sizeText(it.size)
                + (it.external ? "\n位置：" + (BackupStore.tree(this) != null
                ? BackupStore.name(this) : "所选文件夹") : "\n位置：App 内部存储")
                + "\n\n"
                + "恢复是补齐式：备份里有、手机上缺的照片 / 文档 / 备注会补回来，"
                + "已有文件不会被覆盖。";
        new AlertDialog.Builder(this)
                .setTitle("备份详情")
                .setMessage(msg)
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        restoreAutoBackup(it, summary);
                    }
                })
                .setNeutralButton("分享", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        shareBackup(it);
                    }
                })
                .setNegativeButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        confirmDeleteBackup(it, summary);
                    }
                })
                .show();
    }

    private void restoreAutoBackup(final AutoBackup.Item it, final TextView summary) {
        new AlertDialog.Builder(this)
                .setTitle("恢复这份备份？")
                .setMessage("会把备份里缺失的项目和文件补回本机。\n\n"
                        + "不会覆盖手机上已有的照片和文档，恢复后可以正常继续拍摄。")
                .setPositiveButton("开始恢复", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        final android.app.ProgressDialog pd =
                                new android.app.ProgressDialog(MainActivity.this);
                        pd.setMessage("正在恢复…");
                        pd.setCancelable(false);
                        pd.show();
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                int added = 0;
                                int files = 0;
                                String err = null;
                                try {
                                    java.io.InputStream in =
                                            AutoBackup.open(MainActivity.this, it);
                                    int[] r = Backups.restoreMissing(MainActivity.this, in);
                                    in.close();
                                    added = r[0];
                                    files = r[1];
                                } catch (Throwable t) {
                                    err = t.getMessage() == null
                                            ? t.getClass().getSimpleName() : t.getMessage();
                                }
                                final int a = added;
                                final int fn = files;
                                final String e = err;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        pd.dismiss();
                                        if (e != null) {
                                            Toast.makeText(MainActivity.this, "恢复失败：" + e,
                                                    Toast.LENGTH_LONG).show();
                                            return;
                                        }
                                        render();
                                        if (summary != null) {
                                            summary.setText(AutoBackup.summary(MainActivity.this));
                                        }
                                        new AlertDialog.Builder(MainActivity.this)
                                                .setTitle("恢复完成")
                                                .setMessage("新增 " + a + " 个项目，"
                                                        + "补回 " + fn + " 个文件"
                                                        + (a == 0 && fn == 0
                                                        ? "。\n\n手机上已经是完整状态，没有需要补的内容。"
                                                        : "。"))
                                                .setPositiveButton("知道了", null)
                                                .show();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void shareBackup(final AutoBackup.Item it) {
        try {
            File f = AutoBackup.materialize(this, it);
            android.net.Uri uri = PhotoProvider.uriFor(f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/zip");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "发送备份文件"));
        } catch (Throwable t) {
            Toast.makeText(this, "分享失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDeleteBackup(final AutoBackup.Item it, final TextView summary) {
        new AlertDialog.Builder(this)
                .setTitle("删除这份备份？")
                .setMessage(it.name + "\n\n删除后无法从这份备份恢复。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        boolean ok = AutoBackup.delete(MainActivity.this, it);
                        if (summary != null) {
                            summary.setText(AutoBackup.summary(MainActivity.this));
                        }
                        Toast.makeText(MainActivity.this,
                                ok ? "已删除" : "删除失败，可能文件夹权限已失效",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static final int REQ_BACKUP_IMPORT = 4201;
    private static final int REQ_AUTO_BACKUP_DIR = 4202;

    /** 选择要备份的项目（默认全选） */
    private void exportAllData() {
        List<Store.Project> projects = Store.list(this);
        if (projects.isEmpty()) {
            Toast.makeText(this, "还没有项目可以备份", Toast.LENGTH_SHORT).show();
            return;
        }

        final java.util.List<File> picked = new ArrayList<>(projects.size());
        final java.util.List<File> all = new ArrayList<>(projects.size());
        for (Store.Project p : projects) {
            all.add(p.dir);
            picked.add(p.dir);
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(6), dp(18), dp(2));

        TextView hint = new TextView(this);
        hint.setText("勾选要打包的项目（默认全选）");
        hint.setTextSize(11.5f);
        hint.setTextColor(Night.sub);
        box.addView(hint);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(6), 0, dp(2));

        final java.util.List<android.widget.CheckBox> boxes = new ArrayList<>();
        for (Store.Project p : projects) {
            android.widget.CheckBox cb = new android.widget.CheckBox(this);
            cb.setText(p.name + "（" + p.count + " 张）");
            cb.setTextSize(13);
            cb.setTextColor(Night.main);
            cb.setChecked(true);
            cb.setPadding(dp(2), dp(8), dp(2), dp(8));
            cb.setTag(p.dir);
            boxes.add(cb);
            list.addView(cb);
        }
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(projects.size() * dp(44), dp(340))));
        box.addView(sv);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quick.setPadding(0, dp(6), 0, 0);
        TextView allBtn = new TextView(this);
        allBtn.setText("全选");
        allBtn.setTextSize(12);
        allBtn.setTextColor(Night.accent);
        allBtn.setPadding(0, dp(8), dp(18), dp(8));
        allBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (android.widget.CheckBox cb : boxes) cb.setChecked(true);
            }
        });
        quick.addView(allBtn);
        TextView noneBtn = new TextView(this);
        noneBtn.setText("全不选");
        noneBtn.setTextSize(12);
        noneBtn.setTextColor(Night.sub);
        noneBtn.setPadding(0, dp(8), 0, dp(8));
        noneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (android.widget.CheckBox cb : boxes) cb.setChecked(false);
            }
        });
        quick.addView(noneBtn);
        box.addView(quick);

        new AlertDialog.Builder(this)
                .setTitle("导出数据备份")
                .setView(box)
                .setPositiveButton("开始导出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        List<File> sel = new ArrayList<>();
                        for (android.widget.CheckBox cb : boxes) {
                            if (cb.isChecked()) sel.add((File) cb.getTag());
                        }
                        if (sel.isEmpty()) {
                            Toast.makeText(MainActivity.this, "至少要选一个项目",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        startExport(sel);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startExport(final List<File> dirs) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在打包 " + dirs.size() + " 个项目…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File out = null;
                try {
                    out = Backups.exportAll(MainActivity.this, dirs);
                } catch (Throwable t) {
                    final String msg = t.getMessage() == null
                            ? t.getClass().getSimpleName() : t.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            Toast.makeText(MainActivity.this, "导出失败：" + msg,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }
                final File res = out;
                final android.net.Uri uri = Exporter.publish(MainActivity.this, res,
                        "application/zip", res.getName());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        if (uri == null) {
                            Toast.makeText(MainActivity.this, "导出失败：无法写入下载目录",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        long mb = res.length() / 1024 / 1024;
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("导出完成")
                                .setMessage(res.getName() + "（" + (mb > 0 ? mb + " MB"
                                        : (res.length() / 1024) + " KB") + "）\n\n"
                                        + dirs.size() + " 个项目\n"
                                        + "已保存到 Download/分类相机导出/\n"
                                        + "把这个文件传到新手机，在「设置 > 导入备份」里选中即可。")
                                .setPositiveButton("分享", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d, int w) {
                                        try {
                                            Intent send = new Intent(Intent.ACTION_SEND);
                                            send.setType("application/zip");
                                            send.putExtra(Intent.EXTRA_STREAM, uri);
                                            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                            startActivity(Intent.createChooser(send, "发送备份文件"));
                                        } catch (Throwable t) {
                                            Toast.makeText(MainActivity.this, "分享失败：" + t.getMessage(),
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

    private void pickBackup() {
        new AlertDialog.Builder(this)
                .setTitle("导入备份")
                .setMessage("会合并导入备份里的全部项目；同名项目自动跳过，不会覆盖现有数据。\n\n"
                        + "锁与密码不会导入，新手机需要重新开启指纹锁。")
                .setPositiveButton("选择文件", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        try {
                            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            it.addCategory(Intent.CATEGORY_OPENABLE);
                            it.setType("*/*");
                            it.putExtra(Intent.EXTRA_MIME_TYPES,
                                    new String[]{"application/zip", "application/octet-stream"});
                            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivityForResult(it, REQ_BACKUP_IMPORT);
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "打不开文件选择器：" + t.getMessage(),
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_AUTO_BACKUP_DIR) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            android.net.Uri tree = data.getData();
            try {
                int take = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if (take == 0) take = Intent.FLAG_GRANT_READ_URI_PERMISSION;
                getContentResolver().takePersistableUriPermission(tree, take);
            } catch (Throwable ignored) {
            }
            BackupStore.setTree(this, tree);
            updateAutoBackupViews();
            migrateInternalBackups();
            return;
        }
        if (requestCode != REQ_BACKUP_IMPORT || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setMessage("正在导入…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                int added = 0;
                int skipped = 0;
                String err = null;
                try {
                    java.io.InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new java.io.IOException("无法读取文件");
                    int[] r = Backups.importAll(MainActivity.this, in);
                    added = r[0];
                    skipped = r[1];
                    in.close();
                } catch (Throwable t) {
                    err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                }
                final int a = added;
                final int sk = skipped;
                final String e = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        if (e != null) {
                            Toast.makeText(MainActivity.this, "导入失败：" + e,
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        render();
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("导入完成")
                                .setMessage("新增 " + a + " 个项目"
                                        + (sk > 0 ? "，跳过 " + sk + " 个同名项目" : "")
                                        + "。\n\n照片、文档、备注、回收站都已恢复。")
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    @Override
    protected void onDestroy() {
        if (ota != null) ota.release();
        super.onDestroy();
    }
}
