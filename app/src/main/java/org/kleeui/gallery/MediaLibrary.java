package org.kleeui.gallery;

import static android.provider.MediaStore.MediaColumns.*;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MediaLibrary {
    static final Uri IMAGES = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
    static final Uri VIDEOS = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
    static final MediaLibrary EMPTY = new MediaLibrary(Collections.emptyList(), Collections.emptyList());

    final List<MediaItem> items;
    final List<Album> albums;

    private MediaLibrary(List<MediaItem> items, List<Album> albums) {
        this.items = Collections.unmodifiableList(items);
        this.albums = Collections.unmodifiableList(albums);
    }

    Album findAlbum(String key) {
        for (Album album : albums) {
            if (album.key.equals(key)) return album;
        }
        return null;
    }

    static MediaLibrary read(Context context, boolean images, boolean videos, CancellationSignal signal) {
        ArrayList<MediaItem> items = new ArrayList<>();
        if (images) readCollection(context, false, items, signal);
        if (videos) readCollection(context, true, items, signal);
        items.sort(Comparator.comparingLong((MediaItem item) -> item.takenAt).reversed()
                .thenComparing(item -> item.uri));

        Map<String, ArrayList<MediaItem>> sources = new LinkedHashMap<>();
        for (MediaItem item : items) {
            sources.computeIfAbsent(item.sourceKey, key -> new ArrayList<>()).add(item);
        }
        Map<String, Integer> titleCounts = new HashMap<>();
        Map<String, Integer> pathCounts = new HashMap<>();
        for (List<MediaItem> folder : sources.values()) {
            MediaItem cover = folder.get(0);
            titleCounts.merge(cover.sourceName, 1, Integer::sum);
            pathCounts.merge(cover.sourcePath, 1, Integer::sum);
        }
        List<Album> albums = new ArrayList<>(sources.size());
        for (List<MediaItem> folder : sources.values()) {
            MediaItem cover = folder.get(0);
            String subtitle = "";
            if (titleCounts.get(cover.sourceName) > 1) {
                subtitle = cover.sourcePath;
                if (pathCounts.get(cover.sourcePath) > 1) {
                    subtitle += (subtitle.isEmpty() ? "" : " · ") + cover.volume;
                }
            }
            albums.add(new Album(cover.sourceKey, cover.sourceName, subtitle, folder));
        }
        return new MediaLibrary(items, albums);
    }

    private static void readCollection(Context context, boolean video, List<MediaItem> items,
            CancellationSignal signal) {
        Uri collection = video ? VIDEOS : IMAGES;
        String[] projection = { _ID, DISPLAY_NAME, MIME_TYPE, DATE_TAKEN, DATE_MODIFIED, DATE_ADDED,
                RELATIVE_PATH, BUCKET_ID, BUCKET_DISPLAY_NAME, VOLUME_NAME,
                video ? DURATION : _ID };
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(collection, projection, null, null, null, signal)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String name = value(cursor, 1);
                String type = value(cursor, 2);
                long taken = cursor.getLong(3);
                if (taken <= 0) taken = cursor.getLong(4) * 1000L;
                if (taken <= 0) taken = cursor.getLong(5) * 1000L;
                String path = value(cursor, 6);
                while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
                String bucket = value(cursor, 7);
                String volume = value(cursor, 9);
                String folder = path.isEmpty() ? value(cursor, 8) : path.substring(path.lastIndexOf('/') + 1);
                String key = volume + '\u0000' + (path.isEmpty() ? "bucket:" + bucket : "path:" + path);
                Uri base = collection;
                if (!volume.isEmpty()) {
                    base = video ? MediaStore.Video.Media.getContentUri(volume)
                            : MediaStore.Images.Media.getContentUri(volume);
                }
                items.add(new MediaItem(ContentUris.withAppendedId(base, id), taken, video,
                        video ? cursor.getLong(10) : 0, name, type.isEmpty() ? (video ? "video/*" : "image/*") : type,
                        key, sourceLabel(context, folder), path, volume));
            }
        }
    }

    private static String value(Cursor cursor, int column) {
        String value = cursor.getString(column);
        return value == null ? "" : value;
    }

    private static String sourceLabel(Context context, String folder) {
        switch (folder.toLowerCase(Locale.ROOT)) {
            case "camera":
            case "kleecamera": return context.getString(R.string.camera_folder);
            case "screenshots": return context.getString(R.string.screenshots_folder);
            case "screenrecord":
            case "screenrecordings": return context.getString(R.string.screen_recordings_folder);
            case "download":
            case "downloads": return context.getString(R.string.download_folder);
            case "pictures": return context.getString(R.string.pictures_folder);
            case "": return context.getString(R.string.unknown_folder);
            default: return folder;
        }
    }

    static final class Album {
        final String key;
        final String title;
        final String subtitle;
        final List<MediaItem> items;

        Album(String key, String title, String subtitle, List<MediaItem> items) {
            this.key = key;
            this.title = title;
            this.subtitle = subtitle;
            this.items = Collections.unmodifiableList(items);
        }
    }
}
