package com.neta.zhaguotv.car;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Objects;

final class CarSettingsDialog extends Dialog {
    private interface IntChange { void accept(int value); }

    private static final int TEXT = 0xfff5f6f8;
    private static final int MUTED = 0xffaeb9c8;
    private static final int ACCENT = 0xffee5b40;
    private final View area;
    private final boolean confirmation;
    private final LinearLayout panel;
    private View firstFocus;

    static Dialog settings(Activity activity, View area, CarPrefs draft, Runnable preview, Runnable save) {
        CarSettingsDialog dialog = new CarSettingsDialog(activity, area, "车机功能设置", false);
        ScrollView scroll = new ScrollView(dialog.getContext()) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int available = (int) (area.getHeight() * .88f) - dialog.dp(122);
                int height = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                        ? available : Math.min(available, MeasureSpec.getSize(heightSpec));
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.max(0, height), MeasureSpec.AT_MOST));
            }
        };
        LinearLayout groups = dialog.column();
        scroll.setFillViewport(false);
        scroll.addView(groups, new ScrollView.LayoutParams(-1, -2));
        dialog.panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));

        dialog.heading(groups, "悬浮按钮", false);
        dialog.firstFocus = dialog.select(groups, "大小", CarPrefs.SIZE_LABELS, draft.sizeIndex, index -> {
            draft.sizeIndex = index;
            preview.run();
        });
        dialog.slider(groups, "普通状态", "展开菜单时临时恢复", 35, 100, draft.normalOpacity, value -> {
            draft.normalOpacity = value;
            preview.run();
        });
        dialog.slider(groups, "播放状态", "播放时自动压低", 8, 45, draft.playOpacity, value -> {
            draft.playOpacity = value;
            preview.run();
        });

        dialog.heading(groups, "方向盘控制", true);
        dialog.toggle(groups, "方向盘按键控制", "左键上一集，右键下一集", draft.steering,
                value -> draft.steering = value != 0);
        dialog.toggle(groups, "右键双击切换播放 / 暂停", null, draft.rightDouble,
                value -> draft.rightDouble = value != 0);

        dialog.heading(groups, "悬浮控件手势", true);
        dialog.row(groups, "单击", null).addView(dialog.text("展开扩展选项", 14, MUTED, false));
        String[] doubleActions = {"back", "menu", "none"};
        dialog.select(groups, "双击", new String[]{"返回上一级", "展开扩展选项", "无动作"},
                indexOf(doubleActions, draft.doubleTap), index -> draft.doubleTap = doubleActions[index]);
        String[] longActions = {"exit", "back", "none"};
        dialog.select(groups, "长按", new String[]{"退出应用", "返回上一级", "无动作"},
                indexOf(longActions, draft.longPress), index -> draft.longPress = longActions[index]);
        dialog.footer("取消", "保存设置", save);
        return dialog;
    }

    static Dialog exit(Activity activity, View area, Runnable confirm) {
        CarSettingsDialog dialog = new CarSettingsDialog(activity, area, "退出吒友爱看红果版？", true);
        TextView message = dialog.text("退出后会停止播放。", 14, MUTED, false);
        message.setPadding(0, dialog.dp(5), 0, dialog.dp(18));
        dialog.panel.addView(message);
        dialog.firstFocus = dialog.footer("继续观看", "退出应用", confirm);
        return dialog;
    }

    private CarSettingsDialog(Activity activity, View area, String title, boolean confirmation) {
        super(activity, android.R.style.Theme_Material_Dialog_NoActionBar);
        this.area = area;
        this.confirmation = confirmation;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCanceledOnTouchOutside(true);
        panel = column();
        panel.setBackground(shape(0xff151c25, 0xff465263, 21));
        panel.setPadding(dp(24), dp(20), dp(24), dp(22));
        LinearLayout header = new LinearLayout(getContext());
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text(title, 21, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = button("×", false, this::dismiss);
        close.setTextSize(21);
        close.setContentDescription("关闭");
        close.setPadding(0, 0, 0, 0);
        header.addView(close, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(-1, -2);
        headerParams.bottomMargin = dp(12);
        panel.addView(header, headerParams);
        setContentView(panel);
    }

    @Override protected void onStart() {
        super.onStart();
        Window window = Objects.requireNonNull(getWindow());
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.78f);
        int maxWidth = dp(confirmation ? 370 : 580);
        int width = Math.min(maxWidth, area.getWidth() - dp(24));
        window.setLayout(width > 0 ? width : maxWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (firstFocus != null) firstFocus.requestFocus();
    }

    private static int indexOf(String[] options, String selected) {
        for (int i = 0; i < options.length; i++) if (options[i].equals(selected)) return i;
        return 0;
    }

    private int dp(float dp) { return Math.round(dp * getContext().getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color, int stroke, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        bg.setStroke(dp(1), stroke);
        return bg;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void heading(LinearLayout target, String title, boolean separator) {
        if (separator) {
            View line = new View(getContext());
            line.setBackgroundColor(0xff2b3542);
            LinearLayout.LayoutParams edge = new LinearLayout.LayoutParams(-1, dp(1));
            edge.topMargin = dp(10);
            target.addView(line, edge);
        }
        TextView heading = text(title, 14, TEXT, true);
        heading.setPadding(0, dp(separator ? 12 : 2), 0, dp(5));
        target.addView(heading);
    }

    private LinearLayout row(LinearLayout target, String title, String hint) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        row.setPadding(0, dp(4), 0, dp(4));
        LinearLayout labels = column();
        labels.setPadding(0, 0, dp(12), 0);
        labels.addView(text(title, 14, TEXT, false));
        if (hint != null) {
            TextView detail = text(hint, 12, MUTED, false);
            detail.setPadding(0, dp(3), 0, 0);
            labels.addView(detail);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        target.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private int controlWidth() {
        return Math.min(dp(190), Math.max(dp(100), area.getWidth() / 3));
    }

    private Spinner select(LinearLayout target, String title, String[] options, int index, IntChange selected) {
        LinearLayout row = row(target, title, null);
        Spinner choice = new Spinner(getContext(), Spinner.MODE_DROPDOWN);
        choice.setContentDescription(title);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(getContext(), android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        choice.setAdapter(adapter);
        choice.setSelection(index);
        choice.setMinimumHeight(dp(40));
        choice.setBackgroundTintList(ColorStateList.valueOf(0xff8c9aaa));
        choice.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                selected.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        row.addView(choice, new LinearLayout.LayoutParams(controlWidth(), -2));
        row.setOnClickListener(view -> choice.performClick());
        row.setFocusable(false);
        return choice;
    }

    private void slider(LinearLayout target, String title, String hint, int min, int max, int initial, IntChange changed) {
        LinearLayout row = row(target, title + " " + initial + "%", hint);
        TextView label = (TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(0);
        SeekBar slider = new SeekBar(getContext());
        slider.setContentDescription(title);
        slider.setMax(max - min);
        slider.setProgress(initial - min);
        slider.setProgressTintList(ColorStateList.valueOf(ACCENT));
        slider.setThumbTintList(ColorStateList.valueOf(ACCENT));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int value = min + progress;
                label.setText(title + " " + value + "%");
                changed.accept(value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        row.addView(slider, new LinearLayout.LayoutParams(controlWidth(), -2));
    }

    private void toggle(LinearLayout target, String title, String hint, boolean current, IntChange selected) {
        LinearLayout row = row(target, title, hint);
        Switch toggle = new Switch(getContext());
        toggle.setContentDescription(title);
        toggle.setChecked(current);
        toggle.setOnCheckedChangeListener((button, checked) -> selected.accept(checked ? 1 : 0));
        row.addView(toggle);
        row.setOnClickListener(view -> toggle.toggle());
        row.setFocusable(false);
    }

    private View footer(String cancel, String positive, Runnable accept) {
        LinearLayout foot = new LinearLayout(getContext());
        foot.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView negative = button(cancel, false, this::dismiss);
        foot.addView(negative, new LinearLayout.LayoutParams(-2, dp(40)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(40));
        params.leftMargin = dp(8);
        foot.addView(button(positive, true, () -> { accept.run(); dismiss(); }), params);
        foot.setPadding(0, dp(10), 0, 0);
        panel.addView(foot, new LinearLayout.LayoutParams(-1, -2));
        return negative;
    }

    private TextView button(String title, boolean primary, Runnable callback) {
        TextView button = text(title, 14, TEXT, false);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setFocusable(true);
        StateListDrawable bg = new StateListDrawable();
        int fill = primary ? 0xffc5382d : 0xff202a35;
        bg.addState(new int[]{android.R.attr.state_focused}, shape(fill, 0xffb3ceff, 10));
        bg.addState(new int[]{android.R.attr.state_pressed}, shape(0xff36445a, ACCENT, 10));
        bg.addState(new int[]{}, shape(fill, primary ? 0xffe04d3b : 0xff3a4756, 10));
        button.setBackground(bg);
        button.setOnClickListener(v -> callback.run());
        return button;
    }
}
