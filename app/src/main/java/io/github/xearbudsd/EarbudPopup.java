package io.github.xearbudsd;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

final class EarbudPopup {
    private final Context context;
    private final WindowManager windows;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::dismiss;
    private LinearLayout visible;

    EarbudPopup(Context context) {
        android.view.Display display = context.getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY);
        this.context = context.createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windows = this.context.getSystemService(WindowManager.class);
    }

    boolean show(String model, boolean bonded, Runnable pair) {
        if (!Settings.canDrawOverlays(context) || context.getSystemService(KeyguardManager.class).isKeyguardLocked()) return false;
        dismiss();
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        boolean dark = (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        GradientDrawable background = new GradientDrawable();
        background.setColor(context.getColor(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_50));
        float radius = dp(28);
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        card.setBackground(background);
        int accent = context.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_700);
        android.view.View artwork = new android.view.View(context) {
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                canvas.scale(getWidth() / 100f, getHeight() / 100f);
                ink.setColor(context.getColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_100));
                canvas.drawCircle(50, 50, 48, ink);
                ink.setColor(accent);
                for (int side : new int[]{-1, 1}) {
                    canvas.save();
                    canvas.translate(50 + side * 16, 48);
                    canvas.rotate(-side * 12);
                    canvas.drawRoundRect(-4, -5, 4, 24, 4, 4, ink);
                    canvas.drawOval(-10, -16, 10, 4, ink);
                    canvas.restore();
                }
            }
        };
        artwork.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.Bitmap product = null;
        if ("Xiaomi Buds 3".equals(model)) {
            try (java.io.InputStream stream = context.getAssets().open("buds3.png")) {
                product = android.graphics.BitmapFactory.decodeStream(stream);
            } catch (java.io.IOException missing) {
                // Public builds use the built-in illustration.
            }
        }
        if (product != null) {
            android.widget.ImageView photo = new android.widget.ImageView(context);
            photo.setImageBitmap(product);
            photo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            photo.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            card.addView(photo, -1, dp(168));
        } else {
            card.addView(artwork, dp(112), dp(112));
        }
        TextView title = label(model, 22, context.getColor(dark ? android.R.color.system_neutral1_50 : android.R.color.system_neutral1_900));
        title.setPadding(0, dp(12), 0, dp(4));
        title.setGravity(Gravity.CENTER);
        card.addView(title);
        card.addView(label(bonded ? "Paired earbuds nearby" : "Earbuds detected nearby", 15,
                context.getColor(dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700)));
        android.widget.Button done = new android.widget.Button(context);
        done.setText(pair == null ? "Done" : "Pair");
        done.setAllCaps(false);
        done.setMinHeight(dp(48));
        done.setTextColor(context.getColor(dark ? android.R.color.system_accent1_900 : android.R.color.system_accent1_0));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(accent);
        pill.setCornerRadius(dp(48));
        done.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(dark ? 0x24000000 : 0x24ffffff), pill, null));
        done.setOnClickListener(v -> {
            dismiss();
            if (pair != null) pair.run();
        });
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-1, -2);
        action.topMargin = dp(24);
        card.addView(done, action);
        int width = Math.min(dp(640), windows.getCurrentWindowMetrics().getBounds().width());
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        try {
            windows.addView(card, params);
        } catch (WindowManager.BadTokenException | SecurityException unavailable) {
            return false;
        }
        visible = card;
        android.view.accessibility.AccessibilityManager accessibility = context.getSystemService(android.view.accessibility.AccessibilityManager.class);
        handler.postDelayed(timeout, accessibility.getRecommendedTimeoutMillis(10000,
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT
                        | android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS));
        return true;
    }

    void dismiss() {
        handler.removeCallbacks(timeout);
        if (visible != null) windows.removeViewImmediate(visible);
        visible = null;
    }

    private TextView label(String text, int sp, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(sp);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
