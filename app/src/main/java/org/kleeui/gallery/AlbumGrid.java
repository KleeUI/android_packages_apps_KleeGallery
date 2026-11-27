package org.kleeui.gallery;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class AlbumGrid extends GridView {
    private final GalleryTheme theme;
    private final ThumbnailLoader thumbnails;
    private final AlbumAdapter albums = new AlbumAdapter();

    AlbumGrid(Context context, GalleryTheme theme, ThumbnailLoader thumbnails,
            Consumer<MediaLibrary.Album> onOpen) {
        super(context);
        this.theme = theme;
        this.thumbnails = thumbnails;
        setNumColumns(3);
        setHorizontalSpacing(dp(12));
        setVerticalSpacing(dp(14));
        setStretchMode(STRETCH_COLUMN_WIDTH);
        setClipToPadding(false);
        setVerticalScrollBarEnabled(false);
        setAdapter(albums);
        setOnItemClickListener((parent, view, position, id) -> onOpen.accept(albums.getItem(position)));
    }

    void setBottomPadding(int bottom) {
        setPadding(dp(14), dp(5), dp(14), bottom);
    }

    void setAlbums(List<MediaLibrary.Album> items) {
        if (albums.items == items) return;
        albums.items = items;
        albums.notifyDataSetChanged();
    }

    private int dp(float value) {
        return GalleryTheme.dp(getContext(), value);
    }

    private final class AlbumAdapter extends BaseAdapter {
        List<MediaLibrary.Album> items = Collections.emptyList();

        @Override public int getCount() { return items.size(); }
        @Override public MediaLibrary.Album getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            AlbumCard card = convertView == null ? new AlbumCard() : (AlbumCard) convertView;
            card.bind(getItem(position));
            return card;
        }
    }

    private final class AlbumCard extends LinearLayout {
        private final ImageView cover;
        private final TextView title;
        private final TextView count;
        private final TextView path;
        private final Runnable coverReady = this::updateCover;
        private MediaItem currentCover;

        AlbumCard() {
            super(AlbumGrid.this.getContext());
            setOrientation(VERTICAL);
            cover = new ImageView(getContext()) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    int width = MeasureSpec.getSize(widthSpec);
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY));
                }

                @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
                    super.onSizeChanged(w, h, oldW, oldH);
                    updateCover();
                }
            };
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(GalleryTheme.shape(theme.placeholder, dp(14)));
            cover.setClipToOutline(true);
            cover.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(cover, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            title = text(14, theme.text);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            title.setPadding(0, dp(7), 0, 0);
            count = text(12, theme.secondary);
            path = text(11, theme.secondary);
        }

        void bind(MediaLibrary.Album album) {
            title.setText(album.title);
            count.setText(NumberFormat.getIntegerInstance().format(album.items.size()));
            path.setText(album.subtitle);
            path.setVisibility(album.subtitle.isEmpty() ? GONE : VISIBLE);
            setContentDescription(album.title + ", " + count.getText()
                    + (album.subtitle.isEmpty() ? "" : ", " + album.subtitle));
            currentCover = album.items.get(0);
            updateCover();
        }

        private void updateCover() {
            if (currentCover == null) return;
            int edge = Math.max(getWidth(), Math.max(dp(80), (AlbumGrid.this.getWidth() - dp(52)) / 3));
            Bitmap bitmap = thumbnails.get(currentCover, edge);
            if (bitmap == null) {
                thumbnails.request(currentCover, edge, coverReady);
                bitmap = thumbnails.getApproximate(currentCover, edge);
            }
            cover.setImageBitmap(bitmap);
        }

        private TextView text(float size, int color) {
            TextView view = new TextView(getContext());
            view.setTextSize(size);
            view.setTextColor(color);
            view.setSingleLine(true);
            view.setEllipsize(TextUtils.TruncateAt.END);
            view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            return view;
        }
    }
}
