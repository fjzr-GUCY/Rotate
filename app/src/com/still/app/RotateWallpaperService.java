package com.still.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.SurfaceHolder;

/**
 * The scene on the launcher.
 *
 * <p>A wallpaper has no view tree and a movie will not share a canvas with a stack of
 * pictures, so the whole composition is drawn through GL: the board as a texture and
 * every object as a textured quad, in the same order and with the same pivot arithmetic
 * the app uses. The bearing is computed from the rotation vector exactly as in the app,
 * minus the display's own quarter turns, so the pictures stay level in the room while
 * the board stays square with the glass.
 *
 * <p>The app hands the composition over through {@link SceneStore}; a revision counter
 * in preferences is the doorbell.
 */
public final class RotateWallpaperService extends WallpaperService {

    @Override
    public Engine onCreateEngine() {
        return new Stage();
    }

    private final class Stage extends Engine
            implements SensorEventListener, Choreographer.FrameCallback {

        private final Handler handler = new Handler(Looper.getMainLooper());
        private final float[] R = new float[9];
        private final float[] rotVec = new float[4];

        private SceneRenderer renderer;
        private Scene scene;
        private SensorManager sensors;
        private boolean sensing;
        private boolean visible;
        private boolean scheduled;
        private boolean dirty;
        private boolean loading;
        private int loadedRev = -1;
        private int displayRotation;
        private int displayW, displayH;
        private float angle, target;
        private float leanX, leanY;
        // kept here as well as in the scene so a touch that arrives before the scene is
        // decoded still reaches the first frame that can use it
        private float touchX, touchY;
        private boolean touching;

        private final SharedPreferences.OnSharedPreferenceChangeListener watcher =
                new SharedPreferences.OnSharedPreferenceChangeListener() {
                    @Override
                    public void onSharedPreferenceChanged(SharedPreferences p, String key) {
                        if (key == null || !key.startsWith("wp")) return;
                        reloadScene();
                    }
                };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            // touch is what the scripts' touch_x/touch_y/touching are; without this the
            // glass never hears a finger and the same script that reacts in the app
            // stands still out here
            setTouchEventsEnabled(true);
            prefs().registerOnSharedPreferenceChangeListener(watcher);
            PyEngine.attach(getBaseContext());
            new Thread(new Runnable() {
                @Override
                public void run() {
                    PyEngine.ensure(getBaseContext());
                }
            }, "python-wallpaper").start();
        }

        private SharedPreferences prefs() {
            return getBaseContext().getSharedPreferences("rotate", Context.MODE_PRIVATE);
        }

        /* -------------------------------------------------------------- */
        /* lifecycle                                                       */
        /* -------------------------------------------------------------- */

        @Override
        public void onVisibilityChanged(boolean isVisible) {
            visible = isVisible;
            if (isVisible) {
                updateDisplay();
                reloadScene();
                if (renderer != null) renderer.setPlaying(true);
                playGifs(true);
                startSensing();
                dirty = true;
                schedule();
            } else {
                stopSensing();
                if (renderer != null) renderer.setPlaying(false);
                playGifs(false);
                scheduled = false;
                Choreographer.getInstance().removeFrameCallback(this);
            }
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            updateDisplay();
            if (renderer == null) {
                SceneRenderer r = new SceneRenderer();
                if (r.start(holder.getSurface())) {
                    renderer = r;
                } else {
                    android.util.Log.w("rotate", "wallpaper GL unavailable");
                }
            }
            if (loadedRev >= 0 && renderer != null && scene != null) {
                // a fresh surface means fresh textures
                renderer.setScene(null);
                renderer.setScene(scene);
            }
            dirty = true;
            schedule();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            visible = false;
            scheduled = false;
            Choreographer.getInstance().removeFrameCallback(this);
            if (renderer != null) {
                renderer.release();
                renderer = null;
            }
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onDestroy() {
            stopSensing();
            Choreographer.getInstance().removeFrameCallback(this);
            prefs().unregisterOnSharedPreferenceChangeListener(watcher);
            if (renderer != null) {
                renderer.release();
                renderer = null;
            }
            super.onDestroy();
        }

        /* -------------------------------------------------------------- */
        /* touch                                                           */
        /* -------------------------------------------------------------- */

        /**
         * A finger on the launcher, handed to the scripts.
         *
         * <p>The wallpaper window sits under the launcher: it only sees the touches the
         * launcher does not take, so this fires for the bare glass — the part of the
         * desktop that is picture and nothing else. Coordinates are already in the
         * engine's own surface, the same space {@link #step()} draws into.
         */
        @Override
        public void onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            touchX = e.getX();
            touchY = e.getY();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE
                    || a == MotionEvent.ACTION_POINTER_DOWN) {
                touching = true;
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL
                    || a == MotionEvent.ACTION_POINTER_UP) {
                touching = false;
            }
            // the last spot is kept after the finger leaves: a script that eases home
            // needs somewhere to ease home from
            pushTouch();
            dirty = true;
            schedule();
        }

        private void pushTouch() {
            if (scene == null) return;
            scene.frame.touchX = touchX;
            scene.frame.touchY = touchY;
            scene.frame.touching = touching;
        }

        /* -------------------------------------------------------------- */
        /* scene                                                           */
        /* -------------------------------------------------------------- */

        /**
         * Re-reads the composition when the app says it changed.
         *
         * <p>Decoding happens off the main thread: a scene is several megapixels and the
         * launcher is sharing this looper.
         */
        private void reloadScene() {
            final int rev = SceneStore.rev(getBaseContext());
            if (rev == loadedRev || loading) return;
            loading = true;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final Scene loaded = SceneStore.load(getBaseContext());
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            loading = false;
                            // A preference change may arrive while decoding is in flight.
                            // Never publish an obsolete scene as the current revision.
                            if (SceneStore.rev(getBaseContext()) != rev) {
                                reloadScene();
                                return;
                            }
                            loadedRev = rev;
                            scene = loaded;
                            if (scene != null) {
                                scene.scriptW = displayW;
                                scene.scriptH = displayH;
                            }
                            pushTouch();
                            if (renderer != null) renderer.setScene(scene);
                            if (scene != null) playGifs(visible);
                            dirty = true;
                            schedule();
                        }
                    });
                }
            }, "wallpaper-scene").start();
        }

        private void playGifs(boolean run) {
            if (scene == null) return;
            for (SceneObject o : scene.objects) {
                android.graphics.drawable.Drawable d =
                        o.content == null ? null : o.content.drawable;
                if (d instanceof android.graphics.drawable.Animatable) {
                    android.graphics.drawable.Animatable a =
                            (android.graphics.drawable.Animatable) d;
                    if (run && !a.isRunning()) a.start();
                    else if (!run && a.isRunning()) a.stop();
                }
            }
        }

        /* -------------------------------------------------------------- */
        /* sensor                                                          */
        /* -------------------------------------------------------------- */

        private void startSensing() {
            if (sensing) return;
            if (sensors == null) {
                sensors = (SensorManager) getBaseContext().getSystemService(Context.SENSOR_SERVICE);
            }
            if (sensors == null) return;
            Sensor rot = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (rot == null) rot = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
            if (rot != null) {
                sensors.registerListener(this, rot, SensorManager.SENSOR_DELAY_FASTEST);
                sensing = true;
            }
            Sensor lean = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (lean == null) lean = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (lean != null) {
                sensors.registerListener(this, lean, SensorManager.SENSOR_DELAY_GAME);
            }
        }

        private void stopSensing() {
            if (sensors != null && sensing) sensors.unregisterListener(this);
            sensing = false;
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (e.sensor.getType() == Sensor.TYPE_GRAVITY
                    || e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
                if (e.values.length >= 3) updateLean(e.values);
                return;
            }
            if (e.values.length < 4) return;
            System.arraycopy(e.values, 0, rotVec, 0, 4);
            SensorManager.getRotationMatrixFromVector(R, rotVec);

            // world sky axis in device coordinates = third row of R
            float ux = R[6], uy = R[7], uz = R[8];
            if (Math.abs(uz) > 0.93f) return;            // glass facing the sky: undefined
            if (ux * ux + uy * uy < 0.02f) return;
            target = (float) Math.toDegrees(Math.atan2(ux, uy));
            dirty = true;
            schedule();
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
            // not interesting here
        }

        /**
         * Lean of the glass for the tilt objects.
         *
         * <p>Gravity, not the bearing: face up it is zero, and tipped it points the way
         * a ball would roll. The display's own quarter turns are taken out, so the
         * objects lean with the screen they are on.
         */
        private void updateLean(float[] v) {
            float sx = v[0] / 9.81f;
            float sy = -v[1] / 9.81f;
            for (int i = 0; i < displayRotation; i++) {
                float t = sx;
                sx = -sy;
                sy = t;
            }
            sx = Motion.clamp(sx, -1f, 1f);
            sy = Motion.clamp(sy, -1f, 1f);
            if (Math.abs(sx - leanX) < 0.0015f && Math.abs(sy - leanY) < 0.0015f) return;
            leanX += (sx - leanX) * 0.35f;
            leanY += (sy - leanY) * 0.35f;
            if (scene != null && scene.hasTilt()) {
                dirty = true;
                schedule();
            }
        }

        /**
         * Lean of the glass for the tilt objects.
         *
         * <p>Gravity, not the bearing: face up it is zero, and tipped it points the way
         * a ball would roll. The display's own quarter turns are taken out, so the
         * objects lean with the screen they are on.
         */
        private void updateDisplay() {
            int r = 0;
            int dw = 0, dh = 0;
            try {
                android.hardware.display.DisplayManager dm =
                        (android.hardware.display.DisplayManager)
                                getBaseContext().getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
                    if (d != null) {
                        r = d.getRotation();
                        android.graphics.Point p = new android.graphics.Point();
                        d.getRealSize(p);
                        dw = p.x;
                        dh = p.y;
                    }
                }
            } catch (Exception ignored) {
                r = 0;
            }
            displayRotation = r;
            // the surface the engine draws into is larger than the glass the fingers
            // touch; scripts are told the glass, so "the middle" means the same thing
            // on the wallpaper as it does in the app
            if (dw > 0 && dh > 0) {
                displayW = dw;
                displayH = dh;
            }
            if (scene != null) {
                scene.scriptW = displayW;
                scene.scriptH = displayH;
            }
        }

        /* -------------------------------------------------------------- */
        /* frames                                                          */
        /* -------------------------------------------------------------- */

        private void schedule() {
            if (!visible || scheduled || renderer == null) return;
            scheduled = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            scheduled = false;
            if (!visible) return;
            if (step()) schedule();
        }

        /** Returns true while another frame is worth drawing. */
        private boolean step() {
            float diff = Motion.angleDelta(angle, target);
            boolean moving = Math.abs(diff) > 0.004f;
            if (moving) {
                angle += diff * 0.45f;
                dirty = true;
            } else if (angle != target) {
                angle = target;
                dirty = true;
            }

            if (renderer == null || scene == null) return false;

            // an effect script supplies its own time, so the glass keeps moving for it
            boolean timeline = renderer.hasTimeline() || scene.animated();
            if (dirty || timeline) {
                SurfaceHolder holder = getSurfaceHolder();
                Rect frame = holder.getSurfaceFrame();
                if (frame.width() > 0 && frame.height() > 0) {
                    pushTouch();
                    // the surface is already in the display's frame, so the panel's own
                    // quarter turns have to come back out of the bearing
                    renderer.drawFrame(frame.width(), frame.height(),
                            angle - displayRotation * 90f, leanX, leanY);
                }
                dirty = false;
            }
            return moving || timeline;
        }
    }
}
