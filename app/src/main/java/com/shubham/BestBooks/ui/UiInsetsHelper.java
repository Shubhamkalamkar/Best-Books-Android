package com.shubham.BestBooks.ui;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Shared edge-to-edge window inset helpers so top app bars and bottom controls
 * never overlap the status bar or system navigation buttons on Android 15/16+.
 */
public final class UiInsetsHelper {

    private UiInsetsHelper() {
    }

    public static void enableEdgeToEdgeWithDarkHeader(Activity activity) {
        Window window = activity.getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);

        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller != null) {
            // White status bar icons over our blue header / splash background
            controller.setAppearanceLightStatusBars(false);
            int nightMask = activity.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            controller.setAppearanceLightNavigationBars(nightMask != Configuration.UI_MODE_NIGHT_YES);
        }
    }

    public static void tintToolbarIconsWhite(Toolbar toolbar) {
        Drawable overflow = toolbar.getOverflowIcon();
        if (overflow != null) {
            Drawable wrapped = DrawableCompat.wrap(overflow.mutate());
            DrawableCompat.setTint(wrapped, Color.WHITE);
            toolbar.setOverflowIcon(wrapped);
        }
    }

    public static void applyTopBarInsets(View appBar) {
        final int baseLeft = appBar.getPaddingLeft();
        final int baseTop = appBar.getPaddingTop();
        final int baseRight = appBar.getPaddingRight();
        final int baseBottom = appBar.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(appBar, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    baseLeft + insets.left,
                    baseTop + insets.top,
                    baseRight + insets.right,
                    baseBottom
            );
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(appBar);
    }

    public static void applyBottomPaddingInsets(View view) {
        final int baseLeft = view.getPaddingLeft();
        final int baseTop = view.getPaddingTop();
        final int baseRight = view.getPaddingRight();
        final int baseBottom = view.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    baseLeft + insets.left,
                    baseTop,
                    baseRight + insets.right,
                    baseBottom + insets.bottom
            );
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(view);
    }

    public static void applyBottomMarginInsets(View view) {
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        final int baseLeft = mlp.leftMargin;
        final int baseTop = mlp.topMargin;
        final int baseRight = mlp.rightMargin;
        final int baseBottom = mlp.bottomMargin;

        ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            ViewGroup.MarginLayoutParams current = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            current.setMargins(
                    baseLeft + insets.left,
                    baseTop,
                    baseRight + insets.right,
                    baseBottom + insets.bottom
            );
            v.setLayoutParams(current);
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(view);
    }
}
