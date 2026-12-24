package zs.videosaver;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * v5.1 cyberpunk loader — the professional progress bar: gradient fill,
 * marching diagonal stripes, glowing head dot, and an indeterminate comet
 * mode. Pure framework; the stripe/comet loop runs only while the bar is
 * attached and has something to show, and cancels on detach.
 */
public class CyberBar extends View {

    private final Paint pTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStripe = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHead = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clip = new Path();

    private float prog = 0f;      // target progress 0..1
    private float shown = 0f;     // animated displayed progress
    private boolean indet = false;
    private float phase = 0f;     // stripe / comet phase 0..1
    private ObjectAnimator loop;
    private ValueAnimator anim;
    private int accent = Neon.CYAN;
    private int segW = 0;         // stripe loop length (px), cached

    public CyberBar(Context c) { super(c); init(); }
    public CyberBar(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        pTrack.setStyle(Paint.Style.FILL);
        pTrack.setColor(0xFF101B36);
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeWidth(1);
        pLine.setColor(Neon.LINE);
        pStripe.setStyle(Paint.Style.STROKE);
        pStripe.setColor(0x3300E5FF);
        pGlow.setStyle(Paint.Style.STROKE);
        pGlow.setMaskFilter(new BlurMaskFilter(
                Neon.dp(getContext(), 3), BlurMaskFilter.Blur.NORMAL));
        pHead.setStyle(Paint.Style.FILL);
        setLayerType(LAYER_TYPE_SOFTWARE, null); // glow pass needs it
    }

    public void setAccent(int color) { accent = color; invalidate(); }

    /** Indeterminate comet mode. */
    public void setIndeterminate(boolean ind) {
        indet = ind;
        syncLoop();
        invalidate();
    }

    public boolean isIndeterminate() { return indet; }

    /** Determinate progress, 0..100 (same contract as ProgressBar). */
    public void setProgress(int p) {
        indet = false;
        final float t = Math.max(0f, Math.min(1f, p / 100f));
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, t);
        anim.setDuration(240);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
        syncLoop();
    }

    public int getProgressValue() { return Math.round(shown * 100); }

    /** Animator target — drives the marching stripes / comet. */
    @SuppressWarnings("unused")
    public void setPhase(float v) { phase = v; }

    private void syncLoop() {
        boolean need = indet || shown > 0.004f;
        if (need && loop == null && isAttachedToWindow()) {
            loop = ObjectAnimator.ofFloat(this, "phase", 0f, 1f);
            loop.setDuration(900);
            loop.setRepeatCount(ValueAnimator.INFINITE);
            loop.setRepeatMode(ValueAnimator.RESTART);
            loop.addUpdateListener(a -> invalidate());
            loop.start();
        } else if (!need && loop != null) {
            loop.cancel();
            loop = null;
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncLoop();
    }

    @Override protected void onDetachedFromWindow() {
        if (loop != null) { loop.cancel(); loop = null; }
        if (anim != null) { anim.cancel(); anim = null; }
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas cv) {
        float h = getHeight();
        float w = getWidth();
        if (h <= 0 || w <= 0) return;
        if (segW == 0) segW = Math.max(2, Neon.dp(getContext(), 12));
        float r = h / 2f;
        rect.set(0, 0, w, h);
        cv.drawRoundRect(rect, r, r, pTrack);
        cv.drawRoundRect(rect, r, r, pLine);

        if (indet) {
            // comet sweeping left → right, head glowing
            float seg = w * 0.34f;
            float x = -seg + (w + seg) * phase;
            LinearGradient lg = new LinearGradient(x, 0, x + seg, 0,
                    new int[]{0x0000E5FF, accent, 0x0000E5FF}, null, Shader.TileMode.CLAMP);
            pFill.setShader(lg);
            rect.set(0, 0, w, h);
            cv.drawRoundRect(rect, r, r, pFill);
            pFill.setShader(null);
            float hx = Math.max(r, Math.min(w - r, x + seg));
            cv.drawCircle(hx, h / 2f, r * 1.35f, pGlow);
            pHead.setColor(accent);
            cv.drawCircle(hx, h / 2f, r * 0.7f, pHead);
        } else if (shown > 0f) {
            float fw = Math.max(h, w * shown);
            rect.set(0, 0, fw, h);
            LinearGradient lg = new LinearGradient(0, 0, fw, h,
                    new int[]{accent, 0xFF7DD3FC}, null, Shader.TileMode.CLAMP);
            pFill.setShader(lg);
            cv.drawRoundRect(rect, r, r, pFill);
            pFill.setShader(null);
            // marching stripes, clipped inside the fill
            clip.reset();
            clip.addRoundRect(rect, r, r, Path.Direction.CW);
            int save = cv.save();
            cv.clipPath(clip);
            pStripe.setStrokeWidth(Math.max(1, Neon.dp(getContext(), 1.6f) / 2f));
            float off = phase * segW;
            for (float x = -h + off; x < fw + h; x += segW / 2f) {
                cv.drawLine(x, h + 2, x + h, -2, pStripe);
            }
            cv.restoreToCount(save);
            // glowing head at the fill edge
            float hx = fw - r;
            pGlow.setColor(accent);
            cv.drawCircle(hx, h / 2f, r * 1.5f, pGlow);
            pHead.setColor(0xFFFFFFFF);
            cv.drawCircle(hx, h / 2f, r * 0.5f, pHead);
        }
    }
}
