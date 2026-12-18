// Proliferate for Android. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package app.proliferate;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.util.Log;

/** The process: starts the engine (unpack, app server, cards) as early as possible, before the window is drawn. */
public class ProliferateApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Engine.get(this).start();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            Log.w(Engine.TAG, "onTrimMemory " + level);
            Engine.get(this).logMemory();
        }
    }
}
