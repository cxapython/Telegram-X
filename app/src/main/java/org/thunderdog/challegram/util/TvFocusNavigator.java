/*
 * This file is a part of Telegram X
 * https://github.com/TGX-Android/Telegram-X
 *
 * Telegram X is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package org.thunderdog.challegram.util;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import androidx.recyclerview.widget.RecyclerView;

import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.component.chat.MessageView;
import org.thunderdog.challegram.component.chat.MessagesHolder;
import org.thunderdog.challegram.component.chat.MessagesManager;
import org.thunderdog.challegram.component.dialogs.ChatView;
import org.thunderdog.challegram.data.TGMessage;
import org.thunderdog.challegram.data.TvMessageActions;
import org.thunderdog.challegram.navigation.DrawerController;
import org.thunderdog.challegram.navigation.NavigationController;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.v.MessagesRecyclerView;
import org.thunderdog.challegram.widget.BaseView;
import org.thunderdog.challegram.widget.PopupLayout;

import java.util.ArrayList;

/** Logical TV focus: highlighting a text field must not open the keyboard or steal editor focus. */
final class TvFocusNavigator implements ViewTreeObserver.OnPreDrawListener {
  private final BaseActivity activity;
  private final Highlight highlight;
  private final ArrayList<Target> targets = new ArrayList<>();
  private final int[] location = new int[2];
  private final Rect frameBounds = new Rect();
  private final ArrayList<Target> frameRow = new ArrayList<>();
  private View decor;
  private View scope;
  private Target selected;
  private Target pressed;

  TvFocusNavigator (BaseActivity activity) {
    this.activity = activity;
    highlight = new Highlight(activity.getResources().getDisplayMetrics().density);
  }

  boolean isActive () {
    return decor != null;
  }

  void start (View root) {
    if (decor != root) {
      stop();
      decor = root;
      decor.getOverlay().add(highlight);
      decor.getViewTreeObserver().addOnPreDrawListener(this);
    }
  }

  void stop () {
    if (decor != null) {
      ViewTreeObserver observer = decor.getViewTreeObserver();
      if (observer.isAlive()) {
        observer.removeOnPreDrawListener(this);
      }
      decor.getOverlay().remove(highlight);
      decor = null;
    }
    targets.clear();
    frameRow.clear();
    scope = null;
    select(null);
  }

  // Refresh only the current view's bounds during a frame. Scan the tree on
  // input or when the current view goes away (page change, recycling, etc.).
  @Override
  public boolean onPreDraw () {
    View root = currentScope();
    if (root != scope || selected == null || !selected.isCurrent()) {
      refresh();
    } else if (selected.message != null) {
      // The list and the canvas content can both move between key events.
      frameRow.clear();
      collectMessageRow((MessagesRecyclerView) selected.list, (MessageView) selected.view, frameRow);
      if (!restoreTarget(frameRow)) {
        refresh();
      }
      frameRow.clear();
    } else if (visibleBounds(selected.view, frameBounds) && isActionable(selected.view, frameBounds)) {
      drawHighlight(frameBounds);
    } else {
      refresh();
    }
    return true;
  }

  private View currentScope () {
    PopupLayout popup = activity.getCurrentPopupWindow();
    if (popup != null && popup.isBoundWindowShowing()) {
      return popup;
    }
    if (activity.isPasscodeShowing()) {
      return decor; // The regular content is detached while the app is locked.
    }
    DrawerController drawer = activity.getDrawer();
    if (drawer != null && drawer.isVisible()) {
      return drawer.getValue();
    }
    NavigationController navigation = activity.navigation();
    ViewController<?> controller = navigation.getCurrentStackItem();
    return controller != null ? controller.getValue() : activity.getContentView();
  }

  private void refresh () {
    View root = currentScope();
    if (root != scope) {
      scope = root;
      select(null);
    }
    targets.clear();
    collect(root);
    NavigationController navigation = activity.navigation();
    ViewController<?> controller = navigation.getCurrentStackItem();
    if (controller != null && root == controller.getValue()) {
      collect(navigation.getHeaderView());
      collect(navigation.getFloatingButton());
    }
    if (restoreTarget(targets)) {
      return;
    }
    for (Target target : targets) {
      if (target.message != null) {
        select(target);
        return;
      }
    }
    select(targets.isEmpty() ? null : targets.get(0));
  }

  private boolean restoreTarget (ArrayList<Target> candidates) {
    Target sameRow = null;
    for (Target target : candidates) {
      if (target.matches(selected)) {
        select(target);
        return true;
      }
      if (sameRow == null && target.message != null && target.sameRow(selected)) {
        sameRow = target;
      }
    }
    if (sameRow != null) {
      select(sameRow); // A link may have just been drawn, clipped, or replaced within the same message.
      return true;
    }
    return false;
  }

  private void collect (View view) {
    if (view == null || !view.isShown() || !view.isEnabled() || view.getAlpha() < .5f || view.getRootView() != decor) {
      return;
    }
    if (view instanceof MessagesRecyclerView) {
      MessagesRecyclerView list = (MessagesRecyclerView) view;
      for (int i = 0; i < list.getChildCount(); i++) {
        View child = list.getChildAt(i);
        MessageView row = MessagesHolder.findMessageView(child);
        if (row != null) {
          collectMessageRow(list, row, targets);
        } else {
          collect(child);
        }
      }
      return;
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        collect(group.getChildAt(i));
      }
    }
    if (view.hasOnClickListeners() || view instanceof EditText || view instanceof BaseView) {
      Rect bounds = new Rect();
      if (visibleBounds(view, bounds) && isActionable(view, bounds)) {
        Target target = new Target(view, bounds);
        if (target.isCurrent()) {
          targets.add(target);
        }
      }
    }
  }

  private void collectMessageRow (MessagesRecyclerView list, MessageView view, ArrayList<Target> out) {
    TGMessage message = view.getMessage();
    MessagesManager manager = list.getManager();
    if (message == null || manager == null) {
      return;
    }
    Rect visible = new Rect();
    Point origin = new Point();
    if (!visibleBounds(view, visible, origin)) {
      return;
    }
    Rect viewport = new Rect();
    Point listOrigin = new Point();
    if (!list.getGlobalVisibleRect(viewport, listOrigin)
        || !viewport.intersect(viewport.left, listOrigin.y + manager.getVisibleTop(list),
          viewport.right, listOrigin.y + manager.getVisibleBottom(list))
        || !visible.intersect(viewport)
        || visible.height() < Math.min(view.getHeight() / 2, highlight.minSize)) {
      return;
    }
    Target row = new Target(view, visible, message, null, null, 0, 0, 0);
    if (!row.isCurrent()) {
      return;
    }
    int first = out.size();
    Rect local = new Rect(visible);
    local.offset(-origin.x, -origin.y);
    TvMessageActions.collect(view, local, (content, action, part, bounds, x, y) -> {
      Rect global = new Rect(bounds);
      global.offset(origin.x, origin.y);
      out.add(new Target(view, global, message, content, action, part, x, y));
    });
    if (out.size() == first) {
      out.add(row); // Plain text participates in scrolling without turning OK into a tap.
    }
  }

  private boolean visibleBounds (View view, Rect out) {
    return visibleBounds(view, out, null);
  }

  private boolean visibleBounds (View view, Rect out, Point origin) {
    if (decor == null || view.getRootView() != decor || !view.getGlobalVisibleRect(out, origin)
        || out.width() < Math.min(view.getWidth() / 2, highlight.minSize)
        || out.height() < Math.min(view.getHeight() / 2, highlight.minSize)) {
      return false;
    }
    for (View child = view; child != decor;) {
      if (!child.isShown() || !child.isEnabled() || child.getAlpha() < .5f) {
        return false;
      }
      ViewParent parent = child.getParent();
      if (!(parent instanceof View)) {
        return false;
      }
      child = (View) parent;
    }
    return true;
  }

  private boolean isActionable (View view, Rect bounds) {
    if (view instanceof EditText || (view.isClickable() && view.hasOnClickListeners())) {
      return true;
    }
    if (view instanceof BaseView) {
      view.getLocationInWindow(location);
      return ((BaseView) view).needClickAt(view, bounds.exactCenterX() - location[0], bounds.exactCenterY() - location[1]);
    }
    return false;
  }

  boolean hasTarget () {
    refresh();
    return selected != null;
  }

  void move (int dx, int dy) {
    Target from = selected;
    if (from == null) {
      return;
    }
    Target next = null;
    if (from.message != null && dy != 0) {
      next = findMessageInDirection(from, dy, from.list);
      if (next == null && from.list.canScrollVertically(dy)) {
        int viewport = from.list.getHeight();
        int step = Math.min(viewport / 3, Math.max(highlight.minSize * 3, from.bounds.height()));
        from.list.scrollBy(0, dy * Math.max(1, step));
        refresh();
        // Prefer the newly exposed rows even when the selected holder was recycled.
        next = findMessageInDirection(from, dy, from.list);
        if (next == null) {
          for (Target candidate : targets) {
            if (candidate.message != null && candidate.list == from.list
                && (next == null || dy * candidate.bounds.centerY() > dy * next.bounds.centerY())) {
              next = candidate;
            }
          }
        }
        if (next != null) {
          select(next);
        }
        return;
      }
    } else if (from.message == null && dy != 0) {
      next = findMessageInDirection(from, dy, null);
    }
    if (next == null) {
      next = findNext(from, dx, dy);
    }
    if (next == null && from.message == null && scroll(from, dx, dy)) {
      refresh();
      if (!from.matches(selected)) {
        return;
      }
      next = findNext(selected, dx, dy);
    }
    if (next != null) {
      select(next);
      if (next.list != null && next.message == null) {
        next.view.requestRectangleOnScreen(new Rect(0, 0, next.view.getWidth(), next.view.getHeight()), true);
      }
    }
  }

  private Target findMessageInDirection (Target from, int dy, RecyclerView list) {
    Target result = null;
    int bestDistance = Integer.MAX_VALUE, bestOffset = Integer.MAX_VALUE;
    for (Target candidate : targets) {
      if (candidate.message == null || (list != null && candidate.list != list) || candidate.matches(from)) {
        continue;
      }
      int distance = dy * (candidate.bounds.centerY() - from.bounds.centerY());
      int offset = Math.abs(candidate.bounds.centerX() - from.bounds.centerX());
      if (distance > 0 && (distance < bestDistance || (distance == bestDistance && offset < bestOffset))) {
        bestDistance = distance;
        bestOffset = offset;
        result = candidate;
      }
    }
    return result;
  }

  private Target findNext (Target from, int dx, int dy) {
    Rect a = from.bounds;
    double best = Double.POSITIVE_INFINITY;
    Target result = null;
    for (Target candidate : targets) {
      if (candidate == from || isAncestor(candidate.view, from.view) || isAncestor(from.view, candidate.view)
          || (from.message != null && candidate.list == from.list && (dy != 0 || from.item != candidate.item))) {
        continue;
      }
      Rect b = candidate.bounds;
      double score = TvFocusSearch.score(dx, dy, a.left, a.top, a.right, a.bottom, b.left, b.top, b.right, b.bottom);
      if (score < best) {
        best = score;
        result = candidate;
      }
    }
    return result;
  }

  private static boolean isAncestor (View ancestor, View view) {
    for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
      if (parent == ancestor) {
        return true;
      }
    }
    return false;
  }

  private boolean scroll (Target from, int dx, int dy) {
    if (from == null) {
      return false;
    }
    int stepX = dx * Math.max(highlight.minSize, from.bounds.width());
    int stepY = dy * Math.max(highlight.minSize, from.bounds.height());
    for (ViewParent p = from.view.getParent(); p instanceof View && p != decor; p = p.getParent()) {
      View parent = (View) p;
      if ((parent instanceof RecyclerView || parent instanceof ScrollView || parent instanceof HorizontalScrollView)
          && (dx != 0 ? parent.canScrollHorizontally(dx) : parent.canScrollVertically(dy))) {
        parent.scrollBy(stepX, stepY);
        return true;
      }
    }
    return false;
  }

  void press () {
    pressed = selected;
    drawHighlight(selected != null ? selected.bounds : null);
  }

  void release (boolean activate) {
    Target target = pressed;
    pressed = null;
    if (decor != null) {
      refresh();
      if (activate && target != null && target.matches(selected)) {
        View view = selected.view;
        if (selected.message != null) {
          if (selected.action != null) {
            tapMessageAction(selected);
          }
        } else if (view instanceof EditText) {
          // Move into edit mode only on OK, then let the IME own the remote keys.
          if (view.requestFocus()) {
            InputMethodManager keyboard = (InputMethodManager) view.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) {
              keyboard.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
            }
          }
        } else {
          if (view instanceof BaseView) {
            // BaseView's framework click listener can consume performClick() without invoking the row listener.
            BaseView baseView = (BaseView) view;
            view.getLocationInWindow(location);
            Rect bounds = selected.bounds;
            float x = bounds.exactCenterX() - location[0];
            float y = bounds.exactCenterY() - location[1];
            if (baseView.needClickAt(view, x, y)) {
              baseView.onClickAt(view, x, y);
              return;
            }
          }
          if (view.isClickable()) {
            view.performClick();
          }
        }
      }
    }
  }

  private void tapMessageAction (Target target) {
    target.view.getLocationInWindow(location);
    float x = location[0] + target.tapX, y = location[1] + target.tapY;
    long downTime = SystemClock.uptimeMillis();
    if (dispatchTap(MotionEvent.ACTION_DOWN, downTime, x, y)) {
      boolean current = target.isCurrent() && currentScope() == scope;
      dispatchTap(current ? MotionEvent.ACTION_UP : MotionEvent.ACTION_CANCEL, downTime, x, y);
    }
  }

  private boolean dispatchTap (int action, long downTime, float x, float y) {
    MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
    event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    try {
      return activity.dispatchTouchEvent(event);
    } finally {
      event.recycle();
    }
  }

  private void select (Target target) {
    if (pressed != null && !pressed.matches(target)) {
      pressed = null;
    }
    selected = target;
    drawHighlight(target == null ? null : target.bounds);
  }

  private void drawHighlight (Rect bounds) {
    highlight.update(bounds, pressed != null);
  }

  private static final class Target {
    final View view;
    final Rect bounds;
    final RecyclerView list;
    final View item;
    final int position;
    final long itemId;
    final long chatId;
    final TGMessage message;
    final long messageId;
    final Object content;
    final Object action;
    final int part, tapX, tapY;

    Target (View view, Rect bounds) {
      this(view, bounds, null, null, null, 0, 0, 0);
    }

    Target (View view, Rect bounds, TGMessage message, Object content, Object action, int part, int tapX, int tapY) {
      this.view = view;
      this.bounds = bounds;
      this.message = message;
      this.messageId = message != null ? message.getId() : 0;
      this.content = content;
      this.action = action;
      this.part = part;
      this.tapX = tapX;
      this.tapY = tapY;
      View child = view;
      while (child.getParent() instanceof View && !(child.getParent() instanceof RecyclerView)) {
        child = (View) child.getParent();
      }
      list = child.getParent() instanceof RecyclerView ? (RecyclerView) child.getParent() : null;
      item = child;
      position = list != null ? list.getChildAdapterPosition(item) : RecyclerView.NO_POSITION;
      itemId = list != null ? list.getChildItemId(item) : RecyclerView.NO_ID;
      chatId = message != null ? message.getChatId() : view instanceof ChatView ? ((ChatView) view).getChatId() : 0;
    }

    boolean isCurrent () {
      return (!(view instanceof ChatView) || (chatId != 0 && chatId == ((ChatView) view).getChatId()))
        && (message == null || (list instanceof MessagesRecyclerView && message == ((MessageView) view).getMessage()
          && message.getId() == messageId && message.getChatId() == chatId))
        && (list == null || (item.getParent() == list && position != RecyclerView.NO_POSITION
          && position == list.getChildAdapterPosition(item) && itemId == list.getChildItemId(item)));
    }

    boolean sameRow (Target other) {
      return other != null && view == other.view && list == other.list && chatId == other.chatId
        && message == other.message && messageId == other.messageId;
    }

    boolean matches (Target other) {
      return sameRow(other) && position == other.position && itemId == other.itemId && content == other.content
        && action == other.action && part == other.part && isCurrent();
    }
  }

  private static final class Highlight extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect box = new Rect();
    private final Rect next = new Rect();
    private final float density;
    final int minSize;
    private boolean pressed;

    Highlight (float density) {
      this.density = density;
      minSize = Math.round(24 * density);
    }

    void update (Rect bounds, boolean pressed) {
      if (bounds == null) {
        next.setEmpty();
      } else {
        next.set(bounds);
        int inset = Math.round(density * 3);
        next.inset(Math.min(inset, (next.width() - 1) / 2), Math.min(inset, (next.height() - 1) / 2));
      }
      if (!box.equals(next) || pressed != this.pressed) {
        box.set(next);
        this.pressed = pressed;
        setBounds(box);
        invalidateSelf();
      }
    }

    @Override
    public void draw (Canvas canvas) {
      if (box.isEmpty()) {
        return;
      }
      float radius = 8 * density;
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(pressed ? 0x6655ddff : 0x2255ddff);
      canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, paint);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(6 * density);
      paint.setColor(Color.BLACK);
      canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, paint);
      paint.setStrokeWidth(3 * density);
      paint.setColor(pressed ? Color.WHITE : 0xff55ddff);
      canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, paint);
    }

    @Override
    public void setAlpha (int alpha) { }

    @Override
    public void setColorFilter (ColorFilter filter) { }

    @Override
    public int getOpacity () { return PixelFormat.TRANSLUCENT; }
  }
}
