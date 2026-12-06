package com.my.island;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.app.PendingIntent;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.*;
import android.media.session.MediaController;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.OvershootInterpolator;
import android.widget.*;
import java.util.List;

public class IslandService extends AccessibilityService {
    static IslandService instance;

    // Distance from the top of the screen, in dp. Change to fit the camera.
    private static final int TOP = 5;
    private static final int HIDDEN = 0, MINI = 1, MUSIC = 2, MESSAGE = 3;
    private static final int GREEN = 0xFF4CD964, BLUE = 0xFF4DA3FF;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private FrameLayout card;
    private GradientDrawable bg;
    private ValueAnimator animator;
    private GestureDetector gestures;
    private PendingIntent target;
    private ProgressBar progress;
    private TextView elapsed, total;
    private int state = -1;
    private String shownKey = "";
    private String lastSong = "";
    private final java.util.HashMap<String, Long> seen = new java.util.HashMap<>();

    private final Runnable close = this::rest;

    // Watches for music changes. The pill appears only when something changes.
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            MediaController m = media();
            if (isSettled(m)) {
                if (state == MUSIC) {
                    if (!key(m).equals(shownKey)) showMusic(false);
                    else updateProgress();
                    lastSong = song(m);
                } else if (state != MESSAGE && !song(m).equals(lastSong)) {
                    boolean first = lastSong.isEmpty();
                    lastSong = song(m);
                    if (!first || isPlaying(m)) showMini(m);
                }
            }
            handler.postDelayed(this, 1000);
        }
    };

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            BatteryManager b = (BatteryManager) getSystemService(BATTERY_SERVICE);
            showCharging(b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        }
    };

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onServiceConnected() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF000000, 0xFF000000});
        card = new FrameLayout(this) {
            @Override public boolean onInterceptTouchEvent(MotionEvent e) { return false; }
        };
        card.setBackground(bg);
        card.setClipToOutline(true);

        lp = new WindowManager.LayoutParams(dp(44), dp(30),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.y = dp(TOP);

        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (state == HIDDEN || state == MINI) showMusic(true);
                else if (state == MESSAGE) open();
                else rest();
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { open(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) > Math.abs(vy)) skip(vx < 0);
                else if (vy < 0) { handler.removeCallbacks(close); rest(); }
                else if (state == MUSIC) toggle();
                else showMusic(true);
                return true;
            }
        });
        card.setOnTouchListener((v, e) -> gestures.onTouchEvent(e));

        wm.addView(card, lp);
        registerReceiver(power, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        instance = this;
        state = HIDDEN;
        card.setAlpha(0f);
        handler.post(tick);
    }

    // ---------- states ----------

    // Hidden: nothing is drawn, only a small invisible touch area stays on the camera
    private void rest() {
        if (state == HIDDEN) return;
        state = HIDDEN;
        shownKey = "";
        if (animator != null) animator.cancel();
        card.animate().cancel();
        card.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            card.removeAllViews();
            lp.width = dp(44);
            lp.height = dp(30);
            if (instance != null) wm.updateViewLayout(card, lp);
        }).start();
    }

    private void showMini(MediaController m) {
        target = m.getSessionActivity();
        Bitmap art = art(m);
        int accent = accent(art);
        LinearLayout row = row(5, 4);
        row.addView(picture(art, "\u266A", accent, 20), new LinearLayout.LayoutParams(dp(20), dp(20)));
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (isPlaying(m)) {
            row.addView(new Bars(this, accent), new LinearLayout.LayoutParams(dp(18), dp(14)));
        } else {
            row.addView(label("\u23F8\uFE0E", 12, accent, true));
        }
        apply(MINI, row, 76, 30, accent);
        closeAfter(4000);
    }

    private void showMusic(boolean animate) {
        MediaController m = media();
        if (m == null || m.getMetadata() == null) {
            rest();
            return;
        }
        target = m.getSessionActivity();
        Bitmap art = art(m);
        int accent = accent(art);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(34), dp(18), dp(8));

        LinearLayout head = row(0, 0);
        head.addView(picture(art, "♪", accent, 56), new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout names = column();
        names.addView(label(title(m), 15, Color.WHITE, true));
        names.addView(label(artist(m), 12, 0xFFAAAAAA, false));
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(head);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgressTintList(ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(6));
        pp.topMargin = dp(12);
        box.addView(progress, pp);

        LinearLayout times = row(0, 0);
        elapsed = label("0:00", 10, 0xFF888888, false);
        total = label("0:00", 10, 0xFF888888, false);
        total.setGravity(Gravity.END);
        times.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(total, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(times);

        LinearLayout controls = row(0, 0);
        controls.setGravity(Gravity.CENTER);
        controls.addView(button("⏮︎", 22, () -> skip(false)));
        controls.addView(button(isPlaying(m) ? "⏸︎" : "▶︎", 28, this::toggle));
        controls.addView(button("⏭︎", 22, () -> skip(true)));
        box.addView(controls, new LinearLayout.LayoutParams(-1, dp(46)));

        if (animate || state != MUSIC) apply(MUSIC, box, 340, 200, accent);
        else swap(box, accent);
        shownKey = key(m);
        updateProgress();
        if (animate) closeAfter(7000);
    }

    // Called by Listener for new notifications
    void show(String text, PendingIntent intent) {
        String[] parts = text.split("\n", 2);
        // Ignore music notifications and repeats, which caused the blinking
        MediaController m = media();
        if (m != null && parts[0].equals(title(m))) return;
        long now = SystemClock.elapsedRealtime();
        Long before = seen.get(text);
        if (seen.size() > 100) seen.clear();
        seen.put(text, now);
        if (before != null && now - before < 60000) return;
        message("🔔", parts[0], parts.length > 1 ? parts[1] : "", BLUE);
        target = intent;
    }

    private void message(String icon, String head, String body, int accent) {
        LinearLayout row = row(14, 10);
        row.setPadding(dp(14), dp(32), dp(14), dp(10));
        row.addView(picture(null, icon, accent, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout words = column();
        words.addView(label(head, 14, Color.WHITE, true));
        TextView t = label(body, 12, 0xFFBBBBBB, false);
        t.setSingleLine(false);
        t.setMaxLines(2);
        words.addView(t);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        apply(MESSAGE, row, 340, 104, accent);
        shownKey = "";
        closeAfter(4500);
    }

    private void showCharging(int level) {
        int accent = level <= 20 ? 0xFFFF9F0A : GREEN;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(34), dp(20), dp(12));
        LinearLayout head = row(0, 0);
        head.addView(label("⚡ Charging", 15, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(label(level + "%", 22, accent, true));
        box.addView(head);
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(100);
        p.setProgressTintList(ColorStateList.valueOf(accent));
        box.addView(p, new LinearLayout.LayoutParams(-1, dp(10)));
        target = null;
        apply(MESSAGE, box, 300, 98, accent);
        ValueAnimator a = ValueAnimator.ofInt(0, level);
        a.setDuration(900);
        a.addUpdateListener(v -> p.setProgress((int) v.getAnimatedValue()));
        a.start();
        shownKey = "";
        closeAfter(4000);
    }

    private void closeAfter(long ms) {
        handler.removeCallbacks(close);
        handler.postDelayed(close, ms);
    }

    // ---------- drawing ----------

    private void swap(View content, int accent) {
        bg.setColors(new int[]{0xFF000000, 0xFF000000, blend(accent, 0.25f)});
        bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x99000000);
        card.removeAllViews();
        card.addView(content, new FrameLayout.LayoutParams(-1, -1));
    }

    private void apply(int next, View content, int w, int h, int accent) {
        state = next;
        card.animate().cancel();
        card.setAlpha(1f);
        swap(content, accent);
        bg.setCornerRadius(dp(Math.min(h / 2, 34)));
        content.setAlpha(0f);
        content.animate().alpha(1f).setStartDelay(120).setDuration(180).start();
        if (animator != null) animator.cancel();
        final int fromW = lp.width, fromH = lp.height, toW = dp(w), toH = dp(h);
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(380);
        animator.setInterpolator(new OvershootInterpolator(1.1f));
        animator.addUpdateListener(a -> {
            if (instance == null) return;
            float f = (float) a.getAnimatedValue();
            lp.width = Math.max(1, Math.round(fromW + (toW - fromW) * f));
            lp.height = Math.max(1, Math.round(fromH + (toH - fromH) * f));
            wm.updateViewLayout(card, lp);
        });
        animator.start();
    }

    private LinearLayout row(int side, int vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(side), dp(vertical), dp(side), dp(vertical));
        return l;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(12), 0, 0, 0);
        return l;
    }

    private TextView label(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private View picture(Bitmap b, String fallback, int accent, int size) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(blend(accent, 0.45f));
        shape.setCornerRadius(dp(size / 4));
        View v;
        if (b != null) {
            ImageView i = new ImageView(this);
            i.setImageBitmap(b);
            i.setScaleType(ImageView.ScaleType.CENTER_CROP);
            v = i;
        } else {
            TextView t = label(fallback, size / 2, Color.WHITE, false);
            t.setGravity(Gravity.CENTER);
            v = t;
        }
        v.setBackground(shape);
        v.setClipToOutline(true);
        return v;
    }

    private TextView button(String s, int size, Runnable action) {
        TextView t = label(s, size, Color.WHITE, false);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(84), -1));
        t.setOnClickListener(v -> action.run());
        return t;
    }

    private int blend(int c, float f) {
        return Color.rgb((int) (Color.red(c) * f), (int) (Color.green(c) * f), (int) (Color.blue(c) * f));
    }

    private int accent(Bitmap b) {
        if (b == null) return 0xFFB44DFF;
        Bitmap soft = b.copy(Bitmap.Config.ARGB_8888, false);
        if (soft == null) return 0xFFB44DFF;
        int c = Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0);
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.4f);
        hsv[2] = Math.max(0.85f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    // ---------- media ----------

    private MediaController media() {
        try {
            MediaSessionManager s = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            List<MediaController> l = s.getActiveSessions(new ComponentName(this, Listener.class));
            for (MediaController m : l) if (isPlaying(m)) return m;
            return l.isEmpty() ? null : l.get(0);
        } catch (SecurityException e) { return null; }
    }

    private boolean isPlaying(MediaController m) {
        return m != null && m.getPlaybackState() != null
                && m.getPlaybackState().getState() == PlaybackState.STATE_PLAYING;
    }

    private String text(MediaController m, String field, String fallback) {
        if (m == null || m.getMetadata() == null) return fallback;
        String s = m.getMetadata().getString(field);
        return s == null ? fallback : s;
    }

    private String title(MediaController m) { return text(m, MediaMetadata.METADATA_KEY_TITLE, "Unknown title"); }
    private String artist(MediaController m) { return text(m, MediaMetadata.METADATA_KEY_ARTIST, "Unknown artist"); }
    private String key(MediaController m) { return title(m) + artist(m) + isPlaying(m) + (art(m) != null); }

    private String song(MediaController m) { return title(m) + "|" + isPlaying(m); }

    // True only when clearly playing or paused, so buffering does not retrigger the pill
    private boolean isSettled(MediaController m) {
        if (m == null || m.getMetadata() == null || m.getPlaybackState() == null) return false;
        int s = m.getPlaybackState().getState();
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_PAUSED;
    }

    private Bitmap art(MediaController m) {
        if (m == null || m.getMetadata() == null) return null;
        MediaMetadata d = m.getMetadata();
        Bitmap b = d.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = d.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = d.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return b;
    }

    private void updateProgress() {
        MediaController m = media();
        if (m == null || m.getMetadata() == null || m.getPlaybackState() == null) return;
        long length = m.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
        PlaybackState s = m.getPlaybackState();
        long at = s.getPosition();
        if (isPlaying(m)) at += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        if (length <= 0) return;
        at = Math.max(0, Math.min(at, length));
        progress.setProgress((int) (at * 1000 / length));
        elapsed.setText(clock(at));
        total.setText(clock(length));
    }

    private String clock(long ms) {
        return String.format(java.util.Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60);
    }

    private void skip(boolean forward) {
        MediaController m = media();
        if (m == null) return;
        if (forward) m.getTransportControls().skipToNext();
        else m.getTransportControls().skipToPrevious();
        if (state == MUSIC) closeAfter(7000);
    }

    private void toggle() {
        MediaController m = media();
        if (m == null) return;
        if (isPlaying(m)) m.getTransportControls().pause();
        else m.getTransportControls().play();
        if (state == MUSIC) closeAfter(7000);
    }

    private void open() {
        if (target == null) return;
        try { target.send(); } catch (PendingIntent.CanceledException ignored) { }
        handler.removeCallbacks(close);
        rest();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public boolean onUnbind(Intent i) {
        instance = null;
        handler.removeCallbacksAndMessages(null);
        if (animator != null) animator.cancel();
        unregisterReceiver(power);
        wm.removeView(card);
        return false;
    }

    // Moving equalizer bars
    private static class Bars extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bars(Context c, int color) { super(c); paint.setColor(color); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth() / 7f, h = getHeight();
            double t = SystemClock.uptimeMillis() / 160.0;
            for (int i = 0; i < 4; i++) {
                float bar = (float) (h * (0.25 + 0.75 * Math.abs(Math.sin(t + i * 1.3))));
                c.drawRoundRect(i * 2 * w, (h - bar) / 2, i * 2 * w + w, (h + bar) / 2, w, w, paint);
            }
            postInvalidateDelayed(70);
        }
    }
}
