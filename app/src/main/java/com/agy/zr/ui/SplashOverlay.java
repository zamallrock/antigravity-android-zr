package com.agy.zr.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.agy.zr.BuildConfig;

/** High-contrast native startup and error-recovery overlay shown until the first React paint. */
public final class SplashOverlay extends LinearLayout {

    private final TextView statusText;
    private final ProgressBar progress;
    private final LinearLayout errorActions;

    public SplashOverlay(Context context, Runnable onRetry, Runnable onShowLogs) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(Color.parseColor("#0E1117"));
        int pad = dp(28);
        setPadding(pad, pad, pad, pad);
        setClickable(true);
        setFocusable(true);

        ImageView mark = new ImageView(context);
        mark.setImageResource(com.agy.zr.R.drawable.zr_splash_logo);
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(18));
            }
        });
        mark.setClipToOutline(true);
        LayoutParams markLp = new LayoutParams(dp(84), dp(84));
        markLp.gravity = Gravity.CENTER_HORIZONTAL;
        addView(mark, markLp);

        TextView title = new TextView(context);
        title.setText(BuildConfig.APP_NAME);
        title.setTextColor(Color.parseColor("#F0F6FC"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        title.setGravity(Gravity.CENTER);
        LayoutParams titleLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(8);
        addView(title, titleLp);

        TextView version = new TextView(context);
        version.setText("v" + BuildConfig.VERSION_NAME + " (Unofficial)");
        version.setTextColor(Color.parseColor("#9BA4B5"));
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        version.setGravity(Gravity.CENTER);
        LayoutParams verLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        verLp.topMargin = dp(4);
        addView(version, verLp);

        progress = new ProgressBar(context);
        LayoutParams progLp = new LayoutParams(dp(36), dp(36));
        progLp.topMargin = dp(24);
        addView(progress, progLp);

        statusText = new TextView(context);
        statusText.setText("Starting engine...");
        statusText.setTextColor(Color.parseColor("#D0D7DE"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusText.setGravity(Gravity.CENTER);
        LayoutParams stLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(16);
        addView(statusText, stLp);

        errorActions = new LinearLayout(context);
        errorActions.setOrientation(HORIZONTAL);
        errorActions.setGravity(Gravity.CENTER);
        errorActions.setVisibility(View.GONE);
        LayoutParams actLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(20);
        addView(errorActions, actLp);

        Button retryBtn = makeButton(context, "Retry", "#38BDF8", "#0E1117");
        retryBtn.setOnClickListener(v -> {
            showLoading("Restarting engine...");
            if (onRetry != null) onRetry.run();
        });
        errorActions.addView(retryBtn);

        Button logsBtn = makeButton(context, "View Log", "#21262D", "#F0F6FC");
        LayoutParams logLp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(48));
        logLp.leftMargin = dp(12);
        logsBtn.setOnClickListener(v -> {
            if (onShowLogs != null) onShowLogs.run();
        });
        errorActions.addView(logsBtn, logLp);
    }

    public void showLoading(String message) {
        setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        errorActions.setVisibility(View.GONE);
        statusText.setTextColor(Color.parseColor("#D0D7DE"));
        statusText.setText(message);
    }

    public void showError(String message) {
        setVisibility(View.VISIBLE);
        progress.setVisibility(View.GONE);
        errorActions.setVisibility(View.VISIBLE);
        statusText.setTextColor(Color.parseColor("#FCA5A5"));
        statusText.setText(message);
    }

    public void dismiss() {
        setVisibility(View.GONE);
    }

    private Button makeButton(Context ctx, String label, String bgHex, String fgHex) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(fgHex));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(10));
        b.setBackground(gd);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
