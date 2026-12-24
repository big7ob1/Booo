package zs.videosaver;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * v5.1 bubble halo — two counter-rotating dashed neon arcs plus four static
 * ticks. Runs only while attached; both loops cancel on detach.
 */
public class CyberRing extends View {

    private final Paint pA = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pB = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float rotA = 0f;
    private float rotB = 0f;
    private ObjectAnimator loopA, loopB;

    public CyberRing(Context c) { super(c); init(); }
    public CyberRing(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        float d = getResources().getDisplayMetrics().density;
        pA.setStyle(Paint.Style.STROKE);
        pA.setStrokeWidth(2f * d);
        pA.setColor(0x5A00E5FF);
        pA.setShadowLayer(4f * d, 0, 0, 0x6600E5FF);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        pB.setStyle(Paint.Style.STROKE);
        pB.setStrokeWidth(1.5f * d);
        pB.setColor(0x4DFF2E97);
        pTick.setStyle(Paint.Style.STROKE);
        pTick.setStrokeWidth(2f * d);
        pTick.setStrokeCap(Paint.Cap.ROUND);
        pTick.setColor(0x4400E5FF);
    }

    /** Animator targets. */
    @SuppressWarnings("unused")
    public void setRotA(float v) { rotA = v; invalidate(); }
    @SuppressWarnings("unused")
    public void setRotB(float v) { rotB = v; invalidate(); }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (loopA == null) {
            loopA = ObjectAnimator.ofFloat(this, "rotA", 0f, 360f);
            loopA.setDuration(6000);
            loopA.setRepeatCount(ValueAnimator.INFINITE);
            loopA.addUpdateListener(a -> invalidate());
            loopA.start();
            loopB = ObjectAnimator.ofFloat(this, "rotB", 360f, 0f);
            loopB.setDuration(9500);
            loopB.setRepeatCount(ValueAnimator.INFINITE);
            loopB.addUpdateListener(a -> { /* invalidation driven by loopA */ });
            loopB.start();
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (loopA != null) { loopA.cancel(); loopA = null; }
        if (loopB != null) { loopB.cancel(); loopB = null; }
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - Neon.dp(getContext(), 2);
        float dp2 = Neon.dp(getContext(), 2);
        float dp5 = Neon.dp(getContext(), 5);

        pA.setPathEffect(new android.graphics.DashPathEffect(
                new float[]{Neon.dp(getContext(), 7), Neon.dp(getContext(), 6)}, 0));
        pB.setPathEffect(new android.graphics.DashPathEffect(
                new float[]{Neon.dp(getContext(), 4), Neon.dp(getContext(), 7)}, 0));

        cv.save();
        cv.rotate(rotA, cx, cy);
        cv.drawArc(cx - r, cy - r, cx + r, cy + r, 0, 118, false, pA);
        cv.restore();

        float r2 = r - dp2 * 2;
        cv.save();
        cv.rotate(rotB, cx, cy);
        cv.drawArc(cx - r2, cy - r2, cx + r2, cy + r2, 180, 96, false, pB);
        cv.restore();

        // four ticks at the diagonals
        for (int i = 0; i < 4; i++) {
            double ang = Math.toRadians(45 + i * 90);
            float x1 = cx + (float) Math.cos(ang) * (r + dp2);
            float y1 = cy + (float) Math.sin(ang) * (r + dp2);
            float x2 = cx + (float) Math.cos(ang) * (r + dp5);
            float y2 = cy + (float) Math.sin(ang) * (r + dp5);
            cv.drawLine(x1, y1, x2, y2, pTick);
        }
    }
}
