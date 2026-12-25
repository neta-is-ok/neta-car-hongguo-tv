package com.neta.zhaguotv.car;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import com.neta.zhaguotv.NetamadeGuard;

/** Attaches controls only to this app's own Activity windows. */
public final class CarApplication extends Application implements Application.ActivityLifecycleCallbacks {
    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityStarted(Activity activity) {
        if (NetamadeGuard.isAllowed(activity)) CarControls.attach(activity);
    }

    @Override public void onActivityResumed(Activity activity) {
        CarControls controls = CarControls.of(activity);
        if (controls != null) controls.resume();
    }

    @Override public void onActivityPaused(Activity activity) {
        CarControls controls = CarControls.of(activity);
        if (controls != null) controls.pause();
    }

    @Override public void onActivityDestroyed(Activity activity) {
        CarControls controls = CarControls.of(activity);
        if (controls != null) controls.destroy();
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
