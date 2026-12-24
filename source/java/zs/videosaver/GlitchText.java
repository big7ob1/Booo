package zs.videosaver;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;

/**
 * v5.1 HUD logotype — occasional RGB-split glitch bursts: magenta halo,
 * x-jitter and a rare alpha flicker. One handler loop, attached only while
 * the view is on screen; resets itself clean on detach.
 */
public class GlitchText extends android.widget.TextView {

    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean bursting = false;
    private boolean attached = false;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!attached) return;
            if (bursting) {
                setTranslationX((float) (Math.random() * 6 - 3));
                setShadowLayer(6, 2.5f, 0, 0x99FF2E97);
                setAlpha(Math.random() < 0.12 ? 0.75f : 1f);
            } else {
                setTranslationX(0);
                setShadowLayer(0, 0, 0, 0);
                setAlpha(1f);
            }
            if (bursting && Math.random() < 0.34) {
                bursting = false;
            } else if (!bursting && Math.random() < 0.12) {
                bursting = true;
            }
            h.postDelayed(this, bursting ? 90 : 2100 + (long) (Math.random() * 2600));
        }
    };

    public GlitchText(Context c) { super(c); }
    public GlitchText(Context c, AttributeSet a) { super(c, a); }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        h.post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        h.removeCallbacks(tick);
        setShadowLayer(0, 0, 0, 0);
        setTranslationX(0);
        setAlpha(1f);
        super.onDetachedFromWindow();
    }
}
