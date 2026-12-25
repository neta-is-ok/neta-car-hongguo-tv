package com.neta.zhaguotv;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Process;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The passenger user may lack 哪吒美式. An installed copy must always be official. */
public final class NetamadeGuard {
    private static final int PER_USER_RANGE = 100_000;
    private static final int PASSENGER_USER_ID = 10;
    static final String PACKAGE_NAME = "io.github.netamade";
    static final String EXPECTED_SIGNER_SHA256 = "9a19be236b819ceab4bb5f26ef8bac96bfaed3e9a6998fb4f429ae30852cd192";

    private NetamadeGuard() {}

    public static boolean isAllowed(Context context) {
        try {
            PackageManager manager = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo info = manager.getPackageInfo(PACKAGE_NAME, flags);
            if (info == null || info.applicationInfo == null || !info.applicationInfo.enabled) {
                return false;
            }
            if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null && info.signingInfo.hasMultipleSigners()) {
                return false;
            }
            String[] hashes = UpdateFiles.signerHashes(info);
            return hashes.length == 1 && EXPECTED_SIGNER_SHA256.equalsIgnoreCase(hashes[0]);
        } catch (PackageManager.NameNotFoundException missing) {
            return Process.myUid() / PER_USER_RANGE == PASSENGER_USER_ID;
        } catch (Exception unavailable) {
            return false;
        }
    }

    static void showBlocked(Activity activity) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setBackgroundColor(Color.parseColor("#0D0F14"));
        int pad = Math.round(32 * activity.getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(activity);
        title.setText("无法使用吒友爱看红果版");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER);
        panel.addView(title);

        TextView message = new TextView(activity);
        message.setText("请先安装官方正版「哪吒美式」后再打开本应用。");
        message.setTextColor(Color.parseColor("#C5C6CF"));
        message.setTextSize(18);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, Math.round(16 * activity.getResources().getDisplayMetrics().density), 0,
                Math.round(28 * activity.getResources().getDisplayMetrics().density));
        panel.addView(message);

        Button exit = new Button(activity);
        exit.setText("退出");
        exit.setOnClickListener(view -> activity.finishAndRemoveTask());
        panel.addView(exit, new LinearLayout.LayoutParams(-2, -2));

        activity.setContentView(panel);
        exit.requestFocus();
    }
}
