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

import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.HashSet;
import java.util.Set;

/** A TV-only pointer for the touch-driven UI, including views without focusable children. */
public final class TvRemotePointer {
  private final Activity activity;
  private final Set<Long> capturedKeys = new HashSet<>();
  private final Cursor cursor;

  private View decor;
  private float x, y;
  private Long pressKey;
  private long pressTime;
  private long lastScrollTime;

  public TvRemotePointer (Activity activity) {
    this.activity = activity;
    cursor = new Cursor(activity.getResources().getDisplayMetrics().density);
  }

  public static boolean isTelevision (Activity activity) {
    return (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
      || activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
  }

  public boolean dispatchKeyEvent (KeyEvent event, boolean keyboardVisible) {
    int code = event.getKeyCode();
    long key = ((long) event.getDeviceId() << 32) | code;
    if (event.getAction() == KeyEvent.ACTION_UP) {
      if (!capturedKeys.remove(key)) {
        return false;
      }
      if (pressKey != null && pressKey == key) {
        finishPress(event.isCanceled() ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP);
      }
      return true;
    }
    if (event.getAction() != KeyEvent.ACTION_DOWN) {
      return false;
    }
    if (code == KeyEvent.KEYCODE_BACK || keyboardVisible) {
      hide();
      return capturedKeys.contains(key);
    }

    int dx = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
    int dy = code == KeyEvent.KEYCODE_DPAD_UP ? -1 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
    InputDevice device = event.getDevice();
    boolean confirm = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_BUTTON_A
      || (code == KeyEvent.KEYCODE_ENTER && device != null && device.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC);
    if (!confirm && dx == 0 && dy == 0) {
      return false;
    }
    if (event.getRepeatCount() != 0 && !capturedKeys.contains(key)) {
      return false;
    }
    if (!show()) {
      return capturedKeys.contains(key);
    }
    capturedKeys.add(key);

    if (confirm) {
      if (event.getRepeatCount() == 0 && pressKey == null) {
        pressKey = key;
        pressTime = SystemClock.uptimeMillis();
        dispatchTouch(MotionEvent.ACTION_DOWN, pressTime);
      }
    } else {
      move(dx, dy, event.getRepeatCount());
    }
    return true;
  }

  private boolean show () {
    View view = activity.getWindow().getDecorView();
    int width = view.getWidth();
    int height = view.getHeight();
    if (width == 0 || height == 0) {
      return false;
    }
    if (decor != view) {
      hide();
      decor = view;
      x = width / 2f;
      y = height / 2f;
      cursor.setBounds(0, 0, width, height);
      cursor.move(x, y);
      decor.getOverlay().add(cursor);
    } else if (cursor.getBounds().width() != width || cursor.getBounds().height() != height) {
      cursor.setBounds(0, 0, width, height);
      x = Math.min(x, width - 1);
      y = Math.min(y, height - 1);
      cursor.move(x, y);
    }
    return true;
  }

  private void move (int dx, int dy, int repeats) {
    float base = Math.max(16f, Math.min(decor.getWidth(), decor.getHeight()) * .032f);
    float step = base * (1f + Math.min(repeats, 12) * .12f);
    float nextX = Math.max(0, Math.min(decor.getWidth() - 1, x + dx * step));
    float nextY = Math.max(0, Math.min(decor.getHeight() - 1, y + dy * step));
    if (pressKey != null) {
      x = nextX;
      y = nextY;
      dispatchTouch(MotionEvent.ACTION_MOVE, pressTime);
    } else if (dy != 0 && nextY == y && repeats > 0) {
      scrollAtEdge(dy);
    } else {
      x = nextX;
      y = nextY;
    }
    cursor.move(x, y);
  }

  // The Y position is inside the list rather than on the toolbar or the message composer.
  private void scrollAtEdge (int direction) {
    long now = SystemClock.uptimeMillis();
    if (now - lastScrollTime < 120L) {
      return;
    }
    lastScrollTime = now;
    MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
    pointer.id = 0;
    pointer.toolType = MotionEvent.TOOL_TYPE_MOUSE;
    MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
    coords.x = Math.max(1, Math.min(decor.getWidth() - 2, x));
    coords.y = decor.getHeight() / 2f;
    coords.setAxisValue(MotionEvent.AXIS_VSCROLL, -direction);
    MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
      new MotionEvent.PointerProperties[] { pointer }, new MotionEvent.PointerCoords[] { coords },
      0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
    try {
      activity.dispatchGenericMotionEvent(event);
    } finally {
      event.recycle();
    }
  }

  private void dispatchTouch (int action, long downTime) {
    MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
    event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    try {
      activity.dispatchTouchEvent(event);
    } finally {
      event.recycle();
    }
  }

  private void finishPress (int action) {
    pressKey = null;
    dispatchTouch(action, pressTime);
  }

  public void hide () {
    if (pressKey != null) {
      finishPress(MotionEvent.ACTION_CANCEL);
    }
    if (decor != null) {
      decor.getOverlay().remove(cursor);
      decor = null;
    }
  }

  public void reset () {
    hide();
    capturedKeys.clear();
  }

  private static final class Cursor extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    private final float stroke;
    private float x, y;

    Cursor (float density) {
      radius = 10f * density;
      stroke = 2f * density;
    }

    void move (float x, float y) {
      this.x = x;
      this.y = y;
      invalidateSelf();
    }

    @Override
    public void draw (Canvas canvas) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setColor(Color.BLACK);
      paint.setStrokeWidth(stroke * 2f);
      canvas.drawCircle(x, y, radius, paint);
      paint.setColor(Color.WHITE);
      paint.setStrokeWidth(stroke);
      canvas.drawCircle(x, y, radius, paint);
      paint.setStyle(Paint.Style.FILL);
      canvas.drawCircle(x, y, stroke, paint);
    }

    @Override
    public void setAlpha (int alpha) { }

    @Override
    public void setColorFilter (ColorFilter colorFilter) { }

    @Override
    public int getOpacity () {
      return PixelFormat.TRANSLUCENT;
    }
  }
}
