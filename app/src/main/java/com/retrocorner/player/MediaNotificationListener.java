package com.retrocorner.player;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Notification listener used to authorize MediaSessionManager access and recover
 * fallback artwork / launch intents from active media notifications.
 */
public final class MediaNotificationListener extends NotificationListenerService {
    private static volatile MediaNotificationListener sInstance;

    public static boolean isAccessGranted(Context ctx) {
        if (ctx == null) return false;
        try {
            String flat = Settings.Secure.getString(
                    ctx.getContentResolver(), "enabled_notification_listeners");
            if (flat == null || flat.isEmpty()) return false;
            String pkg = ctx.getPackageName();
            String full = pkg + "/" + MediaNotificationListener.class.getName();
            String shortName = pkg + "/." + MediaNotificationListener.class.getSimpleName();
            ComponentName target = new ComponentName(ctx, MediaNotificationListener.class);
            String[] parts = flat.split(":");
            for (String p : parts) {
                String trimmed = p.trim();
                if (trimmed.equals(full) || trimmed.equals(shortName)) {
                    return true;
                }
                ComponentName cn = ComponentName.unflattenFromString(trimmed);
                if (cn != null && cn.equals(target)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static Bitmap findNotificationArt(Context ctx, String pkg) {
        MediaNotificationListener inst = sInstance;
        if (inst == null || ctx == null || pkg == null || pkg.isEmpty()) return null;
        try {
            StatusBarNotification sbn = findMatchingNotification(inst, pkg);
            if (sbn == null || sbn.getNotification() == null) return null;
            Notification n = sbn.getNotification();
            Icon largeIcon = n.getLargeIcon();
            if (largeIcon != null) {
                Drawable d = largeIcon.loadDrawable(ctx);
                Bitmap bmp = drawableToBoundedBitmap(d, 512);
                if (bmp != null) return bmp;
            }
            if (n.extras != null) {
                Object extra = n.extras.get(Notification.EXTRA_LARGE_ICON);
                if (extra instanceof Bitmap) {
                    return (Bitmap) extra;
                }
                if (extra instanceof Icon) {
                    Drawable d = ((Icon) extra).loadDrawable(ctx);
                    return drawableToBoundedBitmap(d, 512);
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static PendingIntent findNotificationContentIntent(String pkg) {
        MediaNotificationListener inst = sInstance;
        if (inst == null || pkg == null || pkg.isEmpty()) return null;
        try {
            StatusBarNotification sbn = findMatchingNotification(inst, pkg);
            if (sbn != null && sbn.getNotification() != null) {
                return sbn.getNotification().contentIntent;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static StatusBarNotification findMatchingNotification(
            MediaNotificationListener inst, String pkg) {
        StatusBarNotification[] list = inst.getActiveNotifications();
        if (list == null) return null;
        StatusBarNotification fallbackOngoing = null;
        for (StatusBarNotification sbn : list) {
            if (sbn == null || !pkg.equals(sbn.getPackageName())) continue;
            Notification n = sbn.getNotification();
            if (n == null) continue;
            Bundle extras = n.extras;
            if (extras != null && extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) {
                return sbn;
            }
            if (fallbackOngoing == null && ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0)) {
                fallbackOngoing = sbn;
            }
        }
        return fallbackOngoing;
    }

    private static Bitmap drawableToBoundedBitmap(Drawable d, int maxDim) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) return b;
        }
        int w = d.getIntrinsicWidth();
        int h = d.getIntrinsicHeight();
        if (w <= 0 || h <= 0) return null;
        if (w > maxDim || h > maxDim) {
            float scale = Math.min(maxDim / (float) w, maxDim / (float) h);
            w = Math.max(1, Math.round(w * scale));
            h = Math.max(1, Math.round(h * scale));
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return out;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        sInstance = this;
        ExternalMediaBridge.onNotificationEvent(getApplicationContext());
    }

    @Override
    public void onListenerDisconnected() {
        if (sInstance == this) {
            sInstance = null;
        }
        ExternalMediaBridge.onNotificationEvent(getApplicationContext());
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) {
            sInstance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (isRelevantMediaNotification(sbn)) {
            ExternalMediaBridge.onNotificationEvent(getApplicationContext());
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (isRelevantMediaNotification(sbn)) {
            ExternalMediaBridge.onNotificationEvent(getApplicationContext());
        }
    }

    private boolean isRelevantMediaNotification(StatusBarNotification sbn) {
        if (sbn == null) return false;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName())) return false;
        Notification n = sbn.getNotification();
        if (n == null) return false;
        Bundle extras = n.extras;
        if (extras != null && extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) {
            return true;
        }
        return ExternalMediaBridge.getInstance(getApplicationContext()).isTrackingPackage(pkg);
    }
}
