/*
 * This file is a part of Telegram X
 * https://github.com/TGX-Android/Telegram-X
 *
 * Telegram X is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package org.thunderdog.challegram.data;

import android.graphics.Rect;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.component.chat.MessageView;
import org.thunderdog.challegram.mediaview.MediaViewThumbLocation;
import org.thunderdog.challegram.ui.MessagesController;
import org.thunderdog.challegram.util.text.Text;

/** D-pad targets within a canvas-drawn message. Activation still uses the normal touch path. */
public final class TvMessageActions {
  private TvMessageActions () { }

  public interface Consumer {
    void onAction (Object content, Object action, int part, Rect bounds, int x, int y);
  }

  public static void collect (MessageView view, Rect visible, Consumer consumer) {
    TGMessage message = view.getMessage();
    if (message == null || message.isDestroyed() || message.isHot() || message.isViewOnce()) {
      return;
    }
    MessagesController controller = message.messagesController();
    if (controller.inSelectMode() || controller.isEditingMessage() || controller.isInForceTouchMode()
        || (controller.inPreviewMode() && !message.manager().isEventLog() && !message.manager().isSearchPreview())) {
      return;
    }
    visible.top = Math.max(visible.top, message.findTopEdge());
    if (visible.isEmpty()) {
      return;
    }
    for (int i = 0; i < message.getSwitchingTextCount(); i++) {
      Text text = message.getSwitchingText(i);
      if (text != null) {
        text.collectTvLinks(visible, (link, part, bounds, x, y) -> consumer.onAction(text, link, part, bounds, x, y));
      }
    }
    if (message instanceof TGMessageMedia) {
      TGMessageMedia media = (TGMessageMedia) message;
      Rect bounds = new Rect();
      for (TdApi.Message child : media.getAllMessages()) {
        if (!(child.content instanceof TdApi.MessageVideo) || child.selfDestructType != null) {
          continue;
        }
        TdApi.MessageVideo video = (TdApi.MessageVideo) child.content;
        if (video.isSecret || video.hasSpoiler) {
          continue;
        }
        MediaViewThumbLocation thumb = media.getMediaThumbLocation(child.id, view, 0, 0, 0);
        if (thumb == null) {
          continue;
        }
        int x = thumb.centerX(), y = thumb.centerY();
        if (!visible.contains(x, y) || media.findChildMessageIdUnder(x, y) != child.id) {
          continue;
        }
        bounds.set(thumb.left, thumb.top, thumb.right, thumb.bottom);
        if (bounds.intersect(visible)) {
          consumer.onAction(child, video, 0, bounds, x, y);
        }
      }
    }
  }
}
