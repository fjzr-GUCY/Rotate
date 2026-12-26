package com.still.app;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The reference page behind the editors: file format, script contract, shader
 * contract, evaluation order, failure modes.
 *
 * <p>Kept out of {@link MainActivity} because it is prose, not layout: the dialog builder
 * sits here next to the text it renders, so the two are edited together and cannot drift
 * apart. Lines starting with "## " are headings, "`` " are code and everything else is a
 * paragraph — enough structure without a second markup language.
 */
final class ScriptHelp {

    private ScriptHelp() {
    }

    private static final String[] PAGE = {
            "## 配置文件（.zip）",
            "p 导出把当前场景压成单层 zip：一份 scene.json，加上清单引用到的图片 / 动图 / 视频，"
                    + "文件名形如 obj-<毫秒>.bin，字节原样落盘、不压缩（Deflate 0 级）。扩展名不参与判断，"
                    + "加载时按内容识别；未被清单引用的历史文件不进包。入口：ROTATE 展开 → 导出配置 / 导入配置。",
            "p 导入先解到 files/scene-import 暂存并校验，只有 scene.json 可解析且含 objs 或 bg 才替换 "
                    + "files/scene；校验失败时当前场景不动。替换前把整个目录改名到 files/scene-undo 做一代备份"
                    + "（同盘 rename，不复制字节），因此「撤销导入」可整份换回，且只用一次；"
                    + "硬约束：只接受扁平名（目录层级被丢弃），只收 scene.json 与 obj-*，条目 ≤ 40，"
                    + "解压总量 ≤ 512 MB。",
            "p 对象只按 f 引用文件。导入时逐个核对引用的 obj-* 是否在包内，缺图的计数在完成提示里报出"
                    + "（「配置已导入 · N 个对象 · M 张缺图已跳过」），不再无声丢弃。"
                    + "scene.json.prev 保存上一代清单，scene.json 缺失或不可解析时回读；"
                    + "gc 保留两代清单引用到的文件，其余 obj-* 需 30 秒未修改才删除。",
            "p 包可以由外部直接送进来：在文件管理器点开 zip、或在聊天软件里「用其他应用打开」选 Rotate，"
                    + "走 VIEW / SEND + application/zip，跳过二次选择器直接走同一条导入管线（同样备份、同样可撤销）。",
            "p 同一张图被多个对象引用时只解码一次、只上传一张纹理，各对象各自持有引用计数；"
                    + "十二张同图的星芒与一张同图的成本相同。",

            "## scene.json",
            "`` {\"v\":3,\"sel\":0,\"ctr\":0,\"lk\":0,\n"
                    + " \"bg\":{...},\"objs\":[{...}]}",
            "p 顶层：v 版本（当前 3；v1 的 m 与屏幕轴位移在加载时按逆旋转换算）、"
                    + "sel 选中对象下标（-1 为背景）、ctr 居中取景、lk 锁定界面。",
            "p bg：h 色相 0–360，t 色调 0–1，s 饱和 0–1，g 色标数组 [fx,fy,ARGB]（fx/fy 为画面归一化位置），"
                    + "z/x/y/r 背景图缩放、平移、旋转，b 背景图模糊 0–1，img 背景图文件名。",
            "p objs[i]：f 引用，z 缩放，x y 平移（归一化，相对画布宽高），r 初始旋转（度），"
                    + "cx cy 轴心（归一化，相对对象），ax 屏幕轴，gy 陀螺仪，ti 倾斜，g 陀螺仪增益，"
                    + "tx ty 倾斜灵敏度（× 画布短边），op 不透明度，sc/so 脚本与开关，fc/fo 像素效果与开关。",
            "p 顶层 sw / sh：这份配方绘制时的屏幕像素宽高，保存时按当前屏幕自动写入，也可以手写。"
                    + "z 是原生位图像素倍数，与屏幕无关，因此换机必然错位：导入时若 sw/sh 与本机高度不同，"
                    + "把所有对象的 z 乘以高度比 sh本机/sh包内（限幅 0.2–5，差异小于 2% 不动），"
                    + "完成提示追加「按 2064×3096 适配 ×0.78」。平移与轴心是画布比例，跨屏自动铺开，不换算；"
                    + "背景 z 是 cover 的倍数，本身相对屏幕，保持原值，所以不留边。",
            "p 没有 sw/sh 的旧包不缩放，只在导入时补写本机尺寸，观感与本机自建场景一致；"
                    + "包内数值不被改写，同一份包在任何设备上重复导入结果相同（幂等）。",

            "## 脚本接口",
            "`` def tick(t, dt):\n    return dx, dy[, rot[, alpha]]",
            "p 必须定义 tick，两个位置参数；返回值是至少两个数的序列，第 3 个 rot 为度，第 4 个 alpha 为 0–1。"
                    + "返回 None 或长度不足按错误处理并停用脚本。",
            "p dx dy 单位为画布像素，加在轴心投影后的屏幕坐标上——屏幕轴，不受对象旋转影响；"
                    + "rot 叠加在 rotation + gain×bearing 之上；alpha = op × 返回值，最终 clamp 到 0–1。"
                    + "脚本改不了缩放、轴心与纹理。",
            "p t 为自场景起算的单调秒数（float，按 epoch 归一化以避开精度塌陷），dt 为帧间隔，"
                    + "钳制在 0–0.05 s。同一帧内渲染器多次取帧（underlay / 多遍绘制，间隔 < 3 ms）"
                    + "复用上帧结果，不重复推进时钟。",
            "p 返回的 NaN / Inf 回退为 0（alpha 回退 1），位移最终钳制 ±200000 px，"
                    + "避免把画面推到任何手势都够不到的位置。",

            "## 每帧只读环境",
            "`` t dt              秒 / 帧间隔（≤ 0.05）\n"
                    + "w h               画布物理像素\n"
                    + "bearing           世界方位角，度\n"
                    + "lean_x lean_y     重力投影，-1..1，平放为 0\n"
                    + "touch_x touch_y   屏幕像素（非归一化）\n"
                    + "touching          本帧是否有按压\n"
                    + "pan_x pan_y       当前平移，像素 = x·w, y·h\n"
                    + "rot zoom opacity  初始旋转（度）/ 缩放 / 不透明度",
            "p 每帧写入模块 globals，按名直接读取；写它们无效（下一帧被覆盖）。"
                    + "自定义全局变量跨帧保留，可做积分与惯性。",

            "## 执行与失败语义",
            "p 应用时编译并执行一次模块顶层，模块级语句只跑一次；之后每帧仅调用 tick。"
                    + "语法错误直接阻止应用并原样回显。运行时异常或预算超限立刻停用脚本，"
                    + "「脚本」行显示「已停止 · 原因」，场景继续绘制。",
            "p 引擎为 CPython 3.13.15（arm64），sys.path 含 files/python/{stdlib,libs,plugins}，"
                    + "可 import 标准库与放进 plugins 的模块；open() 被禁用。"
                    + "每帧 60000 条 trace 行事件预算，超出抛 RuntimeError（脚本运行太久，可能有死循环）。",
            "p 没有 CPython 构建的 ABI 自动降级到内置解释器：同名内置函数可用，不能 import，脚本写法不变。",

            "## 内置名",
            "`` math   sin cos tan asin acos atan atan2 sqrt exp log\n"
                    + "       log2 log10 pow hypot floor ceil fmod\n"
                    + "       pi e tau degrees radians\n"
                    + "自备   clamp lerp smooth wrap sign noise(x[,y])\n"
                    + "       rnd(a,b) dist(x1,y1,x2,y2) random()",
            "p 全部无需 import。插件目录：Android/data/com.still.app/files/python/plugins/。",

            "## 参考脚本",
            "`` # 按压吸附，松手缓回\n"
                    + "px = py = 0.0\n\n"
                    + "def tick(t, dt):\n"
                    + "    global px, py\n"
                    + "    tx = touch_x - w / 2 if touching else 0.0\n"
                    + "    ty = touch_y - h / 2 if touching else 0.0\n"
                    + "    k = clamp(dt * (8.0 if touching else 3.0), 0, 1)\n"
                    + "    px += (tx - px) * k\n"
                    + "    py += (ty - py) * k\n"
                    + "    return px, py",
            "`` # 噪声漂移 + 呼吸\n"
                    + "def tick(t, dt):\n"
                    + "    x = noise(t * 0.25) * w * 0.03\n"
                    + "    y = noise(t * 0.25 + 91.7) * h * 0.03\n"
                    + "    return x, y, sin(t * 0.8) * 3.0, 0.85 + 0.15 * sin(t * 1.6)",
            "p 试跑以 t=0、dt=0.016、bearing=0、lean=0、touch=(w/2,h/2)、touching=false 调一次 tick，"
                    + "回报四个返回值。",

            "## 像素效果（GLSL）",
            "p 只对静态位图对象生效，视频对象入口直接拒绝。与脚本正交：脚本决定几何与不透明度，"
                    + "像素效果决定每个输出像素的取样坐标；同时开启时先算脚本，再取样。",
            "`` vec2 warp(vec2 uv) {\n"
                    + "    // uv：图内归一化，左上 (0,0)，右下 (1,1)\n"
                    + "    return uv + vec2(sin(uv.y * 30.0 + uTime) * 0.02, 0.0);\n}",
            "p 平台注入 6 行前缀（precision mediump float、varying vTex、uniform uTex2 / uTime / uTouch / uRes）"
                    + "与固定 main：main 取 warp(vTex) 作取样点，越出 0–1 直接输出透明。"
                    + "只写 warp，不写 main / #version（GLSL ES 1.00）。",
            "p uTime 秒，与脚本同一时钟；uTouch 为屏幕像素（不是 0–1）；uRes 为源位图宽高像素；"
                    + "uTex2 为源纹理，texture2D(uTex2, uv) 可显式重采样，最终仍按 warp 返回值取一次。",
            "p 缓存：源码不含 uTime 时结果静态缓存，仅在源码变化后重算；含 uTime 每帧重算；"
                    + "含 uTouch 且触摸坐标变化时重算。预览走 pbuffer 渲染并回读（直通 alpha），"
                    + "壁纸端把同一段源码直接编进 GL 着色器，两条路径共用同一份 HEAD/TAIL。",
            "p 编译错误回报「第 N 行：原因」，行号已减去注入前缀。每帧片元数等于位图面积，"
                    + "壁纸端与桌面合成共用 GPU，warp 内避免多层循环与大范围 pow / normalize。",

            "## 求值与合成",
            "p 每帧顺序：evalScripts 写入 sx/sy/srot/sop → 准备像素效果 → 绘制。壁纸端 GL 管线与预览同一组公式：",
            "`` 位置  = (cx·w, cy·h) + 倾斜位移 + (sx, sy)\n"
                    + "角度  = rotation + (gyro ? gain·bearing : 0) + srot\n"
                    + "alpha = clamp(op · sop, 0, 1)",
            "p 脚本不能改 zoom、轴心与纹理；要缩放用参数，要变形用像素效果。",

            "## 壁纸运行环境",
            "p 壁纸是独立 Surface：RotateWallpaperService 自建 EGL 上下文按 scene.json 渲染，"
                    + "清单变更用 SharedPreferences 的 wp_rev 递增通知重载，应用退出后仍继续运行。",
            "p 触摸：桌面以 DUPLICATE_TOUCH_TO_WALLPAPER 复制事件到壁纸窗口，坐标即屏幕像素；"
                    + "DOWN / MOVE / POINTER_DOWN 置 touching=true，UP / CANCEL / POINTER_UP 置 false "
                    + "并保留最后坐标供缓回使用。桌面长按超过 0.5 s 由桌面自己消费（进入编辑模式），"
                    + "壁纸收不到后续事件。",
            "p 画布：壁纸表面可能大于屏幕，脚本 w / h 取 display 尺寸（getRealSize），与预览保持一致。",
            "p pm install -r 后系统会重绑引擎，重绑后的构图可能与刚应用的预览不同，"
                    + "需再走一次「设为动态壁纸 → 应用」。",

            "## 构图配方",
            "p 视差呼吸：背景层反向吃掉大部分 bearing，只留脚本的正弦；gain 仍为 1.0，脚本的 rot 叠在 "
                    + "gain×bearing 之上，二者不冲突。位移单位是画布像素，12 秒一周取 2π 的整数比。",
            "`` def tick(t, dt):\n"
                    + "    a = 6.283185307 * t / 12.0\n"
                    + "    return 0.0, 9.0 * sin(a), -0.85 * bearing, 1.0",
            "p 触点涟漪：touching 是状态不是边沿，用模块级变量做上升沿；衰减按 dt 积分，帧率无关；"
                    + "alpha 乘在 op 上，1 → 0 即淡出，不改变任何几何。",
            "`` _armed = False\n"
                    + "_charge = 0.0\n\n"
                    + "def tick(t, dt):\n"
                    + "    global _armed, _charge\n"
                    + "    if touching and not _armed:\n"
                    + "        _charge = 1.0\n"
                    + "    _armed = touching\n"
                    + "    _charge = max(0.0, _charge - dt / 0.7)\n"
                    + "    return 0.0, 0.0, 0.0, 0.25 + 0.75 * _charge",
            "p 经得起循环：相位只用 t 对周期取模，不要累加 dt（累加会随运行时长漂移）；"
                    + "来回运动用三角波或 sin，接缝处导数连续才看不出断点。",
            "`` T = 12.0\n\n"
                    + "def tick(t, dt):\n"
                    + "    x = 0.5 - abs(2.0 * ((t / T) % 1.0) - 1.0)\n"
                    + "    return 40.0 * (x - 0.5), 0.0, 0.0, 1.0",
            "p 不露角：整幅背景每转 a 度，短边需覆盖屏幕对角线，缩放下限 z ≥ hypot(w, h) / min(图宽, 图高)，"
                    + "这正是取景「铺满」的值；要更省就用脚本反向补偿，只让小物件跟随 bearing。",

            "## 批量与编组",
            "p 长按任一对象缩略图进入批量：点缩略图增减，点背景缩略图或「完成」退出；"
                    + "已选对象带右上角勾，正在编辑细节的那个仍带白框。锁定界面时批量按钮全部置灰。",
            "p 批量页里陀螺仪 / 倾斜是绝对量：点一下把整批设成同一个状态。关掉陀螺仪时，"
                    + "每个对象当时的 bearing×gain 折进自己的 rotation，画面不跳；打开时反向减回去，"
                    + "因此反复开关不会累积偏移。增益与不透明也是绝对值，滑块上显示的是最后点到的那个对象的值，"
                    + "一拖即整批对齐到同一个数。",
            "p 大小与偏移是三个可复现的数：大小是倍数（%），偏移X / 偏移Y 是屏幕像素，"
                    + "都以「进入这批时的位置」为原点重算，而不是在现值上再乘一次 —— 所以大小拖回 100、"
                    + "偏移拖回 0，整批精确回到原样，反复微调不会累积漂移。缩放以屏幕中心为不动点，"
                    + "成员连同各自的偏移一起等比放大，所以画面像整体拉近而不是各自膨胀。",
            "p 画布上同样能改：单指拖动整批平移，双指捏合整批缩放，点某个成员则把它移出 / 移入批量；"
                    + "手势结束后面板里的三个数会同步成手势的结果，二者共用同一组基准，不会互相打脸。",
            "p 层级把整批当一个块：置顶 / 置底整体搬到最上或最下，块内部前后顺序保持原样；"
                    + "上移 / 下移只跨过相邻的非成员，成员之间不会互相顶开。删除则连纹理与脚本一起释放。",
            "p 编组只是对象上的一个名字（scene.json 里的 grp），不是容器：删对象、改层级、"
                    + "重新导入都不会留下悬空引用。对象页「组」一行命名或解组；编组后点「同组全选」"
                    + "一次选中该组全部对象，再落批量操作——这就是「组变换」的做法，"
                    + "因为偏移是屏幕像素、大小是倍数，对每个成员分别执行即可，不需要引入父节点。",
            "p 撤销 / 重做保留 40 步，覆盖所有会改场景的动作：拖画面、拖滑块、批量操作、编组、"
                    + "删对象、写脚本、改底色、导入与撤销导入。一步不是一个像素而是一次动作 ——"
                    + "拖滑块两秒算一步，靠保存的 0.7 秒去抖合并；轨迹只存数字不复制像素，"
                    + "所以四十步的内存约等于一步。按钮上的数字是剩余步数，到头即置灰。",

            "## 故障对照",
            "p 脚本 已停止 · 脚本需要 def tick(t, dt) → 没定义 tick，或签名不是两个位置参数。\n"
                    + "脚本 已停止 · 脚本运行太久，可能有死循环 → 每帧 60000 条行事件预算被打满。\n"
                    + "第 N 行：原因 → GLSL 编译失败，行号已减去注入的 6 行前缀。\n"
                    + "这不是 Rotate 的配置文件 → 清单里既没有 objs 也没有 bg。\n"
                    + "导入后少了图 → 清单引用的 obj-* 不在包里，该对象被跳过；缺图个数写进完成提示。\n"
                    + "撤销导入不可点 → 没有备份（首次导入，或已经把上一代恢复过）。",

    };

    static void show(final Activity a) {
        DisplayMetrics dm = new DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Theme.dp(18), Theme.dp(16), Theme.dp(18), Theme.dp(14));

        TextView title = new TextView(a);
        title.setText("导入说明");
        title.setTextSize(13.4f);
        title.setTypeface(Theme.med());
        title.setTextColor(Theme.TEXT);
        title.setIncludeFontPadding(false);
        box.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        for (String line : PAGE) {
            if (line.startsWith("## ")) {
                TextView h = new TextView(a);
                h.setText(line.substring(3));
                h.setTextSize(12.2f);
                h.setTypeface(Theme.med());
                h.setTextColor(Theme.TEXT);
                h.setIncludeFontPadding(false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Theme.dp(14);
                box.addView(h, lp);
            } else if (line.startsWith("`` ")) {
                TextView code = new TextView(a);
                code.setText(line.substring(3));
                code.setTextSize(10.8f);
                code.setTypeface(Theme.mono());
                code.setTextColor(Theme.TEXT);
                code.setIncludeFontPadding(false);
                code.setLineSpacing(Theme.dpf(3.4f), 1f);
                code.setPadding(Theme.dp(10), Theme.dp(9), Theme.dp(10), Theme.dp(9));
                GradientDrawable plate = new GradientDrawable();
                plate.setColor(0xF2101014);
                plate.setCornerRadius(Theme.dpf(10f));
                plate.setStroke(Math.max(1, Theme.dp(0.8f)), Theme.HAIR);
                code.setBackground(plate);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Theme.dp(7);
                box.addView(code, lp);
            } else {
                TextView p = new TextView(a);
                p.setText(line.substring(2));
                p.setTextSize(11.4f);
                p.setTypeface(Theme.reg());
                p.setTextColor(Theme.TEXT_DIM);
                p.setIncludeFontPadding(false);
                p.setLineSpacing(Theme.dpf(4.2f), 1f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = Theme.dp(7);
                box.addView(p, lp);
            }
        }

        MotionButton done = new MotionButton(a, "知道了", MotionButton.PRIMARY);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(36));
        dlp.topMargin = Theme.dp(16);
        box.addView(done, dlp);

        ScrollView page = new ScrollView(a);
        page.setVerticalScrollBarEnabled(false);
        page.setFillViewport(true);
        page.addView(box, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // The page is longer than any screen, so the dialog must be told how tall the
        // viewport is: wrapping to content would make the window taller than the screen
        // and cut the top of the text off above the status bar.
        int viewport = Math.round(dm.heightPixels * 0.76f);
        android.widget.FrameLayout holder = new android.widget.FrameLayout(a);
        holder.addView(page, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, viewport));

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(a);
        builder.setView(holder);
        final android.app.AlertDialog dialog = builder.create();
        dialog.show();

        android.view.Window win = dialog.getWindow();
        if (win != null) {
            GradientDrawable plate = new GradientDrawable();
            plate.setColor(0xF2141418);
            plate.setCornerRadius(Theme.dpf(20f));
            plate.setStroke(Math.max(1, Theme.dp(0.8f)), 0x26FFFFFF);
            win.setBackgroundDrawable(plate);
            win.setLayout(Math.min(dm.widthPixels - Theme.dp(36), Theme.dp(620)),
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        // A focusable button at the end of the page makes the dialog open at the bottom;
        // the reader wants the first line. Blocking focus inside the scroll view stops
        // the automatic scroll-to-focus, and the two passes below cover the case where
        // the content is taller than the window and measurement is not finished yet.
        page.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        page.post(new Runnable() {
            @Override
            public void run() {
                page.scrollTo(0, 0);
            }
        });
        page.postDelayed(new Runnable() {
            @Override
            public void run() {
                page.scrollTo(0, 0);
            }
        }, 120);

        done.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
    }
}
