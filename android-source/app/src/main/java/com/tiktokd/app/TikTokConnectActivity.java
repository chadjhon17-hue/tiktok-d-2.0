package com.tiktokd.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.regex.Pattern;

public class TikTokConnectActivity extends Activity {
    private final int bg = Color.rgb(8, 8, 8);
    private final int white = Color.WHITE;
    private final int muted = Color.LTGRAY;
    private final int accent = Color.rgb(255, 45, 85);
    private EditText videoLink;
    private EditText creatorName;
    private TextView status;
    private WebView player;

    private int dp(float value) {
        return (int)(value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private Button button(String value) {
        Button b = new Button(this);
        b.setText(value);
        b.setAllCaps(false);
        return b;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextColor(white);
        e.setHintTextColor(muted);
        e.setSelectAllOnFocus(false);
        return e;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildScreen();
    }

    private void buildScreen() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(8), dp(14), dp(8));
        page.setBackgroundColor(bg);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button("‹");
        back.setTextSize(28);
        header.addView(back, new LinearLayout.LayoutParams(dp(54), dp(48)));
        back.setOnClickListener(v -> finish());
        TextView heading = text("TikTok videos & people", 21, white);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(header);

        TextView videoTitle = text("Watch a public TikTok video", 16, white);
        videoTitle.setPadding(0, dp(8), 0, dp(2));
        page.addView(videoTitle);
        videoLink = field("Paste a TikTok video URL or video ID");
        page.addView(videoLink, new LinearLayout.LayoutParams(-1, dp(52)));

        Button watch = button("WATCH VIDEO");
        page.addView(watch, new LinearLayout.LayoutParams(-1, dp(48)));
        watch.setOnClickListener(v -> watchVideo());

        status = text("TikTok's official embedded player will appear here.", 13, muted);
        status.setPadding(0, dp(5), 0, dp(5));
        page.addView(status);

        player = new WebView(this);
        WebSettings settings = player.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        player.setWebViewClient(new WebViewClient());
        player.setWebChromeClient(new WebChromeClient());
        player.setBackgroundColor(Color.BLACK);
        page.addView(player, new LinearLayout.LayoutParams(-1, 0, 1));
        player.loadDataWithBaseURL("https://www.tiktok.com/", blankPlayer(),
                "text/html", "UTF-8", null);

        TextView profileTitle = text("Find someone on TikTok", 16, white);
        profileTitle.setPadding(0, dp(8), 0, 0);
        page.addView(profileTitle);
        creatorName = field("TikTok username (without or with @)");
        page.addView(creatorName, new LinearLayout.LayoutParams(-1, dp(48)));
        Button profile = button("OPEN PROFILE IN TIKTOK");
        page.addView(profile, new LinearLayout.LayoutParams(-1, dp(46)));
        profile.setOnClickListener(v -> openCreatorProfile());

        TextView note = text(
                "TikTok profiles and direct messages open in TikTok. tiktokD Inbox chats are only for tiktokD accounts.",
                12, muted);
        note.setPadding(0, dp(5), 0, dp(4));
        page.addView(note);

        setContentView(page);
    }

    private String blankPlayer() {
        return "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                + "<body style='margin:0;background:#000;color:#ddd;font-family:sans-serif;display:flex;"
                + "align-items:center;justify-content:center;height:100vh;text-align:center'>"
                + "<div>Paste a public TikTok video link above.</div></body></html>";
    }

    private void watchVideo() {
        String raw = videoLink.getText().toString().trim();
        if (raw.isEmpty()) {
            status.setText("Paste a TikTok video link first.");
            return;
        }

        String id = extractVideoId(raw);
        if (id != null) {
            String html = "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<style>html,body{margin:0;padding:0;background:#000;height:100%;overflow:hidden}"
                    + "iframe{border:0;width:100%;height:100%;min-height:420px}</style></head><body>"
                    + "<iframe src='https://www.tiktok.com/player/v1/" + id
                    + "?controls=1&description=1&music_info=1&autoplay=0' "
                    + "allow='fullscreen; encrypted-media; picture-in-picture' allowfullscreen "
                    + "title='TikTok video player'></iframe></body></html>";
            player.loadDataWithBaseURL("https://www.tiktok.com/", html, "text/html", "UTF-8", null);
            status.setText("Loading the official TikTok player…");
            return;
        }

        if (isTikTokUrl(raw)) {
            status.setText("This is a shortened TikTok link. Opening it in TikTok to resolve the video.");
            openExternal(raw);
        } else {
            status.setText("Enter a TikTok video URL or its numeric video ID.");
        }
    }

    private String extractVideoId(String value) {
        if (Pattern.matches("[0-9]{10,25}", value)) return value;
        try {
            Uri uri = Uri.parse(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) {
                return null;
            }
            if (!isTikTokHost(uri.getHost())) return null;
            List<String> parts = uri.getPathSegments();
            for (int i = 0; i < parts.size(); i++) {
                if (("video".equals(parts.get(i)) || "v1".equals(parts.get(i))) && i + 1 < parts.size()) {
                    String possible = parts.get(i + 1);
                    if (Pattern.matches("[0-9]{10,25}", possible)) return possible;
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private boolean isTikTokUrl(String value) {
        try {
            Uri uri = Uri.parse(value);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && isTikTokHost(uri.getHost());
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isTikTokHost(String host) {
        return host != null && (host.equalsIgnoreCase("tiktok.com")
                || host.toLowerCase().endsWith(".tiktok.com"));
    }

    private void openCreatorProfile() {
        String name = creatorName.getText().toString().trim();
        if (name.startsWith("@")) name = name.substring(1);
        if (!Pattern.matches("[A-Za-z0-9._]{2,24}", name)) {
            Toast.makeText(this, "Enter a valid TikTok username.", Toast.LENGTH_SHORT).show();
            return;
        }
        openExternal("https://www.tiktok.com/@" + name);
    }

    private void openExternal(String link) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "TikTok link could not be opened.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onDestroy() {
        if (player != null) {
            player.stopLoading();
            player.destroy();
            player = null;
        }
        super.onDestroy();
    }
}
