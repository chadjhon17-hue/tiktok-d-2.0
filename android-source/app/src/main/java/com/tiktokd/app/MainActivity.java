package com.tiktokd.app;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout panel;
    private EditText username, email, password;
    private TextView status;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        showLogin();
    }

    private void screen(String heading) {
        ScrollView scroll = new ScrollView(this);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(28, 36, 28, 24);
        panel.setBackgroundColor(Color.rgb(8, 8, 8));
        scroll.addView(panel);
        setContentView(scroll);
        TextView title = new TextView(this);
        title.setText(heading); title.setTextSize(30);
        title.setTextColor(Color.rgb(255, 45, 85));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 12, 0, 24);
        panel.addView(title);
    }

    private EditText input(String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setSingleLine(true);
        e.setTextColor(Color.WHITE); e.setHintTextColor(Color.LTGRAY);
        if (secret) e.setInputType(129);
        panel.addView(e);
        return e;
    }

    private Button action(String label) {
        Button b = new Button(this); b.setText(label); panel.addView(b); return b;
    }

    private void showLogin() {
        screen("tiktokD");
        TextView tagline = new TextView(this);
        tagline.setText("Your video community. No Firebase.");
        tagline.setTextColor(Color.WHITE); tagline.setTextSize(17);
        panel.addView(tagline);
        username = input("Username or email", false);
        email = input("Email (registration only)", false);
        password = input("Password", true);
        status = new TextView(this);
        status.setTextColor(Color.LTGRAY);
        status.setText("Set your backend HTTPS URL in Api.java to enable sign-in.");
        panel.addView(status);
        action("LOG IN").setOnClickListener(v -> auth(false));
        action("CREATE ACCOUNT").setOnClickListener(v -> auth(true));
    }

    private void auth(boolean create) {
        String u = username.getText().toString().trim();
        String em = email.getText().toString().trim();
        String pw = password.getText().toString();
        if (u.isEmpty() || pw.isEmpty() || (create && em.isEmpty())) {
            status.setText("Complete the required fields."); return;
        }
        status.setText("Connecting to tiktokD server...");
        worker.execute(() -> {
            try {
                if (create) Api.register(u, em, pw); else Api.login(u, pw);
                runOnUiThread(() -> {
                    screen("tiktokD");
                    TextView success = new TextView(this);
                    success.setText("Signed in. Your account is connected to your own backend.");
                    success.setTextColor(Color.WHITE); success.setTextSize(18);
                    panel.addView(success);
                    action("LOG OUT").setOnClickListener(v -> showLogin());
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Server error: " + e.getMessage()));
            }
        });
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
