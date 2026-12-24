package zs.videosaver;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.View;

/**
 * v5.1 empty-state radar: concentric rings, a rotating sweep wedge and a blip
 * that lights up as the beam passes it. Loops only while attached.
 */
public class RadarView extends View {

    private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBeam = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBlip = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float phase = 0f;   // 0..360
    private ObjectAnimator loop;

    public RadarView(Context c) { super(c); init(); }
    public RadarView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        pRing.setStyle(Paint.Style.STROKE);
        pRing.setStrokeWidth(1);
        pRing.setColor(0x33223258);
        pBeam.setStyle(Paint.Style.FILL_AND_STROKE);
        pBlip.setStyle(Paint.Style.FILL);
        pBlip.setColor(Neon.LIME);
    }

    /** Animator target. */
    @SuppressWarnings("unused")
    public void setPhase(float v) {
        phase = v;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (loop == null && isAttachedToWindow()) {
            loop = ObjectAnimator.ofFloat(this, "phase", 0f, 360f);
            loop.setDuration(2600);
            loop.setRepeatCount(ValueAnimator.INFINITE);
            loop.setRepeatMode(ValueAnimator.RESTART);
            loop.addUpdateListener(a -> invalidate());
            loop.start();
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (loop != null) { loop.cancel(); loop = null; }
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 2;
        float rr = r * 0.34f;
        float r3 = r * 0.62f;

        cv.drawCircle(cx, cy, rr, pRing);
        cv.drawCircle(cx, cy, r3, pRing);
        cv.drawCircle(cx, cy, r, pRing);
        cv.drawCircle(cx, cy, 3, pRing);

        pBeam.setShader(new SweepGradient(cx, cy, new int[]{
                0x0000E5FF, 0x0000E5FF, 0x2E00E5FF}, new float[]{0.86f, 0.96f, 1f}));
        cv.save();
        cv.rotate(phase, cx, cy);
        cv.drawCircle(cx, cy, r, pBeam);
        cv.restore();

        // blip at 40° — lights as the beam sweeps past
        double blip = Math.toRadians(40);
        float bx = cx + (float) Math.cos(blip) * r * 0.62f;
        float by = cy + (float) Math.sin(blip) * r * 0.62f;
        float dist = Math.abs(((phase - 40f) % 360f + 360f) % 360f);
        dist = Math.min(dist, 360f - dist);
        pBlip.setAlpha(Math.round(255f * Math.max(0.15f, 1f - dist / 70f)));
        cv.drawCircle(bx, by, Neon.dp(getContext(), 2.5f), pBlip);
    }
}
