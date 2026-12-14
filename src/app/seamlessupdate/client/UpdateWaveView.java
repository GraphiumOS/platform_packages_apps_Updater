package app.seamlessupdate.client;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

/**
 * Animated circular status & fluid wave progress indicator for the System Update screen.
 * <ul>
 *   <li>{@link Mode#CHECKING}: concentric expanding radar rings + orbiting sweep arc.</li>
 *   <li>{@link Mode#UP_TO_DATE}: breathing success halo + crisp checkmark emblem.</li>
 *   <li>{@link Mode#AVAILABLE}: subtle pulsing accent orb + download emblem.</li>
 *   <li>{@link Mode#PROGRESS}: layered dual-sine fluid wave filling 0..100% with rising
 *       translucent bubbles, circular outer progress track, and dual-contrast centered text.</li>
 *   <li>{@link Mode#DOWNLOADED}: calm full wave + package-ready emblem.</li>
 *   <li>{@link Mode#READY_TO_REBOOT}: glowing emerald halo + restart arrow emblem.</li>
 *   <li>{@link Mode#ERROR}: error-tinted ring + exclamation emblem.</li>
 * </ul>
 */
public class UpdateWaveView extends View {

    public enum Mode {
        CHECKING,
        UP_TO_DATE,
        AVAILABLE,
        PROGRESS,
        DOWNLOADED,
        READY_TO_REBOOT,
        ERROR
    }

    private Mode mMode = Mode.CHECKING;
    private float mTargetProgress = 0f;
    private float mDisplayProgress = 0f;
    private String mStageLabel = "";

    private float mPhase = 0f;
    private ValueAnimator mAnimator;

    private int mAccentColor;
    private int mAccentSoftColor;
    private int mOnAccentColor;
    private int mTrackColor;
    private int mCardBgColor;
    private int mSuccessColor;
    private int mErrorColor;
    private int mPrimaryTextColor;
    private int mSecondaryTextColor;

    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSubTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mClipPath = new Path();
    private final Path mWavePathFront = new Path();
    private final Path mWavePathBack = new Path();
    private final RectF mArcRect = new RectF();

    // Deterministic subtle rising bubbles for wave progress animation
    private static final float[] BUBBLE_X = {0.24f, 0.39f, 0.54f, 0.68f, 0.78f, 0.31f};
    private static final float[] BUBBLE_SPEED = {0.9f, 1.3f, 0.75f, 1.15f, 1.0f, 1.45f};
    private static final float[] BUBBLE_RADIUS_DP = {3.2f, 2.2f, 3.8f, 2.5f, 2.0f, 2.8f};
    private static final float[] BUBBLE_OFFSET = {0.0f, 0.25f, 0.52f, 0.73f, 0.14f, 0.61f};

    public UpdateWaveView(Context context) {
        this(context, null);
    }

    public UpdateWaveView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public UpdateWaveView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initColors(context);
        initPaints();
        initAnimator();
    }

    private void initColors(Context context) {
        mAccentColor = context.getColor(R.color.update_accent);
        mAccentSoftColor = context.getColor(R.color.update_accent_soft);
        mOnAccentColor = context.getColor(R.color.update_on_accent);
        mTrackColor = context.getColor(R.color.update_wave_track);
        mCardBgColor = context.getColor(R.color.update_card_bg);
        mSuccessColor = context.getColor(R.color.update_success);
        mErrorColor = context.getColor(R.color.update_error);

        TypedArray ta = context.obtainStyledAttributes(new int[]{
                android.R.attr.textColorPrimary,
                android.R.attr.textColorSecondary
        });
        mPrimaryTextColor = ta.getColor(0, Color.BLACK);
        mSecondaryTextColor = ta.getColor(1, Color.DKGRAY);
        ta.recycle();
    }

    private void initPaints() {
        mStrokePaint.setStyle(Paint.Style.STROKE);
        mStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        mStrokePaint.setStrokeJoin(Paint.Join.ROUND);

        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        mSubTextPaint.setTextAlign(Paint.Align.CENTER);
        mSubTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private void initAnimator() {
        mAnimator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
        mAnimator.setDuration(2400L);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.addUpdateListener(anim -> {
            mPhase = (float) anim.getAnimatedValue();
            // Smoothly ease display progress toward target
            float diff = mTargetProgress - mDisplayProgress;
            if (Math.abs(diff) < 0.002f) {
                mDisplayProgress = mTargetProgress;
            } else {
                mDisplayProgress += diff * 0.14f;
            }
            invalidate();
        });
    }

    public void setMode(Mode mode) {
        if (mMode != mode) {
            mMode = mode;
            if (mode == Mode.DOWNLOADED) {
                mTargetProgress = 1f;
            } else if (mode != Mode.PROGRESS) {
                mTargetProgress = 0f;
                mDisplayProgress = 0f;
            }
            invalidate();
        }
    }

    public void setProgress(int percent, @Nullable String stageLabel) {
        mTargetProgress = Math.max(0f, Math.min(100f, percent)) / 100f;
        mStageLabel = stageLabel != null ? stageLabel : "";
        invalidate();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mAnimator != null && !mAnimator.isRunning()) {
            mAnimator.start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mAnimator != null && mAnimator.isRunning()) {
            mAnimator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (mAnimator == null) return;
        if (visibility == VISIBLE && isAttachedToWindow()) {
            if (!mAnimator.isRunning()) mAnimator.start();
        } else {
            if (mAnimator.isRunning()) mAnimator.cancel();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) return;

        final float cx = w / 2f;
        final float cy = h / 2f;
        final float outerR = Math.min(w, h) / 2f - dp(8);

        switch (mMode) {
            case CHECKING:
                drawChecking(canvas, cx, cy, outerR);
                break;
            case UP_TO_DATE:
                drawBadgeOrb(canvas, cx, cy, outerR, mSuccessColor, true, false, false, false);
                break;
            case AVAILABLE:
                drawBadgeOrb(canvas, cx, cy, outerR, mAccentColor, false, true, false, false);
                break;
            case PROGRESS:
                drawWaveProgress(canvas, cx, cy, outerR, mDisplayProgress, false);
                break;
            case DOWNLOADED:
                drawWaveProgress(canvas, cx, cy, outerR, 1f, true);
                break;
            case READY_TO_REBOOT:
                drawBadgeOrb(canvas, cx, cy, outerR, mSuccessColor, false, false, true, false);
                break;
            case ERROR:
                drawBadgeOrb(canvas, cx, cy, outerR, mErrorColor, false, false, false, true);
                break;
        }
    }

    private void drawChecking(Canvas canvas, float cx, float cy, float r) {
        final float t = (float) (mPhase / (Math.PI * 2.0)); // 0..1

        // Two expanding radar ripples
        for (int i = 0; i < 2; i++) {
            float p = (t + i * 0.5f) % 1f;
            float ringR = r * (0.42f + 0.58f * p);
            int alpha = (int) (110 * (1f - p));
            mStrokePaint.setColor(withAlpha(mAccentColor, alpha));
            mStrokePaint.setStrokeWidth(dp(2.5f));
            canvas.drawCircle(cx, cy, ringR, mStrokePaint);
        }

        // Subtle base track circle
        final float coreR = r * 0.62f;
        mFillPaint.setColor(mCardBgColor);
        canvas.drawCircle(cx, cy, coreR, mFillPaint);

        mStrokePaint.setColor(mTrackColor);
        mStrokePaint.setStrokeWidth(dp(4.5f));
        canvas.drawCircle(cx, cy, coreR, mStrokePaint);

        // Orbiting progress sweep arc
        mArcRect.set(cx - coreR, cy - coreR, cx + coreR, cy + coreR);
        float startAngle = t * 360f - 90f;
        float sweepAngle = 105f + 45f * (float) Math.sin(mPhase);
        mStrokePaint.setColor(mAccentColor);
        mStrokePaint.setStrokeWidth(dp(5f));
        canvas.drawArc(mArcRect, startAngle, sweepAngle, false, mStrokePaint);

        // Inner soft glow + sync arrows / center dot
        float pulse = 0.92f + 0.08f * (float) Math.sin(mPhase * 2f);
        mFillPaint.setColor(withAlpha(mAccentColor, 34));
        canvas.drawCircle(cx, cy, coreR * 0.56f * pulse, mFillPaint);

        // Rotating dual sync arcs inside
        float innerR = coreR * 0.28f;
        mArcRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR);
        mStrokePaint.setColor(mAccentColor);
        mStrokePaint.setStrokeWidth(dp(3.2f));
        float innerRot = -t * 360f;
        canvas.drawArc(mArcRect, innerRot, 125f, false, mStrokePaint);
        canvas.drawArc(mArcRect, innerRot + 180f, 125f, false, mStrokePaint);
    }

    private void drawBadgeOrb(Canvas canvas, float cx, float cy, float r, int color,
            boolean checkmark, boolean download, boolean restart, boolean error) {
        final float pulse = 0.5f + 0.5f * (float) Math.sin(mPhase);

        // Breathing outer halo
        mFillPaint.setColor(withAlpha(color, (int) (18 + 16 * pulse)));
        canvas.drawCircle(cx, cy, r * (0.86f + 0.07f * pulse), mFillPaint);

        // Mid tinted ring
        final float coreR = r * 0.72f;
        mFillPaint.setColor(withAlpha(color, 34));
        canvas.drawCircle(cx, cy, coreR, mFillPaint);

        // Solid crisp border
        mStrokePaint.setColor(withAlpha(color, 180));
        mStrokePaint.setStrokeWidth(dp(3.5f));
        canvas.drawCircle(cx, cy, coreR, mStrokePaint);

        // Center icon
        mStrokePaint.setColor(color);
        mStrokePaint.setStrokeWidth(dp(4.8f));
        final float s = coreR * 0.42f;

        if (checkmark) {
            Path p = new Path();
            p.moveTo(cx - s * 0.85f, cy + s * 0.05f);
            p.lineTo(cx - s * 0.2f, cy + s * 0.68f);
            p.lineTo(cx + s * 0.92f, cy - s * 0.58f);
            canvas.drawPath(p, mStrokePaint);
        } else if (download) {
            float bob = dp(2.5f) * (float) Math.sin(mPhase);
            // Vertical shaft + chevron
            canvas.drawLine(cx, cy - s * 0.85f + bob, cx, cy + s * 0.42f + bob, mStrokePaint);
            Path chev = new Path();
            chev.moveTo(cx - s * 0.58f, cy - s * 0.02f + bob);
            chev.lineTo(cx, cy + s * 0.54f + bob);
            chev.lineTo(cx + s * 0.58f, cy - s * 0.02f + bob);
            canvas.drawPath(chev, mStrokePaint);
            // Tray line
            canvas.drawLine(cx - s * 0.72f, cy + s * 0.88f, cx + s * 0.72f, cy + s * 0.88f, mStrokePaint);
        } else if (restart) {
            float arcR = s * 0.88f;
            mArcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR);
            canvas.drawArc(mArcRect, -55f, 295f, false, mStrokePaint);
            // Arrowhead at top-right of the arc
            float ax = cx + arcR * (float) Math.cos(Math.toRadians(-55));
            float ay = cy + arcR * (float) Math.sin(Math.toRadians(-55));
            Path arrow = new Path();
            arrow.moveTo(ax - dp(10), ay - dp(2));
            arrow.lineTo(ax + dp(1), ay + dp(1));
            arrow.lineTo(ax - dp(3), ay - dp(11));
            canvas.drawPath(arrow, mStrokePaint);
        } else if (error) {
            canvas.drawLine(cx, cy - s * 0.78f, cx, cy + s * 0.18f, mStrokePaint);
            mFillPaint.setColor(color);
            canvas.drawCircle(cx, cy + s * 0.68f, dp(3.2f), mFillPaint);
        }
    }

    private void drawWaveProgress(Canvas canvas, float cx, float cy, float r,
            float progress, boolean downloaded) {
        final float tankR = r * 0.82f;
        final float progressRingR = r * 0.93f;

        // Outer subtle track ring
        mStrokePaint.setColor(mTrackColor);
        mStrokePaint.setStrokeWidth(dp(4.5f));
        canvas.drawCircle(cx, cy, progressRingR, mStrokePaint);

        // Outer circular progress arc
        mArcRect.set(cx - progressRingR, cy - progressRingR, cx + progressRingR, cy + progressRingR);
        mStrokePaint.setColor(downloaded ? mSuccessColor : mAccentColor);
        mStrokePaint.setStrokeWidth(dp(5f));
        canvas.drawArc(mArcRect, -90f, 360f * progress, false, mStrokePaint);

        // Circular tank background
        mFillPaint.setColor(mCardBgColor);
        canvas.drawCircle(cx, cy, tankR, mFillPaint);

        // Compute fluid baseline inside the circle
        final float top = cy - tankR;
        final float bottom = cy + tankR;
        final float diameter = tankR * 2f;
        final float waterY = bottom - diameter * Math.max(0.04f, Math.min(1.04f, progress));
        final float waveAmp = downloaded ? dp(3.5f) : dp(7.5f) * (1f - 0.5f * Math.abs(progress - 0.5f) * 2f + 0.35f);

        // Build back & front wave paths
        buildWavePath(mWavePathBack, cx - tankR, cx + tankR, bottom, waterY - dp(1.5f),
                waveAmp * 0.85f, 1.35f, mPhase + 2.1f);
        buildWavePath(mWavePathFront, cx - tankR, cx + tankR, bottom, waterY,
                waveAmp, 1.65f, -mPhase * 1.3f);

        final int waveColor = downloaded ? mSuccessColor : mAccentColor;

        // Clip inside circle tank
        mClipPath.reset();
        mClipPath.addCircle(cx, cy, tankR - dp(1), Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(mClipPath);

        // Back wave (translucent)
        mFillPaint.setColor(withAlpha(waveColor, 95));
        canvas.drawPath(mWavePathBack, mFillPaint);

        // Front wave (rich solid accent)
        mFillPaint.setColor(withAlpha(waveColor, 228));
        canvas.drawPath(mWavePathFront, mFillPaint);

        // Rising bubbles inside fluid
        if (!downloaded && progress > 0.08f) {
            final float t = (float) (mPhase / (Math.PI * 2.0));
            mFillPaint.setColor(withAlpha(Color.WHITE, 90));
            for (int i = 0; i < BUBBLE_X.length; i++) {
                float bt = (t * BUBBLE_SPEED[i] + BUBBLE_OFFSET[i]) % 1f;
                float bx = (cx - tankR) + diameter * BUBBLE_X[i] + dp(3) * (float) Math.sin(mPhase + i);
                float by = bottom - bt * (bottom - waterY);
                if (by > waterY + dp(6)) {
                    canvas.drawCircle(bx, by, dp(BUBBLE_RADIUS_DP[i]), mFillPaint);
                }
            }
        }

        // Draw centered text/icon with dual contrast (above wave vs submerged in wave!)
        if (downloaded) {
            // White checkmark centered over the full calm emerald wave
            mStrokePaint.setColor(Color.WHITE);
            mStrokePaint.setStrokeWidth(dp(5f));
            float s = tankR * 0.32f;
            Path check = new Path();
            check.moveTo(cx - s * 0.85f, cy + s * 0.05f);
            check.lineTo(cx - s * 0.2f, cy + s * 0.68f);
            check.lineTo(cx + s * 0.92f, cy - s * 0.58f);
            canvas.drawPath(check, mStrokePaint);
        } else {
            final String pctText = Math.round(progress * 100f) + "%";
            mTextPaint.setTextSize(dp(34));
            mSubTextPaint.setTextSize(dp(11));

            float pctY = cy + dp(6);
            float lblY = cy + dp(26);

            // Pass 1: primary text color everywhere (visible above the wave)
            mTextPaint.setColor(mPrimaryTextColor);
            mSubTextPaint.setColor(mSecondaryTextColor);
            canvas.drawText(pctText, cx, pctY, mTextPaint);
            if (!mStageLabel.isEmpty()) {
                canvas.drawText(mStageLabel, cx, lblY, mSubTextPaint);
            }

            // Pass 2: clip to front wave and overdraw in high-contrast on-accent color!
            canvas.save();
            canvas.clipPath(mWavePathFront);
            mTextPaint.setColor(mOnAccentColor);
            mSubTextPaint.setColor(withAlpha(mOnAccentColor, 220));
            canvas.drawText(pctText, cx, pctY, mTextPaint);
            if (!mStageLabel.isEmpty()) {
                canvas.drawText(mStageLabel, cx, lblY, mSubTextPaint);
            }
            canvas.restore();
        }

        canvas.restoreToCount(save);

        // Subtle rim border around fluid orb
        mStrokePaint.setColor(withAlpha(waveColor, 70));
        mStrokePaint.setStrokeWidth(dp(1.5f));
        canvas.drawCircle(cx, cy, tankR, mStrokePaint);
    }

    private void buildWavePath(Path path, float left, float right, float bottom, float baseY,
            float amp, float cycles, float phase) {
        path.reset();
        final float width = right - left;
        final int steps = 40;
        path.moveTo(left, bottom);
        for (int i = 0; i <= steps; i++) {
            float frac = (float) i / steps;
            float x = left + frac * width;
            float y = baseY + amp * (float) Math.sin(frac * cycles * Math.PI * 2.0 + phase);
            path.lineTo(x, y);
        }
        path.lineTo(right, bottom);
        path.close();
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}
