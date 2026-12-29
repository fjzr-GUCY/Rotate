package com.still.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;

/**
 * The whole scene, drawn on the wallpaper's surface through GL.
 *
 * <p>A launcher wallpaper has no view tree, and a movie will not share a canvas with
 * anything, so every layer goes through the same path: the board as a texture, each
 * object as a texture (an external one for a clip), a textured quad each, placed by the
 * same pivot arithmetic the app uses. One renderer means one z-order, which is what a
 * stack of objects needs.
 *
 * <p>Frames are pushed by the engine, which only asks for a new one while something is
 * actually moving: the bearing, a GIF timeline, or a clip.
 */
final class SceneRenderer {

    private static final String VERT = ""
            + "attribute vec4 aPos;\n"
            + "attribute vec2 aTex;\n"
            + "uniform vec2 uScale;\n"
            + "uniform vec2 uOffset;\n"
            + "varying vec2 vTex;\n"
            + "void main() {\n"
            + "  vTex = aTex;\n"
            + "  gl_Position = vec4(aPos.xy * uScale + uOffset, 0.0, 1.0);\n"
            + "}\n";

    private static final String FRAG_TEX = ""
            + "precision mediump float;\n"
            + "varying vec2 vTex;\n"
            + "uniform sampler2D uTex2;\n"
            + "uniform float uAlpha;\n"
            + "void main() {\n"
            + "  gl_FragColor = texture2D(uTex2, vTex) * uAlpha;\n"
            + "}\n";

    private static final String FRAG_OES = ""
            + "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float;\n"
            + "varying vec2 vTex;\n"
            + "uniform samplerExternalOES uTex2;\n"
            + "uniform float uAlpha;\n"
            + "void main() {\n"
            + "  gl_FragColor = texture2D(uTex2, vTex) * uAlpha;\n"
            + "}\n";

    /** The wallpaper's warp fragment: the same user warp() as the preview, plus alpha. */
    private static String fxFragment(String user) {
        return "precision mediump float;\n"
                + "varying vec2 vTex;\n"
                + "uniform sampler2D uTex2;\n"
                + "uniform float uAlpha;\n"
                + "uniform float uTime;\n"
                + "uniform vec2 uTouch;\n"
                + "uniform vec2 uRes;\n"
                + (user == null ? "" : user) + "\n"
                + "void main() {\n"
                + "  vec2 uv = warp(vTex);\n"
                + "  if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {\n"
                + "    gl_FragColor = vec4(0.0);\n"
                + "  } else {\n"
                + "    gl_FragColor = texture2D(uTex2, uv) * uAlpha;\n"
                + "  }\n"
                + "}\n";
    }

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

    private int progTex, progOes;
    private int texPos, texTex, texScale, texOffset, texSampler, texAlpha;
    private int oesPos, oesTex, oesScale, oesOffset, oesSampler, oesAlpha;

    private int bgTex;              // board sheet, 0 when there is none
    private Bitmap bgBitmap;
    private Scene scene;

    private final ArrayList<Layer> layers = new ArrayList<>();
    private final float[] texMatrix = new float[16];
    private final float[] mat = new float[16];
    private final FloatBuffer posBuf = floatBuffer(12);
    private final FloatBuffer texBuf = floatBuffer(12);

    private boolean gifDirty;

    /**
     * One texture per distinct bitmap, shared by every layer that paints it.
     *
     * <p>A composition made of copies of one sprite used to upload the same pixels
     * once per copy — the GPU side of a twelve-ray burst was twelve megabyte
     * textures. The map is keyed by the bitmap instance, which is safe precisely
     * because {@link SceneStore} hands the same instance to every object that names
     * the same file, and a clip or an animated drawable has a buffer of its own.
     */
    private final java.util.HashMap<Bitmap, Tex> texes = new java.util.HashMap<>();

    private static final class Tex {
        int id;
        int refs;
        boolean fresh;              // pixels not on the GPU yet
    }

    /** One object's GPU side: a texture, plus a player for clips. */
    private final class Layer {
        int texId;
        Bitmap bitmap;             // uploaded frame (still, or the drawable's buffer)
        Bitmap frameBuf;           // for animated drawables
        Tex tex;                   // shared texture this layer holds a reference to
        Bitmap texKey;             // bitmap that reference belongs to
        Canvas frameCanvas;
        boolean oes;
        boolean dirty;
        Drawable animated;

        SurfaceTexture st;
        Surface surface;
        MediaPlayer player;
        int videoW = 1, videoH = 1;
        int containerRot;
        boolean frameAvailable;
        boolean frameSeen;
        boolean prepared;

        int fxProg;                 // compiled user warp shader, 0 = none or failed
        String fxCode;              // source this program was built from
        int fxPos, fxTex, fxScale, fxOffset, fxSampler, fxAlpha;
        int fxTime, fxTouch, fxRes;
    }

    private static FloatBuffer floatBuffer(int floats) {
        ByteBuffer bb = ByteBuffer.allocateDirect(floats * 4);
        bb.order(ByteOrder.nativeOrder());
        return bb.asFloatBuffer();
    }

    /* ------------------------------------------------------------------ */
    /* lifecycle                                                           */
    /* ------------------------------------------------------------------ */

    boolean start(Surface window) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY) return false;
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return failStart();

        int[] attribs = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) || count[0] == 0) {
            return failStart();
        }
        int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
        if (context == EGL14.EGL_NO_CONTEXT) return failStart();
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], window,
                new int[]{EGL14.EGL_NONE}, 0);
        if (eglSurface == EGL14.EGL_NO_SURFACE) return failStart();
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) return failStart();

        progTex = link(VERT, FRAG_TEX);
        progOes = link(VERT, FRAG_OES);
        if (progTex == 0 || progOes == 0) return failStart();
        texPos = GLES20.glGetAttribLocation(progTex, "aPos");
        texTex = GLES20.glGetAttribLocation(progTex, "aTex");
        texScale = GLES20.glGetUniformLocation(progTex, "uScale");
        texOffset = GLES20.glGetUniformLocation(progTex, "uOffset");
        texSampler = GLES20.glGetUniformLocation(progTex, "uTex2");
        texAlpha = GLES20.glGetUniformLocation(progTex, "uAlpha");
        oesPos = GLES20.glGetAttribLocation(progOes, "aPos");
        oesTex = GLES20.glGetAttribLocation(progOes, "aTex");
        oesScale = GLES20.glGetUniformLocation(progOes, "uScale");
        oesOffset = GLES20.glGetUniformLocation(progOes, "uOffset");
        oesSampler = GLES20.glGetUniformLocation(progOes, "uTex2");
        oesAlpha = GLES20.glGetUniformLocation(progOes, "uAlpha");
        Matrix.setIdentityM(texMatrix, 0);
        return true;
    }

    /** Tear down a partially-created EGL stack when startup fails. */
    private boolean failStart() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (context != EGL14.EGL_NO_CONTEXT && eglSurface != EGL14.EGL_NO_SURFACE
                    && EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
                if (progTex != 0) GLES20.glDeleteProgram(progTex);
                if (progOes != 0) GLES20.glDeleteProgram(progOes);
            }
            progTex = progOes = 0;
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, eglSurface);
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context);
            }
            EGL14.eglTerminate(display);
        }
        display = EGL14.EGL_NO_DISPLAY;
        context = EGL14.EGL_NO_CONTEXT;
        eglSurface = EGL14.EGL_NO_SURFACE;
        return false;
    }

    /**
     * Swaps in a new scene. Textures are rebuilt only when the composition actually
     * changed: a colour drag keeps the same pictures, and re-uploading them every time
     * the wallpaper's preferences move would be wasteful.
     */
    void setScene(Scene s) {
        if (s == scene) return;
        if (display != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context);
        }
        releaseLayers();
        scene = s;
        if (s == null) return;
        for (SceneObject o : s.objects) {
            Layer l = new Layer();
            if (o.isVideo()) {
                l.oes = true;
                l.videoW = Math.max(1, o.content.srcW);
                l.videoH = Math.max(1, o.content.srcH);
                l.containerRot = o.content.rotation;
                if (!startPlayer(l, o.content.video)) {
                    android.util.Log.w("rotate", "wallpaper clip failed to start");
                }
            } else if (o.content.bitmap != null) {
                l.bitmap = soft(o.content.bitmap);
                l.dirty = true;
            } else if (o.content.drawable != null) {
                bufferDrawable(l, o);
            }
            layers.add(l);
        }
    }

    boolean hasTimeline() {
        for (Layer l : layers) {
            if (l.oes) return true;
            if (l.frameBuf != null) return true;
        }
        return false;
    }

    /* ------------------------------------------------------------------ */
    /* frames                                                              */
    /* ------------------------------------------------------------------ */

    /**
     * Hardware bitmaps cannot be read back: not by a software Canvas, not by
     * {@code glTexImage2D}. Anything that reaches this renderer becomes a plain one.
     */
    private static Bitmap soft(Bitmap bmp) {
        if (bmp == null || bmp.getConfig() != Bitmap.Config.HARDWARE) return bmp;
        try {
            return bmp.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Throwable t) {
            return bmp;
        }
    }

    /** Redraws an animated drawable into its buffer, so a GIF keeps playing. */
    private void bufferDrawable(Layer l, SceneObject o) {
        Drawable d = o.content.drawable;
        if (d == null) return;
        final int w = Math.max(1, o.width());
        final int h = Math.max(1, o.height());
        float k = Math.min(1f, 1024f / Math.max(w, h));
        final int bw = Math.max(1, Math.round(w * k));
        final int bh = Math.max(1, Math.round(h * k));

        if (l.frameBuf == null || l.frameBuf.getWidth() != bw || l.frameBuf.getHeight() != bh) {
            l.frameBuf = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            l.frameCanvas = new Canvas(l.frameBuf);
            d.setCallback(new Drawable.Callback() {
                @Override
                public void invalidateDrawable(Drawable who) {
                    gifDirty = true;
                }

                @Override
                public void scheduleDrawable(Drawable who, Runnable what, long when) {
                    android.os.Handler h = new android.os.Handler(
                            android.os.Looper.getMainLooper());
                    h.postAtTime(what, who, Math.max(when, android.os.SystemClock.uptimeMillis()));
                }

                @Override
                public void unscheduleDrawable(Drawable who, Runnable what) {
                    android.os.Handler h = new android.os.Handler(
                            android.os.Looper.getMainLooper());
                    h.removeCallbacks(what, who);
                }
            });
            d.setVisible(true, false);
            if (d instanceof Animatable) ((Animatable) d).start();
        }
        l.animated = d;
        if (d instanceof BitmapDrawable) {
            Bitmap held = ((BitmapDrawable) d).getBitmap();
            if (held != null && held.getConfig() == Bitmap.Config.HARDWARE) {
                // swap the pixel source so the software buffer can accept it
                ((BitmapDrawable) d).setBitmap(soft(held));
            }
        }
        d.setBounds(0, 0, bw, bh);
        l.frameCanvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
        d.draw(l.frameCanvas);
        l.bitmap = l.frameBuf;
        l.dirty = true;
    }

    private boolean startPlayer(Layer l, File file) {
        try {
            int[] tex = new int[1];
            GLES20.glGenTextures(1, tex, 0);
            l.texId = tex[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, l.texId);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

            l.st = new SurfaceTexture(l.texId);
            l.st.setOnFrameAvailableListener(new SurfaceTexture.OnFrameAvailableListener() {
                @Override
                public void onFrameAvailable(SurfaceTexture st) {
                    l.frameAvailable = true;
                }
            });
            l.surface = new Surface(l.st);
            l.player = new MediaPlayer();
            l.player.setDataSource(file.getPath());
            l.player.setSurface(l.surface);
            l.player.setLooping(true);
            l.player.setVolume(0f, 0f);
            l.player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    l.prepared = true;
                    mp.start();
                }
            });
            l.player.prepareAsync();
            return true;
        } catch (Exception e) {
            android.util.Log.w("rotate", "wallpaper clip failed: " + e);
            releaseVideo(l);
            return false;
        }
    }

    /** Releases the video decoder and its GL external texture on the GL owner thread. */
    private void releaseVideo(Layer l) {
        if (l.player != null) {
            try { l.player.setOnPreparedListener(null); } catch (Exception ignored) { }
            try { l.player.setOnErrorListener(null); } catch (Exception ignored) { }
            try { l.player.stop(); } catch (Exception ignored) { }
            try { l.player.release(); } catch (Exception ignored) { }
            l.player = null;
        }
        if (l.surface != null) {
            try { l.surface.release(); } catch (Exception ignored) { }
            l.surface = null;
        }
        if (l.st != null) {
            try { l.st.setOnFrameAvailableListener(null); } catch (Exception ignored) { }
            try { l.st.release(); } catch (Exception ignored) { }
            l.st = null;
        }
        if (l.oes && l.texId != 0) {
            GLES20.glDeleteTextures(1, new int[]{l.texId}, 0);
            l.texId = 0;
        }
        l.prepared = false;
        l.frameAvailable = false;
        l.frameSeen = false;
    }

    void setPlaying(boolean play) {
        for (Layer l : layers) {
            if (l.player != null && l.prepared) {
                try {
                    if (play && !l.player.isPlaying()) l.player.start();
                    else if (!play && l.player.isPlaying()) l.player.pause();
                } catch (Exception ignored) {
                    // transient
                }
            }
            if (l.animated instanceof Animatable) {
                Animatable a = (Animatable) l.animated;
                if (play && !a.isRunning()) a.start();
                else if (!play && a.isRunning()) a.stop();
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* draw                                                                */
    /* ------------------------------------------------------------------ */

    /** Lean of the glass, -1..1, as the tilt objects see it. */
    private float leanX, leanY;

    void drawFrame(int w, int h, float bearing, float leanX, float leanY) {
        this.leanX = leanX;
        this.leanY = leanY;
        if (eglSurface == EGL14.EGL_NO_SURFACE || scene == null) return;
        EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context);
        GLES20.glViewport(0, 0, w, h);

        int board = scene.bg.color();
        GLES20.glClearColor(((board >> 16) & 0xFF) / 255f,
                ((board >> 8) & 0xFF) / 255f, (board & 0xFF) / 255f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

        drawBoard(w, h);

        // effects first, exactly as on the stage: every read below is this frame's answer
        scene.evalScripts(w, h, bearing, leanX, leanY);

        for (int i = 0; i < scene.objects.size() && i < layers.size(); i++) {
            drawObject(scene.objects.get(i), layers.get(i), w, h, bearing);
        }
        gifDirty = false;

        EGL14.eglSwapBuffers(display, eglSurface);
    }

    private void drawBoard(int w, int h) {
        Background b = scene.bg;
        // The board arrives already blended and screen-shaped, so it is one flat quad:
        // no turn, no offset — the palette and the sheet are both inside the bitmap.
        Bitmap bmp = b.board(w, h);
        if (bmp == null || bmp.isRecycled()) return;
        if (bmp != bgBitmap) {
            bgBitmap = bmp;
            if (bgTex == 0) {
                int[] t = new int[1];
                GLES20.glGenTextures(1, t, 0);
                bgTex = t[0];
            }
            upload(bgTex, bmp);
        }
        float s = w / (float) Math.max(1, bmp.getWidth());
        quad(bgTex, bmp, s, 0f, 0f, 0f, 0f, 0f, w, h);
    }

    /**
     * Same rule as the app: the bearing if the object follows it, plus whatever the
     * effect script added this frame.
     */
    private static float turnOf(SceneObject o, float bearing) {
        return (o.gyro ? o.rotation + o.gain * bearing : o.rotation) + o.srot;
    }

    private float leanXOf(SceneObject o, int w, int h) {
        float base = o.tilts ? leanX * o.tiltX * Math.min(w, h) : 0f;
        return base + o.sx;
    }

    private float leanYOf(SceneObject o, int w, int h) {
        float base = o.tilts ? leanY * o.tiltY * Math.min(w, h) : 0f;
        return base + o.sy;
    }

    private void drawObject(SceneObject o, Layer l, int w, int h, float bearing) {
        if (o.content == null) return;

        if (l.oes) {
            if (l.st == null) return;
            if (l.player != null && l.prepared) {
                if (l.frameAvailable) {
                    l.st.updateTexImage();
                    l.st.getTransformMatrix(texMatrix);
                    l.frameAvailable = false;
                    l.frameSeen = true;
                }
            }
            // nothing decoded yet: an empty texture would paint a hole in the scene
            if (!l.frameSeen) return;
            float px = o.pivotX * w + leanXOf(o, w, h);
            float py = o.pivotY * h + leanYOf(o, w, h);
            float a = turnOf(o, bearing) + l.containerRot;
            // one transform for every object: turn about P, offset inside the turn
            float ox = o.panX * w - o.pivotX * w;
            float oy = o.panY * h - o.pivotY * h;
            drawOes(l.texId, l.videoW, l.videoH, o.zoom, px, py, a, ox, oy, w, h,
                    o.opacity * o.sop);
            return;
        }

        // Animated drawables are repainted every frame: on a software canvas they do
        // not push their own invalidations reliably, and relying on them left the
        // wallpaper showing frame one forever.
        if (o.content.drawable != null && (gifDirty || o.content.animated)) {
            // a drawable that stopped (surface hidden, wallpaper restarted) would sit on
            // frame one, so nudge it back to life before asking for the frame
            if (o.content.animated && l.animated instanceof Animatable
                    && !((Animatable) l.animated).isRunning()) {
                ((Animatable) l.animated).start();
            }
            bufferDrawable(l, o);
        }
        if (l.bitmap == null) return;
        Tex shared = texFor(l);
        if (l.dirty || shared.fresh) {
            upload(shared.id, l.bitmap);
            shared.fresh = false;
            l.dirty = false;
        }

        float k = o.width() / (float) l.bitmap.getWidth();
        float px = o.pivotX * w + leanXOf(o, w, h);
        float py = o.pivotY * h + leanYOf(o, w, h);
        float ox = o.panX * w - o.pivotX * w;
        float oy = o.panY * h - o.pivotY * h;
        if (o.hasFx()) {
            ensureFx(l, o);
            if (l.fxProg != 0) {
                quadFx(l, o, l.texId, l.bitmap, o.zoom * k, px, py, turnOf(o, bearing),
                        ox, oy, w, h, o.opacity * o.sop);
                return;
            }
        }
        quad(l.texId, l.bitmap, o.zoom * k, px, py, turnOf(o, bearing), ox, oy, w, h,
                o.opacity * o.sop);
    }

    /**
     * Binds this layer to the texture of the bitmap it is about to paint, taking a
     * reference. The layer keeps that reference until its bitmap changes or the
     * layers are released; the last release frees the texture.
     */
    private Tex texFor(Layer l) {
        if (l.tex != null && l.texKey == l.bitmap) return l.tex;
        dropTex(l);
        Tex t = texes.get(l.bitmap);
        if (t == null) {
            int[] n = new int[1];
            GLES20.glGenTextures(1, n, 0);
            t = new Tex();
            t.id = n[0];
            t.fresh = true;
            texes.put(l.bitmap, t);
        }
        t.refs++;
        l.tex = t;
        l.texKey = l.bitmap;
        l.texId = t.id;
        return t;
    }

    private void dropTex(Layer l) {
        if (l.tex != null) {
            if (--l.tex.refs <= 0) {
                GLES20.glDeleteTextures(1, new int[]{l.tex.id}, 0);
                texes.remove(l.texKey);
            }
        }
        l.tex = null;
        l.texKey = null;
        l.texId = 0;
    }

    private void upload(int tex, Bitmap bmp) {
        bmp = soft(bmp);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
    }

    /** Compiles the object's warp shader on demand; caches by source, survives colour drags. */
    private void ensureFx(Layer l, SceneObject o) {
        String code = o.fxCode == null ? "" : o.fxCode;
        if (l.fxProg != 0 && code.equals(l.fxCode)) return;
        l.fxCode = code;
        l.fxProg = 0;
        if (!o.hasFx()) return;
        int p = link(VERT, fxFragment(code));
        if (p == 0) {
            android.util.Log.w("rotate", "wallpaper warp shader failed to compile");
            return;
        }
        l.fxProg = p;
        l.fxPos = GLES20.glGetAttribLocation(p, "aPos");
        l.fxTex = GLES20.glGetAttribLocation(p, "aTex");
        l.fxScale = GLES20.glGetUniformLocation(p, "uScale");
        l.fxOffset = GLES20.glGetUniformLocation(p, "uOffset");
        l.fxSampler = GLES20.glGetUniformLocation(p, "uTex2");
        l.fxAlpha = GLES20.glGetUniformLocation(p, "uAlpha");
        l.fxTime = GLES20.glGetUniformLocation(p, "uTime");
        l.fxTouch = GLES20.glGetUniformLocation(p, "uTouch");
        l.fxRes = GLES20.glGetUniformLocation(p, "uRes");
    }

    /** Textured quad: size in bitmap pixels, placement from the pivot arithmetic. */
    private void quad(int tex, Bitmap bmp, float scale,
                      float pivotX, float pivotY, float angle,
                      float offsetX, float offsetY, int w, int h) {
        quad(tex, bmp, scale, pivotX, pivotY, angle, offsetX, offsetY, w, h, 1f);
    }

    private void quad(int tex, Bitmap bmp, float scale,
                      float pivotX, float pivotY, float angle,
                      float offsetX, float offsetY, int w, int h, float alpha) {
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        Matrix.setIdentityM(mat, 0);
        Matrix.translateM(mat, 0, w / 2f + pivotX, h / 2f + pivotY, 0f);
        Matrix.rotateM(mat, 0, angle, 0f, 0f, 1f);
        Matrix.translateM(mat, 0, offsetX, offsetY, 0f);
        Matrix.scaleM(mat, 0, scale, scale, 1f);
        Matrix.translateM(mat, 0, -bw / 2f, -bh / 2f, 0f);

        float[] corners = corners(mat, bw, bh);
        // Bitmaps are uploaded top row first, so v grows with y — no flip here.
        float[] uv = {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f};
        drawQuad(progTex, tex, false, corners, uv, texPos, texTex, texScale, texOffset,
                texSampler, texAlpha, alpha, w, h);
    }

    /** Same placement as quad(), but through the object's compiled warp shader. */
    private void quadFx(Layer l, SceneObject o, int tex, Bitmap bmp, float scale,
                        float pivotX, float pivotY, float angle,
                        float offsetX, float offsetY, int w, int h, float alpha) {
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        Matrix.setIdentityM(mat, 0);
        Matrix.translateM(mat, 0, w / 2f + pivotX, h / 2f + pivotY, 0f);
        Matrix.rotateM(mat, 0, angle, 0f, 0f, 1f);
        Matrix.translateM(mat, 0, offsetX, offsetY, 0f);
        Matrix.scaleM(mat, 0, scale, scale, 1f);
        Matrix.translateM(mat, 0, -bw / 2f, -bh / 2f, 0f);

        float[] corners = corners(mat, bw, bh);
        float[] uv = {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f};
        float[] uv6 = new float[12];
        for (int i = 0; i < 6; i++) {
            uv6[i * 2] = uv[TRI[i] * 2];
            uv6[i * 2 + 1] = uv[TRI[i] * 2 + 1];
        }
        posBuf.clear();
        posBuf.put(corners).position(0);
        texBuf.clear();
        texBuf.put(uv6).position(0);

        GLES20.glUseProgram(l.fxProg);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform1i(l.fxSampler, 0);
        GLES20.glUniform2f(l.fxScale, 2f / w, -2f / h);
        GLES20.glUniform2f(l.fxOffset, -1f, 1f);
        GLES20.glUniform1f(l.fxAlpha, alpha);
        // The same clock the app preview's off-screen shader reads: elapsed seconds
        // since the scene started, computed once in Scene.evalScripts().
        if (l.fxTime >= 0) GLES20.glUniform1f(l.fxTime, scene.frame.time);
        if (l.fxTouch >= 0) GLES20.glUniform2f(l.fxTouch, scene.frame.touchX, scene.frame.touchY);
        if (l.fxRes >= 0) GLES20.glUniform2f(l.fxRes, bw, bh);

        GLES20.glEnableVertexAttribArray(l.fxPos);
        GLES20.glVertexAttribPointer(l.fxPos, 2, GLES20.GL_FLOAT, false, 0, posBuf);
        GLES20.glEnableVertexAttribArray(l.fxTex);
        GLES20.glVertexAttribPointer(l.fxTex, 2, GLES20.GL_FLOAT, false, 0, texBuf);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisableVertexAttribArray(l.fxPos);
        GLES20.glDisableVertexAttribArray(l.fxTex);
    }

    private void drawOes(int tex, int vw, int vh, float zoom,
                         float pivotX, float pivotY, float angle,
                         float offsetX, float offsetY, int w, int h, float alpha) {
        Matrix.setIdentityM(mat, 0);
        Matrix.translateM(mat, 0, w / 2f + pivotX, h / 2f + pivotY, 0f);
        Matrix.rotateM(mat, 0, angle, 0f, 0f, 1f);
        Matrix.translateM(mat, 0, offsetX, offsetY, 0f);
        Matrix.scaleM(mat, 0, zoom, zoom, 1f);
        Matrix.translateM(mat, 0, -vw / 2f, -vh / 2f, 0f);

        float[] corner = corners(mat, vw, vh);
        float[] st = {0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f};
        float[] uv = new float[12];
        int[] order = {0, 1, 2, 0, 2, 3};
        float[] stc = new float[8];
        for (int i = 0; i < 4; i++) {
            float u = st[i * 2], v = st[i * 2 + 1];
            stc[i * 2] = texMatrix[0] * u + texMatrix[4] * v + texMatrix[12];
            stc[i * 2 + 1] = texMatrix[1] * u + texMatrix[5] * v + texMatrix[13];
        }
        for (int i = 0; i < 6; i++) {
            uv[i * 2] = stc[order[i] * 2];
            uv[i * 2 + 1] = stc[order[i] * 2 + 1];
        }
        drawQuad(progOes, tex, true, corner, uv, oesPos, oesTex, oesScale, oesOffset,
                oesSampler, oesAlpha, alpha, w, h);
    }

    /** Two triangles, clockwise on screen: 0,1,2 and 0,2,3 of the four corners. */
    private static final int[] TRI = {0, 1, 2, 0, 2, 3};

    private float[] corners(float[] m, float bw, float bh) {
        float[] src = {0, 0, bw, 0, bw, bh, 0, bh};
        int[] order = {0, 1, 2, 0, 2, 3};
        float[] out = new float[8];
        float[] p = new float[4];
        float[] r = new float[4];
        for (int i = 0; i < 4; i++) {
            p[0] = src[i * 2];
            p[1] = src[i * 2 + 1];
            p[2] = 0f;
            p[3] = 1f;
            Matrix.multiplyMV(r, 0, m, 0, p, 0);
            out[i * 2] = r[0];
            out[i * 2 + 1] = r[1];
        }
        float[] six = new float[12];
        for (int i = 0; i < 6; i++) {
            six[i * 2] = out[order[i] * 2];
            six[i * 2 + 1] = out[order[i] * 2 + 1];
        }
        return six;
    }

    private void drawQuad(int program, int tex, boolean oes, float[] corner, float[] uv,
                          int aPos, int aUv, int uScale, int uOffset, int uSampler,
                          int uAlpha, float alpha, int w, int h) {
        // The position array already carries six vertices; a four-corner texture array
        // has to be unfolded the same way, or the second triangle samples whatever was
        // left in the buffer — a bite taken out of the picture. Callers that already
        // hand over six vertices (the clip path) skip this.
        float[] uv6 = uv;
        if (uv.length == 8) {
            uv6 = new float[12];
            for (int i = 0; i < 6; i++) {
                uv6[i * 2] = uv[TRI[i] * 2];
                uv6[i * 2 + 1] = uv[TRI[i] * 2 + 1];
            }
        }
        posBuf.clear();
        posBuf.put(corner).position(0);
        texBuf.clear();
        texBuf.put(uv6).position(0);

        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(oes ? GLES11Ext.GL_TEXTURE_EXTERNAL_OES : GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform1i(uSampler, 0);
        GLES20.glUniform2f(uScale, 2f / w, -2f / h);
        GLES20.glUniform2f(uOffset, -1f, 1f);
        GLES20.glUniform1f(uAlpha, alpha);

        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, posBuf);
        GLES20.glEnableVertexAttribArray(aUv);
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, texBuf);

        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisable(GLES20.GL_BLEND);

        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aUv);
    }

    /* ------------------------------------------------------------------ */
    /* release                                                             */
    /* ------------------------------------------------------------------ */

    private void releaseLayers() {
        for (Layer l : layers) {
            if (l.oes) {
                releaseVideo(l);
            } else if (l.tex != null) {
                dropTex(l);
            }
            if (l.fxProg != 0) {
                GLES20.glDeleteProgram(l.fxProg);
                l.fxProg = 0;
            }
            l.frameBuf = null;
            l.bitmap = null;
        }
        layers.clear();
        texes.clear();
        bgBitmap = null;
    }

    void release() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context);
            releaseLayers();
            if (bgTex != 0) {
                GLES20.glDeleteTextures(1, new int[]{bgTex}, 0);
                bgTex = 0;
            }
            if (progTex != 0) GLES20.glDeleteProgram(progTex);
            if (progOes != 0) GLES20.glDeleteProgram(progOes);
            progTex = progOes = 0;
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        }
        display = EGL14.EGL_NO_DISPLAY;
        context = EGL14.EGL_NO_CONTEXT;
        eglSurface = EGL14.EGL_NO_SURFACE;
        scene = null;
    }

    private static int link(String vs, String fs) {
        int v = compile(GLES20.GL_VERTEX_SHADER, vs);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
        if (v == 0 || f == 0) {
            if (v != 0) GLES20.glDeleteShader(v);
            if (f != 0) GLES20.glDeleteShader(f);
            return 0;
        }
        int p = GLES20.glCreateProgram();
        if (p == 0) {
            GLES20.glDeleteShader(v);
            GLES20.glDeleteShader(f);
            return 0;
        }
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        // Linked programs retain the compiled code; shader objects can be deleted now.
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            android.util.Log.w("rotate", "link failed: " + GLES20.glGetProgramInfoLog(p));
            GLES20.glDeleteProgram(p);
            return 0;
        }
        return p;
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            android.util.Log.w("rotate", "shader failed: " + GLES20.glGetShaderInfoLog(s));
            GLES20.glDeleteShader(s);
            return 0;
        }
        return s;
    }
}
