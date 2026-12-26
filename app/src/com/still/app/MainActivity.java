package com.still.app;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/**
 * One sheet, one selection.
 *
 * <p>The strip at the bottom is the scene: board first, then every picture in paint
 * order, then the "+" that adds another. Whatever is selected owns the panel below it —
 * the board gets colour and its own sheet, a picture gets framing and its rotation
 * centre, the centre gets a two-slider panel of its own.
 */
public final class MainActivity extends Activity implements StageView.Callback {

    private static final int REQ_OBJECT = 1001;
    private static final int REQ_BG = 1002;
    private static final int REQ_EXPORT = 1003;
    private static final int REQ_IMPORT = 1004;
    private static final String PREFS = "rotate";
    private static final String KEY_HINT = "hint_shown";
    private static final int MAX_OBJECTS = 6;

    /** Examples in the script editor: each one is a different trick, not a variant of one. */
    private static final String[] SCRIPT_NAMES = {"摆动", "漂浮", "触摸", "轨迹", "呼吸"};
    private static final String[] SCRIPT_SAMPLES = {
            "# 轻轻摆动：位移走余弦，角度再叠一层\n"
                    + "def tick(t, dt):\n"
                    + "    x = sin(t * 0.7) * w * 0.02\n"
                    + "    y = cos(t * 0.9) * h * 0.02\n"
                    + "    a = sin(t * 1.1) * 6\n"
                    + "    return x, y, a\n",

            "# 无重力的漂浮：噪声比正弦更像呼吸\n"
                    + "def tick(t, dt):\n"
                    + "    x = noise(t * 0.30) * w * 0.07\n"
                    + "    y = noise(t * 0.30 + 40) * h * 0.07\n"
                    + "    return x, y\n",

            "# 手指按住时被吸过去，松开慢慢回家\n"
                    + "px = 0\n"
                    + "py = 0\n\n"
                    + "def tick(t, dt):\n"
                    + "    global px, py\n"
                    + "    if touching:\n"
                    + "        tx = touch_x - w / 2\n"
                    + "        ty = touch_y - h / 2\n"
                    + "        k = 8\n"
                    + "    else:\n"
                    + "        tx = 0\n"
                    + "        ty = 0\n"
                    + "        k = 3\n"
                    + "    px += (tx - px) * clamp(dt * k, 0, 1)\n"
                    + "    py += (ty - py) * clamp(dt * k, 0, 1)\n"
                    + "    return px, py\n",

            "# 李萨如：两个不整除的频率，轨迹永不成圆\n"
                    + "def tick(t, dt):\n"
                    + "    x = sin(t * 0.9) * w * 0.09\n"
                    + "    y = sin(t * 1.3 + 1.2) * h * 0.09\n"
                    + "    return x, y\n",

            "# 呼吸：只动透明度\n"
                    + "def tick(t, dt):\n"
                    + "    o = 0.35 + 0.65 * (0.5 + 0.5 * sin(t * 1.6))\n"
                    + "    return 0, 0, 0, o\n"};

    /** GLSL warp examples: each rewrites where a pixel samples from. */
    private static final String[] FX_NAMES = {"波纹", "切碎", "漩涡", "抖动", "鱼眼"};
    private static final String[] FX_SAMPLES = {
            "vec2 warp(vec2 uv) {\n"
                    + "  vec2 d = uv - vec2(0.5);\n"
                    + "  float r = length(d);\n"
                    + "  float w = sin(r * 26.0 - uTime * 3.5) * 0.018;\n"
                    + "  return uv + (r > 0.0 ? d / r : vec2(0.0)) * w;\n"
                    + "}\n",

            "vec2 warp(vec2 uv) {\n"
                    + "  float row = floor(uv.y * 11.0);\n"
                    + "  float shift = sin(row * 4.7 + uTime * 1.6) * 0.16;\n"
                    + "  float gap = step(0.86, fract(uv.y * 11.0)) * 0.02;\n"
                    + "  return vec2(uv.x + shift, uv.y + gap);\n"
                    + "}\n",

            "vec2 warp(vec2 uv) {\n"
                    + "  vec2 d = uv - vec2(0.5);\n"
                    + "  float r = length(d);\n"
                    + "  float a = (0.30 - r) * (1.6 + 0.5 * sin(uTime));\n"
                    + "  float c = cos(a), s = sin(a);\n"
                    + "  return vec2(0.5) + mat2(c, -s, s, c) * d;\n"
                    + "}\n",

            "vec2 warp(vec2 uv) {\n"
                    + "  float t = floor(uTime * 18.0);\n"
                    + "  float j = sin(t * 12.9898) * 43758.5453;\n"
                    + "  float dx = fract(j) - 0.5;\n"
                    + "  float j2 = sin(t * 78.233) * 12345.6789;\n"
                    + "  return uv + vec2(dx, fract(j2) - 0.5) * 0.02;\n"
                    + "}\n",

            "vec2 warp(vec2 uv) {\n"
                    + "  vec2 d = uv - vec2(0.5);\n"
                    + "  float r = length(d) * 2.0;\n"
                    + "  float k = (0.72 - 0.18 * sin(uTime)) / max(0.001, r);\n"
                    + "  return vec2(0.5) + d * pow(r, k);\n"
                    + "}\n"};

    private static final float ZOOM_TEXT_MIN = 0.00001f;
    private static final float ZOOM_TEXT_MAX = 1000f;
    private static final float ZOOM_SLIDER_MIN = 0.02f;
    private static final float ZOOM_SLIDER_MAX = 4f;

    private Scene scene = new Scene();

    private StageView stage;
    private UnderlayView underlay;
    private BackdropView backdrop;
    private FrameLayout root;
    private View topBar, dock, topScrim;
    private View presetRow;
    private SheetScroll scroll;
    private LinearLayout chipRow, pageBg, pageObj, pageCentre, pageBatch;

    /* batch page: many objects, one set of answers */
    private TextView tvBatchTitle, tvObjGroup;
    private MotionButton btnBatchDone, btnBatchGyro, btnBatchTilt, btnSameGroup;
    private MotionButton btnBatchTop, btnBatchBottom, btnBatchUp, btnBatchDown;
    private MotionButton btnBatchGroup, btnBatchRemove;
    private ParamSlider sBatchGain, sBatchOpacity, sBatchSize, sBatchX, sBatchY;
    private NumField fBatchGain, fBatchOpacity, fBatchSize, fBatchX, fBatchY;
    /** The strip's transform, as the panel and the glass agree on it. */
    private float batchK = 1f, batchX, batchY;

    /* board page */
    private Collapsible gColor;
    private MotionButton btnExport, btnImport, btnUndo;
    private MotionButton btnHistUndo, btnHistRedo;
    private final History history = new History();
    private ColorPad pad;
    private LinearLayout swatches;

    private TextView tvTiltHint;

    /* object page */
    private ParamSlider sObjZoom, sObjX, sObjY, sObjRot;
    private Segmented axisMode, unitToggle;
    private MotionButton btnGyro, btnTilt;
    private ParamSlider sGain, sTiltX, sTiltY;
    private ParamSlider sOpacity;
    private NumField fOpacity;
    private View rowOpacity;
    private NumField fGain, fTiltX, fTiltY;
    private View rowGain, rowTiltX, rowTiltY;
    private boolean pctUnits = true;
    private NumField fObjZoom, fObjX, fObjY, fObjRot;
    private TextView tvObjTitle, tvCentreSummary, tvObjKind;
    private View rowCentre;
    private MotionButton btnUp, btnDown, btnRemove;
    private View rowScript;
    private TextView tvScriptSummary;
    private String shownScriptError;
    private TextView tvFxSummary;

    /* centre page */
    private TextView tvCentreTitle;
    private ParamSlider sPivotX, sPivotY;
    private NumField fPivotX, fPivotY;
    private Segmented centreUnit;
    private boolean centrePx = false;
    private MotionButton btnPivotReset;

    /* always-on */
    private MotionButton btnRaw, btnFill, btnContain, btnPick, btnLock, btnHide, btnWall;
    private TextView tvAngle, tvInfo, tvHint;
    private LinearLayout topFold, foldBody;
    private TextView tvFoldMark;
    private boolean foldOpen;

    private boolean uiVisible = true;
    private boolean syncing;
    private boolean restoring;
    private int screenW = 1080, screenH = 1920;
    private SharedPreferences prefs;
    private NumField[] fields = new NumField[0];

    /* ------------------------------------------------------------------ */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.init(this);
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);

        PyEngine.attach(this);
        warmUpPython();
        build();
        applyScene();
        restore();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (stage != null) stage.startSensing();
    }

    @Override
    protected void onPause() {
        if (stage != null) stage.stopSensing();
        if (scene != null && !restoring) SceneStore.save(this, scene);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) goImmersive();
    }

    /** Brings CPython up in the background so the first script does not wait for it. */
    private void warmUpPython() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                PyEngine.ensure(getApplicationContext());
            }
        }, "python-warmup").start();
    }

    private void goImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.statusBars()
                        | WindowInsets.Type.navigationBars()
                        | WindowInsets.Type.displayCutout());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    /* ------------------------------------------------------------------ */
    /* construction                                                        */
    /* ------------------------------------------------------------------ */

    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Theme.BG);

        backdrop = new BackdropView(this);
        backdrop.setBackground(scene.bg);
        root.addView(backdrop, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));

        underlay = new UnderlayView(this);
        root.addView(underlay, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));

        stage = new StageView(this);
        stage.setCallback(this);
        stage.setScene(scene);
        stage.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) blurFields();
                return false;
            }
        });
        root.addView(stage, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        underlay.bind(stage, scene);
        underlay.bind(stage, scene);

        topScrim = new View(this);
        GradientDrawable scrim = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xD9000000, 0x4D000000, 0x00000000});
        topScrim.setBackground(scrim);
        FrameLayout.LayoutParams scp = new FrameLayout.LayoutParams(MATCH_PARENT, Theme.dp(168));
        scp.gravity = Gravity.TOP;
        root.addView(topScrim, scp);

        topBar = buildTopBar();
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        tp.gravity = Gravity.TOP;
        root.addView(topBar, tp);

        dock = buildDock();
        FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        dp.gravity = Gravity.BOTTOM;
        dp.setMargins(Theme.dp(12), 0, Theme.dp(12), Theme.dp(18));
        root.addView(dock, dp);

        tvHint = new TextView(this);
        tvHint.setTextSize(12f);
        tvHint.setTypeface(Theme.reg());
        tvHint.setTextColor(Theme.TEXT);
        tvHint.setLetterSpacing(0.04f);
        tvHint.setGravity(Gravity.CENTER);
        tvHint.setPadding(Theme.dp(16), Theme.dp(9), Theme.dp(16), Theme.dp(9));
        tvHint.setBackground(plate(0xCC0E0E10, 18f, 0x1FFFFFFF));
        tvHint.setAlpha(0f);
        tvHint.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        hp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hp.topMargin = Theme.dp(84);
        root.addView(tvHint, hp);

        setContentView(root);

        fields = new NumField[]{fObjZoom, fObjX, fObjY, fObjRot, fOpacity,
                fGain, fTiltX, fTiltY, fPivotX, fPivotY};

        if (Build.VERSION.SDK_INT >= 28) {
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    DisplayCutout cut = insets.getDisplayCutout();
                    int top = cut == null ? 0 : cut.getSafeInsetTop();
                    topBar.setPadding(Theme.dp(20), Theme.dp(15) + top, Theme.dp(20), Theme.dp(8));
                    return insets;
                }
            });
        }
    }

    /**
     * The top-left corner: a wordmark that unfolds into everything that is not the
     * main business — version, screen, how to move things, and the scene archive.
     *
     * <p>It lives inside the top bar, so "hide the interface" takes it with it; the
     * angle readout stays on the right where it is always legible.
     */
    private View buildTopBar() {
        FrameLayout bar = new FrameLayout(this);
        bar.setPadding(Theme.dp(20), Theme.dp(15), Theme.dp(20), Theme.dp(8));

        topFold = new LinearLayout(this);
        topFold.setOrientation(LinearLayout.VERTICAL);
        topFold.setBackground(plate(0xD90A0A0C, 16f, 0x1FFFFFFF));
        topFold.setPadding(Theme.dp(13), Theme.dp(10), Theme.dp(13), Theme.dp(10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFoldOpen(!foldOpen);
            }
        });

        TextView mark = new TextView(this);
        mark.setText("ROTATE");
        mark.setTextSize(10.2f);
        mark.setTypeface(Theme.med());
        mark.setLetterSpacing(0.42f);
        mark.setTextColor(Theme.TEXT_DIM);
        mark.setIncludeFontPadding(false);
        head.addView(mark, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        tvFoldMark = new TextView(this);
        tvFoldMark.setText("▾");
        tvFoldMark.setTextSize(9.6f);
        tvFoldMark.setTextColor(Theme.TEXT_FAINT);
        tvFoldMark.setIncludeFontPadding(false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        mlp.leftMargin = Theme.dp(10);
        head.addView(tvFoldMark, mlp);
        topFold.addView(head, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        foldBody = new LinearLayout(this);
        foldBody.setOrientation(LinearLayout.VERTICAL);
        foldBody.setVisibility(View.GONE);

        tvInfo = new TextView(this);
        tvInfo.setTextSize(9.8f);
        tvInfo.setTypeface(Theme.mono());
        tvInfo.setTextColor(Theme.TEXT_FAINT);
        tvInfo.setIncludeFontPadding(false);
        tvInfo.setText(versionLine());
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        ilp.topMargin = Theme.dp(7);
        foldBody.addView(tvInfo, ilp);

        addFoldHint(foldBody, "拖动摆位置 · 双指缩放 · 双击归位");
        addFoldHint(foldBody, "点画面选对象 · 点 ◇ 调旋转中心");
        addFoldHint(foldBody, "「+」加对象 · 属性可叠加");
        addFoldHint(foldBody, "对象面板「脚本」可写 Python 动效");

        LinearLayout cfgRow = new LinearLayout(this);
        cfgRow.setOrientation(LinearLayout.HORIZONTAL);
        btnExport = new MotionButton(this, "导出配置", MotionButton.GHOST);
        btnExport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportConfig();
            }
        });
        cfgRow.addView(btnExport, weighted(Theme.dp(28), 0, Theme.dp(6)));

        btnImport = new MotionButton(this, "导入配置", MotionButton.GHOST);
        btnImport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                importConfig();
            }
        });
        cfgRow.addView(btnImport, weighted(Theme.dp(28), 0, 0));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(28));
        clp.topMargin = Theme.dp(10);
        foldBody.addView(cfgRow, clp);

        MotionButton btnHelp = new MotionButton(this, "导入说明", MotionButton.GHOST);
        btnHelp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ScriptHelp.show(MainActivity.this);
            }
        });

        // the way back from a wrong import, next to the explanation that says what
        // an import replaces
        btnUndo = new MotionButton(this, "撤销导入", MotionButton.GHOST);
        btnUndo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                undoImport();
            }
        });

        LinearLayout helpRow = new LinearLayout(this);
        helpRow.setOrientation(LinearLayout.HORIZONTAL);
        helpRow.addView(btnHelp, weighted(Theme.dp(28), 0, Theme.dp(6)));
        helpRow.addView(btnUndo, weighted(Theme.dp(28), 0, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(28));
        hlp.topMargin = Theme.dp(6);
        foldBody.addView(helpRow, hlp);

        // forty steps of everything: import, script edits, drags — one way back each
        btnHistUndo = new MotionButton(this, "撤销", MotionButton.GHOST);
        btnHistUndo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepBack();
            }
        });
        btnHistRedo = new MotionButton(this, "重做", MotionButton.GHOST);
        btnHistRedo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepForward();
            }
        });
        LinearLayout stepRow = new LinearLayout(this);
        stepRow.setOrientation(LinearLayout.HORIZONTAL);
        stepRow.addView(btnHistUndo, weighted(Theme.dp(28), 0, Theme.dp(6)));
        stepRow.addView(btnHistRedo, weighted(Theme.dp(28), 0, 0));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(28));
        slp.topMargin = Theme.dp(6);
        foldBody.addView(stepRow, slp);
        refreshHistory();
        refreshUndo();
        topFold.addView(foldBody, new LinearLayout.LayoutParams(Theme.dp(190), WRAP_CONTENT));

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        flp.gravity = Gravity.TOP | Gravity.START;
        bar.addView(topFold, flp);

        tvAngle = new TextView(this);
        tvAngle.setTextSize(12.2f);
        tvAngle.setTypeface(Theme.mono());
        tvAngle.setTextColor(Theme.TEXT_DIM);
        tvAngle.setText("0.0°");
        tvAngle.setIncludeFontPadding(false);
        bar.addView(tvAngle, new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                Gravity.TOP | Gravity.END));
        return bar;
    }

    private void addFoldHint(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(9.4f);
        t.setTypeface(Theme.reg());
        t.setTextColor(Theme.TEXT_FAINT);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(Theme.dpf(2f), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = Theme.dp(5);
        parent.addView(t, lp);
    }

    private void setFoldOpen(boolean open) {
        if (foldOpen == open) return;
        foldOpen = open;
        foldBody.animate().cancel();
        if (open) {
            foldBody.setVisibility(View.VISIBLE);
            foldBody.setAlpha(0f);
            foldBody.setTranslationY(-Theme.dpf(6f));
            foldBody.animate().alpha(1f).translationY(0f).setDuration(230)
                    .setInterpolator(new DecelerateInterpolator(1.5f)).start();
        } else {
            foldBody.animate().alpha(0f).translationY(-Theme.dpf(6f)).setDuration(150)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            foldBody.setVisibility(View.GONE);
                        }
                    }).start();
        }
        tvFoldMark.animate().rotation(open ? 180f : 0f).setDuration(230).start();
    }

    private String versionLine() {
        String v = "v?";
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            v = "v" + pi.versionName;
        } catch (Exception ignored) {
            // a name we cannot read is not worth a crash
        }
        return v + "  ·  " + screenInfo();
    }

    private View buildDock() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Theme.dp(10), Theme.dp(10), Theme.dp(10), Theme.dp(10));
        panel.setBackground(plate(0xE60A0A0C, 27f, 0x1FFFFFFF));

        /* ---- the strip ---- */
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, 0, Theme.dp(4), 0);
        strip.addView(chipRow, new HorizontalScrollView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        panel.addView(strip, new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(48)));

        panel.addView(gap(8));

        /* ---- presets: one shot each, never a state ---- */
        presetRow = buildPresetRow();
        panel.addView(presetRow, new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(34)));
        panel.addView(gap(6));

        /* ---- the panel of whatever is selected ---- */
        scroll = new SheetScroll(this);
        scroll.setCeiling(Math.max(Theme.dp(150), Math.round(screenH * 0.33f)));
        FrameLayout pages = new FrameLayout(this);
        pageBg = buildBgPage();
        pageObj = buildObjectPage();
        pageCentre = buildCentrePage();
        pageBatch = buildBatchPage();
        pageObj.setVisibility(View.GONE);
        pageCentre.setVisibility(View.GONE);
        pageBatch.setVisibility(View.GONE);
        pages.addView(pageBg, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        pages.addView(pageObj, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        pages.addView(pageCentre, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        pages.addView(pageBatch, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        scroll.addView(pages, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        panel.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        panel.addView(gap(8));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);

        btnPick = new MotionButton(this, "导入对象", MotionButton.PRIMARY);
        btnPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickObject();
            }
        });
        buttons.addView(btnPick, weighted(Theme.dp(46), 0, Theme.dp(8)));

        btnLock = new MotionButton(this, "锁定", MotionButton.TOGGLE);
        btnLock.setOnToggleChanged(new Runnable() {
            @Override
            public void run() {
                scene.locked = btnLock.isToggled();
                applyEnabledState();
            }
        });
        buttons.addView(btnLock, weighted(Theme.dp(46), 0, Theme.dp(8)));

        btnHide = new MotionButton(this, "隐藏界面", MotionButton.GHOST);
        btnHide.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setUiVisible(false);
            }
        });
        buttons.addView(btnHide, weighted(Theme.dp(46), 0, 0));
        panel.addView(buttons, new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(46)));
        panel.addView(gap(8));

        btnWall = new MotionButton(this, "设为动态壁纸", MotionButton.GHOST);
        btnWall.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyLiveWallpaper();
            }
        });
        panel.addView(btnWall, new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(38)));
        return panel;
    }

    private View buildPresetRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        btnRaw = presetButton("原始", StageView.PRESET_RAW);
        btnFill = presetButton("铺满", StageView.PRESET_FILL);
        btnContain = presetButton("容纳", StageView.PRESET_CONTAIN);
        row.addView(btnRaw, weighted(Theme.dp(34), 0, Theme.dp(6)));
        row.addView(btnFill, weighted(Theme.dp(34), 0, Theme.dp(6)));
        row.addView(btnContain, weighted(Theme.dp(34), 0, 0));
        return row;
    }

    private MotionButton presetButton(String label, final int preset) {
        MotionButton b = new MotionButton(this, label, MotionButton.GHOST);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyPreset(preset);
            }
        });
        return b;
    }

    /* ---- board -------------------------------------------------------- */

    private LinearLayout buildBgPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        gColor = new Collapsible(this, "底色", true);
        pad = new ColorPad(this);
        pad.setStops(scene.bg.stops);
        pad.setOnChange(new ColorPad.OnChange() {
            @Override
            public void onStops(java.util.List<Background.Stop> stops) {
                scene.bg.setStops(stops);
                backdrop.invalidate();
                updateBgSummaries();
                rebuildSwatches();
                saveSoon();
            }
        });
        pad.setOnSelect(new ColorPad.OnSelect() {
            @Override
            public void onSelect(int index) {
                stage.setStopSelection(index);
                rebuildSwatches();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(84));
        plp.bottomMargin = Theme.dp(4);
        gColor.body().addView(pad, plp);

        LinearLayout pinsRow = new LinearLayout(this);
        pinsRow.setOrientation(LinearLayout.HORIZONTAL);
        pinsRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView pinHint = new TextView(this);
        pinHint.setText("色标");
        pinHint.setTextSize(10.4f);
        pinHint.setTypeface(Theme.reg());
        pinHint.setTextColor(Theme.TEXT_FAINT);
        pinHint.setIncludeFontPadding(false);
        pinHint.setGravity(Gravity.CENTER);
        pinsRow.addView(pinHint, new LinearLayout.LayoutParams(Theme.dp(62), WRAP_CONTENT));

        swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        swatches.setGravity(Gravity.CENTER_VERTICAL);
        pinsRow.addView(swatches, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        MotionButton minus = new MotionButton(this, "−", MotionButton.GHOST);
        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.locked) return;
                pad.removePin();
                backdrop.invalidate();
                updateBgSummaries();
                rebuildSwatches();
                saveSoon();
            }
        });
        pinsRow.addView(minus, new LinearLayout.LayoutParams(Theme.dp(40), Theme.dp(28)));

        MotionButton plus = new MotionButton(this, "+", MotionButton.GHOST);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.locked) return;
                pad.addPin();
                backdrop.invalidate();
                updateBgSummaries();
                rebuildSwatches();
                saveSoon();
            }
        });
        LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(Theme.dp(40), Theme.dp(28));
        plp2.leftMargin = Theme.dp(6);
        pinsRow.addView(plus, plp2);

        addRow(gColor.body(), pinsRow, Theme.dp(30));
        rebuildSwatches();

        page.addView(gColor, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));


        return page;
    }

    /* ---- a picture ---------------------------------------------------- */

    private LinearLayout buildObjectPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        tvObjTitle = new TextView(this);
        tvObjTitle.setTextSize(12.6f);
        tvObjTitle.setTypeface(Theme.med());
        tvObjTitle.setTextColor(Theme.TEXT);
        tvObjTitle.setIncludeFontPadding(false);
        head.addView(tvObjTitle, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        tvObjKind = new TextView(this);
        tvObjKind.setTextSize(10.4f);
        tvObjKind.setTypeface(Theme.mono());
        tvObjKind.setTextColor(Theme.TEXT_FAINT);
        tvObjKind.setIncludeFontPadding(false);
        head.addView(tvObjKind, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        addRow(page, head, Theme.dp(26));

        // rotation and lean are two properties, not three modes: both, either, or neither
        LinearLayout propRow = new LinearLayout(this);
        propRow.setOrientation(LinearLayout.HORIZONTAL);
        propRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView propTag = new TextView(this);
        propTag.setText("属性");
        propTag.setTextSize(10.4f);
        propTag.setTypeface(Theme.reg());
        propTag.setTextColor(Theme.TEXT_FAINT);
        propTag.setIncludeFontPadding(false);
        propTag.setGravity(Gravity.CENTER);
        propRow.addView(propTag, new LinearLayout.LayoutParams(Theme.dp(62), WRAP_CONTENT));

        btnGyro = new MotionButton(this, "陀螺仪", MotionButton.TOGGLE);
        btnGyro.setOnToggleChanged(new Runnable() {
            @Override
            public void run() {
                SceneObject o = scene.object();
                if (o == null || scene.locked || o.gyro == btnGyro.isToggled()) return;
                boolean next = btnGyro.isToggled();
                // switching the property off must not move the picture: fold the share
                // of the bearing it was following into its own turn (and back on again)
                float b = stage.bearing() * o.gain;
                if (!next) o.rotation += b;
                else o.rotation -= b;
                while (o.rotation > 180f) o.rotation -= 360f;
                while (o.rotation <= -180f) o.rotation += 360f;
                o.gyro = next;
                stage.invalidate();
                syncObjValues();
                saveSoon();
            }
        });
        propRow.addView(btnGyro, weighted(Theme.dp(28), 0, Theme.dp(6)));

        btnTilt = new MotionButton(this, "倾斜", MotionButton.TOGGLE);
        btnTilt.setOnToggleChanged(new Runnable() {
            @Override
            public void run() {
                SceneObject o = scene.object();
                if (o == null || scene.locked || o.tilts == btnTilt.isToggled()) return;
                o.tilts = btnTilt.isToggled();
                stage.invalidate();
                syncObjValues();
                saveSoon();
            }
        });
        propRow.addView(btnTilt, weighted(Theme.dp(28), 0, 0));
        addRow(page, propRow, Theme.dp(30));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        axisMode = new Segmented(this, new String[]{"对象", "屏幕"});
        axisMode.setSelected(0, false);
        axisMode.setOnSelect(new Segmented.OnSelect() {
            @Override
            public void onSelect(int index) {
                SceneObject o = scene.object();
                if (o == null || scene.locked) return;
                stage.setScreenAxes(o, index == 1);
                syncObjValues();
                saveSoon();
            }
        });
        modeRow.addView(axisMode, new LinearLayout.LayoutParams(Theme.dp(104), Theme.dp(26)));

        TextView modeHint = new TextView(this);
        modeHint.setText("偏移坐标轴");
        modeHint.setTextSize(10.2f);
        modeHint.setTypeface(Theme.reg());
        modeHint.setTextColor(Theme.TEXT_FAINT);
        modeHint.setIncludeFontPadding(false);
        LinearLayout.LayoutParams mhlp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
        mhlp.leftMargin = Theme.dp(9);
        modeRow.addView(modeHint, mhlp);

        unitToggle = new Segmented(this, new String[]{"%", "px"});
        unitToggle.setSelected(0, false);
        unitToggle.setOnSelect(new Segmented.OnSelect() {
            @Override
            public void onSelect(int index) {
                pctUnits = index == 0;
                applyUnit();
            }
        });
        modeRow.addView(unitToggle, new LinearLayout.LayoutParams(Theme.dp(78), Theme.dp(26)));
        addRow(page, modeRow, Theme.dp(30));

        /* the group lives up here, not after the sliders: it is a relationship, not a
           number, and it must be reachable without scrolling past six rows */
        LinearLayout groupRow = new LinearLayout(this);
        groupRow.setOrientation(LinearLayout.HORIZONTAL);
        groupRow.setGravity(Gravity.CENTER_VERTICAL);
        groupRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SceneObject o = scene.object();
                if (o == null || scene.locked) return;
                openGroupDialog(java.util.Collections.singletonList(o));
            }
        });

        tvObjGroup = new TextView(this);
        tvObjGroup.setTextSize(11.4f);
        tvObjGroup.setTypeface(Theme.reg());
        tvObjGroup.setTextColor(Theme.TEXT_DIM);
        tvObjGroup.setIncludeFontPadding(false);
        groupRow.addView(tvObjGroup, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        btnSameGroup = new MotionButton(this, "同组全选", MotionButton.GHOST);
        btnSameGroup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SceneObject o = scene.object();
                if (o == null || scene.locked) return;
                if (o.group == null || o.group.isEmpty()) {
                    openGroupDialog(java.util.Collections.singletonList(o));
                    return;
                }
                List<SceneObject> same = new ArrayList<>();
                for (SceneObject other : scene.objects) {
                    if (o.group.equals(other.group)) same.add(other);
                }
                scene.batchOnly(same);
                stage.invalidate();
                syncSelection();
                pill("同组 · " + o.group + " · " + scene.batch.size() + " 个", 1800);
            }
        });
        groupRow.addView(btnSameGroup, new LinearLayout.LayoutParams(Theme.dp(84), Theme.dp(26)));
        addRow(page, groupRow, Theme.dp(30));

        sObjZoom = new ParamSlider(this);
        sObjZoom.configure(ZOOM_SLIDER_MIN, ZOOM_SLIDER_MAX, true, 1f);
        fObjZoom = new NumField(this, 5, ZOOM_TEXT_MIN, ZOOM_TEXT_MAX, 1f);
        bind(sObjZoom, fObjZoom, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                o.zoom = Motion.clamp(v, StageView.ZOOM_MIN, StageView.ZOOM_MAX);
                stage.invalidate();
                saveSoon();
            }
        });
        addRow(page, sliderRow("×", sObjZoom, fObjZoom, 76));

        sObjX = new ParamSlider(this);
        sObjX.configure(-100, 100, false, 0f);
        fObjX = new NumField(this, 1, -100, 100, 0f);
        bind(sObjX, fObjX, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                panWriteX(o, pctUnits ? v / 100f * stage.glassW() : v);
                saveSoon();
            }
        });
        addRow(page, sliderRow("X", sObjX, fObjX, 62));

        sObjY = new ParamSlider(this);
        sObjY.configure(-100, 100, false, 0f);
        fObjY = new NumField(this, 1, -100, 100, 0f);
        bind(sObjY, fObjY, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                panWriteY(o, pctUnits ? v / 100f * stage.glassH() : v);
                saveSoon();
            }
        });
        addRow(page, sliderRow("Y", sObjY, fObjY, 62));

        sObjRot = new ParamSlider(this);
        sObjRot.configure(-180f, 180f, false, 0f);
        fObjRot = new NumField(this, 1, -180f, 180f, 0f);
        bind(sObjRot, fObjRot, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                o.rotation = v;
                stage.invalidate();
                saveSoon();
            }
        });
        addRow(page, sliderRow("初始旋转", sObjRot, fObjRot, 56, 62));

        sOpacity = new ParamSlider(this);
        sOpacity.configure(0, 100, false, 100f);
        fOpacity = new NumField(this, 0, 0, 100, 100f);
        bind(sOpacity, fOpacity, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                o.opacity = Motion.clamp(v / 100f, 0f, 1f);
                stage.invalidate();
                saveSoon();
            }
        });
        rowOpacity = sliderRow("不透明", sOpacity, fOpacity, 56, 62);
        addRow(page, rowOpacity, Theme.dp(38));

        sGain = new ParamSlider(this);
        sGain.configure(0, 200, false, 100f);
        fGain = new NumField(this, 0, 0, 200, 100f);
        bind(sGain, fGain, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                o.gain = Motion.clamp(v / 100f, 0f, 2f);
                stage.invalidate();
                saveSoon();
            }
        });
        rowGain = sliderRow("增益", sGain, fGain, 56, 62);
        addRow(page, rowGain, Theme.dp(38));

        sTiltX = new ParamSlider(this);
        sTiltX.configure(0, 100, false, 22f);
        fTiltX = new NumField(this, 1, 0, 100, 22f);
        bind(sTiltX, fTiltX, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                o.tiltX = tiltWrite(v);
                stage.invalidate();
                saveSoon();
            }
        });
        rowTiltX = sliderRow("倾 X", sTiltX, fTiltX, 56, 62);
        addRow(page, rowTiltX, Theme.dp(38));

        sTiltY = new ParamSlider(this);
        sTiltY.configure(0, 100, false, 22f);
        fTiltY = new NumField(this, 1, 0, 100, 22f);
        bind(sTiltY, fTiltY, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                o.tiltY = tiltWrite(v);
                stage.invalidate();
                saveSoon();
            }
        });
        rowTiltY = sliderRow("倾 Y", sTiltY, fTiltY, 56, 62);
        addRow(page, rowTiltY, Theme.dp(38));

        /* the rotation centre is its own little object */
        rowCentre = buildCentreRow();
        addRow(page, rowCentre, Theme.dp(36));

        /* so is the effect script: a document the user writes, not a slider */
        rowScript = buildScriptRow();
        addRow(page, rowScript, Theme.dp(36));

        View rowFx = buildFxRow();
        addRow(page, rowFx, Theme.dp(36));

        LinearLayout layer = new LinearLayout(this);
        layer.setOrientation(LinearLayout.HORIZONTAL);
        btnUp = new MotionButton(this, "上移", MotionButton.GHOST);
        btnUp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.locked) return;
                scene.move(scene.selected, +1);
                stage.invalidate();
                syncSelection();
                saveSoon();
            }
        });
        layer.addView(btnUp, weighted(Theme.dp(32), 0, Theme.dp(6)));

        btnDown = new MotionButton(this, "下移", MotionButton.GHOST);
        btnDown.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.locked) return;
                scene.move(scene.selected, -1);
                stage.invalidate();
                syncSelection();
                saveSoon();
            }
        });
        layer.addView(btnDown, weighted(Theme.dp(32), 0, Theme.dp(6)));

        btnRemove = new MotionButton(this, "移除对象", MotionButton.GHOST);
        btnRemove.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.locked) return;
                SceneObject o = scene.object();
                if (o == null) return;
                if (o.video != null && o.video.getParent() == root) root.removeView(o.video);
                scene.remove(scene.selected);
                stage.invalidate();
                syncSelection();
                saveSoon();
                pill("已移除", 1200);
            }
        });
        layer.addView(btnRemove, weighted(Theme.dp(32), 0, 0));
        addRow(page, layer, Theme.dp(36));

        return page;
    }

    /* ------------------------------------------------------------------ */
    /* the batch page: one answer for several objects                      */
    /* ------------------------------------------------------------------ */

    private LinearLayout buildBatchPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        tvBatchTitle = new TextView(this);
        tvBatchTitle.setTextSize(12.6f);
        tvBatchTitle.setTypeface(Theme.med());
        tvBatchTitle.setTextColor(Theme.TEXT);
        tvBatchTitle.setIncludeFontPadding(false);
        head.addView(tvBatchTitle, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        btnBatchDone = new MotionButton(this, "完成", MotionButton.GHOST);
        btnBatchDone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scene.batchClear();
                syncSelection();
            }
        });
        head.addView(btnBatchDone, new LinearLayout.LayoutParams(Theme.dp(72), Theme.dp(26)));
        addRow(page, head, Theme.dp(28));

        LinearLayout propRow = new LinearLayout(this);
        propRow.setOrientation(LinearLayout.HORIZONTAL);
        propRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView propTag = new TextView(this);
        propTag.setText("统一");
        propTag.setTextSize(10.4f);
        propTag.setTypeface(Theme.reg());
        propTag.setTextColor(Theme.TEXT_FAINT);
        propTag.setIncludeFontPadding(false);
        propTag.setGravity(Gravity.CENTER);
        propRow.addView(propTag, new LinearLayout.LayoutParams(Theme.dp(62), WRAP_CONTENT));

        btnBatchGyro = new MotionButton(this, "陀螺仪", MotionButton.TOGGLE);
        btnBatchGyro.setOnToggleChanged(new Runnable() {
            @Override
            public void run() {
                batchSetGyro(btnBatchGyro.isToggled());
            }
        });
        propRow.addView(btnBatchGyro, weighted(Theme.dp(28), 0, Theme.dp(6)));

        btnBatchTilt = new MotionButton(this, "倾斜", MotionButton.TOGGLE);
        btnBatchTilt.setOnToggleChanged(new Runnable() {
            @Override
            public void run() {
                batchSetTilt(btnBatchTilt.isToggled());
            }
        });
        propRow.addView(btnBatchTilt, weighted(Theme.dp(28), 0, 0));
        addRow(page, propRow, Theme.dp(30));

        /* the sliders read the last object touched and write to all of them */
        sBatchGain = new ParamSlider(this);
        sBatchGain.configure(0, 200, false, 100f);
        fBatchGain = new NumField(this, 0, 0, 200, 100f);
        bind(sBatchGain, fBatchGain, new Setter() {
            @Override
            public void set(float v) {
                if (scene.locked) return;
                for (SceneObject o : scene.batch) o.gain = v / 100f;
                stage.invalidate();
                saveSoon();
            }
        });
        addRow(page, sliderRow("增益", sBatchGain, fBatchGain, 56, 62), Theme.dp(38));

        sBatchOpacity = new ParamSlider(this);
        sBatchOpacity.configure(0, 100, false, 100f);
        fBatchOpacity = new NumField(this, 0, 0, 100, 100f);
        bind(sBatchOpacity, fBatchOpacity, new Setter() {
            @Override
            public void set(float v) {
                if (scene.locked) return;
                for (SceneObject o : scene.batch) o.opacity = v / 100f;
                stage.invalidate();
                saveSoon();
            }
        });
        addRow(page, sliderRow("不透明", sBatchOpacity, fBatchOpacity, 56, 62), Theme.dp(38));

        /* size and offset: the same three numbers the canvas gestures write, so a
           pinch and a slider always describe the same picture */
        sBatchSize = new ParamSlider(this);
        sBatchSize.configure(10, 400, false, 100f);
        fBatchSize = new NumField(this, 0, 10, 400, 100f);
        bind(sBatchSize, fBatchSize, new Setter() {
            @Override
            public void set(float v) {
                batchK = v / 100f;
                applyBatchTransform();
            }
        });
        addRow(page, sliderRow("大小", sBatchSize, fBatchSize, 56, 62), Theme.dp(30));

        sBatchX = new ParamSlider(this);
        sBatchX.configure(-screenW / 2f, screenW / 2f, false, 0f);
        fBatchX = new NumField(this, 0, -screenW / 2f, screenW / 2f, 0f);
        bind(sBatchX, fBatchX, new Setter() {
            @Override
            public void set(float v) {
                batchX = v;
                applyBatchTransform();
            }
        });
        addRow(page, sliderRow("偏移X", sBatchX, fBatchX, 56, 62), Theme.dp(30));

        sBatchY = new ParamSlider(this);
        sBatchY.configure(-screenH / 2f, screenH / 2f, false, 0f);
        fBatchY = new NumField(this, 0, -screenH / 2f, screenH / 2f, 0f);
        bind(sBatchY, fBatchY, new Setter() {
            @Override
            public void set(float v) {
                batchY = v;
                applyBatchTransform();
            }
        });
        addRow(page, sliderRow("偏移Y", sBatchY, fBatchY, 56, 62), Theme.dp(30));

        LinearLayout layerRow = new LinearLayout(this);
        layerRow.setOrientation(LinearLayout.HORIZONTAL);

        btnBatchTop = batchLayerButton("置顶", 0);
        layerRow.addView(btnBatchTop, weighted(Theme.dp(32), 0, Theme.dp(6)));
        btnBatchBottom = batchLayerButton("置底", 1);
        layerRow.addView(btnBatchBottom, weighted(Theme.dp(32), 0, Theme.dp(6)));
        btnBatchUp = batchLayerButton("上移", 2);
        layerRow.addView(btnBatchUp, weighted(Theme.dp(32), 0, Theme.dp(6)));
        btnBatchDown = batchLayerButton("下移", 3);
        layerRow.addView(btnBatchDown, weighted(Theme.dp(32), 0, 0));
        addRow(page, layerRow, Theme.dp(32));

        LinearLayout footRow = new LinearLayout(this);
        footRow.setOrientation(LinearLayout.HORIZONTAL);

        btnBatchGroup = new MotionButton(this, "编组…", MotionButton.GHOST);
        btnBatchGroup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.batch.isEmpty()) return;
                openGroupDialog(new ArrayList<>(scene.batch));
            }
        });
        footRow.addView(btnBatchGroup, weighted(Theme.dp(32), 0, Theme.dp(6)));

        btnBatchRemove = new MotionButton(this, "删除", MotionButton.GHOST);
        btnBatchRemove.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                batchRemove();
            }
        });
        footRow.addView(btnBatchRemove, weighted(Theme.dp(32), 0, 0));
        addRow(page, footRow, Theme.dp(36));

        return page;
    }

    /** Writes the strip's size and offset through to every member. */
    private void applyBatchTransform() {
        if (scene.locked || scene.batch.isEmpty()) return;
        scene.batchTransform(batchK, batchX, batchY, stage.glassW(), stage.glassH());
        stage.invalidate();
        saveSoon();
    }

    /** 0 top, 1 bottom, 2 up one, 3 down one. */
    private MotionButton batchLayerButton(String text, final int what) {
        MotionButton b = new MotionButton(this, text, MotionButton.GHOST);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.locked || scene.batch.isEmpty()) return;
                if (what == 0) scene.batchToTop();
                else if (what == 1) scene.batchToBottom();
                else if (what == 2) scene.batchShift(+1);
                else scene.batchShift(-1);
                stage.invalidate();
                syncSelection();
                saveSoon();
            }
        });
        return b;
    }

    private void syncBatchValues() {
        if (tvBatchTitle == null) return;
        int n = scene.batch.size();
        tvBatchTitle.setText("已选 " + n + " 个");
        btnBatchRemove.setText("删除 " + n + " 个");

        boolean allGyro = true, allTilt = true;
        for (SceneObject o : scene.batch) {
            allGyro &= o.gyro;
            allTilt &= o.tilts;
        }
        SceneObject ref = scene.object();
        if (ref == null || !scene.isBatch(ref)) ref = scene.batch.get(0);

        syncing = true;
        btnBatchGyro.setToggled(allGyro);
        btnBatchTilt.setToggled(allTilt);
        sBatchGain.setValue(ref.gain * 100f, false);
        fBatchGain.setValue(ref.gain * 100f, false);
        sBatchOpacity.setValue(ref.opacity * 100f, false);
        fBatchOpacity.setValue(ref.opacity * 100f, false);
        batchK = scene.batchK;
        batchX = scene.batchDX;
        batchY = scene.batchDY;
        sBatchSize.setValue(batchK * 100f, false);
        fBatchSize.setValue(batchK * 100f, false);
        sBatchX.setValue(batchX, false);
        fBatchX.setValue(batchX, false);
        sBatchY.setValue(batchY, false);
        fBatchY.setValue(batchY, false);
        syncing = false;
    }

    private void batchSetGyro(boolean on) {
        if (scene.locked) return;
        float bearing = stage.bearing();
        for (SceneObject o : scene.batch) {
            if (o.gyro == on) continue;
            // folding the share of the bearing into the object's own turn keeps the
            // picture where it is at the moment the property is switched
            float b = bearing * o.gain;
            if (!on) o.rotation += b;
            else o.rotation -= b;
            while (o.rotation > 180f) o.rotation -= 360f;
            while (o.rotation <= -180f) o.rotation += 360f;
            o.gyro = on;
        }
        stage.invalidate();
        syncBatchValues();
        saveSoon();
    }

    private void batchSetTilt(boolean on) {
        if (scene.locked) return;
        for (SceneObject o : scene.batch) o.tilts = on;
        stage.invalidate();
        syncBatchValues();
        saveSoon();
    }

    private void batchRemove() {
        if (scene.locked || scene.batch.isEmpty()) return;
        int n = scene.batch.size();
        for (SceneObject o : new ArrayList<>(scene.batch)) {
            if (o.video != null && o.video.getParent() == root) root.removeView(o.video);
        }
        scene.batchRemove();
        stage.invalidate();
        syncSelection();
        saveSoon();
        pill("已删除 " + n + " 个", 1400);
    }

    /** Names a set of objects at once; an empty name ungroups them. */
    private void openGroupDialog(final List<SceneObject> members) {
        if (members == null || members.isEmpty()) return;
        final SceneObject first = members.get(0);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Theme.dp(18), Theme.dp(16), Theme.dp(18), Theme.dp(16));

        TextView title = new TextView(this);
        title.setText(members.size() > 1 ? "编组 · " + members.size() + " 个对象" : "编组");
        title.setTextSize(13.4f);
        title.setTypeface(Theme.med());
        title.setTextColor(Theme.TEXT);
        title.setIncludeFontPadding(false);
        box.addView(title, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        TextView hint = new TextView(this);
        hint.setText("同一名字即同一组，之后可一键全选；改组名等于换组。");
        hint.setTextSize(9.6f);
        hint.setTypeface(Theme.reg());
        hint.setTextColor(Theme.TEXT_FAINT);
        hint.setIncludeFontPadding(false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        hlp.topMargin = Theme.dp(6);
        box.addView(hint, hlp);

        final EditText name = new EditText(this);
        name.setText(first.group == null ? "" : first.group);
        name.setSingleLine(true);
        name.setTextSize(13f);
        name.setTypeface(Theme.reg());
        name.setTextColor(Theme.TEXT);
        name.setHint("例如 星芒 / 水晶");
        name.setHintTextColor(Theme.TEXT_FAINT);
        name.setBackgroundColor(0x00000000);
        name.setPadding(Theme.dp(12), Theme.dp(10), Theme.dp(12), Theme.dp(10));
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ScrollView holder = new ScrollView(this);
        holder.setBackground(plate(0xF2101014, 12f, 0x1FFFFFFF));
        holder.addView(name, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(52));
        nlp.topMargin = Theme.dp(10);
        box.addView(holder, nlp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        MotionButton clear = new MotionButton(this, "解组", MotionButton.GHOST);
        foot.addView(clear, weighted(Theme.dp(34), 0, Theme.dp(6)));
        MotionButton cancel = new MotionButton(this, "取消", MotionButton.GHOST);
        foot.addView(cancel, weighted(Theme.dp(34), 0, Theme.dp(6)));
        MotionButton ok = new MotionButton(this, "确定", MotionButton.PRIMARY);
        foot.addView(ok, weighted(Theme.dp(34), 0, 0));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(34));
        flp.topMargin = Theme.dp(12);
        box.addView(foot, flp);

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this);
        builder.setView(box);
        final android.app.AlertDialog dialog = builder.create();
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(plate(0xF2141418, 20f, 0x26FFFFFF));
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            win.setLayout(Math.min(dm.widthPixels - Theme.dp(36), Theme.dp(560)), WRAP_CONTENT);
        }

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (SceneObject o : members) o.group = "";
                dialog.dismiss();
                syncSelection();
                saveSoon();
                pill("已解组", 1300);
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String g = name.getText().toString().trim();
                for (SceneObject o : members) o.group = g;
                dialog.dismiss();
                syncSelection();
                saveSoon();
                pill(g.isEmpty() ? "已解组" : "编组 · " + g + " · " + members.size() + " 个", 1500);
            }
        });
    }

    private View buildCentreRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.object() == null || scene.locked) return;
                scene.centre = true;
                stage.invalidate();
                syncSelection();
            }
        });

        TextView tag = new TextView(this);
        tag.setText("旋转中心");
        tag.setTextSize(11.4f);
        tag.setTypeface(Theme.reg());
        tag.setTextColor(Theme.TEXT_DIM);
        tag.setIncludeFontPadding(false);
        row.addView(tag, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        tvCentreSummary = new TextView(this);
        tvCentreSummary.setTextSize(10.6f);
        tvCentreSummary.setTypeface(Theme.mono());
        tvCentreSummary.setTextColor(Theme.TEXT_FAINT);
        tvCentreSummary.setIncludeFontPadding(false);
        row.addView(tvCentreSummary, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(15f);
        arrow.setTypeface(Theme.light());
        arrow.setTextColor(Theme.TEXT_FAINT);
        arrow.setIncludeFontPadding(false);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        alp.leftMargin = Theme.dp(8);
        row.addView(arrow, alp);
        return row;
    }

    /* ---- an effect script --------------------------------------------- */

    private View buildFxRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openFxEditor();
            }
        });

        TextView tag = new TextView(this);
        tag.setText("像素");
        tag.setTextSize(11.4f);
        tag.setTypeface(Theme.reg());
        tag.setTextColor(Theme.TEXT_DIM);
        tag.setIncludeFontPadding(false);
        row.addView(tag, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        tvFxSummary = new TextView(this);
        tvFxSummary.setTextSize(10.6f);
        tvFxSummary.setTypeface(Theme.mono());
        tvFxSummary.setTextColor(Theme.TEXT_FAINT);
        tvFxSummary.setIncludeFontPadding(false);
        row.addView(tvFxSummary, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        TextView arrow = new TextView(this);
        arrow.setText("\u203A");
        arrow.setTextSize(15f);
        arrow.setTypeface(Theme.light());
        arrow.setTextColor(Theme.TEXT_FAINT);
        arrow.setIncludeFontPadding(false);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        alp.leftMargin = Theme.dp(8);
        row.addView(arrow, alp);
        return row;
    }

    private String fxSummary(SceneObject o) {
        if (o == null) return "";
        String code = o.fxCode == null ? "" : o.fxCode.trim();
        if (code.isEmpty()) return "未设置";
        if (o.fxError != null) return "已停止 · " + o.fxError;
        return (o.fxOn ? "运行中" : "已关闭") + " · GLSL";
    }

    private View buildScriptRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openScriptEditor();
            }
        });

        TextView tag = new TextView(this);
        tag.setText("脚本");
        tag.setTextSize(11.4f);
        tag.setTypeface(Theme.reg());
        tag.setTextColor(Theme.TEXT_DIM);
        tag.setIncludeFontPadding(false);
        row.addView(tag, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        tvScriptSummary = new TextView(this);
        tvScriptSummary.setTextSize(10.6f);
        tvScriptSummary.setTypeface(Theme.mono());
        tvScriptSummary.setTextColor(Theme.TEXT_FAINT);
        tvScriptSummary.setIncludeFontPadding(false);
        row.addView(tvScriptSummary, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        TextView arrow = new TextView(this);
        arrow.setText("\u203A");
        arrow.setTextSize(15f);
        arrow.setTypeface(Theme.light());
        arrow.setTextColor(Theme.TEXT_FAINT);
        arrow.setIncludeFontPadding(false);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        alp.leftMargin = Theme.dp(8);
        row.addView(arrow, alp);
        return row;
    }

    private String scriptSummary(SceneObject o) {
        if (o == null) return "";
        String code = o.scriptCode == null ? "" : o.scriptCode.trim();
        if (code.isEmpty()) return "未设置";
        int lines = 1;
        for (int i = 0; i < code.length(); i++) if (code.charAt(i) == '\n') lines++;
        if (o.scriptError != null) return "已停止 \u00B7 " + o.scriptError;
        return (o.scriptOn ? "运行中" : "已关闭") + " \u00B7 " + lines + " 行";
    }

    /**
     * The script editor.
     *
     * <p>A plain dialog with a monospaced page inside it: apply compiles once, so a typo
     * is answered before anything is stored, and the scene only ever keeps a script that
     * at least parsed.
     */
    private void openScriptEditor() {
        final SceneObject o = scene.object();
        if (o == null) return;
        if (!uiVisible) setUiVisible(true);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Theme.dp(16), Theme.dp(15), Theme.dp(16), Theme.dp(13));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        String engine = PyEngine.ok() ? "Python " + PyEngine.version() : "内置解释器";
        title.setText("效果脚本 \u00B7 图 " + (scene.selected + 1) + " \u00B7 " + engine);
        title.setTextSize(13.4f);
        title.setTypeface(Theme.med());
        title.setTextColor(Theme.TEXT);
        title.setIncludeFontPadding(false);
        head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        MotionButton howto = new MotionButton(this, "导入说明", MotionButton.GHOST);
        howto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ScriptHelp.show(MainActivity.this);
            }
        });
        // four 13.2sp glyphs plus 0.06 tracking need ~56dp before the system font
        // scale is applied; 58dp clipped it at anything above 1.0, so the pill
        // wrapped its label. 80dp keeps it on one line up to a 1.3 scale.
        head.addView(howto, new LinearLayout.LayoutParams(Theme.dp(80), Theme.dp(26)));
        box.addView(head, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        TextView api = new TextView(this);
        api.setText("def tick(t, dt):\n    return 位移x, 位移y[, 旋转度[, 透明度]]");
        api.setTextSize(9.6f);
        api.setTypeface(Theme.mono());
        api.setTextColor(Theme.TEXT_FAINT);
        api.setIncludeFontPadding(false);
        api.setLineSpacing(Theme.dpf(2.6f), 1f);
        api.setPadding(0, 0, 0, Theme.dp(5));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        alp.topMargin = Theme.dp(8);
        box.addView(api, alp);

        TextView readHint = new TextView(this);
        readHint.setText("能读到 t dt w h bearing lean_x lean_y touch_x touch_y touching，"
                + "函数与示例点右上「说明」");
        readHint.setTextSize(9.2f);
        readHint.setTypeface(Theme.reg());
        readHint.setTextColor(Theme.TEXT_FAINT);
        readHint.setIncludeFontPadding(false);
        readHint.setLineSpacing(Theme.dpf(2.6f), 1f);
        box.addView(readHint, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        final EditText code = new EditText(this);
        code.setText(o.scriptCode == null ? "" : o.scriptCode);
        code.setTextSize(12.2f);
        code.setTypeface(Theme.mono());
        code.setTextColor(Theme.TEXT);
        code.setHint("def tick(t, dt):\n    return sin(t) * 40, 0");
        code.setHintTextColor(Theme.TEXT_FAINT);
        code.setBackgroundColor(0x00000000);
        code.setGravity(Gravity.TOP | Gravity.START);
        code.setPadding(Theme.dp(12), Theme.dp(10), Theme.dp(12), Theme.dp(10));
        code.setHorizontallyScrolling(false);
        code.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ScrollView page = new ScrollView(this);
        page.setBackground(plate(0xF2101014, 12f, 0x1FFFFFFF));
        page.addView(code, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH_PARENT,
                Math.max(Theme.dp(150), Math.round(screenH * 0.30f)));
        plp.topMargin = Theme.dp(10);
        box.addView(page, plp);

        HorizontalScrollView exScroll = new HorizontalScrollView(this);
        exScroll.setHorizontalScrollBarEnabled(false);
        exScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout exRow = new LinearLayout(this);
        exRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < SCRIPT_NAMES.length; i++) {
            final String sample = SCRIPT_SAMPLES[i];
            MotionButton b = new MotionButton(this, SCRIPT_NAMES[i], MotionButton.GHOST);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    code.setText(sample);
                    code.setSelection(sample.length());
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    Theme.dp(58), Theme.dp(28));
            blp.rightMargin = Theme.dp(6);
            exRow.addView(b, blp);
        }
        exScroll.addView(exRow, new HorizontalScrollView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(28));
        elp.topMargin = Theme.dp(9);
        box.addView(exScroll, elp);

        final TextView err = new TextView(this);
        err.setTextSize(10.2f);
        err.setTypeface(Theme.mono());
        err.setIncludeFontPadding(false);
        err.setTextColor(0xFFFF9C9C);
        err.setVisibility(View.GONE);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        rlp.topMargin = Theme.dp(8);
        box.addView(err, rlp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);

        final MotionButton enable = new MotionButton(this, "启用", MotionButton.TOGGLE);
        enable.setToggled(o.scriptCode == null || o.scriptCode.trim().isEmpty() || o.scriptOn);
        foot.addView(enable, weighted(Theme.dp(34), 0, Theme.dp(6)));

        MotionButton trial = new MotionButton(this, "试跑", MotionButton.GHOST);
        trial.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = code.getText().toString();
                Script probe = new Script();
                if (!probe.load(text)) {
                    err.setTextColor(0xFFFF9C9C);
                    err.setText(probe.error);
                } else {
                    String out = probe.trial(stage.glassW(), stage.glassH());
                    err.setTextColor(0xFF9CFFC6);
                    err.setText(out);
                }
                err.setVisibility(View.VISIBLE);
            }
        });
        foot.addView(trial, weighted(Theme.dp(34), 0, Theme.dp(6)));

        MotionButton cancel = new MotionButton(this, "取消", MotionButton.GHOST);
        foot.addView(cancel, weighted(Theme.dp(34), 0, Theme.dp(6)));

        MotionButton apply = new MotionButton(this, "应用", MotionButton.PRIMARY);
        foot.addView(apply, weighted(Theme.dp(34), 0, 0));

        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(34));
        flp.topMargin = Theme.dp(12);
        box.addView(foot, flp);

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this);
        builder.setView(box);
        final android.app.AlertDialog dialog = builder.create();
        dialog.show();

        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(plate(0xF2141418, 20f, 0x26FFFFFF));
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            win.setLayout(Math.min(dm.widthPixels - Theme.dp(36), Theme.dp(560)),
                    WRAP_CONTENT);
        }

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = code.getText().toString();
                if (!text.trim().isEmpty()) {
                    Script probe = new Script();
                    if (!probe.load(text)) {
                        err.setTextColor(0xFFFF9C9C);
                        err.setText(probe.error);
                        err.setVisibility(View.VISIBLE);
                        return;
                    }
                }
                o.scriptCode = text;
                o.scriptOn = enable.isToggled() && !text.trim().isEmpty();
                o.script = null;                 // compiled again on the next frame
                o.scriptError = null;
                shownScriptError = null;
                stage.invalidate();
                syncObjValues();
                saveSoon();
                dialog.dismiss();
                pill(o.scriptOn ? "脚本运行中" : "脚本已保存", 1700);
            }
        });
    }

    /**
     * The pixel editor. The user writes only a warp() function; the app wraps it in a
     * fixed fragment shader so the wallpaper and the Canvas preview run one code path.
     */
    private void openFxEditor() {
        final SceneObject o = scene.object();
        if (o == null) return;
        if (!uiVisible) setUiVisible(true);
        if (o.isVideo()) {
            pill("视频对象不支持像素效果", 2200);
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Theme.dp(16), Theme.dp(15), Theme.dp(16), Theme.dp(13));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("像素效果 · GLSL · 图 " + (scene.selected + 1));
        title.setTextSize(13.2f);
        title.setTypeface(Theme.med());
        title.setTextColor(Theme.TEXT);
        title.setIncludeFontPadding(false);
        head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        MotionButton howto = new MotionButton(this, "导入说明", MotionButton.GHOST);
        howto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ScriptHelp.show(MainActivity.this);
            }
        });
        head.addView(howto, new LinearLayout.LayoutParams(Theme.dp(80), Theme.dp(26)));
        box.addView(head, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        TextView api = new TextView(this);
        api.setText("vec2 warp(vec2 uv) { … }   uv 是 0~1 的图内坐标，返回取样坐标\n"
                + "可读 uTime uTouch uRes   越界取透明  例：切碎、波纹、漩涡");
        api.setTextSize(9.6f);
        api.setTypeface(Theme.mono());
        api.setTextColor(Theme.TEXT_FAINT);
        api.setIncludeFontPadding(false);
        api.setLineSpacing(Theme.dpf(2.6f), 1f);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        alp.topMargin = Theme.dp(8);
        box.addView(api, alp);

        final EditText code = new EditText(this);
        code.setText(o.fxCode == null ? "" : o.fxCode);
        code.setTextSize(12.2f);
        code.setTypeface(Theme.mono());
        code.setTextColor(Theme.TEXT);
        code.setHint("vec2 warp(vec2 uv) {\n    return uv;\n}");
        code.setHintTextColor(Theme.TEXT_FAINT);
        code.setBackgroundColor(0x00000000);
        code.setGravity(Gravity.TOP | Gravity.START);
        code.setPadding(Theme.dp(12), Theme.dp(10), Theme.dp(12), Theme.dp(10));
        code.setHorizontallyScrolling(false);
        code.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ScrollView page = new ScrollView(this);
        page.setBackground(plate(0xF2101014, 12f, 0x1FFFFFFF));
        page.addView(code, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH_PARENT,
                Math.max(Theme.dp(150), Math.round(screenH * 0.30f)));
        plp.topMargin = Theme.dp(10);
        box.addView(page, plp);

        HorizontalScrollView exScroll = new HorizontalScrollView(this);
        exScroll.setHorizontalScrollBarEnabled(false);
        exScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout exRow = new LinearLayout(this);
        exRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < FX_NAMES.length; i++) {
            final String sample = FX_SAMPLES[i];
            MotionButton b = new MotionButton(this, FX_NAMES[i], MotionButton.GHOST);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    code.setText(sample);
                    code.setSelection(sample.length());
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    Theme.dp(58), Theme.dp(28));
            blp.rightMargin = Theme.dp(6);
            exRow.addView(b, blp);
        }
        exScroll.addView(exRow, new HorizontalScrollView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(28));
        elp.topMargin = Theme.dp(9);
        box.addView(exScroll, elp);

        final TextView err = new TextView(this);
        err.setTextSize(10.2f);
        err.setTypeface(Theme.mono());
        err.setIncludeFontPadding(false);
        err.setTextColor(0xFFFF9C9C);
        err.setVisibility(View.GONE);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        rlp.topMargin = Theme.dp(8);
        box.addView(err, rlp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        final MotionButton enable = new MotionButton(this, "启用", MotionButton.TOGGLE);
        enable.setToggled(o.fxCode == null || o.fxCode.trim().isEmpty() || o.fxOn);
        foot.addView(enable, weighted(Theme.dp(34), 0, Theme.dp(6)));
        MotionButton trial = new MotionButton(this, "试跑", MotionButton.GHOST);
        trial.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String e = PixelFx.compile(code.getText().toString());
                err.setText(e == null ? "着色器可用" : e);
                err.setTextColor(e == null ? 0xFF9CFFC6 : 0xFFFF9C9C);
                err.setVisibility(View.VISIBLE);
            }
        });
        foot.addView(trial, weighted(Theme.dp(34), 0, Theme.dp(6)));
        MotionButton cancel = new MotionButton(this, "取消", MotionButton.GHOST);
        foot.addView(cancel, weighted(Theme.dp(34), 0, Theme.dp(6)));
        MotionButton apply = new MotionButton(this, "应用", MotionButton.PRIMARY);
        foot.addView(apply, weighted(Theme.dp(34), 0, 0));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(34));
        flp.topMargin = Theme.dp(12);
        box.addView(foot, flp);

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this);
        builder.setView(box);
        final android.app.AlertDialog dialog = builder.create();
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(plate(0xF2141418, 20f, 0x26FFFFFF));
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            win.setLayout(Math.min(dm.widthPixels - Theme.dp(36), Theme.dp(560)), WRAP_CONTENT);
        }

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = code.getText().toString();
                if (!text.trim().isEmpty()) {
                    String e = PixelFx.compile(text);
                    if (e != null) {
                        err.setText(e);
                        err.setTextColor(0xFFFF9C9C);
                        err.setVisibility(View.VISIBLE);
                        return;
                    }
                }
                o.fxCode = text;
                o.fxOn = enable.isToggled() && !text.trim().isEmpty();
                o.fxError = null;
                o.fxDirty = true;
                if (o.fxBitmap != null) {
                    o.fxBitmap.recycle();
                    o.fxBitmap = null;
                }
                stage.invalidate();
                syncObjValues();
                saveSoon();
                dialog.dismiss();
                pill(o.fxOn ? "像素效果运行中" : "像素效果已保存", 1700);
            }
        });
    }

    /* ---- the centre --------------------------------------------------- */

    private LinearLayout buildCentrePage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        tvCentreTitle = new TextView(this);
        tvCentreTitle.setTextSize(12.6f);
        tvCentreTitle.setTypeface(Theme.med());
        tvCentreTitle.setTextColor(Theme.TEXT);
        tvCentreTitle.setIncludeFontPadding(false);
        tvCentreTitle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scene.centre = false;
                stage.invalidate();
                syncSelection();
            }
        });
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tvCentreTitle, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

        centreUnit = new Segmented(this, new String[]{"%", "px"});
        centreUnit.setSelected(0, false);
        centreUnit.setOnSelect(new Segmented.OnSelect() {
            @Override
            public void onSelect(int index) {
                centrePx = index == 1;
                applyCentreUnit();
            }
        });
        head.addView(centreUnit, new LinearLayout.LayoutParams(Theme.dp(78), Theme.dp(26)));
        addRow(page, head, Theme.dp(30));

        sPivotX = new ParamSlider(this);
        sPivotX.configure(-100, 100, false, 0f);
        fPivotX = new NumField(this, 1, -100, 100, 0f);
        bind(sPivotX, fPivotX, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                stage.setPivot(o, Motion.clamp(pivotFracX(v), -1f, 1f), o.pivotY);
                saveSoon();
            }
        });
        addRow(page, sliderRow("X", sPivotX, fPivotX, 62));

        sPivotY = new ParamSlider(this);
        sPivotY.configure(-100, 100, false, 0f);
        fPivotY = new NumField(this, 1, -100, 100, 0f);
        bind(sPivotY, fPivotY, new Setter() {
            @Override
            public void set(float v) {
                SceneObject o = scene.object();
                if (o == null) return;
                stage.setPivot(o, o.pivotX, Motion.clamp(pivotFracY(v), -1f, 1f));
                saveSoon();
            }
        });
        addRow(page, sliderRow("Y", sPivotY, fPivotY, 62));

        btnPivotReset = new MotionButton(this, "回到屏幕中心", MotionButton.GHOST);
        btnPivotReset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SceneObject o = scene.object();
                if (o == null || scene.locked) return;
                stage.setPivot(o, 0f, 0f);
                syncCentreValues();
                saveSoon();
            }
        });
        addRow(page, btnPivotReset, Theme.dp(34));
        return page;
    }

    /* ------------------------------------------------------------------ */
    /* selection                                                           */
    /* ------------------------------------------------------------------ */

    private void rebuildChips() {
        chipRow.removeAllViews();
        chipRow.addView(chipForBackground(), chipParams(0));
        for (int i = 0; i < scene.objects.size(); i++) {
            chipRow.addView(chipForObject(i), chipParams(Theme.dp(8)));
        }
        ObjectChip plus = new ObjectChip(this);
        plus.set(null, 0, true);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickObject();
            }
        });
        chipRow.addView(plus, chipParams(Theme.dp(8)));
    }

    private LinearLayout.LayoutParams chipParams(int leftMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Theme.dp(46), Theme.dp(46));
        lp.leftMargin = leftMargin;
        return lp;
    }

    private ObjectChip chipForBackground() {
        ObjectChip chip = new ObjectChip(this);
        chip.set(scene.bg.hasImage ? scene.bg.texture() : null, scene.bg.color(), false);
        chip.setSelected(scene.selected < 0);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scene.selectBackground();
                syncSelection();
            }
        });
        return chip;
    }

    private ObjectChip chipForObject(final int index) {
        ObjectChip chip = new ObjectChip(this);
        final SceneObject o = scene.objects.get(index);
        chip.set(o.thumb, 0xFF14141A, false);
        chip.setSelected(scene.selected == index && !scene.centre);
        chip.setMarked(scene.isBatch(o));
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (scene.batching()) {
                    scene.batchToggle(o);
                    syncSelection();
                } else {
                    scene.selectObject(index);
                    syncSelection();
                }
            }
        });
        chip.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (scene.locked) return true;
                if (scene.batching()) {
                    scene.batchToggle(o);
                } else {
                    scene.batchStart(o);
                }
                syncSelection();
                if (scene.batching()) {
                    pill("批量 " + scene.batch.size() + " 个 · 点选增减 · 点背景退出", 2000);
                }
                return true;
            }
        });
        return chip;
    }

    private void syncSelection() {
        rebuildChips();
        syncPanels();
        applyEnabledState();
    }

    /** Shows the page that belongs to the selection and refills it. */
    private void syncPanels() {
        boolean bgSel = scene.selected < 0;
        boolean ctr = !bgSel && scene.centre;
        boolean batching = scene.batching();
        pageBg.setVisibility(!batching && bgSel ? View.VISIBLE : View.GONE);
        pageObj.setVisibility(!batching && !bgSel && !ctr ? View.VISIBLE : View.GONE);
        pageCentre.setVisibility(!batching && ctr ? View.VISIBLE : View.GONE);
        pageBatch.setVisibility(batching ? View.VISIBLE : View.GONE);
        presetRow.setVisibility(ctr || batching ? View.GONE : View.VISIBLE);

        if (batching) syncBatchValues();
        else if (bgSel) syncBgValues();
        else if (ctr) syncCentreValues();
        else syncObjValues();
        // the batch page is the tallest one, and it is useless if its last two rows
        // hide below the fold: it gets a little more room, and only then
        if (scroll != null) {
            scroll.setCeiling(batching
                    ? Math.max(Theme.dp(150), Math.round(screenH * 0.42f))
                    : Math.max(Theme.dp(150), Math.round(screenH * 0.33f)));
        }
        scroll.requestLayout();
    }

    private void syncObjValues() {
        SceneObject o = scene.object();
        if (o == null) return;
        syncing = true;
        if (!sObjZoom.isDragging()) sObjZoom.setValue(o.zoom, false);
        if (!sObjX.isDragging()) sObjX.setValue(panDisplayX(o), false);
        if (!sObjY.isDragging()) sObjY.setValue(panDisplayY(o), false);
        if (!sObjRot.isDragging()) sObjRot.setValue(o.rotation, false);
        if (!sGain.isDragging()) sGain.setValue(o.gain * 100f, false);
        if (!sTiltX.isDragging()) sTiltX.setValue(tiltRead(o.tiltX), false);
        if (!sTiltY.isDragging()) sTiltY.setValue(tiltRead(o.tiltY), false);
        if (!sOpacity.isDragging()) sOpacity.setValue(o.opacity * 100f, false);
        fGain.setValue(o.gain * 100f, false);
        fTiltX.setValue(tiltRead(o.tiltX), false);
        fTiltY.setValue(tiltRead(o.tiltY), false);
        fOpacity.setValue(o.opacity * 100f, false);
        if (btnGyro != null) btnGyro.setToggled(o.gyro);
        if (btnTilt != null) btnTilt.setToggled(o.tilts);
        fObjZoom.setValue(o.zoom, false);
        fObjX.setValue(panDisplayX(o), false);
        fObjY.setValue(panDisplayY(o), false);
        fObjRot.setValue(o.rotation, false);
        syncing = false;

        if (tvScriptSummary != null) tvScriptSummary.setText(scriptSummary(o));
        if (tvFxSummary != null) tvFxSummary.setText(fxSummary(o));
        tvObjTitle.setText("图 " + (scene.selected + 1));
        if (tvObjGroup != null) {
            tvObjGroup.setText(o.group == null || o.group.isEmpty()
                    ? "组 · 未编组，点此命名" : "组 · " + o.group);
        }
        if (btnSameGroup != null) btnSameGroup.setDimmed(scene.locked);
        String kind = o.kind();
        String head = o.width() + "×" + o.height();
        if (kind != null) head = kind + "  " + head;
        tvObjKind.setText(head);
        tvCentreSummary.setText(String.format(Locale.US, "%+.0f%%  %+.0f%%",
                o.pivotX * 100f, o.pivotY * 100f));
        applyModeRows(o, !scene.locked);
        applyModeRows(o, !scene.locked);
        if (axisMode != null) axisMode.setSelected(o.screenAxes ? 1 : 0, false);
        if (unitToggle != null) unitToggle.setSelected(pctUnits ? 0 : 1, false);
    }

    /** Each property owns a different handful of rows. */
    private void applyModeRows(SceneObject o, boolean live) {
        boolean gyro = o.gyro;
        boolean tilt = o.tilts;
        if (rowGain != null) rowGain.setVisibility(gyro ? View.VISIBLE : View.GONE);
        if (rowTiltX != null) rowTiltX.setVisibility(tilt ? View.VISIBLE : View.GONE);
        if (rowTiltY != null) rowTiltY.setVisibility(tilt ? View.VISIBLE : View.GONE);
        if (rowCentre != null) rowCentre.setVisibility(View.VISIBLE);
        if (sGain != null) sGain.setEnabledState(live && gyro);
        if (fGain != null) fGain.setEnabled(live && gyro);
        if (sTiltX != null) sTiltX.setEnabledState(live && tilt);
        if (sTiltY != null) sTiltY.setEnabledState(live && tilt);
        if (fTiltX != null) fTiltX.setEnabled(live && tilt);
        if (fTiltY != null) fTiltY.setEnabled(live && tilt);
        if (btnGyro != null) btnGyro.setDimmed(!live);
        if (btnTilt != null) btnTilt.setDimmed(!live);
        scroll.requestLayout();
    }

    /** Each mode owns a different handful of rows. */
    private void syncCentreValues() {
        SceneObject o = scene.object();
        if (o == null) return;
        syncing = true;
        float x = pivotShownX(o), y = pivotShownY(o);
        if (!sPivotX.isDragging()) sPivotX.setValue(x, false);
        if (!sPivotY.isDragging()) sPivotY.setValue(y, false);
        fPivotX.setValue(x, false);
        fPivotY.setValue(y, false);
        syncing = false;
        tvCentreTitle.setText("‹ 图 " + (scene.selected + 1) + " · 旋转中心");
        if (centreUnit != null) centreUnit.setSelected(centrePx ? 1 : 0, false);
    }

    /* ---- the centre, in either unit ----------------------------------- */

    private float pivotShownX(SceneObject o) {
        return centrePx ? o.pivotX * stage.glassW() : o.pivotX * 100f;
    }

    private float pivotShownY(SceneObject o) {
        return centrePx ? o.pivotY * stage.glassH() : o.pivotY * 100f;
    }

    private float pivotFracX(float v) {
        return centrePx ? v / stage.glassW() : v / 100f;
    }

    private float pivotFracY(float v) {
        return centrePx ? v / stage.glassH() : v / 100f;
    }

    /** Re-scales the two centre controls; the model keeps fractions either way. */
    private void applyCentreUnit() {
        if (centrePx) {
            sPivotX.configure(-stage.glassW(), stage.glassW(), false, 0f);
            sPivotY.configure(-stage.glassH(), stage.glassH(), false, 0f);
            fPivotX.configure(0, -stage.glassW(), stage.glassW());
            fPivotY.configure(0, -stage.glassH(), stage.glassH());
        } else {
            sPivotX.configure(-100, 100, false, 0f);
            sPivotY.configure(-100, 100, false, 0f);
            fPivotX.configure(1, -100, 100);
            fPivotY.configure(1, -100, 100);
        }
        syncCentreValues();
    }

    /* ---- offsets: one stored vector, two sets of axes ----------------- */

    /** What the X field shows, in the unit picked on the right of the mode row. */
    /** Reach in the unit the panel is showing: percent of the short side, or px. */
    private float tiltRead(float fraction) {
        return pctUnits ? fraction * 100f : fraction * Math.min(stage.glassW(), stage.glassH());
    }

    private float tiltWrite(float v) {
        float base = Math.min(stage.glassW(), stage.glassH());
        return Motion.clamp(pctUnits ? v / 100f : v / Math.max(1, base), 0f, 2f);
    }

    /** Reach in the unit the panel is showing: percent of the short side, or px. */
    private float panDisplayX(SceneObject o) {
        float px = panReadX(o);
        return pctUnits ? px / stage.glassW() * 100f : px;
    }

    private float panDisplayY(SceneObject o) {
        float px = panReadY(o);
        return pctUnits ? px / stage.glassH() * 100f : px;
    }

    /** The value the panel quotes: along the glass, or along the picture. */
    private float panReadX(SceneObject o) {
        return o.screenAxes ? stage.panOnScreen(o, true) : o.panX * stage.glassW();
    }

    private float panReadY(SceneObject o) {
        return o.screenAxes ? stage.panOnScreen(o, false) : o.panY * stage.glassH();
    }

    private void panWriteX(SceneObject o, float px) {
        if (o.screenAxes) {
            stage.setPanOnScreen(o, px, null);
            return;
        }
        o.panX = Motion.clamp(px / stage.glassW(), -3f, 3f);
        stage.invalidate();
    }

    private void panWriteY(SceneObject o, float px) {
        if (o.screenAxes) {
            stage.setPanOnScreen(o, null, px);
            return;
        }
        o.panY = Motion.clamp(px / stage.glassH(), -3f, 3f);
        stage.invalidate();
    }

    /** Re-scales the two offset controls; the model keeps working in fractions. */
    private void applyUnit() {
        if (pctUnits) {
            sObjX.configure(-100, 100, false, 0f);
            sObjY.configure(-100, 100, false, 0f);
            fObjX.configure(1, -100, 100);
            fObjY.configure(1, -100, 100);
        } else {
            sObjX.configure(-stage.glassW(), stage.glassW(), false, 0f);
            sObjY.configure(-stage.glassH(), stage.glassH(), false, 0f);
            fObjX.configure(0, -stage.glassW(), stage.glassW());
            fObjY.configure(0, -stage.glassH(), stage.glassH());
        }
        syncObjValues();
    }

    private void syncBgValues() {
        syncing = true;
        Background b = scene.bg;
        pad.setStops(b.stops);
        syncing = false;
        updateBgSummaries();
    }

    /* ------------------------------------------------------------------ */
    /* presets                                                             */
    /* ------------------------------------------------------------------ */

    private void applyPreset(int preset) {
        if (scene.locked) return;
        if (scene.selected < 0) {
            pill("预设作用于对象 · 背景是颜色", 1700);
            return;
        } else {
            stage.applyPreset(preset);
            syncObjValues();
            saveSoon();
        }
    }

    /* ------------------------------------------------------------------ */
    /* state                                                               */
    /* ------------------------------------------------------------------ */

    private void updateBgSummaries() {
        if (gColor == null) return;
        int pins = scene.bg.stops.size();
        gColor.setSummary(pins <= 1
                ? String.format("#%06X", 0xFFFFFF & scene.bg.color())
                : pins + " 色渐变");

    }

    /** One dot per pin, in the pad's order; the outlined one is what 颜色 edits. */
    private void rebuildSwatches() {
        if (swatches == null || pad == null) return;
        swatches.removeAllViews();
        java.util.List<Background.Stop> stops = scene.bg.stops;
        for (int i = 0; i < stops.size(); i++) {
            Background.Stop st = stops.get(i);
            boolean on = i == pad.selectedIndex();
            View chip = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(st.color);
            g.setStroke(Theme.dp(on ? 2f : 1f), on ? 0xFFFFFFFF : 0x40FFFFFF);
            chip.setBackground(g);
            final int idx = i;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pad.setSelectedIndex(idx);
                    rebuildSwatches();
                }
            });
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(Theme.dp(18), Theme.dp(18));
            lp.rightMargin = Theme.dp(7);
            swatches.addView(chip, lp);
        }
    }

    private void applyEnabledState() {
        boolean locked = scene.locked;
        boolean bgSel = scene.selected < 0;
        SceneObject o = scene.object();

        boolean bgOn = bgSel && !locked;
        pad.setEnabledState(bgOn);
        if (swatches != null) swatches.setAlpha(bgOn ? 1f : 0.34f);
        if (swatches != null) swatches.setAlpha(bgOn ? 1f : 0.34f);


        boolean objOn = !bgSel && o != null && !locked;
        for (ParamSlider s : new ParamSlider[]{sObjZoom, sObjX, sObjY, sObjRot, sOpacity}) {
            s.setEnabledState(objOn);
        }
        for (NumField f : new NumField[]{fObjZoom, fObjX, fObjY, fObjRot, fOpacity}) {
            f.setEnabled(objOn);
            f.setAlpha(objOn ? 1f : 0.30f);
        }
        axisMode.setEnabledState(objOn);
        unitToggle.setEnabledState(objOn);
        rowCentre.setAlpha(objOn ? 1f : 0.30f);
        rowCentre.setEnabled(objOn);
        btnUp.setDimmed(!objOn);
        btnDown.setDimmed(!objOn);
        btnRemove.setDimmed(!objOn);

        boolean ctrOn = !bgSel && scene.centre && o != null && !locked;
        sPivotX.setEnabledState(ctrOn);
        sPivotY.setEnabledState(ctrOn);
        fPivotX.setEnabled(ctrOn);
        fPivotY.setEnabled(ctrOn);
        fPivotX.setAlpha(ctrOn ? 1f : 0.30f);
        fPivotY.setAlpha(ctrOn ? 1f : 0.30f);
        if (centreUnit != null) centreUnit.setEnabledState(ctrOn);
        btnPivotReset.setDimmed(!ctrOn);

        boolean presetOn = !locked && !scene.centre
                && (bgSel ? scene.bg.hasImage : o != null);
        btnRaw.setDimmed(!presetOn);
        btnFill.setDimmed(!presetOn);
        btnContain.setDimmed(!presetOn);

        btnLock.setDimmed(false);
        btnHide.setDimmed(false);
        btnWall.setDimmed(scene.objects.isEmpty());

        boolean batchOn = scene.batching() && !locked;
        if (btnBatchDone != null) {
            btnBatchGyro.setDimmed(!batchOn);
            btnBatchTilt.setDimmed(!batchOn);
            btnBatchGroup.setDimmed(!batchOn);
            btnBatchRemove.setDimmed(!batchOn);
            btnBatchTop.setDimmed(!batchOn);
            btnBatchBottom.setDimmed(!batchOn);
            btnBatchUp.setDimmed(!batchOn);
            btnBatchDown.setDimmed(!batchOn);
            sBatchGain.setEnabledState(batchOn);
            sBatchOpacity.setEnabledState(batchOn);
            sBatchSize.setEnabledState(batchOn);
            sBatchX.setEnabledState(batchOn);
            sBatchY.setEnabledState(batchOn);
            for (NumField f : new NumField[]{fBatchGain, fBatchOpacity,
                    fBatchSize, fBatchX, fBatchY}) {
                f.setEnabled(batchOn);
                f.setAlpha(batchOn ? 1f : 0.30f);
            }
        }
        updateBgSummaries();
    }

    /** Touching the picture ends any text session, so nothing lingers half-edited. */
    private void blurFields() {
        boolean any = false;
        for (NumField f : fields) if (f != null && f.isFocused()) any = true;
        if (!any) return;
        for (NumField f : fields) if (f != null) f.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    /* ------------------------------------------------------------------ */
    /* wiring bits                                                         */
    /* ------------------------------------------------------------------ */

    private interface Setter {
        void set(float v);
    }

    private void bind(final ParamSlider s, final NumField f, final Setter set) {
        s.setOnChange(new ParamSlider.OnChange() {
            @Override
            public void onChange(float value, boolean fromUser) {
                if (syncing) return;
                set.set(value);
                f.setValue(value, false);
            }
        });
        f.setOnCommit(new NumField.OnCommit() {
            @Override
            public void onCommit(float value) {
                if (syncing) return;
                set.set(value);
                s.setValue(value, false);
            }
        });
    }

    private View sliderRow(String label, View slider, View field, int fieldWidthDp) {
        return sliderRow(label, slider, field, fieldWidthDp, 20);
    }

    private View sliderRow(String label, View slider, View field, int fieldWidthDp,
                           int labelWidthDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView tag = new TextView(this);
        tag.setText(label);
        tag.setTextSize(10.4f);
        tag.setTypeface(Theme.mono());
        tag.setTextColor(Theme.TEXT_FAINT);
        tag.setIncludeFontPadding(false);
        tag.setGravity(Gravity.CENTER);
        row.addView(tag, new LinearLayout.LayoutParams(Theme.dp(labelWidthDp), WRAP_CONTENT));

        row.addView(slider, new LinearLayout.LayoutParams(0, Theme.dp(38), 1f));

        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(Theme.dp(fieldWidthDp), Theme.dp(28));
        fp.leftMargin = Theme.dp(8);
        row.addView(field, fp);
        return row;
    }

    private void addRow(LinearLayout parent, View row) {
        addRow(parent, row, WRAP_CONTENT);
    }

    private void addRow(LinearLayout parent, View row, int height) {
        parent.addView(row, new LinearLayout.LayoutParams(MATCH_PARENT, height));
    }

    private LinearLayout.LayoutParams weighted(int h, int l, int r) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, 1f);
        lp.setMargins(l, 0, r, 0);
        return lp;
    }

    private View gap(int dp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(MATCH_PARENT, Theme.dp(dp)));
        return v;
    }

    private GradientDrawable plate(int fill, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(Theme.dpf(radiusDp));
        g.setStroke(Math.max(1, Theme.dp(0.8f)), stroke);
        return g;
    }

    /* ------------------------------------------------------------------ */
    /* scene lifecycle                                                     */
    /* ------------------------------------------------------------------ */

    private void applyScene() {
        backdrop.setBackground(scene.bg);
        stage.setScene(scene);
        if (btnLock != null && btnLock.isToggled() != scene.locked) {
            btnLock.setToggled(scene.locked);
        }
        if (btnLock != null && btnLock.isToggled() != scene.locked) {
            btnLock.setToggled(scene.locked);
        }
        for (SceneObject o : scene.objects) attachVideoIfNeeded(o);
        rebuildChips();
        syncPanels();
        applyEnabledState();
    }

    private void restore() {
        {
            final Scene empty = scene;
            restoring = true;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final Scene loaded = SceneStore.load(MainActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            restoring = false;
                            if (loaded == null || loaded.objects.isEmpty()) {
                                if (!empty.bg.hasImage && empty.objects.isEmpty()) {
                                    pill("点 + 导入对象 · 可以叠多个", 4200);
                                }
                                return;
                            }
                            empty.release();
                            scene = loaded;
                            applyScene();
                            underlay.bind(stage, scene);
                            stage.invalidate();
                            history.rebase(scene);
                            refreshHistory();
                            onAngle(stage.totalAngle());
                        }
                    });
                }
            }, "scene-load").start();
        }
    }

    private void saveSoon() {
        if (restoring) return;
        if (root == null) return;
        root.removeCallbacks(saveTask);
        root.postDelayed(saveTask, 700);
    }

    private final Runnable saveTask = new Runnable() {
        @Override
        public void run() {
            SceneStore.save(MainActivity.this, scene);
            // one step per settled edit: the save debounce is also the undo debounce,
            // so a two-second slider drag is one step rather than forty frames
            history.settle(scene);
            refreshHistory();
        }
    };

    private final Runnable applyBlur = new Runnable() {
        @Override
        public void run() {
            scene.bg.prepare();
            backdrop.invalidate();
        }
    };

    private void scheduleBlur() {
        if (root == null) return;
        root.removeCallbacks(applyBlur);
        root.postDelayed(applyBlur, 90);
    }

    /* ------------------------------------------------------------------ */
    /* wallpaper                                                           */
    /* ------------------------------------------------------------------ */

    private void applyLiveWallpaper() {
        if (scene.objects.isEmpty()) {
            pill("先导入一个对象", 1800);
            return;
        }
        // this is the moment the launcher is allowed to see the current scene
        SceneStore.commitToWallpaper(this, scene);
        ComponentName me = new ComponentName(this, RotateWallpaperService.class);
        Intent direct = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, me);
        try {
            startActivity(direct);
        } catch (Exception e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (Exception ignored) {
                pill("系统没有动态壁纸选择器", 3000);
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* intake                                                              */
    /* ------------------------------------------------------------------ */

    private void pickObject() {
        if (scene.locked) {
            pill("已锁定", 1200);
            return;
        }
        if (restoring) return;
        if (scene.objects.size() >= MAX_OBJECTS) {
            pill("对象最多 " + MAX_OBJECTS + " 个", 1600);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_OBJECT);
        } catch (Exception e) {
            Intent alt = new Intent(Intent.ACTION_GET_CONTENT);
            alt.setType("*/*");
            alt.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            startActivityForResult(Intent.createChooser(alt, "选择文件"), REQ_OBJECT);
        }
    }

    private void pickBackground() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_BG);
        } catch (Exception e) {
            Intent alt = new Intent(Intent.ACTION_GET_CONTENT);
            alt.setType("image/*");
            startActivityForResult(Intent.createChooser(alt, "选择背景图"), REQ_BG);
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        if (uri != null) {
            // a zip that arrives from outside is a composition, not a picture
            if (isConfig(intent, uri)) readConfig(uri);
            else loadObject(uri);
        }
    }

    private static boolean isConfig(Intent intent, Uri uri) {
        String type = intent.getType();
        if (type != null && type.toLowerCase(Locale.US).contains("zip")) return true;
        String path = uri.getLastPathSegment();
        return path != null && path.toLowerCase(Locale.US).endsWith(".zip");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // provider without persistable grants
        }
        if (requestCode == REQ_BG) loadBackground(uri);
        else if (requestCode == REQ_OBJECT) loadObject(uri);
        else if (requestCode == REQ_EXPORT) writeConfig(uri);
        else if (requestCode == REQ_IMPORT) readConfig(uri);
    }

    /* ---- taking the scene with you ------------------------------------ */

    private void exportConfig() {
        // flush first: the file has to describe what is on the glass right now
        SceneStore.save(this, scene);
        String stamp = new java.text.SimpleDateFormat("MMdd-HHmm", Locale.US)
                .format(new java.util.Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "rotate-" + stamp + ".zip");
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (Exception e) {
            pill("系统没有文件保存界面", 2600);
        }
    }

    private void importConfig() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/zip", "application/octet-stream"});
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_IMPORT);
        } catch (Exception e) {
            Intent alt = new Intent(Intent.ACTION_GET_CONTENT);
            alt.setType("*/*");
            startActivityForResult(Intent.createChooser(alt, "选择配置文件"), REQ_IMPORT);
        }
    }

    /** Only offers the way back while there is something to go back to. */
    private void refreshUndo() {
        if (btnUndo == null) return;
        btnUndo.setVisibility(SceneStore.hasUndo(this) ? View.VISIBLE : View.GONE);
    }

    /** Swaps the scene stashed by the last import back in. */
    private void undoImport() {
        pill("正在恢复…", 0);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Scene loaded = null;
                String error = null;
                try {
                    SceneStore.restoreUndo(MainActivity.this);
                    loaded = SceneStore.load(MainActivity.this);
                    if (loaded == null) throw new Exception("备份无法解析");
                } catch (Exception e) {
                    error = e.getMessage();
                } catch (OutOfMemoryError e) {
                    error = "内存不足";
                }
                final Scene ready = loaded;
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ready == null) {
                            pill(failure != null ? failure : "撤销失败", 2600);
                            refreshUndo();
                            return;
                        }
                        adoptScene(ready);
                        refreshUndo();
                        pill("已回到导入前 · " + scene.objects.size() + " 个对象", 2200);
                    }
                });
            }
        }, "scene-undo").start();
    }

    private void writeConfig(final Uri uri) {
        pill("正在打包…", 0);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                long bytes = 0;
                try {
                    java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt");
                    if (out == null) throw new Exception("无法写入");
                    try {
                        bytes = SceneStore.export(MainActivity.this, out);
                    } finally {
                        out.close();
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String failure = error;
                final long size = bytes;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (failure == null) {
                            pill("配置已导出 · " + footprint(size), 2400);
                        } else {
                            pill(failure, 2600);
                        }
                    }
                });
            }
        }, "scene-export").start();
    }

    private static String footprint(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
        }
        return String.format(Locale.US, "%.0f KB", bytes / 1024f);
    }

    private void readConfig(final Uri uri) {
        pill("正在导入…", 0);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Scene loaded = null;
                String error = null;
                final SceneStore.Report report = new SceneStore.Report();
                try {
                    java.io.InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("无法读取");
                    try {
                        SceneStore.importZip(MainActivity.this, in, report);
                    } finally {
                        in.close();
                    }
                    loaded = SceneStore.load(MainActivity.this);
                    if (loaded == null) throw new Exception("配置无法解析");
                } catch (Exception e) {
                    error = e.getMessage();
                } catch (OutOfMemoryError e) {
                    error = "内存不足，配置太大";
                }
                final Scene ready = loaded;
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ready == null) {
                            pill(failure != null ? failure : "导入失败", 2600);
                            return;
                        }
                        adoptScene(ready);
                        refreshUndo();
                        pill("配置已导入 · " + report.text(), 2600);
                    }
                });
            }
        }, "scene-import").start();
    }

    /** Replaces the live scene, clip views included, without leaving orphans behind. */
    private void adoptScene(Scene loaded) {
        history.cut(scene);          // the scene being replaced is a step of its own
        for (SceneObject o : scene.objects) {
            if (o.video != null && o.video.getParent() == root) root.removeView(o.video);
        }
        scene.release();
        scene = loaded;
        applyScene();
        underlay.bind(stage, scene);
        stage.invalidate();
        SceneStore.save(this, scene);       // the wallpaper watches this revision
        history.rebase(scene);
        refreshHistory();
        onAngle(stage.totalAngle());
    }

    /* ---- forty steps back -------------------------------------------- */

    /** Says how many steps are left, and dims the end of the road. */
    private void refreshHistory() {
        if (btnHistUndo == null || btnHistRedo == null) return;
        int back = history.undoCount(), forward = history.redoCount();
        btnHistUndo.setDimmed(back == 0);
        btnHistRedo.setDimmed(forward == 0);
        btnHistUndo.setText(back == 0 ? "撤销" : "撤销 " + back);
        btnHistRedo.setText(forward == 0 ? "重做" : "重做 " + forward);
    }

    private void stepBack() {
        if (restoring) return;
        settleNow();
        Scene prev = history.undo(scene, this);
        if (prev == null) {
            pill("没有可撤销的步骤", 1500);
            refreshHistory();
            return;
        }
        swapScene(prev);
        pill("已撤销 · 还可回退 " + history.undoCount() + " 步", 1600);
    }

    private void stepForward() {
        if (restoring) return;
        settleNow();
        Scene next = history.redo(scene, this);
        if (next == null) {
            pill("没有可重做的步骤", 1500);
            refreshHistory();
            return;
        }
        swapScene(next);
        pill("已重做 · 还能重做 " + history.redoCount() + " 步", 1600);
    }

    /** Puts a rebuilt scene on the glass; the stacks were already moved by the caller. */
    private void swapScene(Scene next) {
        for (SceneObject o : scene.objects) {
            if (o.video != null && o.video.getParent() == root) root.removeView(o.video);
        }
        scene.release();
        scene = next;
        applyScene();
        underlay.bind(stage, scene);
        stage.invalidate();
        SceneStore.save(this, scene);
        history.rebase(scene);
        refreshHistory();
        refreshUndo();
        onAngle(stage.totalAngle());
    }

    /** Flushes the pending save now, so a step is never half on disk. */
    private void settleNow() {
        if (root == null) return;
        root.removeCallbacks(saveTask);
        SceneStore.save(this, scene);
        history.settle(scene);
    }

    private void loadObject(final Uri uri) {
        if (scene.objects.size() >= MAX_OBJECTS) {
            pill("对象最多 " + MAX_OBJECTS + " 个", 1800);
            return;
        }
        pill("正在读取…", 0);
        new Thread(new Runnable() {
            @Override
            public void run() {
                SceneObject built = null;
                String error = null;
                try {
                    java.io.File dest = SceneStore.copyFrom(MainActivity.this, uri);
                    ImageLoader.Content content = ImageLoader.loadDirect(dest);
                    if (content.video != null && scene.hasVideo()) {
                        dest.delete();
                        error = "视频对象只能有一个";
                    } else {
                        built = new SceneObject();
                        built.content = content;
                        built.source = dest;
                        built.thumb = SceneStore.thumb(content);
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                } catch (OutOfMemoryError e) {
                    error = "内存不足，这张图太大了";
                }
                final SceneObject result = built;
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (result == null) {
                            pill(failure != null ? failure : "无法读取这个文件", 2600);
                            return;
                        }
                        scene.add(result);
                        attachVideoIfNeeded(result);
                        stage.invalidate();
                        syncSelection();
                        hidePillNow();
                        if (!prefs.getBoolean(KEY_HINT, false)) {
                            prefs.edit().putBoolean(KEY_HINT, true).apply();
                            pill("拖动画布摆位置 · 双指缩放", 3200);
                        }
                        saveSoon();
                        onAngle(stage.totalAngle());
                    }
                });
            }
        }, "ingest").start();
    }

    private void attachVideoIfNeeded(SceneObject o) {
        if (!o.isVideo() || o.video != null) return;
        final SceneObject ref = o;
        VideoStage v = new VideoStage(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(1, 1);
        lp.gravity = Gravity.CENTER;
        // between the underlay (below the clip) and the stage (above it)
        int at = Math.max(0, root.indexOfChild(stage));
        root.addView(v, at, lp);
        v.setSizeListener(new VideoStage.SizeListener() {
            @Override
            public void onDecodedSize(int w, int h) {
                int turn = ref.video == null ? 0 : ref.video.sourceRotation();
                boolean quarter = turn == 90 || turn == 270;
                ref.decodedW = quarter ? h : w;
                ref.decodedH = quarter ? w : h;
                stage.invalidate();
            }
        });
        v.open(o.source, o.content.srcW, o.content.srcH, o.content.rotation);
        o.video = v;
    }

    private void loadBackground(final Uri uri) {
        pill("正在准备背景…", 0);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Background.Imported imported = null;
                String error = null;
                try {
                    imported = Background.prepareImport(MainActivity.this, uri);
                } catch (Exception e) {
                    error = e.getMessage();
                } catch (OutOfMemoryError e) {
                    error = "内存不足，这张图太大了";
                }
                final Background.Imported ready = imported;
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ready == null) {
                            pill(failure != null ? failure : "无法读取这张图片", 2600);
                            return;
                        }
                        scene.bg.adopt(ready);
                        backdrop.invalidate();
                        syncBgValues();
                        applyEnabledState();
                        pill("背景图已载入", 2200);
                        saveSoon();
                    }
                });
            }
        }, "bg-ingest").start();
    }

    /* ------------------------------------------------------------------ */
    /* stage callbacks                                                     */
    /* ------------------------------------------------------------------ */

    @Override
    public void onAngle(float degrees) {
        if (tvAngle == null) return;
        tvAngle.setText(String.format(Locale.US, "%+.1f°", degrees));
        // a script can die at any frame; say so once, where the user is looking
        SceneObject o = scene.object();
        String failure = o == null ? null : o.scriptError;
        if (failure == null ? shownScriptError == null : failure.equals(shownScriptError)) return;
        shownScriptError = failure;
        if (failure != null) pill("脚本停止：" + failure, 3200);
    }

    @Override
    public void onTap() {
        if (!uiVisible) setUiVisible(true);
    }

    @Override
    public void onSelection() {
        syncSelection();
    }

    @Override
    public void onStopSelected(int index) {
        pad.setSelectedIndex(index);   // the pad follows, and repaints that colour
        rebuildSwatches();
    }

    @Override
    public void onFraming(boolean byGesture) {
        backdrop.invalidate();
        if (scene.centre) syncCentreValues();
        else if (scene.selected >= 0) syncObjValues();
        else syncBgValues();
        saveSoon();
    }

    @Override
    public void onLimit() {
        if (tvAngle == null) return;
        tvAngle.animate().cancel();
        tvAngle.animate().alpha(0.35f).setDuration(90)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        tvAngle.animate().alpha(1f).setDuration(160).start();
                    }
                }).start();
    }

    @Override
    public void onBatchEdit() {
        // the panel rows follow the glass: one gesture writes its numbers back into them
        if (sBatchSize == null) return;
        syncing = true;
        batchK = scene.batchK;
        batchX = scene.batchDX;
        batchY = scene.batchDY;
        sBatchSize.setValue(batchK * 100f, false);
        fBatchSize.setValue(batchK * 100f, false);
        sBatchX.setValue(batchX, false);
        fBatchX.setValue(batchX, false);
        sBatchY.setValue(batchY, false);
        fBatchY.setValue(batchY, false);
        syncing = false;
    }

    @Override
    public void onBatchEnd() {
        saveSoon();
    }

    /* ------------------------------------------------------------------ */
    /* chrome                                                              */
    /* ------------------------------------------------------------------ */

    private void setUiVisible(boolean visible) {
        if (uiVisible == visible) return;
        uiVisible = visible;
        if (stage != null) stage.setHandles(visible);
        float dockOffset = Theme.dpf(18f);
        float barOffset = Theme.dpf(10f);

        topBar.animate().cancel();
        dock.animate().cancel();
        topScrim.animate().cancel();

        if (visible) {
            topBar.setVisibility(View.VISIBLE);
            dock.setVisibility(View.VISIBLE);
            topScrim.setVisibility(View.VISIBLE);
            topScrim.animate().alpha(1f).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator(1.2f)).start();
            topBar.setTranslationY(-barOffset);
            dock.setTranslationY(dockOffset);
            topBar.animate().alpha(1f).translationY(0f).setDuration(320)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
            dock.animate().alpha(1f).translationY(0f).setDuration(360)
                    .setStartDelay(45)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        } else {
            topScrim.animate().alpha(0f).setDuration(200)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            topScrim.setVisibility(View.INVISIBLE);
                        }
                    }).start();
            topBar.animate().alpha(0f).translationY(-barOffset).setDuration(200)
                    .setInterpolator(new AccelerateInterpolator(1.4f)).start();
            dock.animate().alpha(0f).translationY(dockOffset).setDuration(220)
                    .setInterpolator(new AccelerateInterpolator(1.4f))
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            dock.setVisibility(View.INVISIBLE);
                            topBar.setVisibility(View.INVISIBLE);
                        }
                    }).start();
        }
    }

    private void pill(String text, long autoHideMs) {
        tvHint.setText(text);
        tvHint.animate().cancel();
        tvHint.removeCallbacks(hidePill);
        tvHint.setVisibility(View.VISIBLE);
        tvHint.setAlpha(0f);
        tvHint.animate().alpha(1f).setDuration(240).start();
        if (autoHideMs > 0) tvHint.postDelayed(hidePill, autoHideMs);
    }

    private final Runnable hidePill = new Runnable() {
        @Override
        public void run() {
            tvHint.animate().alpha(0f).setDuration(320)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            tvHint.setVisibility(View.INVISIBLE);
                        }
                    }).start();
        }
    };

    private void hidePillNow() {
        tvHint.removeCallbacks(hidePill);
        tvHint.animate().alpha(0f).setDuration(200)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        tvHint.setVisibility(View.INVISIBLE);
                    }
                }).start();
    }

    private String screenInfo() {
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        double xd = dm.xdpi > 1f ? dm.xdpi : dm.densityDpi;
        double yd = dm.ydpi > 1f ? dm.ydpi : dm.densityDpi;
        double inches = Math.hypot(dm.widthPixels / xd, dm.heightPixels / yd);
        if (inches < 1.5 || inches > 20) {
            inches = Math.hypot(dm.widthPixels, dm.heightPixels) / dm.densityDpi;
        }
        return String.format(Locale.US, "%.2f″  ·  %.0f mm", inches, inches * 25.4);
    }
}
