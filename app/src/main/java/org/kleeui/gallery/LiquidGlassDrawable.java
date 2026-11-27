// Copyright (C) 2026 The KleeUI Project
// SPDX-License-Identifier: Apache-2.0

package org.kleeui.gallery;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Log;
import android.view.View;

/** Draws a locally rendered portion of the gallery behind a translucent capsule. */
final class LiquidGlassDrawable extends Drawable {
    private static final String REFRACTION =
            "uniform shader backdrop;\n"
            + "uniform float2 size;\n"
            + "uniform float inset;\n"
            + "uniform float depth;\n"
            + "uniform float shift;\n"
            + "half4 main(float2 xy) {\n"
            + "    float2 p = xy - inset - size * 0.5;\n"
            + "    float radius = min(size.x, size.y) * 0.5;\n"
            + "    float2 spine = max(size * 0.5 - radius, 0.0);\n"
            + "    float2 normal = p - clamp(p, -spine, spine);\n"
            + "    float distance = length(normal);\n"
            + "    float rim = smoothstep(radius - depth, radius, distance);\n"
            + "    return backdrop.eval(xy - shift * rim * rim * normal / max(distance, 0.01));\n"
            + "}\n";

    private final View source;
    private final View owner;
    private final int gutter;
    private final float density;
    private final RenderNode sample = new RenderNode("Gallery glass backdrop");
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF border = new RectF();
    private final int[] sourceOrigin = new int[2];
    private final int[] ownerOrigin = new int[2];

    private Shader tint;
    private Shader rim;
    private Shader fallback;
    private RenderEffect effect;
    private float radius;
    private boolean enabled;
    private boolean strong;

    LiquidGlassDrawable(View source, View owner) {
        this.source = source;
        this.owner = owner;
        Context context = owner.getContext();
        gutter = GalleryTheme.dp(context, 16);
        density = context.getResources().getDisplayMetrics().density;
    }

    void setEnabled(boolean enabled) {
        if (this.enabled == enabled) return;
        this.enabled = enabled;
        if (!enabled) sample.discardDisplayList();
        invalidateSelf();
    }

    void setStrong(boolean strong) {
        if (this.strong == strong) return;
        this.strong = strong;
        effect = null;
        updateMaterial(getBounds());
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        int width = bounds.width();
        int height = bounds.height();
        radius = Math.min(width, height) * 0.5f;
        clip.reset();
        clip.addRoundRect(new RectF(bounds), radius, radius, Path.Direction.CW);
        sample.discardDisplayList();
        effect = null;
        if (width <= 0 || height <= 0) return;
        fallback = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                0xff303138, 0xff191a1e, Shader.TileMode.CLAMP);
        updateMaterial(bounds);
    }

    private void updateMaterial(Rect bounds) {
        if (bounds.isEmpty()) return;
        int[] tintStops = strong
                ? new int[]{0x82242836, 0x8c0d1017, 0x9913151d}
                : new int[]{0x98242836, 0xa00d1017, 0xb013151d};
        int[] rimStops = strong
                ? new int[]{0xffffffff, 0x96ffffff, 0x28ffffff, 0xe1ffffff}
                : new int[]{0xd9ffffff, 0x55ffffff, 0x18ffffff, 0xaaffffff};
        tint = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                tintStops, null, Shader.TileMode.CLAMP);
        rim = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom, rimStops,
                new float[]{0f, 0.28f, 0.63f, 1f}, Shader.TileMode.CLAMP);
    }

    private RenderEffect createEffect(int width, int height) {
        // Keep enough detail at the edge for the displaced image to remain visible.
        float blurRadius = density * (strong ? 4f : 6f);
        RenderEffect blur = RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP);
        if (Build.VERSION.SDK_INT < 33) return blur;
        try {
            RuntimeShader shader = new RuntimeShader(REFRACTION);
            shader.setFloatUniform("size", width, height);
            shader.setFloatUniform("inset", gutter);
            shader.setFloatUniform("depth", density * (strong ? 16f : 9f));
            shader.setFloatUniform("shift", density * (strong ? 14f : 7f));
            return RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(shader, "backdrop"), blur);
        } catch (IllegalArgumentException | IllegalStateException error) {
            Log.w("KleeGallery", "Could not create the glass refraction shader", error);
            return blur;
        }
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        boolean live = enabled && canvas.isHardwareAccelerated() && sample.hasDisplayList();
        if (live) {
            int save = canvas.save();
            canvas.clipPath(clip);
            canvas.translate(bounds.left - gutter, bounds.top - gutter);
            canvas.drawRenderNode(sample);
            canvas.restoreToCount(save);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(live ? tint : fallback);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, radius, radius, paint);

        paint.setStyle(Paint.Style.STROKE);
        float lineWidth = Math.max(1, density * (live && strong ? 1.15f : 0.7f));
        paint.setStrokeWidth(lineWidth);
        paint.setShader(live ? rim : null);
        paint.setColor(live ? Color.WHITE : 0x50ffffff);
        float borderRadius = Math.max(0, radius - lineWidth / 2);
        border.set(bounds);
        border.inset(lineWidth / 2, lineWidth / 2);
        canvas.drawRoundRect(border, borderRadius, borderRadius, paint);
    }

    void updateBackdrop() {
        Rect bounds = getBounds();
        if (Build.VERSION.SDK_INT < 31 || !enabled || bounds.isEmpty()
                || !owner.isShown() || !owner.isHardwareAccelerated() || !source.isShown()) return;
        if (effect == null) {
            sample.setPosition(0, 0, bounds.width() + 2 * gutter, bounds.height() + 2 * gutter);
            effect = createEffect(bounds.width(), bounds.height());
            sample.setRenderEffect(effect);
        }
        source.getLocationInWindow(sourceOrigin);
        owner.getLocationInWindow(ownerOrigin);
        RecordingCanvas canvas = sample.beginRecording();
        try {
            canvas.drawColor(Color.BLACK);
            canvas.translate(sourceOrigin[0] - ownerOrigin[0] + gutter - bounds.left,
                    sourceOrigin[1] - ownerOrigin[1] + gutter - bounds.top);
            canvas.clipRect(0, 0, source.getWidth(), source.getHeight());
            source.draw(canvas);
        } finally {
            sample.endRecording();
        }
    }

    @Override public void getOutline(Outline outline) {
        outline.setRoundRect(getBounds(), radius);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
