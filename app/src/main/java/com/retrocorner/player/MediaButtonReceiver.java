package com.retrocorner.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.KeyEvent;

public final class MediaButtonReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
        KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return;

        int code = event.getKeyCode();
        String action = null;
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK) {
            action = MusicService.ACTION_TOGGLE;
        } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
            action = MusicService.ACTION_PLAY;
        } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE || code == KeyEvent.KEYCODE_MEDIA_STOP) {
            action = MusicService.ACTION_PAUSE;
        } else if (code == KeyEvent.KEYCODE_MEDIA_NEXT) {
            action = MusicService.ACTION_NEXT;
        } else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            action = MusicService.ACTION_PREV;
        }

        if (action != null) {
            Intent svc = new Intent(context, MusicService.class);
            svc.setAction(action);
            if (Build.VERSION.SDK_INT >= 26) {
                svc.putExtra(MusicService.EXTRA_FROM_FG_START, true);
                try {
                    context.startForegroundService(svc);
                } catch (Throwable ignored) {
                    try {
                        svc.removeExtra(MusicService.EXTRA_FROM_FG_START);
                        context.startService(svc);
                    } catch (Throwable ignored2) {}
                }
            } else {
                context.startService(svc);
            }
            if (isOrderedBroadcast()) {
                abortBroadcast();
            }
        }
    }
}
