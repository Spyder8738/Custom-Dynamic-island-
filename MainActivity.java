package com.my.island;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.*;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(48, 200, 48, 48);
        add(l, "1. Enable island (Accessibility)", Settings.ACTION_ACCESSIBILITY_SETTINGS);
        add(l, "2. Allow notification access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        setContentView(l);
    }
    private void add(LinearLayout l, String text, String action) {
        Button x = new Button(this);
        x.setText(text);
        x.setOnClickListener(v -> startActivity(new Intent(action)));
        l.addView(x);
    }
}
