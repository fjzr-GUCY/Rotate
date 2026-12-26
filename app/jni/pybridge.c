#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>

#define PY_SSIZE_T_CLEAN
#include <Python.h>

/*
 * The CPython side of the effect scripts.
 *
 * A script is a module of its own: its own globals, its own compiled code, nothing
 * shared with the next one. Java asks for one frame at a time and gets four numbers
 * back, exactly like the built-in interpreter does, so the renderers do not care which
 * engine answered.
 *
 * Everything here is guarded: the interpreter holds the GIL, Java takes it for each
 * call, and a line-trace budget turns a runaway loop into an exception instead of a
 * frozen screen.
 */

static PyObject *g_modules;          /* id -> module globals dict */
static char g_error[1536];
static int g_ready;

/* ------------------------------------------------------------------ */
/* errors                                                              */
/* ------------------------------------------------------------------ */

static void set_error(const char *msg) {
    if (msg == NULL) msg = "python error";
    snprintf(g_error, sizeof g_error, "%s", msg);
}

/* Turns the exception being raised into one short, human line plus the source line. */
static void capture_error(void) {
    PyObject *type = NULL, *value = NULL, *tb = NULL;
    PyErr_Fetch(&type, &value, &tb);
    PyErr_NormalizeException(&type, &value, &tb);
    g_error[0] = 0;
    if (type == NULL) {
        set_error("unknown python error");
        return;
    }

    PyObject *mod = PyImport_ImportModule("traceback");
    if (mod != NULL) {
        PyObject *lines = PyObject_CallMethod(mod, "format_exception", "OOO",
                type, value != NULL ? value : Py_None, tb != NULL ? tb : Py_None);
        if (lines != NULL && PyList_Check(lines)) {
            Py_ssize_t n = PyList_Size(lines);
            /* the tail carries "line N, in tick" and "Error: what went wrong" */
            Py_ssize_t from = n > 3 ? n - 3 : 0;
            size_t used = 0;
            for (Py_ssize_t i = from; i < n; i++) {
                PyObject *item = PyList_GetItem(lines, i);
                const char *s = item == NULL ? NULL : PyUnicode_AsUTF8(item);
                if (s == NULL) continue;
                size_t len = strlen(s);
                while (len > 0 && (s[len - 1] == '\n' || s[len - 1] == '\r')) len--;
                if (len == 0) continue;
                if (used > 0) {
                    if (used + 2 >= sizeof g_error) break;
                    g_error[used++] = ' ';
                    g_error[used++] = '\0';
                }
                if (used + len >= sizeof g_error) len = sizeof g_error - used - 1;
                memcpy(g_error + used, s, len);
                used += len;
                g_error[used] = 0;
            }
        }
        Py_XDECREF(lines);
        Py_DECREF(mod);
    }
    if (g_error[0] == 0) {
        PyObject *str = PyObject_Str(value != NULL ? value : type);
        const char *s = str == NULL ? NULL : PyUnicode_AsUTF8(str);
        set_error(s == NULL ? "python error" : s);
        Py_XDECREF(str);
    }
    Py_XDECREF(type);
    Py_XDECREF(value);
    Py_XDECREF(tb);
}

/* ------------------------------------------------------------------ */
/* the little API every script is handed                               */
/* ------------------------------------------------------------------ */

/*
 * Written as Python rather than as C functions: a page of source is easier to read,
 * and the names have to be module globals anyway so a script sees them bare
 * (`sin(t)`, `w`, `noise(x)`) the same way it would in the built-in interpreter.
 */
static const char *PRELUDE =
    "import math as _math, sys as _sys, builtins as _builtins\n"
    "from math import (sin, cos, tan, asin, acos, atan, atan2, sqrt, exp,\n"
    "                  log, log2, log10, pow, hypot, floor, ceil, fmod,\n"
    "                  pi, e, tau, degrees, radians)\n"
    "from random import random as _random, seed as _seed\n"
    "_hash = None\n"
    "def _value_hash(i):\n"
    "    i = (i << 13) ^ i\n"
    "    h = (i * (i * i * 15731 + 789221) + 1376312589) & 0x7fffffff\n"
    "    return h / 1073741824.0 - 1.0\n"
    "def clamp(v, lo, hi):\n"
    "    return lo if v < lo else (hi if v > hi else v)\n"
    "def lerp(a, b, t):\n"
    "    return a + (b - a) * t\n"
    "def smooth(t):\n"
    "    t = clamp(t, 0.0, 1.0)\n"
    "    return t * t * (3.0 - 2.0 * t)\n"
    "def wrap(v, n):\n"
    "    return 0.0 if n == 0 else v - n * _math.floor(v / n)\n"
    "def sign(x):\n"
    "    return -1.0 if x < 0 else (1.0 if x > 0 else 0.0)\n"
    "def noise(x, y=None):\n"
    "    if y is None:\n"
    "        i = _math.floor(x)\n"
    "        f = x - i\n"
    "        u = f * f * (3.0 - 2.0 * f)\n"
    "        return _value_hash(i) * (1.0 - u) + _value_hash(i + 1) * u\n"
    "    ix = _math.floor(x)\n"
    "    iy = _math.floor(y)\n"
    "    fx = x - ix\n"
    "    fy = y - iy\n"
    "    ux = fx * fx * (3.0 - 2.0 * fx)\n"
    "    uy = fy * fy * (3.0 - 2.0 * fy)\n"
    "    a = _value_hash(ix * 374761393 + iy * 668265263)\n"
    "    b = _value_hash((ix + 1) * 374761393 + iy * 668265263)\n"
    "    c = _value_hash(ix * 374761393 + (iy + 1) * 668265263)\n"
    "    d = _value_hash((ix + 1) * 374761393 + (iy + 1) * 668265263)\n"
    "    return ((a * (1.0 - ux) + b * ux) * (1.0 - uy)\n"
    "            + (c * (1.0 - ux) + d * ux) * uy)\n"
    "def rnd(a, b):\n"
    "    return a + _random() * (b - a)\n"
    "def dist(x1, y1, x2, y2):\n"
    "    return _math.hypot(x2 - x1, y2 - y1)\n"
    "_guard_count = 0\n"
    "_guard_limit = 60000\n"
    "def _guard(frame, event, arg):\n"
    "    global _guard_count\n"
    "    _guard_count += 1\n"
    "    if _guard_count > _guard_limit:\n"
    "        _guard_count = 0\n"
    "        raise RuntimeError('脚本运行太久，可能有死循环')\n"
    "    return _guard\n"
    "_sys.settrace(_guard)\n"
    "try:\n"
    "    _builtins.open = None\n"
    "except Exception:\n"
    "    pass\n"
    "t = dt = 0.0\n"
    "w = 1080.0\n"
    "h = 1920.0\n"
    "bearing = 0.0\n"
    "lean_x = 0.0\n"
    "lean_y = 0.0\n"
    "touch_x = 0.0\n"
    "touch_y = 0.0\n"
    "touching = False\n"
    "pan_x = 0.0\n"
    "pan_y = 0.0\n"
    "rot = 0.0\n"
    "zoom = 1.0\n"
    "opacity = 1.0\n";

/* ------------------------------------------------------------------ */
/* jni                                                                 */
/* ------------------------------------------------------------------ */

JNIEXPORT jstring JNICALL
Java_com_still_app_PyEngine_nativeStart(JNIEnv *env, jclass cls,
                                        jstring zipPath, jstring libDir,
                                        jstring pluginDir) {
    (void) cls;
    if (g_ready) return NULL;

    /* Three separate entries, not one colon-joined string: PyWideStringList_Append
       takes a single path, and joining them made every import fail (encodings first). */
    const char *raw[3];
    raw[0] = (*env)->GetStringUTFChars(env, zipPath, NULL);
    raw[1] = (*env)->GetStringUTFChars(env, libDir, NULL);
    raw[2] = (*env)->GetStringUTFChars(env, pluginDir, NULL);
    wchar_t *path[3];
    for (int i = 0; i < 3; i++) {
        path[i] = raw[i] == NULL ? NULL : Py_DecodeLocale(raw[i], NULL);
        if (path[i] == NULL && raw[i] != NULL) {
            set_error("路径无法解码");
            for (int j = 0; j < i; j++) PyMem_RawFree(path[j]);
            (*env)->ReleaseStringUTFChars(env, zipPath, raw[0]);
            (*env)->ReleaseStringUTFChars(env, libDir, raw[1]);
            (*env)->ReleaseStringUTFChars(env, pluginDir, raw[2]);
            return (*env)->NewStringUTF(env, g_error);
        }
    }
    (*env)->ReleaseStringUTFChars(env, zipPath, raw[0]);
    (*env)->ReleaseStringUTFChars(env, libDir, raw[1]);
    (*env)->ReleaseStringUTFChars(env, pluginDir, raw[2]);

    PyStatus status;
    PyConfig cfg;
    PyConfig_InitIsolatedConfig(&cfg);
    cfg.install_signal_handlers = 0;
    cfg.use_environment = 0;
    cfg.site_import = 0;
    cfg.write_bytecode = 0;
    cfg.user_site_directory = 0;
    /* Chaquopy's build keeps its extension modules in the lib directory and expects
       that directory to be searched for the stdlib too. */
    cfg.module_search_paths_set = 1;
    status = PyWideStringList_Append(&cfg.module_search_paths, path[0]);  /* stdlib */
    if (!PyStatus_Exception(status)) {
        status = PyWideStringList_Append(&cfg.module_search_paths, path[1]);  /* libs */
    }
    if (!PyStatus_Exception(status)) {
        status = PyWideStringList_Append(&cfg.module_search_paths, path[2]);  /* plugins */
    }
    if (!PyStatus_Exception(status)) {
        status = Py_InitializeFromConfig(&cfg);
    }
    PyConfig_Clear(&cfg);
    for (int i = 0; i < 3; i++) PyMem_RawFree(path[i]);

    if (PyStatus_Exception(status)) {
        set_error(status.err_msg != NULL ? status.err_msg : "Python 初始化失败");
        g_ready = 0;
        return (*env)->NewStringUTF(env, g_error);
    }

    g_modules = PyDict_New();
    /* the GIL is released here and taken again for each call from Java */
    PyEval_SaveThread();
    g_ready = 1;
    return NULL;
}

JNIEXPORT jstring JNICALL
Java_com_still_app_PyEngine_nativeVersion(JNIEnv *env, jclass cls) {
    (void) cls;
    if (!g_ready) return (*env)->NewStringUTF(env, "");
    PyGILState_STATE g = PyGILState_Ensure();
    char buf[64];
    snprintf(buf, sizeof buf, "%d.%d.%d", PY_MAJOR_VERSION, PY_MINOR_VERSION,
             PY_MICRO_VERSION);
    PyGILState_Release(g);
    return (*env)->NewStringUTF(env, buf);
}

/*
 * Compiles one script into its own module namespace. Returns NULL on success, or the
 * message to show in the editor.
 */
JNIEXPORT jstring JNICALL
Java_com_still_app_PyEngine_nativeNew(JNIEnv *env, jclass cls, jint id, jstring code) {
    (void) cls;
    if (!g_ready) {
        set_error("Python 没有启动");
        return (*env)->NewStringUTF(env, g_error);
    }
    const char *src = code == NULL ? "" : (*env)->GetStringUTFChars(env, code, NULL);

    PyGILState_STATE g = PyGILState_Ensure();
    PyObject *dict = PyDict_New();
    PyObject *builtins = PyEval_GetBuiltins();
    if (dict == NULL || builtins == NULL) {
        Py_XDECREF(dict);
        PyGILState_Release(g);
        set_error("内存不足");
        (*env)->ReleaseStringUTFChars(env, code, src);
        return (*env)->NewStringUTF(env, g_error);
    }
    PyDict_SetItemString(dict, "__builtins__", builtins);
    PyDict_SetItemString(dict, "__name__", PyUnicode_FromString("effect"));

    PyObject *r = PyRun_String(PRELUDE, Py_file_input, dict, dict);
    if (r == NULL) {
        capture_error();
    } else {
        Py_DECREF(r);
        r = PyRun_String(src, Py_file_input, dict, dict);
        if (r == NULL) {
            capture_error();
        } else {
            Py_DECREF(r);
            PyObject *tick = PyDict_GetItemString(dict, "tick");
            if (tick == NULL || !PyCallable_Check(tick)) {
                set_error("脚本需要 def tick(t, dt)");
            } else {
                PyObject *key = PyLong_FromLong(id);
                if (key != NULL) {
                    PyDict_SetItem(g_modules, key, dict);
                    Py_DECREF(key);
                }
                Py_DECREF(dict);
                PyGILState_Release(g);
                (*env)->ReleaseStringUTFChars(env, code, src);
                return NULL;
            }
        }
    }
    Py_DECREF(dict);
    PyGILState_Release(g);
    (*env)->ReleaseStringUTFChars(env, code, src);
    return (*env)->NewStringUTF(env, g_error);
}

JNIEXPORT jstring JNICALL
Java_com_still_app_PyEngine_nativeError(JNIEnv *env, jclass cls) {
    (void) cls;
    return (*env)->NewStringUTF(env, g_error);
}

JNIEXPORT void JNICALL
Java_com_still_app_PyEngine_nativeDrop(JNIEnv *env, jclass cls, jint id) {
    (void) env;
    (void) cls;
    if (!g_ready) return;
    PyGILState_STATE g = PyGILState_Ensure();
    PyObject *key = PyLong_FromLong(id);
    if (key != NULL) {
        PyDict_DelItem(g_modules, key);
        PyErr_Clear();
        Py_DECREF(key);
    }
    PyGILState_Release(g);
}

static PyObject *number(double v) {
    return PyFloat_FromDouble(v);
}

/*
 * One frame. The environment arrives as an array so the signature stays stable while
 * the names a script can read grow.
 */
JNIEXPORT jdoubleArray JNICALL
Java_com_still_app_PyEngine_nativeTick(JNIEnv *env, jclass cls, jint id,
                                       jdoubleArray raw) {
    (void) cls;
    if (!g_ready) return NULL;
    jsize n = (*env)->GetArrayLength(env, raw);
    if (n < 2) return NULL;
    jdouble vals[24];
    jsize take = n > 24 ? 24 : n;
    (*env)->GetDoubleArrayRegion(env, raw, 0, take, vals);

    PyGILState_STATE g = PyGILState_Ensure();
    PyObject *key = PyLong_FromLong(id);
    PyObject *dict = key == NULL ? NULL : PyDict_GetItem(g_modules, key);
    if (dict == NULL) {
        Py_XDECREF(key);
        PyGILState_Release(g);
        set_error("脚本已经卸载");
        return NULL;
    }

    static const char *NAMES[] = {
            "t", "dt", "w", "h", "bearing", "lean_x", "lean_y", "touch_x",
            "touch_y", "pan_x", "pan_y", "rot", "zoom", "opacity"};
    for (int i = 0; i < 14 && i < take; i++) {
        PyObject *v = number(vals[i]);
        if (v != NULL) {
            PyDict_SetItemString(dict, NAMES[i], v);
            Py_DECREF(v);
        }
    }
    if (take > 14) {
        PyObject *v = vals[14] != 0.0 ? Py_True : Py_False;
        Py_INCREF(v);
        PyDict_SetItemString(dict, "touching", v);
        Py_DECREF(v);
    }
    /* a fresh budget for this frame */
    PyObject *zero = PyLong_FromLong(0);
    if (zero != NULL) {
        PyDict_SetItemString(dict, "_guard_count", zero);
        Py_DECREF(zero);
    }

    PyObject *tick = PyDict_GetItemString(dict, "tick");
    PyObject *res = tick == NULL ? NULL : PyObject_CallFunction(tick, "dd", vals[0], vals[1]);
    if (res == NULL) {
        capture_error();
        Py_DECREF(key);
        PyGILState_Release(g);
        return NULL;
    }

    jdouble out[4] = {0.0, 0.0, 0.0, 1.0};
    if (res != Py_None) {
        PyObject *seq = PySequence_Fast(res, "tick() 要返回 (dx, dy)");
        if (seq == NULL) {
            capture_error();
            Py_DECREF(res);
            Py_DECREF(key);
            PyGILState_Release(g);
            return NULL;
        }
        Py_ssize_t len = PySequence_Fast_GET_SIZE(seq);
        if (len < 2) {
            Py_DECREF(seq);
            Py_DECREF(res);
            Py_DECREF(key);
            PyGILState_Release(g);
            set_error("tick() 要返回 (dx, dy)");
            return NULL;
        }
        for (int i = 0; i < 4; i++) {
            if (i >= len) break;
            PyObject *item = PySequence_Fast_GET_ITEM(seq, i);
            double v = PyFloat_AsDouble(item);
            if (PyErr_Occurred()) {
                capture_error();
                Py_DECREF(seq);
                Py_DECREF(res);
                Py_DECREF(key);
                PyGILState_Release(g);
                return NULL;
            }
            if (v != v || v > 1e9 || v < -1e9) v = (i == 3) ? 1.0 : 0.0;
            out[i] = v;
        }
        Py_DECREF(seq);
    }
    Py_DECREF(res);
    Py_DECREF(key);
    PyGILState_Release(g);

    jdoubleArray result = (*env)->NewDoubleArray(env, 4);
    if (result != NULL) (*env)->SetDoubleArrayRegion(env, result, 0, 4, out);
    return result;
}
