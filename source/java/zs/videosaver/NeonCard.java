package zs.videosaver;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.LinearLayout;

/**
 * v5.1 neon card — "المستطيل اللي فيه حركات": glass body + neon hairline +
 * HUD corner brackets + an optional bright light that travels along the
 * border + a press-glow. Everything a plain rectangle was missing.
 */
public class NeonCard extends LinearLayout {

    private int accent = Neon.CYAN;
    private boolean sweep = false;
    private boolean brackets = false;
    @SuppressWarnings("unused")
    private float phase = 0f;
    private ObjectAnimator loop;

    private final Paint pLight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBracket = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path borderPath = new Path();
    private PathMeasure pm;
    private final Path seg = new Path();
    private final android.graphics.drawable.GradientDrawable body;

    public NeonCard(Context c) { super(c); body = Neon.panel(getContext(), Neon.PANEL, 0x2E223258, 16); setup(); }
    public NeonCard(Context c, AttributeSet a) {
        super(c, a);
        body = Neon.panel(getContext(), Neon.PANEL, 0x2E223258, 16);
        setup();
    }

    private void setup() {
        setWillNotDraw(false);
        setOrientation(VERTICAL);
        setBackground(body);
        pLight.setStyle(Paint.Style.STROKE);
        pLight.setStrokeCap(Paint.Cap.ROUND);
        pHalo.setStyle(Paint.Style.STROKE);
        pHalo.setStrokeCap(Paint.Cap.ROUND);
        pHalo.setMaskFilter(new BlurMaskFilter(
                Neon.dp(getContext(), 4), BlurMaskFilter.Blur.NORMAL));
        pBracket.setStyle(Paint.Style.STROKE);
        pBracket.setStrokeCap(Paint.Cap.ROUND);
    }

    /** Re-skin the glass body (fill). */
    public void setBodyFill(int color) {
        body.setColor(color);
        invalidate();
    }

    public void setSweepOn(boolean s) {
        sweep = s;
        // the halo pass draws with a blur mask filter — software layer needed
        setLayerType(s ? LAYER_TYPE_SOFTWARE : LAYER_TYPE_HARDWARE, null);
        syncLoop();
        invalidate();
    }
    public void setBrackets(boolean b) { brackets = b; invalidate(); }
    public void setAccent(int c) { accent = c; invalidate(); }

    /** Animator target. */
    @SuppressWarnings("unused")
    public void setPhase(float v) { phase = v; }

    private void syncLoop() {
        if (sweep && loop == null && isAttachedToWindow()) {
            loop = ObjectAnimator.ofFloat(this, "phase", 0f, 1f);
            loop.setDuration(5200);
            loop.setRepeatCount(ValueAnimator.INFINITE);
            loop.setRepeatMode(ValueAnimator.RESTART);
            loop.addUpdateListener(a -> invalidate());
            loop.start();
        } else if (!sweep && loop != null) {
            loop.cancel();
            loop = null;
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (sweep) syncLoop();
    }

    @Override protected void onDetachedFromWindow() {
        if (loop != null) { loop.cancel(); loop = null; }
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        borderPath.reset();
        float r = Neon.dp(getContext(), 16);
        borderPath.addRoundRect(0.5f, 0.5f, Math.max(w - 0.5f, 1), Math.max(h - 0.5f, 1),
                r, r, Path.Direction.CW);
        pm = new PathMeasure(borderPath, false);
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d3 = Neon.dp(getContext(), 3);
        if (brackets) {
            pBracket.setStrokeWidth(2.4f);
            pBracket.setColor(accent);
            float in = d3, len = Neon.dp(getContext(), 11);
            // four HUD corner brackets
            cv.drawLine(in, in + len, in, in, pBracket);
            cv.drawLine(in, in, in + len, in, pBracket);
            cv.drawLine(w - in - len, in, w - in, in, pBracket);
            cv.drawLine(w - in, in, w - in, in + len, pBracket);
            cv.drawLine(w - in, h - in - len, w - in, h - in, pBracket);
            cv.drawLine(w - in - len, h - in, w - in, h - in, pBracket);
            cv.drawLine(in, h - in, in + len, h - in, pBracket);
            cv.drawLine(in, h - in - len, in, h - in, pBracket);
        }
        if (sweep && pm != null) {
            float len = pm.getLength();
            float segLen = Math.min(len * 0.3f, Neon.dp(getContext(), 130));
            float start = phase * len;
            seg.reset();
            pm.getSegment(start, Math.min(len, start + segLen), seg, true);
            pHalo.setStrokeWidth(d3 * 1.6f);
            pHalo.setColor(0x5500E5FF);
            pLight.setStrokeWidth(d3 * 0.7f);
            pLight.setColor(0xD800E5FF);
            cv.drawPath(seg, pHalo);
            cv.drawPath(seg, pLight);
        }
    }

    /** Press feedback: hairline brightens + the card dips a hair. */
    @Override public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                Neon.haptic(this);
                animate().scaleX(0.988f).scaleY(0.988f).setDuration(70).start();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                break;
        }
        return super.onTouchEvent(ev);
    }
}
