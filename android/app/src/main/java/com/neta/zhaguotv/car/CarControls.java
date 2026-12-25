package com.neta.zhaguotv.car;

import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import com.neta.zhaguotv.R;

public final class CarControls {
    public interface Host {
        void onCarBack();
        void onCarExit();
        void onCarUpdate();
        void onCarMediaCommand(String command);
        void restoreCarContentFocus();
        boolean isCarPlayerOpen();
        boolean isCarPlaying();
    }

    private static final long TAP_WINDOW_MS = 300;
    private static final long LONG_PRESS_MS = 650;
    private static final long EXIT_WINDOW_MS = 1800;
    private static final String FULLSCREEN = "fullscreen";
    private final Activity activity;
    private final Host host;
    private final SharedPreferences values;
    private final FrameLayout surface;
    private final FrameLayout layer;
    private final View button;
    private final LinearLayout menu;
    private final TextView mode, playbackMode;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private CarPrefs preferences, appearance;
    private Dialog dialog;
    private boolean registered, playing, playbackFullscreen, pendingTap, pendingRight, dragging, holding, pressed;
    private float positionX, positionY, downX, downY, downLeft, downTop;
    private long backUntil;
    private final Runnable tap = () -> { pendingTap = false; toggleMenu(); };
    private final Runnable hold = () -> {
        holding = true;
        cancelTap();
        action(preferences.longPress);
    };
    private final Runnable next = () -> { pendingRight = false; media("nextEpisode"); };
    private final BroadcastReceiver steering = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (CarPrefs.SWC_ACTION.equals(intent.getAction())) {
                steeringKey(intent.getIntExtra("KeyEvent.keyCode", KeyEvent.KEYCODE_UNKNOWN));
            }
        }
    };

    public static CarControls of(Activity activity) {
        View content = activity.findViewById(android.R.id.content);
        return content == null ? null : (CarControls) content.getTag(R.id.car_controls);
    }

    static void attach(Activity activity) {
        FrameLayout content = activity.findViewById(android.R.id.content);
        if (content != null && of(activity) == null) {
            content.setTag(R.id.car_controls, new CarControls(activity, content));
        }
    }

    private boolean fullscreenRequested() {
        return values.getBoolean(FULLSCREEN, false);
    }

    private boolean isFullscreen() {
        return CarWindowMode.systemBarsOnly(activity) ? fullscreenRequested() : CarWindowMode.fillsDisplay(activity);
    }

    private CarControls(Activity activity, FrameLayout surface) {
        this.activity = activity;
        this.surface = surface;
        CarWindowMode.fitContent(activity.getWindow(), surface);
        host = activity instanceof Host ? (Host) activity : null;
        values = CarPrefs.open(activity);
        preferences = new CarPrefs(values);
        appearance = preferences;
        positionX = values.getFloat("positionX", 0f);
        positionY = values.getFloat("positionY", .5f);
        touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();

        layer = new FrameLayout(activity) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN && isMenuOpen() &&
                        !hit(button, event.getX(), event.getY()) && !hit(menu, event.getX(), event.getY())) {
                    hideMenu();
                }
                return super.dispatchTouchEvent(event);
            }
        };
        layer.setClipChildren(false);
        button = new View(activity) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                float size = getWidth() - dp(8);
                float center = getWidth() / 2f;
                float start = (getWidth() - size) / 2f;
                paint.setColor(0xff1a1b20);
                canvas.drawRoundRect(start, start, start + size, start + size, size / 3, size / 3, paint);
                paint.setColor(isFocused() ? 0xffb3ceff : 0x38ffffff);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                canvas.drawRoundRect(start, start, start + size, start + size, size / 3, size / 3, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xff686970);
                canvas.drawCircle(center, center, size * .345f, paint);
                paint.setColor(0xfff5f5f6);
                canvas.drawCircle(center, center, size * .265f, paint);
            }

            @Override protected void drawableStateChanged() {
                super.drawableStateChanged();
                invalidate();
            }
        };
        button.setContentDescription("悬浮控制");
        button.setFocusable(true);
        button.setOnClickListener(view -> toggleMenu());
        button.setOnLongClickListener(view -> { action(preferences.longPress); return true; });
        button.setOnTouchListener(this::touch);
        button.setOnFocusChangeListener((view, focused) -> refreshOpacity());
        layer.addView(button, new FrameLayout.LayoutParams(0, 0));

        menu = new LinearLayout(activity);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(4), dp(4), dp(4), dp(4));
        menu.setBackground(panel(0xff191e28, 0x28ffffff, 13));
        menu.setElevation(dp(6));
        menu.setVisibility(View.GONE);
        row("返回", R.drawable.car_back, "back", false);
        mode = row("", R.drawable.car_expand, "mode", false);
        playbackMode = host == null ? null : row("全屏播放", R.drawable.car_playback_fullscreen, "playback-fullscreen", false);
        row("功能设置", R.drawable.car_tune, "settings", false);
        if (host != null) row("检查更新", R.drawable.car_update, "update", false);
        View divider = new View(activity);
        divider.setBackgroundColor(0x24ffffff);
        menu.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        row("退出", R.drawable.car_exit, "exit", true);
        layer.addView(menu, new FrameLayout.LayoutParams(dp(140), -2));
        surface.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        layer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> layoutControls());
        preview(preferences);
    }

    int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private GradientDrawable panel(int color, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private TextView row(String title, int icon, String action, boolean destructive) {
        TextView row = new TextView(activity);
        row.setText(title);
        row.setTextSize(14);
        row.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setTextColor(destructive ? 0xffffafa6 : 0xfff1f3f6);
        row.setPadding(dp(9), 0, dp(9), 0);
        android.graphics.drawable.Drawable image = activity.getDrawable(icon).mutate();
        image.setTint(destructive ? 0xffffafa6 : 0xffaebacc);
        image.setBounds(0, 0, dp(17), dp(17));
        row.setCompoundDrawablesRelative(image, null, null, null);
        row.setCompoundDrawablePadding(dp(10));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, panel(0xff303746, 0xffb3ceff, 8));
        background.addState(new int[]{android.R.attr.state_pressed}, panel(0xff303746, 0, 8));
        background.addState(new int[]{}, panel(0, 0, 8));
        row.setBackground(background);
        row.setFocusable(true);
        row.setOnClickListener(view -> action(action));
        menu.addView(row, new LinearLayout.LayoutParams(-1, dp(38)));
        return row;
    }

    private static boolean hit(View view, float x, float y) {
        return x >= view.getX() && x < view.getX() + view.getWidth()
                && y >= view.getY() && y < view.getY() + view.getHeight();
    }

    private int margin() { return dp(8); }

    private int travel(int extent) {
        return Math.max(0, extent - button.getLayoutParams().width - 2 * margin());
    }

    private float fraction(float offset, int extent) {
        int limit = travel(extent);
        return limit == 0 ? 0 : Math.max(0, Math.min(1, (offset - margin()) / limit));
    }

    private void layoutControls() {
        if (layer.getWidth() == 0 || layer.getHeight() == 0) return;
        int size = button.getLayoutParams().width;
        // Start at the left of the video area without covering the sidebar.
        float x = values.contains("positionX") || dragging
                ? margin() + positionX * travel(layer.getWidth())
                : Math.min(dp(216), layer.getWidth() * .24f);
        float y = margin() + positionY * travel(layer.getHeight());
        button.setTranslationX(Math.max(0, x));
        button.setTranslationY(y);
        if (!isMenuOpen()) return;
        menu.measure(View.MeasureSpec.makeMeasureSpec(dp(140), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int w = menu.getMeasuredWidth(), h = menu.getMeasuredHeight(), gap = dp(6);
        float left = x + size / 2f < layer.getWidth() / 2f ? x + size + gap : x - w - gap;
        if (left < margin() || left + w > layer.getWidth() - margin()) {
            left = Math.max(margin(), Math.min(x, layer.getWidth() - w - margin()));
            y = y >= h + gap + margin() ? y - h - gap : y + size + gap;
        } else {
            y += (size - h) / 2f;
        }
        menu.setTranslationX(left);
        menu.setTranslationY(Math.max(margin(), Math.min(y, layer.getHeight() - h - margin())));
    }

    private boolean touch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = true;
                dragging = holding = false;
                downX = event.getRawX();
                downY = event.getRawY();
                downLeft = view.getX();
                downTop = view.getY();
                view.setPressed(true);
                handler.postDelayed(hold, LONG_PRESS_MS);
                refreshOpacity();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!pressed || holding) return true;
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (!dragging && Math.hypot(dx, dy) <= touchSlop) return true;
                if (!dragging) {
                    dragging = true;
                    handler.removeCallbacks(hold);
                    cancelTap();
                    hideMenu();
                }
                positionX = fraction(downLeft + dx, layer.getWidth());
                positionY = fraction(downTop + dy, layer.getHeight());
                layoutControls();
                return true;
            case MotionEvent.ACTION_UP:
                if (!pressed) return true;
                handler.removeCallbacks(hold);
                if (dragging) {
                    values.edit().putFloat("positionX", positionX).putFloat("positionY", positionY).apply();
                } else if (!holding && pendingTap) {
                    cancelTap();
                    action(preferences.doubleTap);
                } else if (!holding) {
                    pendingTap = true;
                    handler.postDelayed(tap, TAP_WINDOW_MS);
                }
                clearPress();
                return true;
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(hold);
                clearPress();
                return true;
            default:
                return true;
        }
    }

    private void clearPress() {
        button.setPressed(false);
        pressed = dragging = holding = false;
        refreshOpacity();
    }

    private void cancelTap() {
        pendingTap = false;
        handler.removeCallbacks(tap);
    }

    public boolean isMenuOpen() { return menu.getVisibility() == View.VISIBLE; }

    public boolean focusMenuOnNavigation(KeyEvent event) {
        if (!isMenuOpen() || menu.hasFocus() || event.getAction() != KeyEvent.ACTION_DOWN) return false;
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN
                && key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        return menu.getChildAt(0).requestFocusFromTouch();
    }

    public boolean hasControlFocus() {
        return isMenuOpen() || button.hasFocus();
    }

    public boolean shouldDeferUpdatePrompt() {
        return isMenuOpen() || (dialog != null && dialog.isShowing());
    }

    public boolean dismissMenu() {
        if (!isMenuOpen()) return false;
        hideMenu();
        return true;
    }

    private void hideMenu() {
        if (!isMenuOpen()) return;
        menu.setVisibility(View.GONE);
        button.clearFocus();
        if (host != null) host.restoreCarContentFocus();
        refreshOpacity();
    }

    private void toggleMenu() {
        if (!dismissMenu()) showMenu();
    }

    public void showMenu() {
        cancelTap();
        if (isMenuOpen()) return;
        mode.setText(isFullscreen() ? "分屏模式" : "全屏模式");
        menu.setVisibility(View.VISIBLE);
        layoutControls();
        if (!menu.isInTouchMode()) menu.getChildAt(0).requestFocus();
        refreshOpacity();
    }

    private void action(String action) {
        if ("menu".equals(action)) {
            toggleMenu();
            return;
        }
        if ("playback-fullscreen".equals(action) && !host.isCarPlayerOpen()) {
            Toast.makeText(activity, "请先打开视频", Toast.LENGTH_SHORT).show();
            return;
        }
        hideMenu();
        switch (action) {
            case "back":
                if (host != null) host.onCarBack();
                else activity.onBackPressed();
                break;
            case "mode":
                boolean full = !isFullscreen();
                if (!CarWindowMode.systemBarsOnly(activity) && !CarWindowMode.setSplitState(activity.getWindow(), full)) {
                    Toast.makeText(activity, full ? "当前设备不支持车机全屏"
                            : "当前设备不支持车机分屏", Toast.LENGTH_SHORT).show();
                    break;
                }
                values.edit().putBoolean(FULLSCREEN, full).apply();
                applySystemBars();
                break;
            case "playback-fullscreen":
                host.onCarMediaCommand("fullscreen");
                break;
            case "settings":
                CarPrefs draft = new CarPrefs(values);
                showDialog(CarSettingsDialog.settings(activity, layer, draft, () -> preview(draft), () -> {
                    draft.save(values);
                    preferences = draft;
                    if (!draft.steering || !draft.rightDouble) cancelRight();
                }));
                break;
            case "update":
                host.onCarUpdate();
                break;
            case "exit":
                showDialog(CarSettingsDialog.exit(activity, layer, this::exit));
                break;
        }
    }

    private void showDialog(Dialog nextDialog) {
        dialog = nextDialog;
        dialog.setOnDismissListener(d -> {
            dialog = null;
            preview(preferences);
            if (host != null) host.restoreCarContentFocus();
        });
        nextDialog.show();
    }

    private void preview(CarPrefs prefs) {
        appearance = prefs;
        int size = dp(CarPrefs.SIZES[prefs.sizeIndex] + 8);
        if (button.getLayoutParams().width != size) {
            button.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        }
        layoutControls();
        showOpacity(prefs);
    }

    public void setPlaybackFullscreen(boolean fullscreen) {
        if (playbackFullscreen == fullscreen) return;
        playbackFullscreen = fullscreen;
        if (playbackMode != null) playbackMode.setText(fullscreen ? "退出全屏" : "全屏播放");
        applySystemBars();
    }

    public void applySystemBars() {
        CarWindowMode.applySystemBars(activity, playbackFullscreen, fullscreenRequested());
    }

    public void setPlaying(boolean playing) {
        if (this.playing == playing) return;
        this.playing = playing;
        refreshOpacity();
    }

    private void refreshOpacity() { showOpacity(appearance); }

    private void showOpacity(CarPrefs prefs) {
        button.setAlpha(isMenuOpen() || pressed || button.hasFocus() ? 1
                : (playing ? prefs.playOpacity : prefs.normalOpacity) / 100f);
    }

    public void rootBack() {
        if (SystemClock.uptimeMillis() < backUntil) exit();
        else {
            backUntil = SystemClock.uptimeMillis() + EXIT_WINDOW_MS;
            Toast.makeText(activity, "再按一次返回退出", Toast.LENGTH_SHORT).show();
        }
    }

    public void resetBack() { backUntil = 0; }

    private void exit() {
        if (host != null) host.onCarExit();
        else activity.finishAndRemoveTask();
    }

    private void steeringKey(int code) {
        if (host == null || !host.isCarPlayerOpen()) { cancelRight(); return; }
        if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            cancelRight();
            media("pause");
            return;
        }
        if (!preferences.steering) return;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                cancelRight();
                media("previousEpisode");
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                if (!preferences.rightDouble) media("nextEpisode");
                else if (pendingRight) { cancelRight(); media("toggle"); }
                else {
                    pendingRight = true;
                    handler.postDelayed(next, TAP_WINDOW_MS);
                }
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY: media("play"); break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: media("toggle"); break;
        }
    }

    private void media(String command) {
        if (registered && host != null && host.isCarPlayerOpen()) host.onCarMediaCommand(command);
    }

    private void cancelRight() {
        pendingRight = false;
        handler.removeCallbacks(next);
    }

    void resume() {
        if (fullscreenRequested()) CarWindowMode.setSplitState(activity.getWindow(), true);
        applySystemBars();
        if (host == null || registered) return;
        setPlaying(host.isCarPlaying());
        ContextCompat.registerReceiver(activity, steering, new IntentFilter(CarPrefs.SWC_ACTION),
                ContextCompat.RECEIVER_EXPORTED);
        registered = true;
    }

    void pause() {
        if (registered) {
            activity.unregisterReceiver(steering);
            registered = false;
        }
        handler.removeCallbacksAndMessages(null);
        pendingTap = pendingRight = false;
        backUntil = 0;
        clearPress();
        hideMenu();
        if (fullscreenRequested()) CarWindowMode.setSplitState(activity.getWindow(), false);
    }

    void destroy() {
        if (dialog != null) dialog.dismiss();
        surface.removeView(layer);
        surface.setTag(R.id.car_controls, null);
    }
}
