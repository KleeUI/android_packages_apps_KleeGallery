package org.kleeui.gallery;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowInsets;

import java.util.Collections;

public final class ViewActivity extends Activity {
    private MediaViewer viewer;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        Uri uri = intent.getData();
        String type = intent.getType();
        if (!Intent.ACTION_VIEW.equals(intent.getAction()) || uri == null || !"content".equals(uri.getScheme())
                || type == null || !(type.startsWith("image/") || type.startsWith("video/"))) {
            finish();
            return;
        }
        GalleryTheme.drawBehindSystemBars(getWindow());
        viewer = new MediaViewer(this);
        viewer.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            viewer.setContentInsets(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(viewer);
        boolean video = type.startsWith("video/");
        String name = getString(video ? R.string.preview_video : R.string.preview_photo);
        viewer.open(Collections.singletonList(new MediaItem(uri, 0, video, 0, name, type)), 0, this::finish);
    }

    @Override protected void onDestroy() {
        if (viewer != null) viewer.close();
        super.onDestroy();
    }
}
