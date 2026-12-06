package com.my.island;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.PendingIntent;
import android.media.AudioManager;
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
    // Size of the small pill on the camera, in dp
    // Space left on each side of the screen, in dp. Increase to make the island narrower.
    // Invisible touch area on the camera while collapsed, in dp
    private int slide = 1; // direction the island slides out: 1 right, -1 left

    // Values the user sets in the app (see MainActivity)
    private int pref(String key, int def) {
        return getSharedPreferences("settings", MODE_PRIVATE).getInt(key, def);
    }
    private int top() { return pref("top", 5); }
    private int side() { return pref("side", 10); }
    private int miniW() { return Math.min(wide(), pref("pillw", 200)); }
    private int miniH() { return pref("pillh", 32); }
    private boolean suppressed() {
        return pref("land", 1) == 1
                && getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    // Gone: no size and no touch area, so games and apps underneath get every touch
    private void gone(boolean g) {
        if (g && lp.width == 1 && (lp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
                && card.getVisibility() == View.GONE) return;
        if (g) {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            lp.width = 1;
            lp.height = 1;
            card.setVisibility(View.GONE);
        } else {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            card.setVisibility(View.VISIBLE);
        }
        try { wm.updateViewLayout(card, lp); } catch (RuntimeException ignored) { }
    }

    // Hidden but swipeable: an invisible strip on the camera brings the island back.
    // Not used in landscape, where the island is fully gone.
    private void idle() {
        int mode = pref("edge", 2);
        if (suppressed()) { stopWatch(); gone(true); return; }
        if (mode == 1 || (mode == 2 && useStrip)) {
            stopWatch();
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            lp.width = dp(100);
            lp.height = dp(34);
            card.setAlpha(0f);
            card.setVisibility(View.VISIBLE);
            try { wm.updateViewLayout(card, lp); } catch (RuntimeException ignored) { }
        } else {
            gone(true);
            if (mode == 2 && (dismissed || callHidden)) startWatch(); else stopWatch();
        }
    }

    // ---------- root touch watcher: no overlay, so every touch reaches the app below ----------

    private volatile boolean watching, useStrip;
    private volatile java.lang.Process watcher;

    private void startWatch() {
        if (watching) return;
        watching = true;
        new Thread(() -> {
            try {
                // Find the touchscreen and its size
                String dev = null;
                int maxX = 0, maxY = 0;
                String cur = null;
                int bx = 0, by = 0;
                java.lang.Process info = new ProcessBuilder("su", "-c", "getevent -p")
                        .redirectErrorStream(true).start();
                java.io.BufferedReader ir = new java.io.BufferedReader(
                        new java.io.InputStreamReader(info.getInputStream()));
                String line;
                java.util.regex.Pattern max = java.util.regex.Pattern.compile("max (\\d+)");
                while ((line = ir.readLine()) != null) {
                    String t = line.trim();
                    if (t.startsWith("add device")) {
                        if (cur != null && bx > maxX && by > 0) { dev = cur; maxX = bx; maxY = by; }
                        cur = t.substring(t.indexOf("/dev"));
                        bx = 0; by = 0;
                    } else if (t.startsWith("0035") || t.startsWith("0036")) {
                        java.util.regex.Matcher m = max.matcher(t);
                        if (m.find()) { if (t.startsWith("0035")) bx = Integer.parseInt(m.group(1)); else by = Integer.parseInt(m.group(1)); }
                    }
                }
                if (cur != null && bx > maxX && by > 0) { dev = cur; maxX = bx; maxY = by; }
                info.waitFor();
                if (dev == null || maxX == 0) throw new java.io.IOException("no touchscreen");

                watcher = new ProcessBuilder("su", "-c", "exec getevent -l " + dev)
                        .redirectErrorStream(true).start();
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(watcher.getInputStream()));
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                int cx = 0, cy = 0, sx = 0, sy = 0;
                boolean down = false, fresh = false;
                while (watching && (line = r.readLine()) != null) {
                    String[] w = line.trim().split("\\s+");
                    int k = 0;
                    while (k < w.length && !w[k].startsWith("EV_")) k++;
                    if (k + 2 >= w.length) continue;
                    String code = w[k + 1], val = w[k + 2];
                    if (code.equals("ABS_MT_POSITION_X")) cx = Integer.parseInt(val, 16);
                    else if (code.equals("ABS_MT_POSITION_Y")) cy = Integer.parseInt(val, 16);
                    else if (code.equals("BTN_TOUCH")) {
                        boolean on = val.equals("DOWN") || val.equals("00000001");
                        if (on) { down = true; fresh = true; }
                        else if (down) {
                            down = false;
                            float dx = (cx - sx) * (float) dm.widthPixels / maxX;
                            float dy = (cy - sy) * (float) dm.heightPixels / maxY;
                            float px = sx * (float) dm.widthPixels / maxX;
                            float py = sy * (float) dm.heightPixels / maxY;
                            boolean camera = py < dp(top() + 60)
                                    && Math.abs(px - dm.widthPixels / 2f) < dp(140);
                            if (camera && Math.abs(dx) > dp(70) && Math.abs(dx) > Math.abs(dy))
                                handler.post(this::restore);
                        }
                    } else if (code.equals("SYN_REPORT") && down && fresh) {
                        sx = cx; sy = cy; fresh = false;
                    }
                }
            } catch (Exception e) {
                // No root or no touchscreen found: fall back to the touch strip
                if (watching) handler.post(() -> { useStrip = true; idle(); });
            } finally {
                watching = false;
                java.lang.Process p = watcher;
                if (p != null) p.destroy();
            }
        }).start();
    }

    private void stopWatch() {
        watching = false;
        java.lang.Process p = watcher;
        if (p != null) p.destroy();
    }

    // Called from the app's "Show island" button
    void restoreFromApp() { handler.post(this::restore); }
    private static final int HIDDEN = 0, MINI = 1, MUSIC = 2, MESSAGE = 3, CALL = 4;
    private static final int GREEN = 0xFF4CD964, BLUE = 0xFF4DA3FF, GREY = 0xFF2A2A2E;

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
    private boolean dismissed; // true after swiping the pill away
    private final java.util.HashMap<String, Long> seen = new java.util.HashMap<>();

    // Root: status bar icons hidden while the island is visible. Edit this list to taste.
    private static final String HIDE_ICONS =
            "bluetooth,bluetooth_handsfree_battery,bluetooth_battery,mobile,volte,vowifi,ims_volte,ims_vowifi,hd,"
            + "volume,mute,zen,alarm_clock,headset,vpn,hotspot,nfc,location,network_speed";
    private final java.util.concurrent.ExecutorService shell =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean iconsHidden;
    private String lastPackage = "";
    // Current call
    private boolean inCall, callHidden, ringing, callExpanded, changedAudio;
    private int quiet;
    private String callKey, callName = "", callInfo = "";
    private PendingIntent callOpen, answer, decline;
    private long answeredAt;
    private TextView callTime;

    private final Runnable close = this::rest;

    // Keeps the small pill visible while music plays
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (suppressed()) {
                if (state != HIDDEN) hide();
                else gone(true);
                stopWatch();
                handler.postDelayed(this, 1000);
                return;
            }
            if (state == HIDDEN && !watching) idle();
            if (watchCall()) {
                if (inCall && state == HIDDEN && !callHidden) showCall();
                handler.postDelayed(this, 1000);
                return;
            }
            MediaController m = media();
            if (m == null) { dismissed = false; lastSong = ""; }
            if (state == MUSIC) {
                if (isSettled(m)) {
                    if (!key(m).equals(shownKey)) showMusic(false);
                    else updateProgress();
                }
            } else if (state != MESSAGE) {
                if (isPlaying(m)) {
                    if (!dismissed && !(state == MINI && key(m).equals(shownKey))) showMini(m);
                } else if (isSettled(m)) {
                    if (!dismissed && !lastSong.isEmpty() && !song(m).equals(lastSong)) showMini(m);
                } else if (state == MINI && (m == null || m.getPlaybackState() == null
                        || m.getPlaybackState().getState() == PlaybackState.STATE_STOPPED
                        || m.getPlaybackState().getState() == PlaybackState.STATE_NONE)) {
                    hide();
                }
            }
            if (isSettled(m)) {
                if (!lastSong.isEmpty() && (!lastSong.startsWith(title(m) + "|")
                        || (lastSong.endsWith("|false") && song(m).endsWith("|true")))) dismissed = false;
                lastSong = song(m);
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

        lp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.y = dp(top());

        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (state == HIDDEN && inCall) { callHidden = false; showCall(); }
                else if (state == HIDDEN || state == MINI) { dismissed = false; showMusic(true); }
                else if (state == CALL && !ringing && !callExpanded) { callExpanded = true; showCall(); }
                else open();
                return true;
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) > Math.abs(vy)) {
                    if (state == HIDDEN) restore();
                    else if (state == MUSIC && vx < 0) skip(true);
                    else { slide = vx > 0 ? 1 : -1; dismiss(); }
                } else if (vy < 0) {
                    handler.removeCallbacks(close);
                    if (state == CALL && (ringing || !callExpanded)) callHidden = true;
                    rest();
                } else if (state == MUSIC) toggle();
                else if (!inCall) showMusic(true);
                return true;
            }
        });
        card.setOnTouchListener((v, e) -> {
            // Touching anywhere outside the open player closes it
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE) {
                if (state == MUSIC || (state == CALL && callExpanded && !ringing)) {
                    handler.removeCallbacks(close);
                    rest();
                }
                return true;
            }
            return gestures.onTouchEvent(e);
        });

        wm.addView(card, lp);
        registerReceiver(power, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        instance = this;
        restoreIcons(); // in case the app was killed while icons were hidden
        state = HIDDEN;
        card.setAlpha(0f);
        idle();
        handler.post(tick);
    }

    // ---------- states ----------

    // Return to the small pill if music is playing, otherwise hide
    private void rest() {
        if (inCall) {
            callExpanded = false;
            if (callHidden) hide();
            else showCall();
            return;
        }
        MediaController m = media();
        if (!dismissed && isPlaying(m)) showMini(m);
        else hide();
    }

    // Swipe right
    private void dismiss() {
        if (state == HIDDEN) return;
        if (state == CALL) { callHidden = true; hide(); return; }
        if (state == MESSAGE) { handler.removeCallbacks(close); rest(); return; }
        dismissed = true;
        handler.removeCallbacks(close);
        hide();
    }

    // Swipe left on the camera
    private void restore() {
        stopWatch();
        dismissed = false;
        callHidden = false;
        if (inCall) { showCall(); return; }
        MediaController m = media();
        if (isSettled(m)) showMini(m);
    }

    // Nothing is drawn, only a small invisible touch area stays on the camera
    private void hide() {
        if (state == HIDDEN) return;
        state = HIDDEN;
        restoreIcons();
        shownKey = "";
        if (animator != null) animator.cancel();
        card.animate().cancel();
        card.animate().alpha(0f).translationX(dp(80) * slide).setStartDelay(0).setDuration(200).withEndAction(() -> {
            card.removeAllViews();
            card.setTranslationX(0f);
            lp.y = dp(top());
            idle();
        }).start();
    }

    // Full width of the screen minus the side gaps, in dp
    private int wide() {
        float density = getResources().getDisplayMetrics().density;
        return Math.min(400, Math.round(getResources().getDisplayMetrics().widthPixels / density) - 2 * side());
    }

    private void showMini(MediaController m) {
        target = m.getSessionActivity();
        Bitmap art = art(m);
        int accent = accent(art);
        LinearLayout row = row(5, 3);

        // Art and title sit left of the camera, moving bars sit right of it
        LinearLayout left = row(0, 0);
        left.addView(picture(art, "\u266A", accent, 24), new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView name = label(title(m), 11, Color.WHITE, true);
        name.setPadding(dp(6), 0, 0, 0);
        name.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        name.setMarqueeRepeatLimit(-1);
        name.setSelected(true);
        left.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(new View(this), new LinearLayout.LayoutParams(dp(34), 1));

        LinearLayout right = row(0, 0);
        right.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        right.setPadding(0, 0, dp(7), 0);
        if (isPlaying(m)) right.addView(new Bars(this, accent), new LinearLayout.LayoutParams(dp(20), dp(16)));
        else right.addView(label("\u275A\u275A", 11, accent, true));
        row.addView(right, new LinearLayout.LayoutParams(0, -1, 1));

        // Update in place if already showing, so it does not flash
        if (state == MINI) swap(row, accent);
        else apply(MINI, row, miniW(), miniH(), accent);
        shownKey = key(m);
        if (isPlaying(m)) handler.removeCallbacks(close);
        else closeAfter(4000);
    }

    // Position of the expanded player: just under the status bar
    private int belowNotch() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int bar = id > 0 ? getResources().getDimensionPixelSize(id) : dp(36);
        return bar + dp(4);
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
        box.setPadding(dp(18), dp(14), dp(18), dp(6));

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
        controls.addView(button(isPlaying(m) ? "\u275A\u275A" : "▶︎", 28, this::toggle));
        controls.addView(button("⏭︎", 22, () -> skip(true)));
        box.addView(controls, new LinearLayout.LayoutParams(-1, dp(46)));

        if (animate || state != MUSIC) apply(MUSIC, box, wide(), 172, accent);
        else swap(box, accent);
        shownKey = key(m);
        updateProgress();
        if (animate) closeAfter(7000);
    }

    // Floating notification card, called by Listener
    void show(String text, PendingIntent intent, Notification.Action[] actions) {
        if (inCall) return;
        String[] parts = text.split("\n", 2);
        // Ignore music notifications and repeats, which caused the blinking
        MediaController m = media();
        if (m != null && parts[0].equals(title(m))) return;
        long now = SystemClock.elapsedRealtime();
        Long before = seen.get(text);
        if (seen.size() > 100) seen.clear();
        seen.put(text, now);
        if (before != null && now - before < 60000) return;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(8));
        LinearLayout top = row(0, 0);
        top.addView(picture(null, "\uD83D\uDD14", BLUE, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout words = column();
        words.addView(label(parts[0], 14, Color.WHITE, true));
        TextView body = label(parts.length > 1 ? parts[1] : "", 12, 0xFFBBBBBB, false);
        body.setSingleLine(false);
        body.setMaxLines(2);
        words.addView(body);
        top.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));

        // Buttons from the notification (ones that need typing are skipped)
        LinearLayout buttons = row(0, 0);
        int count = 0;
        if (actions != null) {
            for (Notification.Action action : actions) {
                if (count == 2 || action.actionIntent == null || action.getRemoteInputs() != null) continue;
                PendingIntent run = action.actionIntent;
                buttons.addView(chip(String.valueOf(action.title), 0xFF2A2A2E, () -> { send(run); rest(); }),
                        new LinearLayout.LayoutParams(0, dp(34), 1));
                count++;
            }
        }
        if (count > 0) box.addView(buttons);
        target = intent;
        apply(MESSAGE, box, wide(), count > 0 ? 116 : 80, BLUE);
        shownKey = "";
        closeAfter(5000);
    }

    // ---------- calls ----------

    private int audioMode() { return ((AudioManager) getSystemService(AUDIO_SERVICE)).getMode(); }

    // Called by Listener when a call notification appears or changes
    void call(String key, String name, String info, Notification.Action[] actions, PendingIntent intent) {
        PendingIntent yes = null, no = null;
        if (actions != null) {
            for (Notification.Action action : actions) {
                String t = String.valueOf(action.title).toLowerCase(java.util.Locale.US);
                if (t.contains("answer") || t.contains("accept")) yes = action.actionIntent;
                else if (t.contains("decline") || t.contains("reject") || t.contains("hang")
                        || t.contains("end")) no = action.actionIntent;
            }
        }
        boolean fresh = !inCall;
        boolean now = isRinging(yes);
        boolean changed = fresh || !name.equals(callName) || now != ringing;
        if (fresh) { callExpanded = false; callHidden = false; answeredAt = 0; quiet = 0; }
        inCall = true;
        ringing = now;
        callKey = key;
        callName = name;
        callInfo = info;
        answer = yes;
        decline = no;
        callOpen = intent;
        if (changed && !callHidden) showCall();
    }

    void callRemoved(String key) {
        if (inCall && key.equals(callKey) && audioMode() == AudioManager.MODE_NORMAL) endCall();
    }

    private boolean isRinging(PendingIntent yes) {
        int mode = audioMode();
        if (mode == AudioManager.MODE_RINGTONE) return true;
        return mode == AudioManager.MODE_NORMAL && yes != null;
    }

    // Checked every second. Returns true while a call is going on.
    private boolean watchCall() {
        int mode = audioMode();
        if (!inCall) {
            if (mode != AudioManager.MODE_RINGTONE) return false;
            call("", "Incoming call", "", null, null);
            return true;
        }
        quiet = mode == AudioManager.MODE_NORMAL ? quiet + 1 : 0;
        if (quiet >= (ringing ? 5 : 3)) { endCall(); return false; }
        boolean now = isRinging(answer);
        if (now != ringing) {
            ringing = now;
            if (!callHidden) showCall();
        } else if (state == CALL && !ringing && callTime != null) {
            callTime.setText(clock(SystemClock.elapsedRealtime() - answeredAt));
        }
        return true;
    }

    private void endCall() {
        inCall = false;
        callExpanded = false;
        if (changedAudio) {
            audio().setMicrophoneMute(false);
            audio().setSpeakerphoneOn(false);
            changedAudio = false;
        }
        callName = "";
        answer = decline = callOpen = null;
        handler.removeCallbacks(close);
        if (state == CALL) rest();
    }

    private boolean callPill() { return !ringing && !callExpanded; }

    private void showCall() {
        handler.removeCallbacks(close);
        if (!ringing && answeredAt == 0) answeredAt = SystemClock.elapsedRealtime();
        String status = ringing ? (callInfo.isEmpty() ? "Ringing" : callInfo)
                : clock(SystemClock.elapsedRealtime() - answeredAt);
        target = callOpen;
        shownKey = "";

        if (callPill()) {
            // Small pill on the camera: caller on the left, timer on the right
            LinearLayout row = row(5, 3);
            LinearLayout left = row(0, 0);
            left.addView(picture(null, "\uD83D\uDCDE", GREEN, 24), new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView name = label(callName, 11, Color.WHITE, true);
            name.setPadding(dp(6), 0, 0, 0);
            name.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            name.setMarqueeRepeatLimit(-1);
            name.setSelected(true);
            left.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            row.addView(new View(this), new LinearLayout.LayoutParams(dp(34), 1));
            callTime = label(status, 12, GREEN, true);
            callTime.setGravity(Gravity.END);
            callTime.setPadding(0, 0, dp(8), 0);
            row.addView(callTime, new LinearLayout.LayoutParams(0, -2, 1));
            apply(CALL, row, miniW(), miniH(), GREEN);
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(10));
        LinearLayout top = row(0, 0);
        top.addView(picture(null, "\uD83D\uDCDE", GREEN, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout words = column();
        words.addView(label(callName, 15, Color.WHITE, true));
        callTime = label(status, 12, 0xFFAAAAAA, false);
        words.addView(callTime);
        top.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(top, new LinearLayout.LayoutParams(-1, dp(52)));

        if (!ringing) {
            LinearLayout tools = row(0, 0);
            addChip(tools, toggleChip("Mute", audio().isMicrophoneMute(), () -> {
                audio().setMicrophoneMute(!audio().isMicrophoneMute());
                changedAudio = true;
                return audio().isMicrophoneMute();
            }));
            addChip(tools, toggleChip("Speaker", audio().isSpeakerphoneOn(), () -> {
                audio().setSpeakerphoneOn(!audio().isSpeakerphoneOn());
                changedAudio = true;
                return audio().isSpeakerphoneOn();
            }));
            addChip(tools, chip("Vol \u2212", GREY, () -> volume(AudioManager.ADJUST_LOWER)));
            addChip(tools, chip("Vol +", GREY, () -> volume(AudioManager.ADJUST_RAISE)));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, dp(40));
            tp.topMargin = dp(4);
            box.addView(tools, tp);
        }

        LinearLayout buttons = row(0, 0);
        if (!ringing) addChip(buttons, chip("Call screen", GREY, this::open));
        addChip(buttons, chip(ringing ? "Decline" : "End call", 0xFFE5392F, () -> {
            if (decline != null) send(decline);
            else shell.execute(() -> su("input keyevent 6"));
        }));
        if (ringing) {
            addChip(buttons, chip("Answer", 0xFF1FA64A, () -> {
                if (answer != null) send(answer);
                else shell.execute(() -> su("input keyevent 5"));
            }));
        }
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(40));
        bp.topMargin = dp(8);
        box.addView(buttons, bp);
        apply(CALL, box, wide(), ringing ? 126 : 172, GREEN);
        if (!ringing) closeAfter(10000);
    }

    private AudioManager audio() { return (AudioManager) getSystemService(AUDIO_SERVICE); }

    private void volume(int direction) {
        audio().adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, direction, 0);
        closeAfter(10000);
    }

    private void addChip(LinearLayout row, View chip) {
        row.addView(chip, new LinearLayout.LayoutParams(0, -1, 1));
    }

    // A button that turns blue while its feature is on
    private View toggleChip(String text, boolean on, java.util.function.BooleanSupplier action) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(on ? BLUE : GREY);
        shape.setCornerRadius(dp(18));
        TextView t = label(text, 12, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(new android.graphics.drawable.InsetDrawable(shape, dp(3), 0, dp(3), 0));
        t.setOnClickListener(v -> {
            flash(v);
            shape.setColor(action.getAsBoolean() ? BLUE : GREY);
            closeAfter(10000);
        });
        return t;
    }

    private View chip(String text, int color, Runnable action) {
        TextView t = label(text, 13, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(6), 0, dp(6), 0);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(18));
        android.graphics.drawable.InsetDrawable spaced =
                new android.graphics.drawable.InsetDrawable(shape, dp(4), 0, dp(4), 0);
        t.setBackground(spaced);
        t.setOnClickListener(v -> { flash(v); action.run(); });
        return t;
    }

    private void flash(View v) {
        v.setAlpha(0.3f);
        v.animate().alpha(1f).setDuration(250).start();
    }

    private boolean send(PendingIntent intent) {
        if (intent == null) return false;
        try { intent.send(); return true; }
        catch (PendingIntent.CanceledException e) { return false; }
    }

    private void showCharging(int level) {
        if (inCall) return;
        int accent = level <= 20 ? 0xFFFF9F0A : GREEN;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(12));
        LinearLayout head = row(0, 0);
        head.addView(label("⚡ Charging", 15, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(label(level + "%", 22, accent, true));
        box.addView(head);
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(100);
        p.setProgressTintList(ColorStateList.valueOf(accent));
        box.addView(p, new LinearLayout.LayoutParams(-1, dp(10)));
        target = null;
        apply(MESSAGE, box, wide(), 76, accent);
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
        if (suppressed()) { hide(); return; }
        stopWatch();
        gone(false);
        state = next;
        // The open player sits below the status bar, so the icons can stay
        boolean pill = next == MINI || (next == CALL && callPill());
        if (pill) hideIcons();
        else restoreIcons();
        card.animate().cancel();
        card.setAlpha(1f);
        card.setTranslationX(0f);
        swap(content, accent);
        bg.setCornerRadius(dp(Math.min(h / 2, 34)));
        content.setAlpha(0f);
        content.animate().alpha(1f).setStartDelay(120).setDuration(180).start();
        if (animator != null) animator.cancel();
        final int fromW = lp.width, fromH = lp.height, toW = dp(w), toH = dp(h);
        final int fromY = lp.y, toY = pill ? dp(top()) : belowNotch();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(380);
        animator.setInterpolator(new OvershootInterpolator(1.1f));
        animator.addUpdateListener(a -> {
            if (instance == null) return;
            float f = (float) a.getAnimatedValue();
            lp.width = Math.max(1, Math.round(fromW + (toW - fromW) * f));
            lp.height = Math.max(1, Math.round(fromH + (toH - fromH) * f));
            lp.y = Math.round(fromY + (toY - fromY) * f);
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
        t.setOnClickListener(v -> { flash(v); action.run(); });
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
            for (MediaController m : l) {
                if (isPlaying(m)) { lastPackage = m.getPackageName(); return m; }
            }
            // Paused: stay with the app that was playing last
            for (MediaController m : l) if (m.getPackageName().equals(lastPackage)) return m;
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
        mediaKey(forward ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    private void toggle() {
        mediaKey(isPlaying(media()) ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY);
    }

    // Sends the same button press a headset would
    private void mediaKey(int code) {
        MediaController m = media();
        KeyEvent down = new KeyEvent(KeyEvent.ACTION_DOWN, code);
        KeyEvent up = new KeyEvent(KeyEvent.ACTION_UP, code);
        if (m != null && m.dispatchMediaButtonEvent(down)) {
            m.dispatchMediaButtonEvent(up);
        } else {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            audio.dispatchMediaKeyEvent(down);
            audio.dispatchMediaKeyEvent(up);
        }
        if (state == MUSIC) closeAfter(7000);
    }

    private void open() {
        PendingIntent intent = target;
        if (state == MUSIC) {
            MediaController m = media();
            if (m != null) {
                String app = m.getPackageName();
                shell.execute(() -> {
                    String done = su("am start -n \"$(cmd package resolve-activity --brief"
                            + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
                            + app + " | tail -n 1)\"");
                    if (done == null || done.contains("Error")) handler.post(() -> send(intent));
                });
                dismissed = false;
            }
        } else if (!send(intent)) return;
        handler.removeCallbacks(close);
        rest();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public boolean onUnbind(Intent i) {
        instance = null;
        stopWatch();
        restoreIcons();
        handler.removeCallbacksAndMessages(null);
        if (animator != null) animator.cancel();
        unregisterReceiver(power);
        wm.removeView(card);
        return false;
    }

    // ---------- root ----------

    private void hideIcons() {
        if (iconsHidden) return;
        iconsHidden = true;
        shell.execute(() -> {
            SharedPreferences saved = getSharedPreferences("icons", MODE_PRIVATE);
            // Remember the original values once, so they can be put back exactly
            if (!saved.contains("list")) {
                String list = su("settings get secure icon_blacklist");
                String speed = su("settings get system status_bar_show_network_speed");
                if (list == null || speed == null) return; // no root access: change nothing
                saved.edit().putString("list", list).putString("speed", speed).commit();
            }
            String old = saved.getString("list", "null");
            String all = old.equals("null") || old.isEmpty() ? HIDE_ICONS : old + "," + HIDE_ICONS;
            su("settings put secure icon_blacklist '" + all + "'");
            if (saved.getString("speed", "null").equals("1"))
                su("settings put system status_bar_show_network_speed 0");
        });
    }

    private void restoreIcons() {
        iconsHidden = false;
        shell.execute(() -> {
            SharedPreferences saved = getSharedPreferences("icons", MODE_PRIVATE);
            if (!saved.contains("list")) return;
            String list = saved.getString("list", "null");
            String done = su(list.equals("null")
                    ? "settings delete secure icon_blacklist"
                    : "settings put secure icon_blacklist '" + list + "'");
            if (saved.getString("speed", "null").equals("1"))
                su("settings put system status_bar_show_network_speed 1");
            if (done != null) saved.edit().clear().commit();
        });
    }

    // Runs one command as root. Returns its output, or null if it failed.
    private String su(String command) {
        try {
            java.lang.Process p = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) out.append(line);
            return p.waitFor() == 0 ? out.toString().trim() : null;
        } catch (java.io.IOException | InterruptedException e) {
            return null;
        }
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
