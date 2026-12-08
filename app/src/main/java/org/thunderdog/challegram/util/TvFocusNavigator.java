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
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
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
import org.thunderdog.challegram.component.dialogs.ChatView;
import org.thunderdog.challegram.navigation.DrawerController;
import org.thunderdog.challegram.navigation.NavigationController;
import org.thunderdog.challegram.navigation.ViewController;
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
    scope = null;
    select(null);
  }

  // Refresh only the current view's bounds during a frame. Scan the tree on
  // input or when the current view goes away (page change, recycling, etc.).
  @Override
  public boolean onPreDraw () {
    View root = currentScope();
    if (root != scope || selected == null || !selected.isCurrent() || !visibleBounds(selected.view, frameBounds)
        || !isActionable(selected.view, frameBounds)) {
      refresh();
    } else {
      drawHighlight(frameBounds);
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
    for (Target target : targets) {
      if (target.matches(selected)) {
        select(target);
        return;
      }
    }
    select(targets.isEmpty() ? null : targets.get(0));
  }

  private void collect (View view) {
    if (view == null || !view.isShown() || !view.isEnabled() || view.getAlpha() < .5f || view.getRootView() != decor) {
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

  private boolean visibleBounds (View view, Rect out) {
    if (decor == null || view.getRootView() != decor || !view.getGlobalVisibleRect(out)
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
    Target next = findNext(from, dx, dy);
    if (next == null && scroll(from, dx, dy)) {
      refresh();
      if (!from.matches(selected)) {
        return;
      }
      next = findNext(selected, dx, dy);
    }
    if (next != null) {
      select(next);
      if (next.list != null) {
        next.view.requestRectangleOnScreen(new Rect(0, 0, next.view.getWidth(), next.view.getHeight()), true);
      }
    }
  }

  private Target findNext (Target from, int dx, int dy) {
    if (from == null) {
      return null;
    }
    Rect a = from.bounds;
    double best = Double.POSITIVE_INFINITY;
    Target result = null;
    for (Target candidate : targets) {
      if (candidate == from || isAncestor(candidate.view, from.view) || isAncestor(from.view, candidate.view)) {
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
        if (view instanceof EditText) {
          // Move into edit mode only on OK, then let the IME own the remote keys.
          if (view.requestFocus()) {
            InputMethodManager keyboard = (InputMethodManager) view.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) {
              keyboard.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
            }
          }
        } else if ((!view.isClickable() || !view.performClick()) && view instanceof BaseView) {
          view.getLocationInWindow(location);
          Rect bounds = selected.bounds;
          ((BaseView) view).onClickAt(view, bounds.exactCenterX() - location[0], bounds.exactCenterY() - location[1]);
        }
      }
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

    Target (View view, Rect bounds) {
      this.view = view;
      this.bounds = bounds;
      View child = view;
      while (child.getParent() instanceof View && !(child.getParent() instanceof RecyclerView)) {
        child = (View) child.getParent();
      }
      list = child.getParent() instanceof RecyclerView ? (RecyclerView) child.getParent() : null;
      item = child;
      position = list != null ? list.getChildAdapterPosition(item) : RecyclerView.NO_POSITION;
      itemId = list != null ? list.getChildItemId(item) : RecyclerView.NO_ID;
      chatId = view instanceof ChatView ? ((ChatView) view).getChatId() : 0;
    }

    boolean isCurrent () {
      return (!(view instanceof ChatView) || (chatId != 0 && chatId == ((ChatView) view).getChatId()))
        && (list == null || (item.getParent() == list && position != RecyclerView.NO_POSITION
          && position == list.getChildAdapterPosition(item) && itemId == list.getChildItemId(item)));
    }

    boolean matches (Target other) {
      return other != null && view == other.view && list == other.list && position == other.position
        && itemId == other.itemId && chatId == other.chatId && isCurrent();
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
        next.inset(Math.round(density * 3), Math.round(density * 3));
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
