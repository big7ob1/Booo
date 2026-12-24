package zs.videosaver;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * v5.1 CRT scanlines: a cached horizontal-line pattern with an optional slow
 * bright sweep bar. The pattern bitmap is rebuilt only on size change and
 * recycled on detach; the sweep loop cancels on detach.
 */
public class Scanlines extends View {

    private boolean sweep = false;
    @SuppressWarnings("unused")
    private float phase = 0f;
    private ObjectAnimator loop;
    private Bitmap cache;

    public Scanlines(Context c) { super(c); }
    public Scanlines(Context c, AttributeSet a) { super(c, a); }

    public void setSweep(boolean s) {
        sweep = s;
        syncLoop();
        invalidate();
    }

    /** Animator target. */
    @SuppressWarnings("unused")
    public void setPhase(float v) {
        phase = v;
    }

    private void syncLoop() {
        if (sweep && loop == null && isAttachedToWindow()) {
            loop = ObjectAnimator.ofFloat(this, "phase", 0f, 1f);
            loop.setDuration(3600);
            loop.setRepeatCount(ValueAnimator.INFINITE);
            loop.setRepeatMode(ValueAnimator.RESTART);
            loop.addUpdateListener(a -> invalidate());
            loop.start();
        } else if (!sweep && loop != null) {
            loop.cancel();
            loop = null;
        }
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (cache != null) { cache.recycle(); cache = null; }
    }

    private Bitmap pattern() {
        if (cache != null && !cache.isRecycled()) return cache;
        int w = Math.max(getWidth(), 1), h = Math.max(getHeight(), 1);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
        lp.setColor(0x16A5B4FC);
        int step = Math.max(3, Neon.dp(getContext(), 3));
        int lh = Math.max(1, Neon.dp(getContext(), 1));
        for (int y = 0; y < h; y += step) cv.drawRect(0, y, w, y + lh, lp);
        cache = b;
        return b;
    }

    @Override protected void onDraw(Canvas cv) {
        Bitmap b = pattern();
        if (b != null && !b.isRecycled()) cv.drawBitmap(b, 0, 0, null);
        if (sweep) {
            int d24 = Neon.dp(getContext(), 24);
            float y = getHeight() * phase;
            Paint s = new Paint(Paint.ANTI_ALIAS_FLAG);
            s.setShader(new LinearGradient(0, y - d24, 0, y + Neon.dp(getContext(), 4),
                    new int[]{0x0000E5FF, 0x3000E5FF, 0x0000E5FF}, null, Shader.TileMode.CLAMP));
            cv.drawRect(0, y - d24, getWidth(), y + Neon.dp(getContext(), 4), s);
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (sweep) syncLoop();
    }

    @Override protected void onDetachedFromWindow() {
        if (loop != null) { loop.cancel(); loop = null; }
        if (cache != null) { cache.recycle(); cache = null; }
        super.onDetachedFromWindow();
    }
}
