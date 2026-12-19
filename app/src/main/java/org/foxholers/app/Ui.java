package org.foxholers.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared visual tokens and small view helpers for the Network Instrument design. */
final class Ui {
    private Ui() {}

    static final int BG = 0xff0b0d0c;
    static final int SURFACE = 0xff121513;
    static final int SURFACE_2 = 0xff171b18;
    static final int BORDER = 0xff242a25;
    static final int TEXT = 0xfff4f7f3;
    static final int TEXT_2 = 0xffa3ada5;
    static final int TEXT_3 = 0xff8a938c;
    static final int ACCENT = 0xffc6ff7a;
    static final int ACCENT_PRESS = 0xffb4f06a;
    static final int ON_ACCENT = 0xff0b0d0c;
    static final int WARNING = 0xffffc857;
    static final int DANGER = 0xffff6b5e;

    static final int R_CONTROL = 8;
    static final int R_CARD = 8;
    static final int R_DIALOG = 16;
    static final int R_SHEET = 20;

    private static Typeface sans, sansMedium, sansBold, mono, monoMedium;

    static Typeface sans(Context context) {
        if (sans == null) sans = context.getResources().getFont(R.font.space_grotesk_regular);
        return sans;
    }

    static Typeface sansMedium(Context context) {
        if (sansMedium == null) sansMedium = context.getResources().getFont(R.font.space_grotesk_medium);
        return sansMedium;
    }

    static Typeface sansBold(Context context) {
        if (sansBold == null) sansBold = context.getResources().getFont(R.font.space_grotesk_bold);
        return sansBold;
    }

    static Typeface mono(Context context) {
        if (mono == null) mono = context.getResources().getFont(R.font.ibm_plex_mono_regular);
        return mono;
    }

    static Typeface monoMedium(Context context) {
        if (monoMedium == null) monoMedium = context.getResources().getFont(R.font.ibm_plex_mono_medium);
        return monoMedium;
    }

    static void theme(Activity activity) {
        activity.getWindow().setStatusBarColor(BG);
        activity.getWindow().setNavigationBarColor(BG);
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static LinearLayout column(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    static LinearLayout row(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return view;
    }

    static LinearLayout.LayoutParams size(Context context, int widthDp, int heightDp) {
        return new LinearLayout.LayoutParams(
            widthDp < 0 ? widthDp : dp(context, widthDp),
            heightDp < 0 ? heightDp : dp(context, heightDp));
    }

    static GradientDrawable shape(Context context, int color, int border, int radiusDp) {
        return shape(context, color, border, radiusDp, 1);
    }

    static GradientDrawable shape(Context context, int color, int border, int radiusDp, int strokeDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        if (radiusDp == 999) drawable.setCornerRadius(9999f);
        else drawable.setCornerRadius(dp(context, radiusDp));
        if (border != Color.TRANSPARENT && strokeDp > 0) drawable.setStroke(dp(context, strokeDp), border);
        return drawable;
    }

    static GradientDrawable circle(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    static StateListDrawable focusBackground(Context context, int normal, int normalBorder,
                                             int focused, int focusedBorder, int radiusDp) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},
            shape(context, focused, focusedBorder, radiusDp, 2));
        states.addState(new int[]{android.R.attr.state_focused},
            shape(context, focused, focusedBorder, radiusDp, 2));
        states.addState(new int[]{}, shape(context, normal, normalBorder, radiusDp, 1));
        return states;
    }

    static TextView text(Context context, String value, float sp, Typeface typeface, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTypeface(typeface);
        view.setTextColor(color);
        return view;
    }

    static TextView micro(Context context, String label) {
        TextView view = text(context, label, 11, sansMedium(context), TEXT_3);
        view.setLetterSpacing(0.08f);
        return view;
    }

    static View divider(Context context) {
        View line = new View(context);
        line.setBackgroundColor(BORDER);
        return line;
    }

    /** Minimal pill switch used by Settings and other instrument surfaces. */
    static final class Toggle extends View {
        interface Listener {
            void onChanged(Toggle toggle, boolean checked);
        }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int trackWidth;
        private final int trackHeight;
        private final int inset;
        private final int thumbRadius;
        private final float strokeWidth;
        private boolean checked;
        private float progress;
        private Listener listener;
        private ValueAnimator animator;

        Toggle(Context context) {
            super(context);
            trackWidth = dp(context, 44);
            trackHeight = dp(context, 26);
            inset = dp(context, 3);
            thumbRadius = dp(context, 10);
            strokeWidth = dp(context, 1);
            setFocusable(true);
            setClickable(true);
            setWillNotDraw(false);
        }

        boolean isChecked() { return checked; }

        void setOnCheckedChangeListener(Listener value) { listener = value; }

        void setChecked(boolean value) {
            if (checked == value && (value ? progress == 1f : progress == 0f)) return;
            checked = value;
            float target = value ? 1f : 0f;
            if (animator != null) animator.cancel();
            if (isAttachedToWindow()) {
                animator = ValueAnimator.ofFloat(progress, target);
                animator.setDuration(140);
                animator.setInterpolator(new DecelerateInterpolator());
                animator.addUpdateListener(animation -> {
                    progress = (float) animation.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            } else {
                progress = target;
                invalidate();
            }
        }

        @Override public boolean performClick() {
            super.performClick();
            boolean next = !checked;
            setChecked(next);
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED);
            if (listener != null) listener.onChanged(this, next);
            return true;
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int size = dp(getContext(), 48);
            setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec));
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth();
            float height = getHeight();
            float left = (width - trackWidth) / 2f;
            float top = (height - trackHeight) / 2f;
            float radius = trackHeight / 2f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(blend(SURFACE_2, ACCENT, progress));
            canvas.drawRoundRect(left, top, left + trackWidth, top + trackHeight, radius, radius, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(isFocused() ? strokeWidth * 2f : strokeWidth);
            paint.setColor(isFocused() ? ACCENT : blend(BORDER, ACCENT, progress));
            canvas.drawRoundRect(left, top, left + trackWidth, top + trackHeight, radius, radius, paint);

            float travel = trackWidth - inset * 2f - thumbRadius * 2f;
            float cx = left + inset + thumbRadius + travel * progress;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(blend(TEXT_3, ON_ACCENT, progress));
            canvas.drawCircle(cx, height / 2f, thumbRadius, paint);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(checked);
        }

        @Override public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
            super.onInitializeAccessibilityEvent(event);
            event.setClassName("android.widget.Switch");
            event.setChecked(checked);
        }

        private static int blend(int from, int to, float amount) {
            float t = Math.max(0f, Math.min(1f, amount));
            int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
            int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
            int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
            int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
            return Color.argb(a, r, g, b);
        }
    }
}
