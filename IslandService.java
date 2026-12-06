package com.my.island;

import android.accessibilityservice.AccessibilityService;
import android.app.PendingIntent;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;
import java.util.List;

public class IslandService extends AccessibilityService {
    static IslandService instance;
    // Adjust these (in dp) to fit the camera hole
    private static final int TOP = 5, SMALL_W = 110, SMALL_H = 30, BIG_W = 340, BIG_H = 84;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable collapse = this::collapse;
    private WindowManager wm;
    private TextView pill;
    private WindowManager.LayoutParams lp;
    private PendingIntent target;
    private boolean expanded;

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            BatteryManager b = (BatteryManager) getSystemService(BATTERY_SERVICE);
            show("⚡ Charging " + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + "%", null);
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onServiceConnected() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        pill = new TextView(this);
        pill.setTextColor(Color.WHITE);
        pill.setGravity(Gravity.CENTER);
        pill.setMaxLines(2);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        bg.setCornerRadius(dp(42));
        pill.setBackground(bg);
        lp = new WindowManager.LayoutParams(dp(SMALL_W), dp(SMALL_H),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(TOP);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);

        GestureDetector g = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (expanded) collapse(); else showMusic();
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { open(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) > Math.abs(vy)) {
                    MediaController m = media();
                    if (m != null) {
                        if (vx < 0) m.getTransportControls().skipToNext();
                        else m.getTransportControls().skipToPrevious();
                        handler.postDelayed(IslandService.this::showMusic, 700);
                    }
                } else if (vy < 0) collapse();
                else toggle();
                return true;
            }
        });
        pill.setOnTouchListener((v, e) -> g.onTouchEvent(e));
        wm.addView(pill, lp);
        registerReceiver(power, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        instance = this;
    }

    private MediaController media() {
        try {
            MediaSessionManager s = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            List<MediaController> l = s.getActiveSessions(new ComponentName(this, Listener.class));
            return l.isEmpty() ? null : l.get(0);
        } catch (SecurityException e) { return null; }
    }

    private void showMusic() {
        MediaController m = media();
        if (m == null || m.getMetadata() == null) { show("Nothing playing", null); return; }
        String t = m.getMetadata().getString(MediaMetadata.METADATA_KEY_TITLE);
        show("♪ " + (t == null ? "Unknown title" : t), m.getSessionActivity());
    }

    private void toggle() {
        MediaController m = media();
        if (m == null) return;
        PlaybackState s = m.getPlaybackState();
        if (s != null && s.getState() == PlaybackState.STATE_PLAYING) m.getTransportControls().pause();
        else m.getTransportControls().play();
    }

    private void open() {
        if (target == null) return;
        try { target.send(); } catch (PendingIntent.CanceledException ignored) { }
        collapse();
    }

    void show(String text, PendingIntent intent) {
        target = intent;
        expanded = true;
        pill.setText(text);
        pill.setPadding(dp(20), dp(22), dp(20), dp(4));
        resize(BIG_W, BIG_H);
        handler.removeCallbacks(collapse);
        handler.postDelayed(collapse, 4000);
    }

    private void collapse() {
        expanded = false;
        pill.setText("");
        pill.setPadding(0, 0, 0, 0);
        resize(SMALL_W, SMALL_H);
    }

    private void resize(int w, int h) {
        lp.width = dp(w);
        lp.height = dp(h);
        wm.updateViewLayout(pill, lp);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public boolean onUnbind(Intent i) {
        instance = null;
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(power);
        wm.removeView(pill);
        return false;
    }
}
