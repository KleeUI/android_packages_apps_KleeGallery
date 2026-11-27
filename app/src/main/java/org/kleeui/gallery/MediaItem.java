package org.kleeui.gallery;

import android.net.Uri;

final class MediaItem {
    final Uri uri;
    final long takenAt;
    final boolean video;
    final long duration;
    final String name;
    final String mimeType;
    final String sourceKey;
    final String sourceName;
    final String sourcePath;
    final String volume;

    MediaItem(Uri uri, long takenAt, boolean video, long duration, String name, String mimeType) {
        this(uri, takenAt, video, duration, name, mimeType, "", "", "", "");
    }

    MediaItem(Uri uri, long takenAt, boolean video, long duration, String name, String mimeType,
            String sourceKey, String sourceName, String sourcePath, String volume) {
        this.uri = uri;
        this.takenAt = takenAt;
        this.video = video;
        this.duration = duration;
        this.name = name;
        this.mimeType = mimeType;
        this.sourceKey = sourceKey;
        this.sourceName = sourceName;
        this.sourcePath = sourcePath;
        this.volume = volume;
    }
}
