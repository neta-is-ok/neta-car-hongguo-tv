package com.neta.zhaguotv.car;

import android.app.Activity;
import android.view.Window;
import android.view.WindowManager;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import java.lang.reflect.Field;

public final class CarWindowMode {
    private static final Field SPLIT_STATE = splitStateField();

    private CarWindowMode() {}

    public static boolean apply(Activity activity, boolean fullscreen) {
        Window window = activity.getWindow();
        boolean oem = setSplitState(window, fullscreen);
        WindowCompat.setDecorFitsSystemWindows(window, !fullscreen);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        if (fullscreen) {
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            bars.show(WindowInsetsCompat.Type.systemBars());
        }
        return oem;
    }

    static boolean setSplitState(Window window, boolean fullscreen) {
        if (SPLIT_STATE == null) return false;
        try {
            WindowManager.LayoutParams attributes = window.getAttributes();
            int mode = fullscreen ? 1 : 0;
            if (SPLIT_STATE.getInt(attributes) != mode) {
                WindowManager.LayoutParams copy = new WindowManager.LayoutParams();
                copy.copyFrom(attributes);
                SPLIT_STATE.setInt(copy, mode);
                window.setAttributes(copy);
            }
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
