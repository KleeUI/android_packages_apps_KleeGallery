package org.kleeui.gallery;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.DisplayMetrics;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class MediaViewer extends FrameLayout {
    private static final int MAX_PREVIEW_DIMENSION = 2560;
    private static final int PLAYBACK_UPDATE_INTERVAL_MS = 250;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final FrameLayout stage;
    private final ImageView image;
    private final ProgressBar loading;
    private final TextView error;
    private final LinearLayout toolbar;
    private final TextView title;
    private final LinearLayout videoControls;
    private final ImageButton play;
    private final SeekBar timeline;
    private final TextView elapsed;
    private final int touchSlop;
    private final Runnable updatePlayback = this::refreshPlayback;

    private List<MediaItem> items = Collections.emptyList();
    private int position;
    private Runnable onClose;
    private long imageRequest;
    private ExecutorService imageExecutor;
    private Future<?> imageDecode;
    private VideoView video;
    private boolean seeking;
    private boolean playbackEnded;

    private boolean swipeAllowed;
    private float touchDownX;
    private float touchDownY;

    MediaViewer(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        setVisibility(GONE);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        stage = new FrameLayout(context);
        addView(stage, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        stage.addView(image, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        loading = new ProgressBar(context);
        loading.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        stage.addView(loading, new LayoutParams(dp(30), dp(30), Gravity.CENTER));
        error = text(16);
        error.setGravity(Gravity.CENTER);
        stage.addView(error, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        toolbar = new LinearLayout(context);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(4), 0, dp(18), 0);
        toolbar.setBackground(shade(0xc0000000, Color.TRANSPARENT));
        addView(toolbar, new LayoutParams(LayoutParams.MATCH_PARENT, dp(56), Gravity.TOP));
        ImageButton back = controlIcon(R.drawable.ic_back, R.string.back);
        back.setOnClickListener(view -> {
            Runnable restoreGallery = onClose;
            close();
            if (restoreGallery != null) {
                restoreGallery.run();
            }
        });
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(52), LayoutParams.MATCH_PARENT));
        title = text(16);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1));

        videoControls = new LinearLayout(context);
        videoControls.setGravity(Gravity.CENTER_VERTICAL);
        videoControls.setPadding(dp(8), 0, dp(14), 0);
        videoControls.setBackground(shade(Color.TRANSPARENT, 0xee000000));
        videoControls.setVisibility(GONE);
        addView(videoControls, new LayoutParams(LayoutParams.MATCH_PARENT, dp(58), Gravity.BOTTOM));
        play = controlIcon(android.R.drawable.ic_media_play, R.string.preview_play);
        play.setOnClickListener(view -> togglePlayback());
        videoControls.addView(play, new LinearLayout.LayoutParams(dp(48), LayoutParams.MATCH_PARENT));
        timeline = new SeekBar(context);
        timeline.setContentDescription(context.getString(R.string.preview_progress));
        ColorStateList accent = ColorStateList.valueOf(new GalleryTheme(context).accent);
        timeline.setProgressTintList(accent);
        timeline.setThumbTintList(accent);
        videoControls.addView(timeline, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    playbackEnded = false;
                    showElapsed(progress);
                    if (!seeking && video != null) {
                        video.seekTo(progress);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (video != null) {
                    video.seekTo(bar.getProgress());
                }
            }
        });
        elapsed = text(12);
        elapsed.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        videoControls.addView(elapsed, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.MATCH_PARENT));
    }

    void open(List<MediaItem> media, int initialPosition, Runnable returnToGallery) {
        close();
        if (media.isEmpty()) {
            return;
        }
        items = new ArrayList<>(media);
        position = Math.max(0, Math.min(initialPosition, items.size() - 1));
        onClose = returnToGallery;
        setVisibility(VISIBLE);
        showItem();
    }

    void close() {
        releaseContent();
        if (imageExecutor != null) {
            imageExecutor.shutdownNow();
            imageExecutor = null;
        }
        items = Collections.emptyList();
        onClose = null;
        setVisibility(GONE);
    }

    void setContentInsets(int left, int top, int right, int bottom) {
        setPadding(left, top, right, bottom);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = event.getX();
                touchDownY = event.getY();
                swipeAllowed = touchDownY >= toolbar.getBottom()
                        && (videoControls.getVisibility() != VISIBLE
                        || touchDownY < videoControls.getTop());
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                swipeAllowed = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                return swipeAllowed && horizontalSwipe(event, touchSlop);
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            swipeAllowed = false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP && swipeAllowed
                && horizontalSwipe(event, dp(48))) {
            int next = position + (event.getX() < touchDownX ? 1 : -1);
            if (next >= 0 && next < items.size()) {
                position = next;
                showItem();
            }
        }
        return true;
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != View.VISIBLE && video != null && video.isPlaying()) {
            video.pause();
            refreshPlayback();
        }
        if (image != null && image.getDrawable() instanceof Animatable) {
            Animatable animation = (Animatable) image.getDrawable();
            if (visibility == View.VISIBLE) {
                animation.start();
            } else {
                animation.stop();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        close();
        super.onDetachedFromWindow();
    }

    private boolean horizontalSwipe(MotionEvent event, int threshold) {
        float dx = Math.abs(event.getX() - touchDownX);
        return dx >= threshold && dx > Math.abs(event.getY() - touchDownY) * 1.2f;
    }

    private void showItem() {
        releaseContent();
        MediaItem item = items.get(position);
        String name = TextUtils.isEmpty(item.name)
                ? getContext().getString(item.video ? R.string.preview_video : R.string.preview_photo) : item.name;
        title.setText(name);
        loading.setVisibility(VISIBLE);
        if (item.video) {
            showVideo(item);
        } else {
            showImage(item, name);
        }
    }

    private void showImage(MediaItem item, String name) {
        image.setContentDescription(name);
        DisplayMetrics display = getResources().getDisplayMetrics();
        int maxWidth = previewLimit(stage.getWidth(), display.widthPixels);
        int maxHeight = previewLimit(stage.getHeight(), display.heightPixels);
        long request = imageRequest;
        if (imageExecutor == null) {
            imageExecutor = Executors.newSingleThreadExecutor();
        }
        imageDecode = imageExecutor.submit(() -> {
            Drawable preview = null;
            try {
                ImageDecoder.Source source = ImageDecoder.createSource(getContext().getContentResolver(), item.uri);
                preview = ImageDecoder.decodeDrawable(source, (decoder, info, ignored) -> {
                    Size size = info.getSize();
                    float scale = Math.min((float) maxWidth / size.getWidth(),
                            (float) maxHeight / size.getHeight());
                    if (scale < 1) {
                        decoder.setTargetSize(Math.max(1, Math.round(size.getWidth() * scale)),
                                Math.max(1, Math.round(size.getHeight() * scale)));
                    }
                });
            } catch (IOException | RuntimeException ignored) {
                // Some providers expose media that is no longer readable.
            }
            Drawable result = preview;
            if (!Thread.currentThread().isInterrupted()) {
                mainHandler.post(() -> applyPreview(request, result));
            }
        });
    }

    private int previewLimit(int measured, int display) {
        return Math.min(MAX_PREVIEW_DIMENSION, Math.max(1, measured > 0 ? measured : display));
    }

    private void applyPreview(long request, Drawable result) {
        if (request != imageRequest) {
            return;
        }
        imageDecode = null;
        loading.setVisibility(GONE);
        if (result == null) {
            showError();
            return;
        }
        image.setImageDrawable(result);
        if (result instanceof Animatable && getWindowVisibility() == View.VISIBLE) {
            ((Animatable) result).start();
        }
    }

    private void showVideo(MediaItem item) {
        VideoView player = new VideoView(getContext());
        video = player;
        stage.addView(player, 1, new LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT, Gravity.CENTER));
        player.setOnPreparedListener(mediaPlayer -> {
            if (video != player) {
                return;
            }
            int duration = player.getDuration();
            int indexedDuration = (int) Math.max(0, Math.min(item.duration, Integer.MAX_VALUE));
            timeline.setMax(duration > 0 ? duration : indexedDuration);
            timeline.setProgress(0);
            loading.setVisibility(GONE);
            videoControls.setVisibility(VISIBLE);
            player.seekTo(1);
            refreshPlayback();
        });
        player.setOnCompletionListener(mediaPlayer -> {
            if (video == player) {
                playbackEnded = true;
                refreshPlayback();
            }
        });
        player.setOnErrorListener((mediaPlayer, what, extra) -> {
            if (video == player) {
                showError();
            }
            return true;
        });
        try {
            player.setVideoURI(item.uri);
        } catch (RuntimeException failure) {
            showError();
        }
    }

    private void togglePlayback() {
        if (video == null) {
            return;
        }
        if (video.isPlaying()) {
            video.pause();
        } else {
            if (playbackEnded) {
                playbackEnded = false;
                video.seekTo(0);
            }
            video.start();
        }
        refreshPlayback();
    }

    private void refreshPlayback() {
        mainHandler.removeCallbacks(updatePlayback);
        if (video == null) {
            return;
        }
        boolean playing = video.isPlaying();
        play.setImageResource(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        play.setContentDescription(getContext().getString(playing ? R.string.preview_pause : R.string.preview_play));
        if (!seeking) {
            int time = playbackEnded ? timeline.getMax() : video.getCurrentPosition();
            timeline.setProgress(time);
            showElapsed(time);
        }
        if (playing) {
            mainHandler.postDelayed(updatePlayback, PLAYBACK_UPDATE_INTERVAL_MS);
        }
    }

    private void showElapsed(int time) {
        elapsed.setText(DateUtils.formatElapsedTime(time / 1000L) + " / "
                + DateUtils.formatElapsedTime(timeline.getMax() / 1000L));
    }

    private void showError() {
        releaseContent();
        error.setText(R.string.open_failed);
        error.setVisibility(VISIBLE);
    }

    private void releaseContent() {
        imageRequest++;
        if (imageDecode != null) {
            imageDecode.cancel(true);
            imageDecode = null;
        }
        if (image.getDrawable() instanceof Animatable) {
            ((Animatable) image.getDrawable()).stop();
        }
        image.setImageDrawable(null);
        image.setContentDescription(null);
        mainHandler.removeCallbacks(updatePlayback);
        if (video != null) {
            VideoView oldVideo = video;
            video = null;
            oldVideo.suspend();
            stage.removeView(oldVideo);
        }
        seeking = false;
        playbackEnded = false;
        videoControls.setVisibility(GONE);
        loading.setVisibility(GONE);
        error.setVisibility(GONE);
    }

    private GradientDrawable shade(int top, int bottom) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
    }

    private ImageButton controlIcon(int icon, int label) {
        ImageButton button = new ImageButton(getContext());
        button.setPadding(0, 0, 0, 0);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setBackground(GalleryTheme.ripple(Color.TRANSPARENT, dp(26)));
        button.setImageResource(icon);
        button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        button.setContentDescription(getContext().getString(label));
        return button;
    }

    private TextView text(int size) {
        TextView text = new TextView(getContext());
        text.setTextColor(Color.WHITE);
        text.setTextSize(size);
        text.setIncludeFontPadding(false);
        return text;
    }

    private int dp(int size) {
        return GalleryTheme.dp(getContext(), size);
    }
}
