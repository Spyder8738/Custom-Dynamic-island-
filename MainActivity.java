package com.my.island;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.*;

public class MainActivity extends Activity {
    private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(48, 120, 48, 48);
        ScrollView sv = new ScrollView(this);
        sv.addView(l);

        button(l, "1. Enable island (Accessibility)", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        button(l, "2. Allow notification access", () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        button(l, "Show island again", () -> {
            if (IslandService.instance != null) IslandService.instance.restoreFromApp();
            else Toast.makeText(this, "Island is not running", Toast.LENGTH_SHORT).show();
        });

        title(l, "Size and position (changes apply to the next pill)");
        slider(l, "Distance from top (dp)", "top", 5, 0, 40, 0);
        slider(l, "Gap at screen sides (dp)", "side", 10, 0, 60, 0);
        slider(l, "Small pill width (dp)", "pillw", 200, 120, 400, 0);
        slider(l, "Small pill height (dp)", "pillh", 32, 24, 56, 0);

        title(l, "Landscape and games");
        Switch land = new Switch(this);
        land.setText("Hide island completely in landscape");
        land.setChecked(prefs.getInt("land", 1) == 1);
        land.setOnCheckedChangeListener((v, on) -> prefs.edit().putInt("land", on ? 1 : 0).apply());
        l.addView(land);

        title(l, "Bringing the island back after swiping it away");
        RadioGroup g = new RadioGroup(this);
        String[] names = {"Only the Show island button, a new song or a call",
                "Touch strip on the camera (blocks touches there)",
                "Root swipe detection: touches pass through (recommended)"};
        for (int i = 0; i < 3; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(names[i]);
            rb.setId(100 + i);
            g.addView(rb);
        }
        g.check(100 + prefs.getInt("edge", 2));
        g.setOnCheckedChangeListener((v, id) -> prefs.edit().putInt("edge", id - 100).apply());
        l.addView(g);

        TextView note = new TextView(this);
        note.setText("In landscape the island is fully removed. With root swipe detection, no overlay exists while hidden; swipe sideways over the camera to bring it back. "
                + "It also returns on a new song, when music resumes, on a call, or from the Show island button.");
        note.setPadding(0, 24, 0, 0);
        l.addView(note);
        setContentView(sv);
    }

    private void title(LinearLayout l, String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(16);
        v.setPadding(0, 48, 0, 8);
        l.addView(v);
    }

    private void button(LinearLayout l, String text, Runnable r) {
        Button x = new Button(this);
        x.setText(text);
        x.setOnClickListener(v -> r.run());
        l.addView(x);
    }

    private void slider(LinearLayout l, String name, String key, int def, int min, int max, int unused) {
        TextView label = new TextView(this);
        int now = prefs.getInt(key, def);
        label.setText(name + ": " + now);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(now - min);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                label.setText(name + ": " + (p + min));
                if (user) prefs.edit().putInt(key, p + min).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        l.addView(label);
        l.addView(bar);
    }
}
