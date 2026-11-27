// Copyright (C) 2026 The KleeUI Project
// SPDX-License-Identifier: Apache-2.0

package org.kleeui.gallery;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.provider.Settings;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import java.util.function.Consumer;

final class GalleryGlass {
    private static final String ENABLED_SETTING = "klee_liquid_glass_enabled";
    private static final String STRENGTH_SETTING = "klee_liquid_glass_strength";
    private static final int STANDARD_STRENGTH = 1;
    private static final int STRONG_STRENGTH = 2;
    private final Context context;
    private final ContentResolver resolver;
    private final View content;
    private final WindowManager windows;
    private final ContentObserver settingObserver;
    private final Consumer<Boolean> blurListener = enabled -> refresh();
    private final LiquidGlassDrawable tabs;
    private final LiquidGlassDrawable date;
    private final ViewTreeObserver.OnPreDrawListener drawBackdrop = this::updateBackdrops;
    private ViewTreeObserver preDrawObserver;
    private boolean observing;

    GalleryGlass(View content, View tabs, View date, Handler handler) {
        this.content = content;
        context = content.getContext();
        resolver = context.getContentResolver();
        windows = context.getSystemService(WindowManager.class);
        this.tabs = new LiquidGlassDrawable(content, tabs);
        this.date = new LiquidGlassDrawable(content, date);
        tabs.setBackground(this.tabs);
        date.setBackground(this.date);
        settingObserver = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange) {
                refresh();
            }
        };
    }

    void start() {
        if (Build.VERSION.SDK_INT < 31 || observing) return;
        observing = true;
        resolver.registerContentObserver(Settings.System.getUriFor(ENABLED_SETTING),
                false, settingObserver);
        resolver.registerContentObserver(Settings.System.getUriFor(STRENGTH_SETTING),
                false, settingObserver);
        windows.addCrossWindowBlurEnabledListener(context.getMainExecutor(), blurListener);
        refresh();
    }

    void stop() {
        if (Build.VERSION.SDK_INT >= 31 && observing) {
            observing = false;
            resolver.unregisterContentObserver(settingObserver);
            windows.removeCrossWindowBlurEnabledListener(blurListener);
        }
        setEnabled(false);
    }

    private void refresh() {
        if (Build.VERSION.SDK_INT < 31 || !observing) return;
        boolean strong = Settings.System.getInt(resolver, STRENGTH_SETTING, STANDARD_STRENGTH)
                == STRONG_STRENGTH;
        tabs.setStrong(strong);
        date.setStrong(strong);
        boolean enabled = windows.isCrossWindowBlurEnabled()
                && Settings.System.getInt(resolver, ENABLED_SETTING, 1) == 1;
        setEnabled(enabled);
    }

    private void setEnabled(boolean enabled) {
        if (enabled && preDrawObserver == null) {
            preDrawObserver = content.getViewTreeObserver();
            preDrawObserver.addOnPreDrawListener(drawBackdrop);
        } else if (!enabled && preDrawObserver != null) {
            // A listener registered before attachment is transferred to the window's observer.
            ViewTreeObserver observer = preDrawObserver.isAlive() ? preDrawObserver
                    : content.getViewTreeObserver();
            observer.removeOnPreDrawListener(drawBackdrop);
            preDrawObserver = null;
        }
        tabs.setEnabled(enabled);
        date.setEnabled(enabled);
    }

    private boolean updateBackdrops() {
        tabs.updateBackdrop();
        date.updateBackdrop();
        return true;
    }
}
