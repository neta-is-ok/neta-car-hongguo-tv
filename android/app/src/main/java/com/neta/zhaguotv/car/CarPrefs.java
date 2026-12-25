package com.neta.zhaguotv.car;

import android.content.Context;
import android.content.SharedPreferences;

final class CarPrefs {
    static final int[] SIZES = {36, 42, 48, 54, 60};
    static final String[] SIZE_LABELS = {"最小 · 36", "小 · 42", "中 · 48", "大 · 54", "最大 · 60"};
    static final String SWC_ACTION = "hozon.intent.action.SWC_MEDIA_KEY";

    boolean steering, rightDouble;
    int sizeIndex, normalOpacity, playOpacity;
    String doubleTap, longPress;

    static SharedPreferences open(Context context) {
        return context.getSharedPreferences("car_controls", Context.MODE_PRIVATE);
    }

    CarPrefs(SharedPreferences values) {
        steering = values.getBoolean("steering", true);
        rightDouble = values.getBoolean("rightDouble", false);
        sizeIndex = values.getInt("sizeIndex", 2);
        normalOpacity = values.getInt("normalOpacity", 78);
        playOpacity = values.getInt("playOpacity", 16);
        doubleTap = values.getString("doubleTap", "back");
        longPress = values.getString("longPress", "exit");
    }

    void save(SharedPreferences values) {
        values.edit().putBoolean("steering", steering).putBoolean("rightDouble", rightDouble)
                .putInt("sizeIndex", sizeIndex).putInt("normalOpacity", normalOpacity).putInt("playOpacity", playOpacity)
                .putString("doubleTap", doubleTap).putString("longPress", longPress).apply();
    }
}
