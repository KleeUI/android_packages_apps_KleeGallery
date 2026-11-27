package org.kleeui.gallery;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int REQUEST_MEDIA = 1;
    private static final int[] MODE_LABEL = {R.string.day, R.string.month, R.string.year};
    private static final int[] MODE_NAME = {R.string.day_view, R.string.month_view, R.string.year_view};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Runnable refreshMedia = this::refreshMedia;
    private final Runnable filterMedia = this::renderContent;
    private final ContentObserver mediaObserver = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            main.removeCallbacks(refreshMedia);
            main.postDelayed(refreshMedia, 250);
        }
    };

    private GalleryTheme theme;
    private ThumbnailLoader thumbnails;
    private FrameLayout browser;
    private LinearLayout toolbar;
    private FrameLayout content;
    private FrameLayout bottom;
    private GalleryGlass glass;
    private TextView title;
    private ImageButton back;
    private ImageButton search;
    private TextView manage;
    private EditText searchField;
    private Tab photosTab;
    private Tab albumsTab;
    private TextView dateButton;
    private TimelineGrid photos;
    private TimelineGrid albumPhotos;
    private AlbumGrid albums;
    private LinearLayout empty;
    private TextView emptyTitle;
    private TextView emptyHint;
    private Button emptyAction;
    private MediaViewer viewer;

    private boolean onAlbums;
    private boolean searching;
    private boolean previewing;
    private String albumKey;
    private int mode = TimelineGrid.DAY;
    private long visibleDate;
    private MediaLibrary library = MediaLibrary.EMPTY;
    private List<MediaItem> visiblePhotos = Collections.emptyList();
    private List<MediaItem> visibleAlbumPhotos = Collections.emptyList();
    private String gridAlbumKey;
    private boolean loaded;
    private boolean failed;
    private boolean observing;
    private int permissionState = -1;
    private CancellationSignal reading;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        theme = new GalleryTheme(this);
        thumbnails = new ThumbnailLoader(this);
        if (state != null) {
            onAlbums = state.getBoolean("albums");
            albumKey = state.getString("source");
            mode = state.getInt("mode", TimelineGrid.DAY);
        }
        GalleryTheme.drawBehindSystemBars(getWindow());
        createInterface();
        renderContent();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshMedia();
    }

    @Override protected void onStart() {
        super.onStart();
        glass.start();
    }

    @Override protected void onStop() {
        glass.stop();
        super.onStop();
        if (observing) {
            getContentResolver().unregisterContentObserver(mediaObserver);
            observing = false;
        }
        main.removeCallbacks(refreshMedia);
        cancelRead();
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(filterMedia);
        viewer.close();
        thumbnails.close();
        reader.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("albums", onAlbums);
        state.putString("source", albumKey);
        state.putInt("mode", mode);
        super.onSaveInstanceState(state);
    }

    private void createInterface() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(theme.background);
        browser = new FrameLayout(this);
        root.addView(browser, new FrameLayout.LayoutParams(MATCH, MATCH));
        viewer = new MediaViewer(this);
        viewer.setVisibility(View.GONE);
        root.addView(viewer, new FrameLayout.LayoutParams(MATCH, MATCH));

        content = new FrameLayout(this);
        browser.addView(content, new FrameLayout.LayoutParams(MATCH, MATCH));
        photos = new TimelineGrid(this, theme, thumbnails);
        content.addView(photos, new FrameLayout.LayoutParams(MATCH, MATCH));
        photos.setMode(mode);
        photos.setListener(new TimelineGrid.Listener() {
            @Override public void onModeChanged(int newMode) {
                mode = newMode;
                if (title != null) updateToolbar();
                if (dateButton != null) updateNavigation();
            }

            @Override public void onDateChanged(long takenAt) {
                visibleDate = takenAt;
                if (title != null && !onAlbums && !searching) updateToolbar();
            }

            @Override public void onItemClick(MediaItem item) { openPreview(visiblePhotos, item); }
        });

        albums = new AlbumGrid(this, theme, thumbnails, this::openAlbum);
        content.addView(albums, new FrameLayout.LayoutParams(MATCH, MATCH));
        albumPhotos = new TimelineGrid(this, theme, thumbnails);
        content.addView(albumPhotos, new FrameLayout.LayoutParams(MATCH, MATCH));
        albumPhotos.setListener(new TimelineGrid.Listener() {
            @Override public void onModeChanged(int newMode) { }
            @Override public void onItemClick(MediaItem item) { openPreview(visibleAlbumPhotos, item); }
        });
        createEmptyState();

        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPaddingRelative(dp(15), 0, dp(14), 0);
        toolbar.setBackgroundColor(theme.background);
        browser.addView(toolbar, new FrameLayout.LayoutParams(MATCH, dp(56), Gravity.TOP));
        back = iconButton(R.drawable.ic_back, R.string.back);
        back.setOnClickListener(view -> backFromBrowser());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(dp(40), dp(44));
        backParams.setMarginEnd(dp(6));
        toolbar.addView(back, backParams);
        title = label(20, theme.text);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
        searchField = new EditText(this);
        searchField.setTextColor(theme.text);
        searchField.setHintTextColor(theme.secondary);
        searchField.setHint(R.string.search_hint);
        searchField.setTextSize(16);
        searchField.setSingleLine(true);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setBackgroundTintList(android.content.res.ColorStateList.valueOf(theme.accent));
        searchField.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard();
            return true;
        });
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                main.removeCallbacks(filterMedia);
                if (searching) main.postDelayed(filterMedia, 100);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        toolbar.addView(searchField, new LinearLayout.LayoutParams(0, dp(49), 1));
        search = iconButton(R.drawable.ic_search, R.string.search);
        search.setOnClickListener(view -> startSearch());
        toolbar.addView(search, new LinearLayout.LayoutParams(dp(44), dp(44)));
        manage = label(13, theme.accent);
        manage.setText(R.string.permission_manage);
        manage.setGravity(Gravity.CENTER);
        manage.setPaddingRelative(dp(8), 0, dp(8), 0);
        manage.setBackground(GalleryTheme.ripple(0xff14151a, dp(22)));
        manage.setOnClickListener(view -> requestMedia());
        LinearLayout.LayoutParams manageParams = new LinearLayout.LayoutParams(WRAP, dp(44));
        manageParams.setMarginStart(dp(7));
        toolbar.addView(manage, manageParams);

        bottom = new FrameLayout(this);
        browser.addView(bottom, new FrameLayout.LayoutParams(MATCH, dp(58), Gravity.BOTTOM));
        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        bottom.addView(tabs, new FrameLayout.LayoutParams(dp(164), dp(54), Gravity.CENTER));
        photosTab = new Tab(R.drawable.ic_photos, R.string.photos, () -> switchTab(false));
        albumsTab = new Tab(R.drawable.ic_albums, R.string.albums, () -> switchTab(true));
        tabs.addView(photosTab, new LinearLayout.LayoutParams(0, MATCH, 1));
        tabs.addView(albumsTab, new LinearLayout.LayoutParams(0, MATCH, 1));
        dateButton = label(17, theme.text);
        dateButton.setGravity(Gravity.CENTER);
        dateButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        dateButton.setForeground(GalleryTheme.ripple(Color.TRANSPARENT, dp(27)));
        dateButton.setOnClickListener(view -> photos.setMode((mode + 1) % MODE_LABEL.length));
        FrameLayout.LayoutParams dateParams = new FrameLayout.LayoutParams(dp(52), dp(52),
                Gravity.END | Gravity.CENTER_VERTICAL);
        dateParams.setMarginEnd(dp(16));
        bottom.addView(dateButton, dateParams);
        glass = new GalleryGlass(content, tabs, dateButton, main);

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int aboveBottom = bars.bottom + dp(10);
            setMargins(toolbar, bars.left, bars.top, bars.right, 0);
            setMargins(content, bars.left, bars.top + dp(56), bars.right, 0);
            setMargins(bottom, bars.left, 0, bars.right, aboveBottom);
            int contentBottom = aboveBottom + dp(63);
            photos.setContentPadding(0, contentBottom);
            albumPhotos.setContentPadding(0, contentBottom);
            albums.setBottomPadding(contentBottom);
            empty.setPadding(dp(24), 0, dp(24), contentBottom);
            viewer.setContentInsets(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(root);
    }

    private void createEmptyState() {
        empty = new LinearLayout(this);
        empty.setGravity(Gravity.CENTER);
        empty.setOrientation(LinearLayout.VERTICAL);
        emptyTitle = label(17, theme.text);
        emptyTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        emptyTitle.setGravity(Gravity.CENTER);
        empty.addView(emptyTitle, new LinearLayout.LayoutParams(MATCH, WRAP));
        emptyHint = label(14, theme.secondary);
        emptyHint.setGravity(Gravity.CENTER);
        emptyHint.setPadding(0, dp(6), 0, dp(10));
        empty.addView(emptyHint, new LinearLayout.LayoutParams(MATCH, WRAP));
        emptyAction = new Button(this);
        emptyAction.setAllCaps(false);
        emptyAction.setTextColor(Color.BLACK);
        emptyAction.setPaddingRelative(dp(18), 0, dp(18), 0);
        emptyAction.setBackground(GalleryTheme.ripple(theme.accent, dp(24)));
        empty.addView(emptyAction, new LinearLayout.LayoutParams(WRAP, dp(48)));
        content.addView(empty, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void renderContent() {
        String query = searching ? searchField.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
        MediaLibrary.Album activeAlbum = albumKey == null ? null : library.findAlbum(albumKey);
        if (activeAlbum == null && loaded) albumKey = null;
        boolean albumList = onAlbums && albumKey == null;
        photos.setVisibility(onAlbums ? View.GONE : View.VISIBLE);
        albums.setVisibility(albumList ? View.VISIBLE : View.GONE);
        albumPhotos.setVisibility(onAlbums && !albumList ? View.VISIBLE : View.GONE);
        boolean nothing;
        if (!onAlbums) {
            visiblePhotos = filterItems(library.items, query);
            photos.setItems(visiblePhotos);
            nothing = visiblePhotos.isEmpty();
        } else if (albumList) {
            List<MediaLibrary.Album> visibleAlbums = library.albums;
            if (!query.isEmpty()) {
                visibleAlbums = new ArrayList<>();
                for (MediaLibrary.Album album : library.albums) {
                    if (matches(album.title, query) || matches(album.subtitle, query)
                            || matches(album.items.get(0).sourcePath, query)) visibleAlbums.add(album);
                }
            }
            albums.setAlbums(visibleAlbums);
            nothing = visibleAlbums.isEmpty();
        } else {
            List<MediaItem> items = activeAlbum == null ? Collections.emptyList() : activeAlbum.items;
            visibleAlbumPhotos = filterItems(items, query);
            albumPhotos.setItems(visibleAlbumPhotos);
            if (!TextUtils.equals(albumKey, gridAlbumKey)) {
                gridAlbumKey = albumKey;
                albumPhotos.setMode(TimelineGrid.DAY);
                albumPhotos.resetPosition();
            }
            nothing = visibleAlbumPhotos.isEmpty();
        }

        empty.setVisibility(nothing && loaded ? View.VISIBLE : View.GONE);
        if (nothing && loaded) {
            if (permissionState == 0) showAccessPrompt();
            else if (failed) showEmpty(R.string.load_failed, 0, R.string.retry, this::refreshMedia);
            else showEmpty(!query.isEmpty() ? R.string.no_results : albumList ? R.string.no_albums : R.string.no_media,
                    0, 0, null);
        }
        updateToolbar();
        updateNavigation();
    }

    private static List<MediaItem> filterItems(List<MediaItem> items, String query) {
        if (query.isEmpty()) return items;
        ArrayList<MediaItem> filtered = new ArrayList<>();
        for (MediaItem item : items) {
            if (matches(item.name, query) || matches(item.sourceName, query)
                    || matches(item.sourcePath, query)) filtered.add(item);
        }
        return filtered;
    }

    private static boolean matches(String value, String query) {
        return value.toLowerCase(Locale.ROOT).contains(query);
    }

    private void updateToolbar() {
        MediaLibrary.Album current = albumKey == null ? null : library.findAlbum(albumKey);
        back.setVisibility(searching || current != null ? View.VISIBLE : View.GONE);
        title.setVisibility(searching ? View.GONE : View.VISIBLE);
        searchField.setVisibility(searching ? View.VISIBLE : View.GONE);
        search.setVisibility(!searching && permissionState > 0 && !library.items.isEmpty() ? View.VISIBLE : View.GONE);
        manage.setVisibility(!searching && permissionState > 0 && (permissionState & 3) != 3 ? View.VISIBLE : View.GONE);
        if (onAlbums) title.setText(current == null ? getString(R.string.albums) : current.title);
        else if (visiblePhotos.isEmpty()) title.setText(R.string.photos);
        else title.setText(MediaDates.label(this, mode, visibleDate > 0 ? visibleDate : visiblePhotos.get(0).takenAt));
    }

    private void updateNavigation() {
        photosTab.select(!onAlbums);
        albumsTab.select(onAlbums);
        dateButton.setVisibility(onAlbums || searching ? View.GONE : View.VISIBLE);
        dateButton.setText(MODE_LABEL[mode]);
        dateButton.setContentDescription(getString(R.string.date_mode, getString(MODE_NAME[mode]),
                getString(MODE_NAME[(mode + 1) % MODE_NAME.length])));
    }

    private void switchTab(boolean albumsTab) {
        if (onAlbums == albumsTab) {
            if (onAlbums && albumKey != null) {
                stopSearch();
                albumKey = null;
                renderContent();
            } else if (!onAlbums && !searching) photos.resetPosition();
            return;
        }
        stopSearch();
        onAlbums = albumsTab;
        renderContent();
    }

    private void openAlbum(MediaLibrary.Album album) {
        stopSearch();
        albumKey = album.key;
        renderContent();
    }

    private void startSearch() {
        searching = true;
        renderContent();
        searchField.requestFocus();
        getSystemService(InputMethodManager.class).showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
    }

    private void stopSearch() {
        if (!searching) return;
        searching = false;
        main.removeCallbacks(filterMedia);
        hideKeyboard();
        searchField.clearFocus();
        searchField.setText("");
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(searchField.getWindowToken(), 0);
    }

    private void openPreview(List<MediaItem> items, MediaItem item) {
        int index = items.indexOf(item);
        if (index < 0) return;
        hideKeyboard();
        previewing = true;
        browser.setVisibility(View.INVISIBLE);
        viewer.open(items, index, this::restoreBrowser);
    }

    private void restoreBrowser() {
        previewing = false;
        viewer.setVisibility(View.GONE);
        browser.setVisibility(View.VISIBLE);
    }

    @Override public void onBackPressed() {
        if (previewing) {
            viewer.close();
            restoreBrowser();
        } else if (searching || albumKey != null && onAlbums) backFromBrowser();
        else super.onBackPressed();
    }

    private void backFromBrowser() {
        if (searching) stopSearch();
        else albumKey = null;
        renderContent();
    }

    private void refreshMedia() {
        int access = getMediaAccess();
        if (access != permissionState) {
            if (permissionState >= 0) {
                thumbnails.clear();
                library = MediaLibrary.EMPTY;
                loaded = false;
                if (previewing) {
                    viewer.close();
                    restoreBrowser();
                }
            }
            permissionState = access;
        }
        cancelRead();
        if (access == 0) {
            loaded = true;
            failed = false;
            renderContent();
            return;
        }
        if (!observing) {
            getContentResolver().registerContentObserver(MediaLibrary.IMAGES, true, mediaObserver);
            getContentResolver().registerContentObserver(MediaLibrary.VIDEOS, true, mediaObserver);
            observing = true;
        }
        renderContent();
        boolean images = (access & 5) != 0;
        boolean videos = (access & 6) != 0;
        CancellationSignal signal = new CancellationSignal();
        reading = signal;
        Context app = getApplicationContext();
        reader.execute(() -> {
            MediaLibrary result = null;
            try {
                if (!signal.isCanceled()) result = MediaLibrary.read(app, images, videos, signal);
            } catch (RuntimeException error) {
                if (!signal.isCanceled()) android.util.Log.w("KleeGallery", "MediaStore query failed", error);
            }
            MediaLibrary fetched = result;
            main.post(() -> {
                if (reading != signal) return;
                reading = null;
                loaded = true;
                failed = fetched == null;
                library = failed ? MediaLibrary.EMPTY : fetched;
                renderContent();
            });
        });
    }

    private void cancelRead() {
        if (reading == null) return;
        reading.cancel();
        reading = null;
    }

    private int getMediaAccess() {
        if (Build.VERSION.SDK_INT < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE) ? 3 : 0;
        int access = granted(Manifest.permission.READ_MEDIA_IMAGES) ? 1 : 0;
        if (granted(Manifest.permission.READ_MEDIA_VIDEO)) access |= 2;
        if (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) access |= 4;
        return access;
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private String[] mediaPermissions() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        if (Build.VERSION.SDK_INT >= 33) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    private void requestMedia() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("askedForMedia", true).apply();
        requestPermissions(mediaPermissions(), REQUEST_MEDIA);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQUEST_MEDIA) {
            // Reselection can change the set of readable rows with the same permission bits.
            if ((getMediaAccess() & 3) != 3) {
                thumbnails.clear();
                library = MediaLibrary.EMPTY;
                loaded = false;
            }
            refreshMedia();
        }
    }

    private void showAccessPrompt() {
        boolean settings = getPreferences(MODE_PRIVATE).getBoolean("askedForMedia", false);
        for (String permission : mediaPermissions()) {
            if (shouldShowRequestPermissionRationale(permission)) settings = false;
        }
        if (settings) showEmpty(R.string.permission_title, R.string.permission_description,
                R.string.permission_settings, () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))));
        else showEmpty(R.string.permission_title, R.string.permission_description,
                R.string.permission_action, this::requestMedia);
    }

    private void showEmpty(int text, int hint, int button, Runnable action) {
        emptyTitle.setText(text);
        emptyHint.setVisibility(hint == 0 ? View.GONE : View.VISIBLE);
        if (hint != 0) emptyHint.setText(hint);
        emptyAction.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) {
            emptyAction.setText(button);
            emptyAction.setOnClickListener(view -> action.run());
        }
    }

    private ImageButton iconButton(int drawable, int description) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(drawable);
        button.setColorFilter(theme.text);
        button.setContentDescription(getString(description));
        button.setBackground(GalleryTheme.ripple(0xff14151a, dp(22)));
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return button;
    }

    private TextView label(float size, int color) {
        TextView label = new TextView(this);
        label.setTextColor(color);
        label.setTextSize(size);
        label.setIncludeFontPadding(false);
        return label;
    }

    private void setMargins(View view, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (params.leftMargin == left && params.topMargin == top && params.rightMargin == right
                && params.bottomMargin == bottom) return;
        params.setMargins(left, top, right, bottom);
        view.setLayoutParams(params);
    }

    private int dp(float value) { return GalleryTheme.dp(this, value); }

    private final class Tab extends LinearLayout {
        private final ImageView icon;
        private final TextView text;

        Tab(int drawable, int label, Runnable choose) {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setFocusable(true);
            setOnClickListener(view -> choose.run());
            setContentDescription(getString(label));
            setBackground(GalleryTheme.ripple(Color.TRANSPARENT, dp(27)));
            icon = new ImageView(MainActivity.this);
            icon.setImageResource(drawable);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(dp(23), dp(23)));
            text = MainActivity.this.label(11, theme.text);
            text.setText(label);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams textParams = new LayoutParams(WRAP, WRAP);
            textParams.topMargin = dp(3);
            addView(text, textParams);
        }

        void select(boolean current) {
            setSelected(current);
            int color = current ? theme.accent : theme.text;
            icon.setColorFilter(color);
            text.setTextColor(color);
        }
    }
}
