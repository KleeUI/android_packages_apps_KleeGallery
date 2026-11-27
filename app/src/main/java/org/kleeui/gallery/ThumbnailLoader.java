package org.kleeui.gallery;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.util.Size;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ThumbnailLoader {
    private static final int MAX_PENDING = 384;
    private static final long RETRY_DELAY_MS = 2500;

    private final ContentResolver resolver;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final LruCache<Key, Bitmap> bitmaps;
    private final LruCache<Key, Long> failures = new LruCache<>(256);
    private final Map<Key, Set<Runnable>> pending = new HashMap<>();
    private boolean closed;

    ThumbnailLoader(Context context) {
        resolver = context.getContentResolver();
        long budget = Runtime.getRuntime().maxMemory() / 10;
        bitmaps = new LruCache<Key, Bitmap>((int) Math.min(budget, 48L * 1024 * 1024)) {
            @Override protected int sizeOf(Key key, Bitmap value) {
                return value.getAllocationByteCount();
            }
        };
    }

    Bitmap get(MediaItem item, int edge) {
        return bitmaps.get(new Key(item.uri, bucket(edge)));
    }

    Bitmap getApproximate(MediaItem item, int edge) {
        int size = bucket(edge);
        for (int candidate = size / 2; candidate >= 64; candidate /= 2) {
            Bitmap bitmap = bitmaps.get(new Key(item.uri, candidate));
            if (bitmap != null) return bitmap;
        }
        for (int candidate = size * 2; candidate <= 512; candidate *= 2) {
            Bitmap bitmap = bitmaps.get(new Key(item.uri, candidate));
            if (bitmap != null) return bitmap;
        }
        return null;
    }

    boolean request(MediaItem item, int edge, Runnable ready) {
        Key key = new Key(item.uri, bucket(edge));
        if (closed || bitmaps.get(key) != null) return false;
        Set<Runnable> existing = pending.get(key);
        if (existing != null) {
            existing.add(ready);
            return false;
        }
        Long failedAt = failures.get(key);
        if (pending.size() >= MAX_PENDING
                || failedAt != null && SystemClock.uptimeMillis() - failedAt < RETRY_DELAY_MS) return false;
        Set<Runnable> callbacks = new LinkedHashSet<>();
        callbacks.add(ready);
        pending.put(key, callbacks);
        workers.execute(() -> {
            Bitmap thumbnail = null;
            try {
                thumbnail = resolver.loadThumbnail(key.uri, new Size(key.size, key.size), null);
            } catch (IOException | RuntimeException ignored) {
                // A MediaStore row can disappear while the thumbnail is being read.
            }
            Bitmap result = thumbnail;
            main.post(() -> complete(key, callbacks, result));
        });
        return true;
    }

    private void complete(Key key, Set<Runnable> callbacks, Bitmap bitmap) {
        if (pending.get(key) != callbacks) return;
        pending.remove(key);
        if (bitmap == null) {
            failures.put(key, SystemClock.uptimeMillis());
            return;
        }
        bitmaps.put(key, bitmap);
        for (Runnable callback : callbacks) callback.run();
    }

    void clear() {
        pending.clear();
        bitmaps.evictAll();
        failures.evictAll();
    }

    void close() {
        closed = true;
        clear();
        workers.shutdownNow();
    }

    private static int bucket(int edge) {
        if (edge <= 64) return 64;
        if (edge <= 128) return 128;
        if (edge <= 256) return 256;
        return 512;
    }

    private static final class Key {
        final Uri uri;
        final int size;

        Key(Uri uri, int size) {
            this.uri = uri;
            this.size = size;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Key)) return false;
            Key key = (Key) other;
            return size == key.size && uri.equals(key.uri);
        }

        @Override public int hashCode() {
            return 31 * Objects.hashCode(uri) + size;
        }
    }
}
