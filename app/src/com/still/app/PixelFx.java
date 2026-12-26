package com.still.app;

import android.graphics.Bitmap;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Off-screen GLSL processor used by the app's Canvas preview.
 *
 * <p>The wallpaper compiles the very same fragment shader straight into its GL
 * pipeline. Canvas cannot run GLSL, so for a picture with a pixel effect we render
 * it into a pbuffer, read the pixels back and hand the resulting bitmap to the
 * ordinary drawing code. One language, one shader, identical results on both sides.
 *
 * <p>Everything is lazy: nothing is created until the first object actually has an
 * effect enabled, and a shader that does not read time or touch is only rendered
 * once per source frame.
 */
final class PixelFx {

    /** Every line here is numbered for the editor's error messages. */
    static final String HEAD = ""
            + "precision mediump float;\n"
            + "varying vec2 vTex;\n"
            + "uniform sampler2D uTex2;\n"
            + "uniform float uTime;\n"
            + "uniform vec2 uTouch;\n"
            + "uniform vec2 uRes;\n";

    static final String TAIL = ""
            + "\nvoid main() {\n"
            + "  vec2 uv = warp(vTex);\n"
            + "  if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {\n"
            + "    gl_FragColor = vec4(0.0);\n"
            + "  } else {\n"
            + "    gl_FragColor = texture2D(uTex2, uv);\n"
            + "  }\n"
            + "}\n";

    static String fragment(String user) {
        return HEAD + (user == null ? "" : user) + TAIL;
    }

    /** Line count of the generated prelude; an editor subtracts it from GL's line. */
    static int prefixLines() {
        int n = 0;
        for (int i = 0; i < HEAD.length(); i++) if (HEAD.charAt(i) == '\n') n++;
        return n;
    }

    private static final String VERT = ""
            + "attribute vec2 aPos;\n"
            + "attribute vec2 aUv;\n"
            + "varying vec2 vTex;\n"
            + "void main() {\n"
            + "  vTex = aUv;\n"
            + "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
            + "}\n";

    // Top row of the bitmap must land at the top of the pbuffer: uv.y = 0 at y = +1.
    private static final float[] QUAD = {
            -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f, 1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f, 1f, -1f, 1f, 1f, -1f, -1f, 0f, 1f
    };

    private static EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private static EGLContext context = EGL14.EGL_NO_CONTEXT;
    private static EGLSurface surface = EGL14.EGL_NO_SURFACE;
    private static EGLConfig config;
    private static int surfaceW, surfaceH;

    private static int prog;
    private static int aPos, aUv, uTex, uTime, uTouch, uRes;
    private static int texture;
    private static String built;

    static String error;

    private PixelFx() {
    }

    private static boolean ensureSurface(int w, int h) {
        if (display == EGL14.EGL_NO_DISPLAY) {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) return false;
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) return false;
            int[] attr = {
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_NONE
            };
            EGLConfig[] found = new EGLConfig[1];
            int[] n = new int[1];
            if (!EGL14.eglChooseConfig(display, attr, 0, found, 0, 1, n, 0)
                    || n[0] == 0) return false;
            config = found[0];
            int[] ctx = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctx, 0);
            if (context == EGL14.EGL_NO_CONTEXT) return false;
        }
        if (surface != EGL14.EGL_NO_SURFACE && w == surfaceW && h == surfaceH) {
            return EGL14.eglMakeCurrent(display, surface, surface, context);
        }
        if (surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, surface);
        }
        int[] attr = {
                EGL14.EGL_WIDTH, Math.max(1, w), EGL14.EGL_HEIGHT, Math.max(1, h),
                EGL14.EGL_NONE
        };
        surface = EGL14.eglCreatePbufferSurface(display, config, attr, 0);
        if (surface == EGL14.EGL_NO_SURFACE) return false;
        surfaceW = w;
        surfaceH = h;
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return false;
        // The texture and program belong to the EGL context, not the surface: resizing
        // the pbuffer keeps them valid. Clearing them here made the first render at a
        // new size throw away the compiled shader and return the untouched bitmap.
        return true;
    }

    /**
     * Makes sure an EGL context is current without disturbing a surface the renderer
     * already sized for a frame. Compiling a shader needs a context, not a particular
     * pbuffer size; reusing the live one avoids thrashing between 2x2 and picture size.
     */
    private static boolean ensureContext() {
        if (surface != EGL14.EGL_NO_SURFACE) {
            return EGL14.eglMakeCurrent(display, surface, surface, context);
        }
        return ensureSurface(2, 2);
    }

    /** Compiles the shader; returns null when it is usable. */
    static synchronized String compile(String code) {
        try {
            if (!ensureContext()) {
                error = "这台设备无法建立离屏画布";
                return error;
            }
            String src = fragment(code);
            if (src.equals(built) && prog != 0) {
                error = null;
                return null;
            }
            int vs = shader(GLES20.GL_VERTEX_SHADER, VERT);
            if (vs == 0) return error;
            int fs = shader(GLES20.GL_FRAGMENT_SHADER, src);
            if (fs == 0) {
                GLES20.glDeleteShader(vs);
                return error;
            }
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, vs);
            GLES20.glAttachShader(p, fs);
            GLES20.glLinkProgram(p);
            GLES20.glDeleteShader(vs);
            GLES20.glDeleteShader(fs);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) {
                String log = GLES20.glGetProgramInfoLog(p);
                GLES20.glDeleteProgram(p);
                error = human(log);
                return error;
            }
            if (prog != 0) GLES20.glDeleteProgram(prog);
            prog = p;
            built = src;
            aPos = GLES20.glGetAttribLocation(prog, "aPos");
            aUv = GLES20.glGetAttribLocation(prog, "aUv");
            uTex = GLES20.glGetUniformLocation(prog, "uTex2");
            uTime = GLES20.glGetUniformLocation(prog, "uTime");
            uTouch = GLES20.glGetUniformLocation(prog, "uTouch");
            uRes = GLES20.glGetUniformLocation(prog, "uRes");
            error = null;
            return null;
        } catch (Throwable t) {
            error = String.valueOf(t.getMessage());
            return error;
        }
    }

    private static int shader(int kind, String src) {
        int id = GLES20.glCreateShader(kind);
        GLES20.glShaderSource(id, src);
        GLES20.glCompileShader(id);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            error = human(GLES20.glGetShaderInfoLog(id));
            GLES20.glDeleteShader(id);
            return 0;
        }
        return id;
    }

    /** GLSL logs read "ERROR: 0:17: ..."; show the line in the user's own code. */
    private static String human(String log) {
        if (log == null || log.trim().isEmpty()) return "着色器编译失败";
        String s = log.trim();
        int at = s.indexOf(':', s.indexOf(':') + 1);
        if (at >= 0) {
            int end = at + 1;
            while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
            String num = s.substring(at + 1, end).trim();
            try {
                int line = Integer.parseInt(num) - prefixLines() - 1;
                if (line >= 0) {
                    String tail = s.substring(end).trim();
                    return "第 " + (line + 1) + " 行：" + tail;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return s.length() > 160 ? s.substring(0, 160) : s;
    }

    /**
     * Runs the current shader over one bitmap. The result is a software bitmap and
     * always has straight (unpremultiplied) alpha, so Canvas can draw it directly.
     */
    static synchronized Bitmap render(Bitmap src, float time, float touchX, float touchY) {
        if (prog == 0 || src == null) return src;
        int w = src.getWidth(), h = src.getHeight();
        if (w < 1 || h < 1) return src;
        if (!ensureSurface(w, h) || prog == 0) return src;
        if (texture == 0) {
            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0);
            texture = t[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                    GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                    GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                    GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                    GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        }
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, software(src), 0);

        GLES20.glViewport(0, 0, w, h);
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(prog);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLES20.glUniform1i(uTex, 0);
        if (uTime >= 0) GLES20.glUniform1f(uTime, time);
        if (uTouch >= 0) GLES20.glUniform2f(uTouch, touchX, touchY);
        if (uRes >= 0) GLES20.glUniform2f(uRes, w, h);

        java.nio.FloatBuffer vb = ByteBuffer.allocateDirect(QUAD.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        vb.put(QUAD).position(0);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, vb);
        vb.position(2);
        GLES20.glEnableVertexAttribArray(aUv);
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, vb);

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aUv);
        GLES20.glFinish();

        ByteBuffer raw = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, raw);
        byte[] bytes = new byte[w * h * 4];
        raw.get(bytes);
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            int from = (h - 1 - y) * w * 4;              // GL reads bottom-up
            int to = y * w;
            for (int x = 0; x < w; x++) {
                int i = from + x * 4;
                int r = bytes[i] & 255, g = bytes[i + 1] & 255;
                int b = bytes[i + 2] & 255, a = bytes[i + 3] & 255;
                if (a > 0 && a < 255) {                  // undo GL's premultiply
                    r = Math.min(255, r * 255 / a);
                    g = Math.min(255, g * 255 / a);
                    b = Math.min(255, b * 255 / a);
                }
                px[to + x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    /** GL cannot upload a hardware bitmap; copy it through a software Canvas. */
    private static Bitmap software(Bitmap src) {
        if (src == null) return src;
        if (android.os.Build.VERSION.SDK_INT < 26
                || src.getConfig() != Bitmap.Config.HARDWARE) return src;
        Bitmap copy = Bitmap.createBitmap(src.getWidth(), src.getHeight(),
                Bitmap.Config.ARGB_8888);
        new android.graphics.Canvas(copy).drawBitmap(src, 0f, 0f, null);
        return copy;
    }

    static void release() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        }
        display = EGL14.EGL_NO_DISPLAY;
        context = EGL14.EGL_NO_CONTEXT;
        surface = EGL14.EGL_NO_SURFACE;
        prog = 0;
        texture = 0;
        built = null;
    }
}
