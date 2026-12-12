package com.tiktokd.app;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout root, content, nav;
    private EditText username, email, password;
    private TextView status;
    private String currentUsername = "";
    private int page = 0;
    private int white = Color.WHITE, muted = Color.LTGRAY;
    private int bg = Color.rgb(8,8,8), accent = Color.rgb(255,45,85);

    private int dp(float value) { return (int)(value * getResources().getDisplayMetrics().density + 0.5f); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        showLogin();
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        return t;
    }

    private Button button(String label) {
        Button b = new Button(this); b.setText(label); return b;
    }

    private void showLogin() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(26), dp(30), dp(26), dp(30));
        box.setBackgroundColor(bg);
        setContentView(box);
        TextView title = text("tiktokD", 34, accent);
        title.setGravity(Gravity.CENTER);
        box.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView tagline = text("Your video community. No Firebase.", 16, white);
        tagline.setGravity(Gravity.CENTER);
        box.addView(tagline);
        username = field("Username or email", false); box.addView(username);
        email = field("Email (registration only)", false); box.addView(email);
        password = field("Password", true); box.addView(password);
        status = text("Sign in or create your account.", 14, muted);
        status.setPadding(0, dp(12), 0, dp(12)); box.addView(status);
        Button login = button("LOG IN"); box.addView(login, fullWidth());
        login.setOnClickListener(v -> auth(false));
        Button create = button("CREATE ACCOUNT"); box.addView(create, fullWidth());
        create.setOnClickListener(v -> auth(true));
    }

    private LinearLayout.LayoutParams fullWidth() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8); return p;
    }

    private EditText field(String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setSingleLine(true);
        e.setTextColor(white); e.setHintTextColor(muted);
        if (secret) e.setInputType(129);
        return e;
    }

    private void auth(boolean create) {
        String u = username.getText().toString().trim();
        String em = email.getText().toString().trim();
        String pw = password.getText().toString();
        if (u.isEmpty() || pw.isEmpty() || (create && em.isEmpty())) {
            status.setText("Complete the required fields."); return;
        }
        status.setText("Connecting...");
        worker.execute(() -> {
            try {
                JSONObject result = create ? Api.register(u, em, pw) : Api.login(u, pw);
                JSONObject user = result.optJSONObject("user");
                String name = user == null ? u : user.optString("username", u);
                runOnUiThread(() -> { currentUsername = name; showFeed(); });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Sign-in error: " + e.getMessage()));
            }
        });
    }

    private void appShell(String heading) {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(12), dp(18), dp(12));
        content.setBackgroundColor(bg);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.rgb(18,18,18));
        String[] labels = {"Home", "Discover", "+", "Inbox", "Profile"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button b = new Button(this);
            b.setText(labels[i]); b.setTextSize(11);
            b.setAllCaps(false);
            b.setTextColor(page == i ? accent : white);
            b.setBackgroundColor(Color.TRANSPARENT);
            nav.addView(b, new LinearLayout.LayoutParams(0, dp(58), 1));
            b.setOnClickListener(v -> openPage(index));
        }
        root.addView(nav);
        setContentView(root);
        TextView title = text(heading, 24, white);
        title.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(title, new LinearLayout.LayoutParams(-1, dp(48)));
    }

    private void showFeed() {
        page = 0;
        appShell("For You");
        TextView loading = text("Loading videos...", 16, muted);
        loading.setGravity(Gravity.CENTER);
        content.addView(loading, new LinearLayout.LayoutParams(-1, 0, 1));
        worker.execute(() -> {
            try {
                JSONObject result = Api.feed();
                JSONArray videos = result.optJSONArray("videos");
                runOnUiThread(() -> renderFeed(videos));
            } catch (Exception e) {
                runOnUiThread(() -> showFeedMessage("Couldn't load the feed: " + e.getMessage()));
            }
        });
    }

    private void showFeedMessage(String message) {
        content.removeAllViews();
        TextView title = text("For You", 24, white);
        content.addView(title);
        TextView empty = text(message, 16, muted);
        empty.setGravity(Gravity.CENTER);
        content.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        Button refresh = button("REFRESH FEED");
        content.addView(refresh, fullWidth());
        refresh.setOnClickListener(v -> showFeed());
        Button upload = button("＋  UPLOAD A VIDEO");
        content.addView(upload, fullWidth());
        upload.setOnClickListener(v -> openPage(2));
    }

    private void renderFeed(JSONArray videos) {
        content.removeAllViews();
        TextView title = text("For You", 24, white);
        content.addView(title);
        if (videos == null || videos.length() == 0) {
            TextView empty = text("Your feed is ready.\n\nNo videos have been posted yet.\nBe the first to share a video.", 17, muted);
            empty.setGravity(Gravity.CENTER);
            content.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
            Button upload = button("＋  UPLOAD A VIDEO");
            content.addView(upload, fullWidth());
            upload.setOnClickListener(v -> openPage(2));
            return;
        }
        JSONObject video = videos.optJSONObject(0);
        if (video == null) { showFeedMessage("No playable videos found."); return; }
        String url = video.optString("video_url", "");
        String caption = video.optString("caption", "");
        String creator = video.optString("username", "creator");
        int videoId = video.optInt("id", -1);
        VideoView player = new VideoView(this);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, 0, 1);
        vp.topMargin = dp(8); content.addView(player, vp);
        if (!url.isEmpty()) {
            player.setVideoURI(Uri.parse(Api.API_BASE_URL + url));
            player.setOnPreparedListener(mp -> { mp.setLooping(true); player.start(); });
            player.setOnErrorListener((mp, what, extra) -> {
                Toast.makeText(this, "This video couldn't be played.", Toast.LENGTH_SHORT).show();
                return true;
            });
        }
        TextView details = text("@" + creator + (caption.isEmpty() ? "" : "\n" + caption), 15, white);
        details.setPadding(0, dp(10), 0, dp(6)); content.addView(details);
        Button like = button((video.optBoolean("liked") ? "♥ " : "♡ ") + video.optInt("likes") + "   Like");
        content.addView(like, fullWidth());
        like.setOnClickListener(v -> {
            if (videoId < 0) return;
            like.setEnabled(false);
            worker.execute(() -> {
                try {
                    JSONObject r = Api.like(videoId);
                    runOnUiThread(() -> {
                        like.setText((r.optBoolean("liked") ? "♥ " : "♡ ") + r.optInt("likes") + "   Like");
                        like.setEnabled(true);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> { like.setEnabled(true); Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show(); });
                }
            });
        });
        Button refresh = button("REFRESH");
        content.addView(refresh, fullWidth());
        refresh.setOnClickListener(v -> showFeed());
    }

    // Discover launches the official TikTok public-video viewer and creator-profile handoff.
    private void openPage(int selected) {
        if (selected == 1) {
            page = selected;
            appShell("Discover");
            TextView info = text("Watch public TikTok videos and open creator profiles from here.", 16, muted);
            content.addView(info);
            Button openTikTok = button("WATCH TIKTOK VIDEOS & FIND PEOPLE");
            content.addView(openTikTok, fullWidth());
            openTikTok.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, TikTokConnectActivity.class)));
            return;
        }
        if (selected == 0) { showFeed(); return; }
        page = selected;
        String heading = selected == 1 ? "Discover" : selected == 2 ? "Upload" : selected == 3 ? "Inbox" : "Profile";
        appShell(heading);
        if (selected == 1) {
            TextView msg = text("Discover creators and videos. Search is coming in a later update.", 16, muted);
            content.addView(msg);
        } else if (selected == 2) {
            TextView msg = text("Share a video with the tiktokD community. Video upload is the next feature to connect.", 16, muted);
            content.addView(msg);
        } else if (selected == 3) {
            showInbox();
        } else {
            TextView name = text("@" + currentUsername, 20, white);
            name.setPadding(0, dp(14), 0, dp(14)); content.addView(name);
            TextView details = text("Your tiktokD account", 15, muted);
            content.addView(details);
            Button signout = button("SIGN OUT");
            content.addView(signout, fullWidth());
            signout.setOnClickListener(v -> {
                signout.setEnabled(false);
                worker.execute(() -> {
                    try { Api.logout(); }
                    catch (Exception ignored) { Api.setToken(""); }
                    runOnUiThread(() -> { currentUsername = ""; showLogin(); });
                });
            });
        }
    }

    private void showInbox() {
        content.removeAllViews();
        TextView title = text("Messages", 24, white);
        content.addView(title, new LinearLayout.LayoutParams(-1, dp(44)));
        LinearLayout start = new LinearLayout(this);
        start.setOrientation(LinearLayout.HORIZONTAL);
        EditText person = field("Enter someone's exact username", false);
        start.addView(person, new LinearLayout.LayoutParams(0, dp(52), 1));
        Button open = button("CHAT");
        start.addView(open, new LinearLayout.LayoutParams(dp(88), dp(52)));
        content.addView(start);
        open.setOnClickListener(v -> {
            String name = person.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "Enter a username first.", Toast.LENGTH_SHORT).show();
            } else openThread(name);
        });
        TextView label = text("Recent conversations", 16, muted);
        label.setPadding(0, dp(18), 0, dp(8));
        content.addView(label);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView loading = text("Loading conversations...", 14, muted);
        list.addView(loading);
        worker.execute(() -> {
            try {
                JSONObject result = Api.conversations();
                JSONArray rows = result.optJSONArray("conversations");
                runOnUiThread(() -> {
                    list.removeAllViews();
                    if (rows == null || rows.length() == 0) {
                        list.addView(text("No conversations yet. Enter a username above to start a private chat.", 15, muted));
                        return;
                    }
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.optJSONObject(i);
                        if (row == null) continue;
                        String name = row.optString("username", "");
                        String preview = row.optString("last_message", "");
                        boolean mine = row.optBoolean("sent_by_me");
                        Button item = button("@" + name + "\\n" + (mine ? "You: " : "") + preview);
                        item.setAllCaps(false);
                        item.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
                        item.setTextColor(white);
                        list.addView(item, fullWidth());
                        item.setOnClickListener(v -> openThread(name));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    list.removeAllViews();
                    list.addView(text("Couldn't load messages: " + e.getMessage(), 14, muted));
                });
            }
        });
    }

    private void openThread(String username) {
        appShell("@" + username);
        ScrollView scroll = new ScrollView(this);
        LinearLayout messagesBox = new LinearLayout(this);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        messagesBox.setPadding(0, dp(8), 0, dp(8));
        scroll.addView(messagesBox);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView loading = text("Loading messages...", 14, muted);
        messagesBox.addView(loading);
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        EditText draft = field("Write a message...", false);
        composer.addView(draft, new LinearLayout.LayoutParams(0, dp(54), 1));
        Button send = button("SEND");
        composer.addView(send, new LinearLayout.LayoutParams(dp(86), dp(54)));
        content.addView(composer);
        send.setOnClickListener(v -> {
            String body = draft.getText().toString().trim();
            if (body.isEmpty()) return;
            send.setEnabled(false);
            worker.execute(() -> {
                try {
                    Api.sendMessage(username, body);
                    runOnUiThread(() -> {
                        draft.setText("");
                        send.setEnabled(true);
                        loadThreadMessages(username, messagesBox, scroll);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        send.setEnabled(true);
                        Toast.makeText(this, "Message not sent: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        });
        loadThreadMessages(username, messagesBox, scroll);
    }

    private void loadThreadMessages(String username, LinearLayout box, ScrollView scroll) {
        worker.execute(() -> {
            try {
                JSONObject result = Api.messages(username);
                JSONArray rows = result.optJSONArray("messages");
                runOnUiThread(() -> {
                    box.removeAllViews();
                    if (rows == null || rows.length() == 0) {
                        box.addView(text("This is the start of your conversation with @" + username + ".", 14, muted));
                    } else {
                        for (int i = 0; i < rows.length(); i++) {
                            JSONObject row = rows.optJSONObject(i);
                            if (row == null) continue;
                            boolean mine = row.optBoolean("sent_by_me");
                            TextView bubble = text((mine ? "You: " : "@" + username + ": ") + row.optString("body", ""), 15, white);
                            bubble.setPadding(dp(12), dp(10), dp(12), dp(10));
                            bubble.setBackgroundColor(mine ? Color.rgb(75,45,60) : Color.rgb(35,35,35));
                            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
                            bp.setMargins(0, dp(4), 0, dp(4));
                            box.addView(bubble, bp);
                        }
                    }
                    scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    box.removeAllViews();
                    box.addView(text("Couldn't open chat: " + e.getMessage(), 14, muted));
                });
            }
        });
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
