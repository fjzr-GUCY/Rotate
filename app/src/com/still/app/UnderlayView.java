package com.still.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * The half of the stack that has to live under the clip.
 *
 * <p>A clip is painted by its own surface (TextureView), which the window compositor
 * always draws in one place — it cannot be interleaved with canvas work. So the scene
 * is split around it: this view carries everything below the clip, the clip's surface
 * sits on top of that, and the stage carries everything above. Order then matches the
 * wallpaper, where all of it is one GL pass.
 */
final class UnderlayView extends View {

    private StageView stage;
    private Scene scene;

    UnderlayView(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    void bind(StageView stage, Scene scene) {
        this.stage = stage;
        this.scene = scene;
        stage.setOnRepaint(new StageView.OnRepaint() {
            @Override
            public void onRepaint() {
                invalidate();
            }
        });
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (stage == null || scene == null) return;
        int clipAt = stage.videoIndex();
        if (clipAt <= 0) return;      // nothing sits below the clip
        for (int i = 0; i < clipAt && i < scene.objects.size(); i++) {
            stage.paintOne(c, scene.objects.get(i));
        }
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        if (scene != null) {
            for (SceneObject o : scene.objects) {
                if (o.content != null && o.content.drawable == who) return true;
            }
        }
        return super.verifyDrawable(who);
    }
}
