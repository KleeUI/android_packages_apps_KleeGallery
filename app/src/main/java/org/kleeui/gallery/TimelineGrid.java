// Copyright (C) 2026 The KleeUI Project
// SPDX-License-Identifier: Apache-2.0

package org.kleeui.gallery;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.OverScroller;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class TimelineGrid extends View {
    public static final int DAY = 0;
    public static final int MONTH = 1;
    public static final int YEAR = 2;

    public interface Listener {
        void onModeChanged(int mode);
        void onItemClick(MediaItem item);
        default void onDateChanged(long takenAt) {}
    }

    private static final int[] COLUMNS = {3, 4, 8, 16};
    private static final float[] PINCH_THRESHOLDS = {1.19f, 1.31f, 1.31f};
    private static final int NO_ITEM = -1;

    private final GalleryTheme theme;
    private final ThumbnailLoader thumbnails;
    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface headingTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final RectF drawRect = new RectF();
    private final Rect sourceRect = new Rect();
    private final OverScroller scroller;
    private final AccessibilityManager accessibility;
    private final TimelineAccessibility nodes = new TimelineAccessibility();
    private final Runnable thumbnailReady = this::postInvalidateOnAnimation;
    private final int touchSlop;
    private final int minimumPinchSpan;
    private final int minVelocity;
    private final int maxVelocity;
    private final int headingHeight;
    private final float headingSize;
    private final float timestampSize;
    private final float density;

    private List<MediaItem> items = Collections.emptyList();
    private List<MediaItem> submittedItems;
    private String[] videoDurations = new String[0];
    private final List<List<Group>> groups = new ArrayList<>(3);
    private final Grid[] layouts = new Grid[COLUMNS.length];
    private Listener listener;
    private int level = 1;
    private float position;
    private int topPadding, bottomPadding;
    private float offsetX, offsetY;
    private ValueAnimator settle;
    private Anchor pinchAnchor;
    private float scaleSinceStep;
    private int pinchPointerA = -1, pinchPointerB = -1;
    private float previousPinchSpan;
    private long reportedDate = Long.MIN_VALUE;

    private VelocityTracker velocity;
    private int activePointer = -1;
    private float downX, downY, lastY;
    private boolean dragging, multiTouch;

    public TimelineGrid(Context context, GalleryTheme theme, ThumbnailLoader thumbnails) {
        super(context);
        this.theme = theme;
        this.thumbnails = thumbnails;
        density = getResources().getDisplayMetrics().density;
        headingHeight = dp(40);
        headingSize = 15 * getResources().getDisplayMetrics().scaledDensity;
        timestampSize = 10 * getResources().getDisplayMetrics().scaledDensity;
        scroller = new OverScroller(context);
        accessibility = context.getSystemService(AccessibilityManager.class);
        ViewConfiguration configuration = ViewConfiguration.get(context);
        touchSlop = configuration.getScaledTouchSlop();
        minimumPinchSpan = dp(20);
        minVelocity = configuration.getScaledMinimumFlingVelocity();
        maxVelocity = configuration.getScaledMaximumFlingVelocity();
        for (int mode = DAY; mode <= YEAR; mode++) groups.add(new ArrayList<>());
        setBackgroundColor(theme.background);
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        reportedDate = Long.MIN_VALUE;
        reportDate();
    }

    public void setItems(List<MediaItem> nextItems) {
        if (nextItems == submittedItems) return;
        submittedItems = nextItems;
        Grid previous = grid();
        Anchor anchor = previous == null ? null : findAnchor(previous, getWidth() / 2f, topPadding);
        Uri previousItem = anchor == null ? null : items.get(anchor.index).uri;
        stopMotion();
        nodes.clearFocus();
        items = new ArrayList<>(nextItems);
        videoDurations = new String[items.size()];
        buildGroups();
        buildLayouts(getWidth());
        if (previousItem != null && grid() != null) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).uri.equals(previousItem)) {
                    position = grid().itemTop(i) + grid().edge * anchor.y + anchor.extraY;
                    break;
                }
            }
        }
        setPosition(position);
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    public void setMode(int mode) {
        int newLevel;
        switch (mode) {
            case DAY: newLevel = 1; break;
            case MONTH: newLevel = 2; break;
            case YEAR: newLevel = 3; break;
            default: throw new IllegalArgumentException("Unknown timeline mode " + mode);
        }
        if (newLevel == level) return;
        stopMotion();
        Grid current = grid();
        Anchor anchor = current == null ? null : findAnchor(current, getWidth() / 2f, topPadding);
        level = newLevel;
        changeModeNotification();
        if (anchor != null) {
            Grid next = grid();
            position = next.itemTop(anchor.index) + next.edge * anchor.y + anchor.extraY;
        }
        setPosition(position);
    }

    public void setContentPadding(int top, int bottom) {
        top = Math.max(0, top);
        bottom = Math.max(0, bottom);
        if (top == topPadding && bottom == bottomPadding) return;
        topPadding = top;
        bottomPadding = bottom;
        setPosition(position);
    }

    public void resetPosition() {
        stopMotion();
        setPosition(0);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        int index = grid() == null || items.isEmpty() ? NO_ITEM : topItem(grid());
        stopMotion();
        buildLayouts(width);
        if (index != NO_ITEM && grid() != null) position = grid().itemTop(index);
        setPosition(position);
    }

    private int mode() {
        return Math.max(DAY, level - 1);
    }

    private void buildGroups() {
        for (List<Group> list : groups) list.clear();
        int[] starts = new int[3];
        long[] keys = {Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
        ZoneId zone = ZoneId.systemDefault();
        for (int i = 0; i < items.size(); i++) {
            long time = items.get(i).takenAt;
            LocalDate date = time <= 0 ? null : Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
            long year = date == null ? Long.MIN_VALUE : date.getYear();
            long month = date == null ? Long.MIN_VALUE : year * 12 + date.getMonthValue();
            long day = date == null ? Long.MIN_VALUE : date.toEpochDay();
            finishGroup(DAY, i, day, starts, keys);
            finishGroup(MONTH, i, month, starts, keys);
            finishGroup(YEAR, i, year, starts, keys);
        }
        if (items.isEmpty()) return;
        for (int mode = DAY; mode <= YEAR; mode++) addGroup(mode, starts[mode], items.size());
    }

    private void finishGroup(int mode, int index, long key, int[] starts, long[] keys) {
        if (keys[mode] == key) return;
        if (index > starts[mode]) addGroup(mode, starts[mode], index);
        starts[mode] = index;
        keys[mode] = key;
    }

    private void addGroup(int mode, int start, int end) {
        long date = items.get(start).takenAt;
        String label = start == 0 ? "" : MediaDates.label(getContext(), mode, date);
        groups.get(mode).add(new Group(start, end, date, label));
    }

    private void buildLayouts(int width) {
        for (int detail = 0; detail < layouts.length; detail++) {
            int columns = COLUMNS[detail];
            float gap = width >= columns * 2 ? dp(columns <= 4 ? 2 : 1) : 0;
            layouts[detail] = width > 0 ? new Grid(groups.get(Math.max(DAY, detail - 1)),
                    width, columns, gap, headingHeight) : null;
        }
    }

    private Grid grid() {
        return layouts[level];
    }

    private void setPosition(float value) {
        position = clamp(value, 0, scrollLimit());
        reportDate();
        invalidate();
    }

    private float scrollLimit() {
        Grid current = grid();
        return current == null ? 0 : Math.max(0, current.height - viewportHeight());
    }

    private int viewportHeight() {
        return Math.max(0, getHeight() - topPadding - bottomPadding);
    }

    private int topItem(Grid current) {
        int group = current.groupAt(position);
        int row = Math.max(0, (int) ((position - current.photosTop(group)) / current.stride));
        Group range = current.groups.get(group);
        return Math.min(range.end - 1, current.firstInRow(group, row));
    }

    private void reportDate() {
        if (listener == null) return;
        Grid current = grid();
        long date = items.isEmpty() ? 0 : current == null ? items.get(0).takenAt
                : current.groups.get(current.groupAt(position - offsetY)).date;
        if (date != reportedDate) {
            reportedDate = date;
            listener.onDateChanged(date);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Grid current = grid();
        if (current == null || items.isEmpty() || viewportHeight() <= 0) return;
        float origin = topPadding - position + offsetY;
        float visibleTop = topPadding - origin;
        float visibleBottom = getHeight() - origin;
        int restore = canvas.save();
        canvas.clipRect(0, topPadding, getWidth(), getHeight());
        for (int group = current.groupAt(visibleTop); group < current.groups.size()
                && current.groupTop[group] < visibleBottom; group++) {
            Group range = current.groups.get(group);
            if (group != 0 && current.photosTop(group) > visibleTop) {
                paint.setColor(theme.text);
                paint.setTypeface(headingTypeface);
                paint.setTextSize(headingSize);
                canvas.drawText(range.label, dp(14), origin + current.groupTop[group] + dp(27), paint);
            }
            float photosTop = current.photosTop(group);
            int firstRow = Math.max(0, (int) ((visibleTop - photosTop) / current.stride));
            int first = current.firstInRow(group, firstRow);
            for (int index = first; index < range.end; index++) {
                int relative = index - range.start + current.leading[group];
                float top = photosTop + (relative / current.columns) * current.stride;
                if (top >= visibleBottom) break;
                float left = offsetX + (relative % current.columns) * current.stride;
                if (top + current.edge < visibleTop || left + current.edge < 0 || left >= getWidth()) continue;
                drawTile(canvas, current, index, left, origin + top);
            }
        }
        canvas.restoreToCount(restore);
    }

    private void drawTile(Canvas canvas, Grid current, int index, float left, float top) {
        MediaItem item = items.get(index);
        int edge = (int) Math.ceil(current.edge);
        drawRect.set(left, top, left + current.edge, top + current.edge);
        Bitmap image = thumbnails.get(item, edge);
        if (image == null) {
            thumbnails.request(item, edge, thumbnailReady);
            image = thumbnails.getApproximate(item, edge);
        }
        if (image == null) {
            paint.setColor(theme.placeholder);
            canvas.drawRect(drawRect, paint);
        } else {
            int cut = Math.min(image.getWidth(), image.getHeight());
            int x = (image.getWidth() - cut) / 2;
            int y = (image.getHeight() - cut) / 2;
            sourceRect.set(x, y, x + cut, y + cut);
            canvas.drawBitmap(image, sourceRect, drawRect, imagePaint);
        }
        if (item.video && current.columns <= 4) drawDuration(canvas, index, left + current.edge, top + current.edge);
    }

    private void drawDuration(Canvas canvas, int index, float right, float bottom) {
        String time = videoDurations[index];
        if (time == null) videoDurations[index] = time = durationLabel(items.get(index).duration / 1000);
        paint.setTextSize(timestampSize);
        paint.setTypeface(Typeface.DEFAULT);
        float padding = dp(4);
        float rightEdge = right - padding;
        float bottomEdge = bottom - padding;
        float width = paint.measureText(time);
        paint.setColor(0xa6000000);
        canvas.drawRoundRect(rightEdge - width - 2 * padding, bottomEdge - dp(16),
                rightEdge, bottomEdge, dp(4), dp(4), paint);
        paint.setColor(Color.WHITE);
        canvas.drawText(time, rightEdge - width - padding, bottomEdge - padding, paint);
    }

    private static String durationLabel(long seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (items.isEmpty()) return false;
            stopMotion();
            endTouch();
            downX = event.getX();
            downY = lastY = event.getY();
            activePointer = event.getPointerId(0);
            dragging = multiTouch = false;
            velocity = VelocityTracker.obtain();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            multiTouch = true;
            disallowIntercept();
            if (event.getPointerCount() == 2) beginPinch(event);
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            int lifted = event.getPointerId(event.getActionIndex());
            if (lifted == pinchPointerA || lifted == pinchPointerB) endPinch();
        }
        if (velocity != null && !multiTouch) velocity.addMovement(event);
        if (action == MotionEvent.ACTION_MOVE && multiTouch) {
            movePinch(event);
        } else if (action == MotionEvent.ACTION_MOVE) {
            int pointer = event.findPointerIndex(activePointer);
            if (pointer >= 0) {
                float y = event.getY(pointer);
                if (!dragging && Math.abs(y - downY) > touchSlop) {
                    dragging = true;
                    lastY = downY + Math.copySign(touchSlop, y - downY);
                    disallowIntercept();
                }
                if (dragging) {
                    setPosition(position + lastY - y);
                    lastY = y;
                }
            }
        } else if (action == MotionEvent.ACTION_UP) {
            endPinch();
            if (dragging && !multiTouch && velocity != null) {
                velocity.computeCurrentVelocity(1000, maxVelocity);
                int speed = Math.round(-velocity.getYVelocity(activePointer));
                if (Math.abs(speed) >= minVelocity) fling(speed);
            } else if (!multiTouch && Math.hypot(event.getX() - downX, event.getY() - downY) <= touchSlop) {
                int index = hitItem(event.getX(), event.getY());
                if (index != NO_ITEM) {
                    performClick();
                    activate(index);
                }
            }
            endTouch();
        } else if (action == MotionEvent.ACTION_CANCEL) {
            endPinch();
            endTouch();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public boolean canScrollVertically(int direction) {
        return direction < 0 ? position > 0 : position < scrollLimit();
    }

    private void fling(int velocity) {
        scroller.fling(0, Math.round(position), 0, velocity, 0, 0, 0, (int) Math.ceil(scrollLimit()));
        postInvalidateOnAnimation();
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            setPosition(scroller.getCurrY());
            postInvalidateOnAnimation();
        }
    }

    private void endTouch() {
        if (velocity != null) velocity.recycle();
        velocity = null;
        activePointer = -1;
        dragging = false;
    }

    private void disallowIntercept() {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
    }

    private void stopMotion() {
        scroller.forceFinished(true);
        if (settle != null) settle.cancel();
        offsetX = offsetY = 0;
        pinchAnchor = null;
        pinchPointerA = pinchPointerB = -1;
    }

    private void settleOffsets() {
        if (offsetX == 0 && offsetY == 0) return;
        if (settle != null) settle.cancel();
        float startX = offsetX;
        float startY = offsetY;
        settle = ValueAnimator.ofFloat(1f, 0f);
        settle.setDuration(180);
        settle.addUpdateListener(animator -> {
            float fraction = (float) animator.getAnimatedValue();
            offsetX = startX * fraction;
            offsetY = startY * fraction;
            reportDate();
            invalidate();
        });
        settle.start();
    }

    private void changeModeNotification() {
        if (listener != null) listener.onModeChanged(mode());
        reportedDate = Long.MIN_VALUE;
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    private void beginPinch(MotionEvent event) {
        Grid current = grid();
        if (current == null || items.isEmpty()) return;
        if (settle != null) settle.cancel();
        pinchPointerA = event.getPointerId(0);
        pinchPointerB = event.getPointerId(1);
        float focusX = (event.getX(0) + event.getX(1)) / 2;
        float focusY = (event.getY(0) + event.getY(1)) / 2;
        pinchAnchor = findAnchor(current, focusX, focusY);
        previousPinchSpan = pinchSpan(event, 0, 1);
        scaleSinceStep = 1f;
    }

    private float pinchSpan(MotionEvent event, int a, int b) {
        return Math.max(minimumPinchSpan, (float) Math.hypot(
                event.getX(b) - event.getX(a), event.getY(b) - event.getY(a)));
    }

    private void movePinch(MotionEvent event) {
        Anchor anchor = pinchAnchor;
        if (anchor == null) return;
        int a = event.findPointerIndex(pinchPointerA);
        int b = event.findPointerIndex(pinchPointerB);
        if (a < 0 || b < 0) {
            endPinch();
            return;
        }
        float span = pinchSpan(event, a, b);
        scaleSinceStep *= span / previousPinchSpan;
        previousPinchSpan = span;
        int oldMode = mode();
        int oldLevel = level;
        while (level > 0 && scaleSinceStep >= PINCH_THRESHOLDS[level - 1]) {
            scaleSinceStep /= PINCH_THRESHOLDS[--level];
        }
        while (level < layouts.length - 1 && scaleSinceStep <= 1f / PINCH_THRESHOLDS[level]) {
            scaleSinceStep *= PINCH_THRESHOLDS[level++];
        }
        if (level == 0 && scaleSinceStep > 1f || level == layouts.length - 1 && scaleSinceStep < 1f) {
            scaleSinceStep = 1f;
        }
        if (mode() != oldMode) changeModeNotification();
        Grid target = grid();
        float focusX = (event.getX(a) + event.getX(b)) / 2;
        float focusY = (event.getY(a) + event.getY(b)) / 2;
        if (level != oldLevel) {
            float naturalLeft = focusX - target.edge * anchor.x - anchor.extraX;
            target.alignAnchorColumn(anchor.index, naturalLeft);
        }
        offsetX = focusX - target.itemLeft(anchor.index) - target.edge * anchor.x - anchor.extraX;
        float desired = topPadding + target.itemTop(anchor.index) + target.edge * anchor.y
                + anchor.extraY - focusY;
        offsetY = clamp(desired, 0, scrollLimit()) - desired;
        setPosition(desired);
    }

    private void endPinch() {
        if (pinchAnchor == null) return;
        pinchAnchor = null;
        pinchPointerA = pinchPointerB = -1;
        settleOffsets();
    }

    private Anchor findAnchor(Grid current, float viewX, float viewY) {
        if (items.isEmpty()) return null;
        float x = viewX - offsetX;
        float y = viewY - topPadding + position - offsetY;
        int group = current.groupAt(y);
        int photo = nearestInGroup(current, group, x, y);
        // A heading may be closer to the previous group's final row than its own first row.
        if (group > 0 && y < current.photosTop(group)) {
            int previous = nearestInGroup(current, group - 1, x, y);
            if (distanceToItem(current, previous, x, y) < distanceToItem(current, photo, x, y)) photo = previous;
        }
        float localX = x - current.itemLeft(photo);
        float localY = y - current.itemTop(photo);
        float insideX = clamp(localX, 0, current.edge);
        float insideY = clamp(localY, 0, current.edge);
        return new Anchor(photo, insideX / current.edge, insideY / current.edge,
                localX - insideX, localY - insideY);
    }

    private static int nearestInGroup(Grid current, int group, float x, float y) {
        Group range = current.groups.get(group);
        int leading = current.leading[group];
        int lastRow = (range.end - range.start + leading - 1) / current.columns;
        int row = (int) clamp((float) Math.floor((y - current.photosTop(group) + current.gap / 2)
                / current.stride), 0, lastRow);
        int start = range.start + row * current.columns - leading;
        int column = (int) clamp((float) Math.floor((x + current.gap / 2) / current.stride),
                Math.max(0, range.start - start), Math.min(current.columns, range.end - start) - 1);
        return start + column;
    }

    private static float distanceToItem(Grid current, int index, float x, float y) {
        float localX = x - current.itemLeft(index);
        float localY = y - current.itemTop(index);
        return Math.abs(localX - clamp(localX, 0, current.edge)) + Math.abs(localY - clamp(localY, 0, current.edge));
    }

    private int hitItem(float x, float y) {
        Grid current = grid();
        if (current == null || items.isEmpty() || x < 0 || x >= getWidth()
                || y < topPadding || y >= getHeight() - bottomPadding) return NO_ITEM;
        x -= offsetX;
        y += position - topPadding - offsetY;
        int index = nearestInGroup(current, current.groupAt(y), x, y);
        float left = current.itemLeft(index);
        float top = current.itemTop(index);
        return x >= left && x < left + current.edge && y >= top && y < top + current.edge ? index : NO_ITEM;
    }

    private void activate(int index) {
        if (listener != null && index >= 0 && index < items.size()) listener.onItemClick(items.get(index));
    }

    private int dp(float value) {
        return Math.round(value * density);
    }

    private static float clamp(float n, float min, float max) {
        return Math.max(min, Math.min(max, n));
    }

    private static final class Group {
        final int start, end;
        final long date;
        final String label;

        Group(int start, int end, long date, String label) {
            this.start = start;
            this.end = end;
            this.date = date;
            this.label = label;
        }
    }

    private static final class Grid {
        final List<Group> groups;
        final float[] groupTop;
        final int[] leading;
        final int columns, heading;
        final float gap, edge, stride;
        float height;

        Grid(List<Group> groups, int width, int columns, float gap, int heading) {
            this.groups = groups;
            this.columns = columns;
            this.heading = heading;
            this.gap = gap;
            edge = (width - (columns - 1) * gap) / columns;
            stride = edge + gap;
            groupTop = new float[groups.size()];
            leading = new int[groups.size()];
            layoutFrom(0);
        }

        private void layoutFrom(int start) {
            if (groupTop.length == 0) return;
            float top = groupTop[start];
            for (int i = start; i < groups.size(); i++) {
                groupTop[i] = top;
                Group range = groups.get(i);
                int rows = (range.end - range.start + leading[i] + columns - 1) / columns;
                top = photosTop(i) + rows * stride;
            }
            height = top;
        }

        float photosTop(int group) {
            return groupTop[group] + (group == 0 ? 0 : heading);
        }

        int groupAt(float y) {
            int low = 0;
            int high = groupTop.length;
            while (low + 1 < high) {
                int mid = (low + high) >>> 1;
                if (y >= groupTop[mid]) low = mid;
                else high = mid;
            }
            return low;
        }

        int itemGroup(int index) {
            int low = 0;
            int high = groups.size();
            while (low + 1 < high) {
                int mid = (low + high) >>> 1;
                if (index >= groups.get(mid).start) low = mid;
                else high = mid;
            }
            return low;
        }

        float itemTop(int index) {
            int group = itemGroup(index);
            return photosTop(group) + ((index - groups.get(group).start + leading[group]) / columns) * stride;
        }

        float itemLeft(int index) {
            int group = itemGroup(index);
            return ((index - groups.get(group).start + leading[group]) % columns) * stride;
        }

        int firstInRow(int group, int row) {
            int start = groups.get(group).start;
            return start + Math.max(0, row * columns - leading[group]);
        }

        void alignAnchorColumn(int index, float naturalLeft) {
            int group = itemGroup(index);
            int column = (int) clamp(Math.round(naturalLeft / stride), 0, columns - 1);
            int relative = (index - groups.get(group).start) % columns;
            int slots = (column - relative + columns) % columns;
            if (slots != leading[group]) {
                leading[group] = slots;
                layoutFrom(group);
            }
        }
    }

    private static final class Anchor {
        final int index;
        final float x, y, extraX, extraY;

        Anchor(int index, float x, float y, float extraX, float extraY) {
            this.index = index;
            this.x = x;
            this.y = y;
            this.extraX = extraX;
            this.extraY = extraY;
        }
    }

    @Override
    public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return nodes;
    }

    @Override
    public boolean dispatchHoverEvent(MotionEvent event) {
        if (accessibility == null || !accessibility.isTouchExplorationEnabled()) return super.dispatchHoverEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
                return nodes.hover(hitItem(event.getX(), event.getY()));
            case MotionEvent.ACTION_HOVER_EXIT:
                return nodes.hover(NO_ITEM);
            default:
                return super.dispatchHoverEvent(event);
        }
    }

    private final class TimelineAccessibility extends AccessibilityNodeProvider {
        private int focused = NO_ITEM;
        private int hovered = NO_ITEM;

        @Override
        public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            Grid current = grid();
            if (id == HOST_VIEW_ID) {
                AccessibilityNodeInfo host = AccessibilityNodeInfo.obtain(TimelineGrid.this);
                onInitializeAccessibilityNodeInfo(host);
                host.setClassName("android.widget.GridView");
                host.setScrollable(scrollLimit() > 0);
                if (canScrollVertically(-1)) host.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                if (canScrollVertically(1)) host.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                if (current != null && !items.isEmpty()) addVisibleChildren(host, current);
                return host;
            }
            int index = id;
            if (current == null || index < 0 || index >= items.size()) return null;
            MediaItem item = items.get(index);
            AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain();
            node.setClassName("android.widget.ImageView");
            node.setPackageName(getContext().getPackageName());
            node.setSource(TimelineGrid.this, id);
            node.setParent(TimelineGrid.this);
            node.setContentDescription(description(item));
            node.setEnabled(true);
            node.setFocusable(true);
            node.setClickable(true);
            node.setAccessibilityFocused(index == focused);
            node.addAction(AccessibilityNodeInfo.ACTION_CLICK);
            node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN);
            node.addAction(index == focused ? AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                    : AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
            Rect bounds = itemBounds(current, index);
            node.setBoundsInParent(bounds);
            boolean visible = bounds.intersect(0, topPadding, getWidth(), getHeight() - bottomPadding);
            int[] location = new int[2];
            getLocationOnScreen(location);
            bounds.offset(location[0], location[1]);
            node.setBoundsInScreen(bounds);
            node.setVisibleToUser(visible && isShown());
            return node;
        }

        private void addVisibleChildren(AccessibilityNodeInfo host, Grid current) {
            float visibleTop = position - offsetY;
            float visibleBottom = visibleTop + viewportHeight();
            for (int g = current.groupAt(visibleTop); g < current.groups.size()
                    && current.groupTop[g] < visibleBottom; g++) {
                Group group = current.groups.get(g);
                float photosTop = current.photosTop(g);
                int row = Math.max(0, (int) ((visibleTop - photosTop) / current.stride));
                for (int i = current.firstInRow(g, row); i < group.end; i++) {
                    Rect bounds = itemBounds(current, i);
                    if (bounds.top >= getHeight() - bottomPadding) break;
                    if (bounds.intersects(0, topPadding, getWidth(), getHeight() - bottomPadding)) {
                        host.addChild(TimelineGrid.this, i);
                    }
                }
            }
        }

        private Rect itemBounds(Grid current, int index) {
            float left = current.itemLeft(index) + offsetX;
            float top = current.itemTop(index) + topPadding - position + offsetY;
            return new Rect((int) Math.floor(left), (int) Math.floor(top),
                    (int) Math.ceil(left + current.edge), (int) Math.ceil(top + current.edge));
        }

        @Override
        public AccessibilityNodeInfo findFocus(int focus) {
            return focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focused != NO_ITEM
                    ? createAccessibilityNodeInfo(focused) : null;
        }

        @Override
        public boolean performAction(int id, int action, Bundle arguments) {
            if (id == HOST_VIEW_ID) {
                if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && canScrollVertically(1)) {
                    scrollPage(1);
                    return true;
                }
                if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && canScrollVertically(-1)) {
                    scrollPage(-1);
                    return true;
                }
                return TimelineGrid.this.performAccessibilityAction(action, arguments);
            }
            if (id < 0 || id >= items.size()) return false;
            if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                activate(id);
                return true;
            }
            if (action == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS && focused != id) {
                clearFocus();
                focused = id;
                sendItemEvent(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
                return true;
            }
            if (action == AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS && focused == id) {
                clearFocus();
                return true;
            }
            if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId() && grid() != null) {
                float top = grid().itemTop(id);
                stopMotion();
                setPosition(Math.min(top, Math.max(position, top + grid().edge - viewportHeight())));
                sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED);
                return true;
            }
            return false;
        }

        private void scrollPage(int direction) {
            stopMotion();
            setPosition(position + direction * Math.max(1, viewportHeight() - dp(24)));
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED);
        }

        void clearFocus() {
            if (focused == NO_ITEM) return;
            int previous = focused;
            focused = NO_ITEM;
            sendItemEvent(previous, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED);
        }

        boolean hover(int index) {
            if (index == hovered) return index != NO_ITEM;
            int previous = hovered;
            hovered = index;
            if (index != NO_ITEM) sendItemEvent(index, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER);
            if (previous != NO_ITEM) sendItemEvent(previous, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT);
            return index != NO_ITEM || previous != NO_ITEM;
        }

        private void sendItemEvent(int index, int type) {
            ViewParent parent = getParent();
            if (parent == null || accessibility == null || !accessibility.isEnabled()
                    || index < 0 || index >= items.size()) return;
            AccessibilityEvent event = AccessibilityEvent.obtain(type);
            event.setPackageName(getContext().getPackageName());
            event.setClassName("android.widget.ImageView");
            event.setSource(TimelineGrid.this, index);
            event.setContentDescription(description(items.get(index)));
            event.setEnabled(true);
            parent.requestSendAccessibilityEvent(TimelineGrid.this, event);
        }

        private String description(MediaItem item) {
            String description = item.name + ", " + MediaDates.label(getContext(), DAY, item.takenAt);
            return item.video ? description + ", " + durationLabel(item.duration / 1000) : description;
        }
    }
}
