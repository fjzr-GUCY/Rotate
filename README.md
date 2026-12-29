# Rotate

固定在现实空间里的画面：转动手机，仍会留在原处

Rotate 是一款 Android 动态壁纸应用：陀螺仪 / 重力驱动的多层画面，支持多对象编排、
可视化参数调节，以及用内嵌 Python 脚本与 GLSL 像素效果实现可交互、可无限循环的复杂壁纸
灵感来自 Rotaeno 的「异象演出」

- 包名：`com.still.app`
- 当前版本：1.3.4（versionCode 54）
- 最低系统：Android 5.0（API 21），目标 SDK 34
- 架构：arm64-v8a
- 许可证：MIT（自带素材除外，见文末）

## 功能

- **多层对象编排**：静态图、GIF、视频均可作为图层；缩放、平移、旋转、独立旋转中心、
  屏幕轴偏移、不透明度，逐对象调节。
- **陀螺仪跟随**：每个对象可独立开启陀螺仪跟随，增益（gain）0–1 可调；可与倾斜叠加。
- **重力倾斜**：基于重力投影的倾斜位移，X / Y 灵敏度独立设定。
- **背景**：多点径向渐变调色盘，可在画布上直接拖动色标位置；可选背景图并调节位置、
  缩放、旋转、模糊。
- **脚本引擎**：内嵌 CPython 3.13.15（arm64），每帧执行 `tick(t, dt)` 驱动位移、角度、
  不透明度；支持标准库与 `plugins` 目录扩展模块。
- **像素效果（GLSL warp）**：为静态位图编写 `vec2 warp(vec2 uv)` 取样坐标变换，
  与脚本正交组合；静态结果自动缓存，含时间 / 触摸量时按帧重算。
- **配置导入 / 导出**：场景打包为单个 zip（`scene.json` + 素材条目），可经文件管理器、
  聊天软件直接分享；导入前校验、保留一代备份、可撤销导入。
- **批量与编组**：多选对象后整体平移、缩放、对齐属性；编组命名，一键同组全选。
- **撤销 / 重做**：保留 40 步，覆盖拖动、滑块、批量操作、编组、删除、脚本、底色、
  导入与撤销导入等所有改场景的动作。

## 下载安装

预构建 APK：[`Rotate-1.3.4.apk`](https://github.com/fjzr-GUCY/Rotate/releases/download/v1.3.4/Rotate-1.3.3.apk)（arm64-v8a，约 4.94 MB，Android 5.0+）。历史版本见 [Releases](https://github.com/fjzr-GUCY/Rotate/releases)。

1. 下载 APK 后在手机上允许「安装未知来源应用」并安装；
2. 打开 Rotate 编排画面，点「设为动态壁纸」；
3. 在系统壁纸选择器中确认应用。

> APK 仅包含 arm64-v8a 原生库；非 arm64 设备需从源码按目标 ABI 构建。

## 场景配置格式（.zip）

导出包为单层 zip：一份 `scene.json`，加上清单引用到的图片 / 动图 / 视频，素材条目
文件名形如 `obj-<毫秒>.bin`（字节原样落盘、不压缩，按内容识别类型）。

`scene.json` 顶层：

```json
{
  "v": 3, "sel": 0, "ctr": 0, "lk": 0,
  "sw": 2064, "sh": 3096,
  "bg": { }, "objs": [ ]
}
```

| 键 | 含义 |
|---|---|
| `v` | 配置版本（当前 3；旧版 `m` 与屏幕轴位移在加载时自动换算） |
| `sel` | 选中对象下标，-1 为背景 |
| `ctr` | 居中取景 |
| `lk` | 锁定界面 |
| `sw` / `sh` | 配方绘制时的屏幕像素宽高；换机按高度比缩放对象 `z` |

`bg`：`h` 色相 0–360，`t` 色调 0–1，`s` 饱和 0–1，`g` 色标数组 `[fx, fy, ARGB]`，
`z/x/y/r/b` 背景图缩放 / 平移 / 旋转 / 模糊，`img` 背景图文件名。

`objs[i]`：`f` 引用文件，`z` 缩放，`x/y` 平移（画布归一化），`r` 初始旋转（度），
`cx/cy` 轴心，`ax` 屏幕轴，`gy` 陀螺仪，`ti` 倾斜，`g` 陀螺仪增益，
`tx/ty` 倾斜灵敏度（× 画布短边），`op` 不透明度，`sc/so` 脚本与开关，
`fc/fo` 像素效果与开关。

硬约束：条目 ≤ 40，解压总量 ≤ 512 MB，只接受扁平文件名。

## 脚本接口

```python
def tick(t, dt):
    return dx, dy[, rot[, alpha]]
```

- 必须定义 `tick`，两个位置参数；返回至少两个数的序列，第 3 个 `rot` 为度，
  第 4 个 `alpha` 为 0–1。返回 `None` 或长度不足按错误处理并停用脚本。
- `dx/dy` 单位为画布像素，加在轴心投影后的屏幕坐标上（屏幕轴，不受对象旋转影响）；
  `rot` 叠加在 `rotation + gain·bearing` 之上；`alpha = op × 返回值`，clamp 到 0–1。
- 脚本不能改缩放、轴心与纹理。

每帧只读环境（按名直接读取，写入无效）：

```
t dt              秒 / 帧间隔（≤ 0.05）
w h               画布物理像素
bearing           世界方位角，度
lean_x lean_y     重力投影，-1..1，平放为 0
touch_x touch_y   屏幕像素（非归一化）
touching          本帧是否有按压
pan_x pan_y       当前平移，像素 = x·w, y·h
rot zoom opacity  初始旋转（度）/ 缩放 / 不透明度
```

内置名（无需 import）：`math` 全套（`sin cos tan asin acos atan atan2 sqrt exp log
log2 log10 pow hypot floor ceil fmod pi e tau degrees radians`），以及
`clamp lerp smooth wrap sign noise(x[,y]) rnd(a,b) dist(x1,y1,x2,y2) random()`。

执行语义：模块顶层只跑一次，之后每帧调用 `tick`；语法错误阻止应用并回显；
运行时异常或预算超限立即停用脚本，场景继续绘制。`open()` 被禁用；每帧 60000 条
trace 行事件预算。插件目录：`Android/data/com.still.app/files/python/plugins/`。

## 像素效果（GLSL）

只对静态位图对象生效，与脚本正交：先算脚本几何，再按 warp 取样。

```glsl
vec2 warp(vec2 uv) {
    // uv：图内归一化，左上 (0,0)，右下 (1,1)
    return uv + vec2(sin(uv.y * 30.0 + uTime) * 0.02, 0.0);
}
```

- 平台注入 6 行前缀（precision、varying `vTex`、uniform `uTex2/uTime/uTouch/uRes`）
  与固定 `main`；只写 `warp`，不写 `main` / `#version`（GLSL ES 1.00）。
- `uTime` 秒（与脚本同一时钟），`uTouch` 屏幕像素，`uRes` 源位图宽高像素。
- 源码不含 `uTime` 时结果静态缓存；含 `uTime` 每帧重算；含 `uTouch` 且触摸坐标变化时重算。

## 工程结构

```
app/
  AndroidManifest.xml        清单（版本、权限、壁纸服务、VIEW/SEND 接收）
  src/com/still/app/         Java 应用层（场景模型、渲染、UI、脚本桥、壁纸服务）
  jni/                       C 桥接（bridge.c / pybridge.c）与 CMakeLists.txt
  res/                       图标、启动图、颜色 / 字符串 / 主题、壁纸元数据
  assets/python313.zip       CPython 标准库打包
  py/arm64-v8a/              CPython 解释器与扩展模块（.so）
  py/include/                CPython 3.13 头文件（重建 pybridge 用）
tools/
  build.ps1 / build.sh       手工构建链（Windows PowerShell / bash）
  pack_apk.py                追加 classes.dex 与原生库到 APK
  make_icon.py / make_icon_art.py  图标与启动图生成
  preview.py / preview2.py   场景预览脚本
  ui.py                      UI 层级转储（shots/*.xml）解析辅助
designs/
  amiya-universe/            示例场景：分层对象、脚本、GLSL、配置包与素材
  dup-test/                 同图多对象复用的压测场景生成脚本
release/
  Rotate-1.3.4.apk          由 GitHub Actions 构建并发布的安装包
```

## 从源码构建

不使用 Gradle / AGP / AndroidX，APK 由平台 jar 经手工链直接组装：

`cmake/native → aapt2 compile/link → javac 11 → d8 → 打包 → zipalign → apksigner`。

前置工具链（JDK、Android SDK / build-tools 34.0.0、NDK 27.0.12077973、CMake 3.22.1、
Ninja）放在本地 `toolchain/` 目录，该目录不入库；目录结构见 `tools/build.ps1` 顶部。

签名口令不入库：构建前设置用户环境变量 `STILL_KS_PASS`（本地 keystore 口令），再执行：

```powershell
pwsh -File tools\build.ps1 -Version 1.3.4 -Out build\win-134
```

或 bash：

```bash
STILL_KS_PASS=… bash tools/build.sh
```

### GitHub Actions 自动构建与发布

`.github/workflows/android-apk.yml` 会在 PR、main 更新和手动触发时构建 arm64 APK，并上传 Actions artifact。推送与清单版本一致的 `vX.Y.Z` 标签时，会自动创建 GitHub Release 并附上 APK 与 SHA-256 校验文件。

正式发布必须在仓库 **Settings → Secrets and variables → Actions** 中配置：

- `ANDROID_KEYSTORE_BASE64`：当前正式版签名 keystore 文件的 Base64 内容；
- `STILL_KS_PASS`：该 keystore 的口令（构建脚本同时用于 alias `still` 的 key password）。

Windows PowerShell 可用以下命令生成 Base64 内容，再将输出保存为仓库 Secret（不要提交 keystore 或口令）：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("toolchain\still.keystore"))
```

**必须使用与已发布 APK 相同的签名私钥**，否则新包无法覆盖安装旧版。没有配置正式签名 Secret 时，PR / 手动 CI 只会使用临时密钥生成测试 artifact；该 APK 不适合作为正式升级包。带 `v*` 的 Release 构建会在缺少正式密钥时直接失败，不会发布不兼容安装包。

## 素材与版权

- 应用自有代码采用 MIT 许可证。
- `designs/amiya-universe/` 中的角色与背景为同设定复刻的生成演示素材，
  不使用任何官方立绘原图；相关人物形象版权归原权利方所有，本仓库仅作技术演示。
- 内嵌 CPython 3.13.15 及其头文件遵循 Python Software Foundation License（PSF-2.0）。

## 致谢

- 场景与玩法灵感来自 Rotaeno 的异象演出。
