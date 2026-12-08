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

/** Ranks D-pad destinations using screen-space bounds, independent of layout direction. */
final class TvFocusSearch {
  private TvFocusSearch () { }

  static double score (int dx, int dy, int left, int top, int right, int bottom,
                       int targetLeft, int targetTop, int targetRight, int targetBottom) {
    boolean horizontal = dx != 0;
    int direction = horizontal ? dx : dy;
    int start = horizontal ? left : top;
    int end = horizontal ? right : bottom;
    int targetStart = horizontal ? targetLeft : targetTop;
    int targetEnd = horizontal ? targetRight : targetBottom;
    int crossStart = horizontal ? top : left;
    int crossEnd = horizontal ? bottom : right;
    int targetCrossStart = horizontal ? targetTop : targetLeft;
    int targetCrossEnd = horizontal ? targetBottom : targetRight;
    // A candidate must extend farther in the requested direction. This also
    // rejects enclosing views and wide rows when moving sideways inside them.
    if (direction > 0 ? targetEnd <= end || targetStart <= start
                      : targetStart >= start || targetEnd >= end) {
      return Double.POSITIVE_INFINITY;
    }
    double major = direction > 0 ? targetStart - end : start - targetEnd;
    double minor = Math.abs((targetCrossStart + targetCrossEnd - crossStart - crossEnd) * .5);
    double gap = Math.max(0, Math.max(targetCrossStart - crossEnd, crossStart - targetCrossEnd));
    // Favor aligned rows/columns without allowing a very distant aligned view
    // to defeat an adjacent, slightly offset button.
    major = Math.max(0, major);
    return 13 * major * major + minor * minor + 6 * gap * gap;
  }
}
