package com.neta.zhaguotv.car;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import java.lang.reflect.Field;

final class CarWindowMode {
    private static final Field SPLIT_STATE = splitStateField();

    private CarWindowMode() {}

    static void fitContent(Window window, View root) {
        WindowCompat.setDecorFitsSystemWindows(window, false);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);
    }

    static boolean systemBarsOnly(Activity activity) {
        // 普通 Android 单窗口保留手动显隐系统栏的功能。
        return SPLIT_STATE == null && (Build.VERSION.SDK_INT < 24 || !activity.isInMultiWindowMode());
    }

    static boolean fillsDisplay(Activity activity) {
        // 哪吒关闭分屏后仍可能保留双栈；以当前屏幕上的实际窗口范围为准。
        if (Build.VERSION.SDK_INT >= 30) {
            WindowManager manager = activity.getWindowManager();
            return manager.getCurrentWindowMetrics().getBounds().equals(manager.getMaximumWindowMetrics().getBounds());
        }
        return Build.VERSION.SDK_INT < 24 || !activity.isInMultiWindowMode();
    }

    static void applySystemBars(Activity activity, boolean playbackFullscreen, boolean fullscreenRequested) {
        Window window = activity.getWindow();
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        if ((playbackFullscreen && fillsDisplay(activity)) || (fullscreenRequested && systemBarsOnly(activity))) {
            bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    static boolean setSplitState(Window window, boolean fullscreen) {
        if (SPLIT_STATE == null) return false;
        try {
            WindowManager.LayoutParams copy = new WindowManager.LayoutParams();
            copy.copyFrom(window.getAttributes());
            SPLIT_STATE.setInt(copy, fullscreen ? 1 : 0);
            window.setAttributes(copy);
            return true;
        } catch (IllegalAccessException | RuntimeException unsupported) {
            return false;
        }
    }

    private static Field splitStateField() {
        try {
            Field field = WindowManager.LayoutParams.class.getDeclaredField("splitState");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException | RuntimeException unsupported) {
            return null;
        }
    }
}
