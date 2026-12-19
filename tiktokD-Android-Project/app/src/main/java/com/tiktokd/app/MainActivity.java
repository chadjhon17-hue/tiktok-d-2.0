package com.tiktokd.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ContentResolver;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final int bg = Color.rgb(0, 0, 0);
    private final int panel = Color.rgb(19, 19, 22);
    private final int white = Color.WHITE;
    private final int muted = Color.rgb(190, 190, 196);
    private final int pink = Color.rgb(255, 45, 85);
    private final int cyan = Color.rgb(37, 220, 235);

    private LinearLayout content;
    private EditText username, email, password;
    private TextView status;
    private String currentUsername = "";
    private int page = 0;

    private FrameLayout feedRoot;
    private PlayerView videoPlayer;
    private ExoPlayer exoPlayer;
    private TextView creatorText, captionText, soundText, likeText, commentText;
    private JSONArray feedVideos = new JSONArray();
    private int videoIndex = 0;
    private int requestedVideoId = -1;
    private boolean followingFeed = false;
    private float touchStartY;
    private Uri selectedVideoUri;
    private EditText videoCaption;
    private TextView uploadStatus;

    private int dp(float value) {
        return (int)(value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        Api.initialize(this);
        String savedUser = Api.restoreLastAccount();
        if (savedUser.isEmpty()) showLogin();
        else { currentUsername = savedUser; showFeed(false); }
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        return b;
    }

    private LinearLayout.LayoutParams fullWidth() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        return p;
    }

    private EditText field(String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextColor(white);
        e.setHintTextColor(muted);
        e.setPadding(dp(14), 0, dp(14), 0);
        e.setBackground(shape(panel, 12));
        if (secret) e.setInputType(129);
        return e;
    }

    private void showLogin() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(26), dp(30), dp(26), dp(30));
        box.setBackgroundColor(bg);
        setContentView(box);

        TextView title = text("tiktokD", 38, white);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        box.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView tagline = text("Watch. Create. Connect.", 15, muted);
        tagline.setGravity(Gravity.CENTER);
        tagline.setPadding(0, dp(4), 0, dp(22));
        box.addView(tagline);

        username = field("Username or email", false);
        box.addView(username, fullWidth());
        email = field("Email (for new accounts)", false);
        box.addView(email, fullWidth());
        password = field("Password", true);
        box.addView(password, fullWidth());

        status = text("Sign in or create your account.", 14, muted);
        status.setPadding(0, dp(12), 0, dp(12));
        box.addView(status);

        Button login = button("LOG IN");
        login.setTextColor(white);
        login.setBackground(shape(pink, 24));
        box.addView(login, fullWidth());
        login.setOnClickListener(v -> auth(false));

        if (Api.getSavedAccounts().length() > 0) {
            Button switchSaved = button("SWITCH ACCOUNT");
            switchSaved.setTextColor(white); switchSaved.setBackground(shape(panel, 24));
            box.addView(switchSaved, fullWidth()); switchSaved.setOnClickListener(v -> showAccountChooser());
        }
        Button create = button("CREATE ACCOUNT");
        create.setTextColor(white);
        create.setBackground(shape(panel, 24));
        box.addView(create, fullWidth());
        create.setOnClickListener(v -> auth(true));
    }

    private void auth(boolean create) {
        String u = username.getText().toString().trim();
        String em = email.getText().toString().trim();
        String pw = password.getText().toString();
        if (u.isEmpty() || pw.isEmpty() || (create && em.isEmpty())) {
            status.setText("Complete the required fields.");
            return;
        }
        status.setText("Connecting...");
        worker.execute(() -> {
            try {
                JSONObject result = create ? Api.register(u, em, pw) : Api.login(u, pw);
                JSONObject user = result.optJSONObject("user");
                String name = user == null ? u : user.optString("username", u);
                runOnUiThread(() -> {
                    currentUsername = name;
                    Api.saveAccount(name, Api.getToken());
                    followingFeed = false;
                    showFeed(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Sign-in error: " + e.getMessage()));
            }
        });
    }

    private void showFeed(boolean following) {
        page = 0;
        followingFeed = following;
        stopVideo();
        feedRoot = new FrameLayout(this);
        feedRoot.setBackgroundColor(bg);

        videoPlayer = new PlayerView(this);
        videoPlayer.setUseController(false);
        videoPlayer.setBackgroundColor(bg);
        videoPlayer.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
        feedRoot.addView(videoPlayer, new FrameLayout.LayoutParams(-1, -1));

        videoPlayer.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                touchStartY = event.getY();
                return true;
            }
            if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                float change = event.getY() - touchStartY;
                if (Math.abs(change) > dp(65)) {
                    if (change < 0) moveVideo(1);
                    else moveVideo(-1);
                } else if (videoPlayer != null) {
                    if (exoPlayer != null) {
                        if (exoPlayer.isPlaying()) exoPlayer.pause();
                        else exoPlayer.play();
                    }
                }
                return true;
            }
            return true;
        });

        addFeedTopBar();
        addFeedDetails();
        addFeedActionRail();
        addBottomNavigation(feedRoot, 0);

        setContentView(feedRoot);
        TextView loading = text("Loading videos...", 15, white);
        loading.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        feedRoot.addView(loading, lp);

        worker.execute(() -> {
            try {
                JSONObject result = Api.feed(following);
                JSONArray rows = result.optJSONArray("videos");
                runOnUiThread(() -> {
                    if (loading.getParent() != null) feedRoot.removeView(loading);
                    feedVideos = rows == null ? new JSONArray() : rows;
                    videoIndex = 0;
                    if (requestedVideoId != -1) {
                        for (int i = 0; i < feedVideos.length(); i++) {
                            JSONObject item = feedVideos.optJSONObject(i);
                            if (item != null && item.optInt("id", -2) == requestedVideoId) {
                                videoIndex = i;
                                break;
                            }
                        }
                        requestedVideoId = -1;
                    }
                    if (feedVideos.length() == 0) showEmptyFeed();
                    else renderCurrentVideo();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (loading.getParent() != null) feedRoot.removeView(loading);
                    showFeedError(e.getMessage());
                });
            }
        });
    }

    private void addFeedTopBar() {
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER);
        TextView brand = text("tiktokD", 17, white);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setPadding(dp(12), 0, dp(16), 0);
        tabs.addView(brand);

        TextView following = text("Following", 16, followingFeed ? white : muted);
        following.setTypeface(null, followingFeed ? Typeface.BOLD : Typeface.NORMAL);
        following.setPadding(dp(12), dp(10), dp(12), dp(10));
        tabs.addView(following);
        following.setOnClickListener(v -> {
            if (!followingFeed) showFeed(true);
        });

        TextView forYou = text("For You", 16, followingFeed ? muted : white);
        forYou.setTypeface(null, followingFeed ? Typeface.NORMAL : Typeface.BOLD);
        forYou.setPadding(dp(12), dp(10), dp(12), dp(10));
        tabs.addView(forYou);
        forYou.setOnClickListener(v -> {
            if (followingFeed) showFeed(false);
        });

        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, dp(54), Gravity.TOP);
        p.topMargin = dp(8);
        feedRoot.addView(tabs, p);
    }

    private void addFeedDetails() {
        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(dp(16), dp(8), dp(92), dp(10));

        creatorText = text("@creator", 16, white);
        creatorText.setTypeface(Typeface.DEFAULT_BOLD);
        details.addView(creatorText);

        captionText = text("", 14, white);
        captionText.setPadding(0, dp(5), 0, dp(5));
        details.addView(captionText);

        soundText = text("♫  original sound", 12, white);
        details.addView(soundText);

        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.LEFT);
        p.bottomMargin = dp(68);
        feedRoot.addView(details, p);
    }

    private void addFeedActionRail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView avatar = text("●", 33, white);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(shape(Color.rgb(70, 70, 76), 40));
        rail.addView(avatar, new LinearLayout.LayoutParams(dp(52), dp(52)));
        avatar.setOnClickListener(v -> openCurrentCreator());

        TextView follow = text("+", 23, white);
        follow.setGravity(Gravity.CENTER);
        follow.setTypeface(Typeface.DEFAULT_BOLD);
        follow.setBackground(shape(pink, 20));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(dp(26), dp(26));
        fp.topMargin = -dp(13);
        rail.addView(follow, fp);
        follow.setOnClickListener(v -> followCurrentCreator());

        likeText = actionLabel("♡\n0");
        rail.addView(likeText, actionParams());
        likeText.setOnClickListener(v -> likeCurrentVideo());

        commentText = actionLabel("●\nComment");
        rail.addView(commentText, actionParams());
        commentText.setOnClickListener(v -> openComments());

        TextView share = actionLabel("↗\nShare");
        rail.addView(share, actionParams());
        share.setOnClickListener(v -> shareCurrentVideo());

        TextView disc = text("♫", 24, white);
        disc.setGravity(Gravity.CENTER);
        disc.setBackground(shape(Color.rgb(40, 40, 45), 40));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(this.dp(44), this.dp(44));
        dp.topMargin = this.dp(12);
        rail.addView(disc, dp);

        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(68), -2, Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        p.rightMargin = dp(8);
        p.bottomMargin = dp(28);
        feedRoot.addView(rail, p);
    }

    private TextView actionLabel(String value) {
        TextView t = text(value, 14, white);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(3, 1, 1, Color.BLACK);
        return t;
    }

    private LinearLayout.LayoutParams actionParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(62), dp(66));
        p.topMargin = dp(8);
        return p;
    }

    private void addBottomNavigation(FrameLayout target, int selected) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(Color.rgb(8, 8, 10));
        String[][] items = {
            {"⌂", "Home"}, {"♧", "Friends"}, {"＋", "Create"}, {"✉", "Inbox"}, {"○", "Profile"}
        };
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            TextView symbol = text(items[i][0], i == 2 ? 28 : 22, selected == i ? white : muted);
            symbol.setGravity(Gravity.CENTER);
            TextView name = text(items[i][1], 10, selected == i ? white : muted);
            name.setGravity(Gravity.CENTER);
            item.addView(symbol);
            item.addView(name);
            bar.addView(item, new LinearLayout.LayoutParams(0, dp(58), 1));
            item.setOnClickListener(v -> openPage(index));
        }
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, dp(60), Gravity.BOTTOM);
        target.addView(bar, p);
    }

    private void renderCurrentVideo() {
        if (feedVideos == null || videoIndex < 0 || videoIndex >= feedVideos.length()) return;
        JSONObject video = feedVideos.optJSONObject(videoIndex);
        if (video == null) {
            showFeedError("This video could not be loaded.");
            return;
        }

        String creator = video.optString("username", "creator");
        String caption = video.optString("caption", "");
        String url = video.optString("video_url", "");
        int id = video.optInt("id", -1);

        creatorText.setText("@" + creator);
        captionText.setText(caption);
        soundText.setText("♫  original sound  ·  tiktokD");
        likeText.setText((video.optBoolean("liked") ? "♥" : "♡") + "\n" + video.optInt("likes"));
        commentText.setText("●\n" + video.optInt("comments"));

        stopVideo();
        if (url.isEmpty() || videoPlayer == null) {
            Toast.makeText(this, "This post has no playable video URL.", Toast.LENGTH_LONG).show();
            return;
        }
        String fullUrl = url.startsWith("http://") || url.startsWith("https://")
                ? url : Api.API_BASE_URL + (url.startsWith("/") ? url : "/" + url);
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Authorization", "Bearer " + Api.getToken());
            headers.put("Accept", "*/*");
            DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                    .setConnectTimeoutMs(20000)
                    .setReadTimeoutMs(30000)
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(headers);
            exoPlayer = new ExoPlayer.Builder(this)
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(httpFactory))
                    .build();
            videoPlayer.setPlayer(exoPlayer);
            exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(fullUrl)));
            exoPlayer.setRepeatMode(Player.REPEAT_MODE_ONE);
            exoPlayer.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException error) {
                    Toast.makeText(MainActivity.this,
                            "Video playback failed: " + error.getErrorCodeName(),
                            Toast.LENGTH_LONG).show();
                }
            });
            exoPlayer.prepare();
            exoPlayer.play();
        } catch (Exception e) {
            Toast.makeText(this, "Could not open video: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void moveVideo(int direction) {
        int next = videoIndex + direction;
        if (next < 0 || next >= feedVideos.length()) {
            if (direction > 0) Toast.makeText(this, "You're at the end of this feed.", Toast.LENGTH_SHORT).show();
            return;
        }
        videoIndex = next;
        renderCurrentVideo();
    }

    private void showEmptyFeed() {
        TextView empty = text(followingFeed
                ? "Your Following feed is empty.\n\nFollow creators to see their videos here."
                : "Your For You feed is ready.\n\nNo videos have been posted yet.\nBe the first to share one.",
                17, white);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), dp(24), dp(32), dp(24));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
        p.bottomMargin = dp(60);
        feedRoot.addView(empty, p);
        TextView create = text("＋  Create a video", 15, white);
        create.setGravity(Gravity.CENTER);
        create.setBackground(shape(pink, 24));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(210), dp(48), Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        cp.bottomMargin = dp(78);
        feedRoot.addView(create, cp);
        create.setOnClickListener(v -> openPage(2));
    }

    private void showFeedError(String message) {
        TextView error = text("Couldn't load the feed.\n" + message, 15, white);
        error.setGravity(Gravity.CENTER);
        error.setPadding(dp(30), dp(20), dp(30), dp(20));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
        p.bottomMargin = dp(60);
        feedRoot.addView(error, p);
        TextView retry = text("RETRY", 15, white);
        retry.setGravity(Gravity.CENTER);
        retry.setBackground(shape(pink, 22));
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(dp(130), dp(44), Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        rp.bottomMargin = dp(76);
        feedRoot.addView(retry, rp);
        retry.setOnClickListener(v -> showFeed(followingFeed));
    }

    private JSONObject currentVideo() {
        if (feedVideos == null || videoIndex < 0 || videoIndex >= feedVideos.length()) return null;
        return feedVideos.optJSONObject(videoIndex);
    }

    private void likeCurrentVideo() {
        JSONObject video = currentVideo();
        if (video == null) return;
        int id = video.optInt("id", -1);
        if (id < 0) return;
        likeText.setEnabled(false);
        worker.execute(() -> {
            try {
                JSONObject result = Api.like(id);
                video.put("liked", result.optBoolean("liked"));
                video.put("likes", result.optInt("likes"));
                runOnUiThread(() -> {
                    likeText.setText((video.optBoolean("liked") ? "♥" : "♡") + "\n" + video.optInt("likes"));
                    likeText.setEnabled(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    likeText.setEnabled(true);
                    Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openComments() {
        JSONObject video = currentVideo();
        if (video == null) return;
        int id = video.optInt("id", -1);
        if (id < 0) return;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        ScrollView scroll = new ScrollView(this);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        box.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout compose = new LinearLayout(this);
        EditText draft = field("Add a comment...", false);
        compose.addView(draft, new LinearLayout.LayoutParams(0, dp(52), 1));
        Button send = button("POST");
        compose.addView(send, new LinearLayout.LayoutParams(dp(82), dp(52)));
        box.addView(compose);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Comments")
                .setView(box)
                .setNegativeButton("Close", null)
                .create();
        dialog.show();

        Runnable load = () -> worker.execute(() -> {
            try {
                JSONObject result = Api.request("GET", "/comments/" + id, null);
                JSONArray comments = result.optJSONArray("comments");
                runOnUiThread(() -> {
                    rows.removeAllViews();
                    if (comments == null || comments.length() == 0) {
                        rows.addView(text("No comments yet. Start the conversation.", 14, muted));
                    } else {
                        for (int i = 0; i < comments.length(); i++) {
                            JSONObject item = comments.optJSONObject(i);
                            if (item == null) continue;
                            TextView line = text("@" + item.optString("username", "user") + "\n"
                                    + item.optString("comment", ""), 14, white);
                            line.setPadding(0, dp(8), 0, dp(8));
                            rows.addView(line);
                        }
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> rows.addView(text("Couldn't load comments: " + e.getMessage(), 13, muted)));
            }
        });
        load.run();

        send.setOnClickListener(v -> {
            String body = draft.getText().toString().trim();
            if (body.isEmpty()) return;
            send.setEnabled(false);
            worker.execute(() -> {
                try {
                    JSONObject payload = new JSONObject();
                    payload.put("comment", body);
                    Api.request("POST", "/comments/" + id, payload);
                    runOnUiThread(() -> {
                        draft.setText("");
                        send.setEnabled(true);
                        load.run();
                        Toast.makeText(this, "Comment posted.", Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        send.setEnabled(true);
                        Toast.makeText(this, "Couldn't post comment: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        });
    }

    private void followCurrentCreator() {
        JSONObject video = currentVideo();
        if (video == null) return;
        int userId = video.optInt("user_id", -1);
        if (userId < 0) {
            Toast.makeText(this, "Creator details are unavailable.", Toast.LENGTH_SHORT).show();
            return;
        }
        worker.execute(() -> {
            try {
                JSONObject result = Api.request("POST", "/follow/" + userId, new JSONObject());
                boolean following = result.optBoolean("following");
                runOnUiThread(() -> Toast.makeText(this,
                        following ? "Following @" + video.optString("username") : "Unfollowed creator.",
                        Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void openCurrentCreator() {
        JSONObject video = currentVideo();
        if (video != null) showUserProfile(video.optString("username", ""));
    }

    private void showUserProfile(String name) {
        stopVideo();
        appShell("@" + name);
        TextView handle = text("@" + name, 23, white);
        handle.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(handle);
        TextView stats = text("Loading profile...", 14, muted);
        stats.setPadding(0, dp(10), 0, dp(16));
        content.addView(stats);
        worker.execute(() -> {
            try {
                JSONObject result = Api.request("GET", "/profile/" + Uri.encode(name), null);
                JSONObject counts = result.optJSONObject("stats");
                runOnUiThread(() -> stats.setText(
                        (counts == null ? "0" : counts.optString("videos", "0")) + " videos     " +
                        (counts == null ? "0" : counts.optString("followers", "0")) + " followers     " +
                        (counts == null ? "0" : counts.optString("following", "0")) + " following"));
            } catch (Exception e) {
                runOnUiThread(() -> stats.setText("Profile couldn't be loaded: " + e.getMessage()));
            }
        });
        TextView message = text("Send a message", 15, white);
        message.setGravity(Gravity.CENTER);
        message.setBackground(shape(panel, 20));
        content.addView(message, fullWidth());
        message.setOnClickListener(v -> openThread(name));
    }

    private void shareCurrentVideo() {
        JSONObject video = currentVideo();
        if (video == null) return;
        String url = video.optString("video_url", "");
        if (!url.startsWith("http")) url = Api.API_BASE_URL + (url.startsWith("/") ? url : "/" + url);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, "Watch this on tiktokD: " + url);
        startActivity(Intent.createChooser(send, "Share video"));
    }

    private void stopVideo() {
        if (exoPlayer != null) {
            try { exoPlayer.release(); } catch (Exception ignored) {}
            exoPlayer = null;
        }
        if (videoPlayer != null) {
            videoPlayer.setPlayer(null);
            videoPlayer = null;
        }
    }

    private void appShell(String heading) {
        rootShell(heading, page);
    }

    private LinearLayout root;
    private void rootShell(String heading, int selected) {
        stopVideo();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(12));
        content.setBackgroundColor(bg);

        TextView title = text(heading, 23, white);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(4), 0, dp(12));
        content.addView(title);

        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        addBottomNavigationToLinear(root, selected);
        setContentView(root);
    }

    private void addBottomNavigationToLinear(LinearLayout target, int selected) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.rgb(8, 8, 10));
        String[][] items = {
            {"⌂", "Home"}, {"⌕", "Discover"}, {"＋", "Create"}, {"✉", "Inbox"}, {"○", "Profile"}
        };
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            TextView item = text(items[i][0] + "\n" + items[i][1], i == 2 ? 17 : 12, selected == i ? white : muted);
            item.setGravity(Gravity.CENTER);
            bar.addView(item, new LinearLayout.LayoutParams(0, dp(58), 1));
            item.setOnClickListener(v -> openPage(index));
        }
        target.addView(bar);
    }

    private void openPage(int selected) {
        if (selected == 0) {
            showFeed(false);
            return;
        }
        page = selected;
        if (selected == 1) {
            startActivity(new Intent(this, TikTokConnectActivity.class));
            return;
        }
        if (selected == 2) {
            showCreateScreen();
            return;
        }
        if (selected == 3) {
            appShell("Inbox");
            showInbox();
            return;
        }
        if (selected == 4) {
            appShell("Profile");
            showOwnProfile();
        }
    }


    private void showCreateScreen() {
        appShell("Create");
        content.addView(text("Share a video with the tiktokD community.", 16, muted));
        TextView note = text("Choose a video saved on your phone, add a caption, and publish it to the tiktokD feed.", 14, muted);
        note.setPadding(0, dp(8), 0, dp(16));
        content.addView(note);
        Button choose = button("CHOOSE VIDEO");
        choose.setTextColor(white);
        choose.setBackground(shape(panel, 18));
        content.addView(choose, fullWidth());
        videoCaption = field("Write a caption (optional)", false);
        videoCaption.setSingleLine(false);
        videoCaption.setMinLines(2);
        content.addView(videoCaption, fullWidth());
        Button upload = button("POST VIDEO");
        upload.setTextColor(white);
        upload.setBackground(shape(pink, 22));
        content.addView(upload, fullWidth());
        uploadStatus = text("No video selected.", 13, muted);
        uploadStatus.setPadding(0, dp(10), 0, dp(10));
        content.addView(uploadStatus);
        choose.setOnClickListener(v -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("video/*");
            picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(picker, 4102);
        });
        upload.setOnClickListener(v -> {
            if (selectedVideoUri == null) {
                Toast.makeText(this, "Choose a video first.", Toast.LENGTH_SHORT).show();
                return;
            }
            upload.setEnabled(false);
            uploadStatus.setText("Uploading video… Keep tiktokD open until it finishes.");
            String caption = videoCaption.getText().toString().trim();
            Uri uploadUri = selectedVideoUri;
            worker.execute(() -> {
                try {
                    Api.uploadVideo(getContentResolver(), uploadUri, caption);
                    runOnUiThread(() -> {
                        upload.setEnabled(true);
                        selectedVideoUri = null;
                        Toast.makeText(this, "Video posted successfully.", Toast.LENGTH_LONG).show();
                        showFeed(false);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        upload.setEnabled(true);
                        uploadStatus.setText("Upload failed: " + e.getMessage());
                    });
                }
            });
        });
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 4102 && resultCode == RESULT_OK && data != null && data.getData() != null) {
            selectedVideoUri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(selectedVideoUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            if (uploadStatus != null) uploadStatus.setText("Video selected. Add a caption and tap POST VIDEO.");
            Toast.makeText(this, "Video selected.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showOwnProfile() {
        appShell("Profile");

        LinearLayout profileHeader = new LinearLayout(this);
        profileHeader.setOrientation(LinearLayout.VERTICAL);
        profileHeader.setGravity(Gravity.CENTER_HORIZONTAL);
        profileHeader.setPadding(dp(12), dp(14), dp(12), dp(10));
        content.addView(profileHeader, new LinearLayout.LayoutParams(-1, -2));

        TextView avatar = text(currentUsername.isEmpty() ? "T" :
                currentUsername.substring(0, 1).toUpperCase(), 34, white);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(shape(Color.rgb(45, 45, 50), 48));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(96), dp(96));
        ap.gravity = Gravity.CENTER;
        profileHeader.addView(avatar, ap);

        TextView name = text("@" + currentUsername, 22, white);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(12), 0, dp(4));
        profileHeader.addView(name);

        TextView bio = text("Welcome to my tiktokD profile ✨", 13, muted);
        bio.setGravity(Gravity.CENTER);
        bio.setPadding(0, dp(2), 0, dp(14));
        profileHeader.addView(bio);

        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statsRow.setGravity(Gravity.CENTER);
        profileHeader.addView(statsRow, new LinearLayout.LayoutParams(-1, dp(58)));
        TextView stats = text("0 videos     0 followers     0 following", 14, white);
        stats.setGravity(Gravity.CENTER);
        statsRow.addView(stats, new LinearLayout.LayoutParams(-1, -1));

        LinearLayout profileActions = new LinearLayout(this);
        profileActions.setOrientation(LinearLayout.HORIZONTAL);
        profileActions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, dp(42));
        actionsParams.topMargin = dp(8);
        profileHeader.addView(profileActions, actionsParams);

        TextView editProfile = text("Edit profile", 14, white);
        editProfile.setGravity(Gravity.CENTER);
        editProfile.setBackground(shape(panel, 8));
        profileActions.addView(editProfile, new LinearLayout.LayoutParams(0, -1, 1));
        editProfile.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Edit profile")
                .setMessage("Profile editing will be connected to your account settings.")
                .setPositiveButton("OK", null).show());

        TextView shareProfile = text("Share profile", 14, white);
        shareProfile.setGravity(Gravity.CENTER);
        shareProfile.setBackground(shape(panel, 8));
        LinearLayout.LayoutParams shareParams = new LinearLayout.LayoutParams(0, -1, 1);
        shareParams.leftMargin = dp(8);
        profileActions.addView(shareProfile, shareParams);
        shareProfile.setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, "Follow me on tiktokD: @" + currentUsername);
            startActivity(Intent.createChooser(share, "Share profile"));
        });

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER);
        content.addView(tabRow, new LinearLayout.LayoutParams(-1, dp(48)));
        TextView videosTab = text("▦  Videos", 15, white);
        videosTab.setGravity(Gravity.CENTER);
        tabRow.addView(videosTab, new LinearLayout.LayoutParams(0, -1, 1));
        TextView likedTab = text("♡  Liked", 15, muted);
        likedTab.setGravity(Gravity.CENTER);
        tabRow.addView(likedTab, new LinearLayout.LayoutParams(0, -1, 1));
        TextView savedTab = text("▣  Favorites", 15, muted);
        savedTab.setGravity(Gravity.CENTER);
        tabRow.addView(savedTab, new LinearLayout.LayoutParams(0, -1, 1));

        LinearLayout videosGrid = new LinearLayout(this);
        videosGrid.setOrientation(LinearLayout.VERTICAL);
        content.addView(videosGrid, new LinearLayout.LayoutParams(-1, -2));

        worker.execute(() -> {
            JSONObject profile = null;
            JSONArray ownVideos = new JSONArray();
            String profileError = null;
            try {
                profile = Api.request("GET", "/profile/" + Uri.encode(currentUsername), null);
            } catch (Exception e) {
                profileError = e.getMessage();
            }
            try {
                JSONObject feedResult = Api.feed(false);
                JSONArray allVideos = feedResult.optJSONArray("videos");
                if (allVideos != null) {
                    for (int i = 0; i < allVideos.length(); i++) {
                        JSONObject item = allVideos.optJSONObject(i);
                        if (item == null) continue;
                        if (item.optString("username", "").equalsIgnoreCase(currentUsername))
                            ownVideos.put(item);
                    }
                }
            } catch (Exception ignored) {}

            final JSONObject profileResult = profile;
            final JSONArray videosResult = ownVideos;
            final String error = profileError;
            runOnUiThread(() -> {
                JSONObject counts = profileResult == null ? null : profileResult.optJSONObject("stats");
                if (counts != null) {
                    stats.setText(counts.optString("videos", String.valueOf(videosResult.length())) +
                            " videos     " + counts.optString("followers", "0") +
                            " followers     " + counts.optString("following", "0") + " following");
                } else if (error != null) {
                    stats.setText(videosResult.length() + " videos     — followers     — following");
                } else {
                    stats.setText(videosResult.length() + " videos     0 followers     0 following");
                }

                videosGrid.removeAllViews();
                if (videosResult.length() == 0) {
                    TextView empty = text("Your videos will appear here\n\nTap Create to post your first video.", 14, muted);
                    empty.setGravity(Gravity.CENTER);
                    empty.setPadding(dp(20), dp(42), dp(20), dp(42));
                    videosGrid.addView(empty);
                    return;
                }

                LinearLayout gridRow = null;
                for (int i = 0; i < videosResult.length(); i++) {
                    if (i % 3 == 0) {
                        gridRow = new LinearLayout(this);
                        gridRow.setOrientation(LinearLayout.HORIZONTAL);
                        videosGrid.addView(gridRow, new LinearLayout.LayoutParams(-1, dp(156)));
                    }
                    JSONObject item = videosResult.optJSONObject(i);
                    if (item == null) continue;
                    final int videoId = item.optInt("id", -1);
                    String caption = item.optString("caption", "Video");
                    LinearLayout tile = new LinearLayout(this);
                    tile.setOrientation(LinearLayout.VERTICAL);
                    tile.setGravity(Gravity.CENTER);
                    tile.setBackground(shape(Color.rgb(24, 24, 28), 4));
                    LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(0, -1, 1);
                    tileParams.setMargins(dp(2), dp(2), dp(2), dp(2));
                    gridRow.addView(tile, tileParams);
                    TextView play = text("▶", 28, white);
                    play.setGravity(Gravity.CENTER);
                    tile.addView(play);
                    TextView title = text(caption.length() > 35 ? caption.substring(0, 32) + "..." : caption, 11, muted);
                    title.setGravity(Gravity.CENTER);
                    title.setPadding(dp(4), dp(4), dp(4), dp(4));
                    tile.addView(title);
                    tile.setOnClickListener(v -> {
                        if (videoId >= 0) {
                            requestedVideoId = videoId;
                            showFeed(false);
                        }
                    });
                }
                int remainder = videosResult.length() % 3;
                if (remainder != 0 && gridRow != null) {
                    for (int j = remainder; j < 3; j++)
                        gridRow.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1));
                }
            });
        });

        TextView switchAccounts = text("Switch account", 14, white);
        switchAccounts.setGravity(Gravity.CENTER);
        switchAccounts.setBackground(shape(panel, 24));
        LinearLayout.LayoutParams swp = new LinearLayout.LayoutParams(-1, dp(46));
        swp.topMargin = dp(18);
        content.addView(switchAccounts, swp);
        switchAccounts.setOnClickListener(v -> showAccountChooser());

        TextView addAccount = text("Add account", 14, white);
        addAccount.setGravity(Gravity.CENTER);
        addAccount.setBackground(shape(panel, 24));
        LinearLayout.LayoutParams aap = new LinearLayout.LayoutParams(-1, dp(46));
        aap.topMargin = dp(8);
        content.addView(addAccount, aap);
        addAccount.setOnClickListener(v -> showLogin());

        TextView settings = text("⚙  Settings and privacy", 15, white);
        settings.setGravity(Gravity.CENTER_VERTICAL);
        settings.setPadding(dp(16), 0, dp(16), 0);
        settings.setBackground(shape(panel, 16));
        LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(-1, dp(54));
        settingsParams.topMargin = dp(18);
        content.addView(settings, settingsParams);
        settings.setOnClickListener(v -> showSettings());

        TextView signout = text("SIGN OUT", 14, white);
        signout.setGravity(Gravity.CENTER);
        signout.setBackground(shape(pink, 24));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(48));
        sp.topMargin = dp(24);
        content.addView(signout, sp);
        signout.setOnClickListener(v -> {
            signout.setEnabled(false);
            worker.execute(() -> {
                try { Api.logout(); } catch (Exception ignored) { Api.setToken(""); }
                runOnUiThread(() -> {
                    currentUsername = "";
                    showLogin();
                });
            });
        });
    }

    private void showSettings() {
        appShell("Settings and privacy");
        TextView accountHeading = text("ACCOUNT", 12, cyan);
        accountHeading.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(accountHeading, fullWidth());
        addSettingsRow("Account information", "Manage your tiktokD account", () ->
                new AlertDialog.Builder(this).setTitle("Account information")
                        .setMessage("Signed in as @" + currentUsername + "\\nYour login is saved on this device.")
                        .setPositiveButton("OK", null).show());
        addSettingsRow("Switch account", "Choose another saved account", this::showAccountChooser);
        addSettingsRow("Add account", "Sign in to another account", this::showLogin);

        TextView preferences = text("PREFERENCES", 12, cyan);
        preferences.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams hp = fullWidth(); hp.topMargin = dp(20);
        content.addView(preferences, hp);
        android.content.SharedPreferences prefs = getSharedPreferences("tiktokd_settings", MODE_PRIVATE);
        addSettingsToggle("Autoplay videos", "Play feed videos automatically", "autoplay", true, prefs);
        addSettingsToggle("Notifications", "Allow tiktokD notifications", "notifications", true, prefs);
        addSettingsToggle("Data saver", "Use lower data consumption where supported", "data_saver", false, prefs);

        TextView privacy = text("PRIVACY AND SUPPORT", 12, cyan);
        privacy.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams pp = fullWidth(); pp.topMargin = dp(20);
        content.addView(privacy, pp);
        addSettingsRow("Privacy", "Your account and content controls", () ->
                new AlertDialog.Builder(this).setTitle("Privacy")
                        .setMessage("Keep your password private. Only share videos and profile details you want other people to see.")
                        .setPositiveButton("OK", null).show());
        addSettingsRow("Help and feedback", "Report a problem with tiktokD", () ->
                new AlertDialog.Builder(this).setTitle("Help and feedback")
                        .setMessage("If a video stays black, check your connection and try again. You can send the playback error shown on screen to support.")
                        .setPositiveButton("OK", null).show());
        addSettingsRow("About tiktokD", "App information", () ->
                new AlertDialog.Builder(this).setTitle("About tiktokD")
                        .setMessage("tiktokD\\nWatch. Create. Connect.")
                        .setPositiveButton("OK", null).show());
    }

    private void addSettingsRow(String title, String subtitle, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(shape(panel, 14));
        TextView heading = text(title, 15, white);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(heading);
        TextView detail = text(subtitle, 12, muted);
        detail.setPadding(0, dp(3), 0, 0);
        row.addView(detail);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(7);
        content.addView(row, rp);
        row.setOnClickListener(v -> action.run());
    }

    private void addSettingsToggle(String title, String subtitle, String key, boolean defaultValue,
                                   android.content.SharedPreferences prefs) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(8), dp(10), dp(8));
        row.setBackground(shape(panel, 14));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView heading = text(title, 15, white);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(heading);
        labels.addView(text(subtitle, 12, muted));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = new Switch(this);
        toggle.setChecked(prefs.getBoolean(key, defaultValue));
        row.addView(toggle);
        toggle.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(key, checked).apply());
        row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(7);
        content.addView(row, rp);
    }

    private void showAccountChooser() {
        JSONArray accounts = Api.getSavedAccounts();
        if (accounts.length() == 0) { showLogin(); return; }
        String[] names = new String[accounts.length() + 1];
        for (int i=0;i<accounts.length();i++) names[i] = "@" + accounts.optString(i);
        names[names.length-1] = "+ Add account";
        new AlertDialog.Builder(this).setTitle("Switch account").setItems(names,(dialog,which)->{
            if(which==names.length-1){showLogin();return;}
            String selected=accounts.optString(which);
            if(Api.activateAccount(selected)){currentUsername=selected;showFeed(false);}
            else {Toast.makeText(this,"Saved sign-in unavailable. Please log in again.",Toast.LENGTH_LONG).show();showLogin();}
        }).setNegativeButton("Cancel",null).show();
    }

    private void showInbox() {
        TextView intro = text("Your private tiktokD conversations", 14, muted);
        content.addView(intro);

        LinearLayout start = new LinearLayout(this);
        start.setOrientation(LinearLayout.HORIZONTAL);
        EditText person = field("Enter a tiktokD username", false);
        start.addView(person, new LinearLayout.LayoutParams(0, dp(52), 1));
        Button open = button("CHAT");
        start.addView(open, new LinearLayout.LayoutParams(dp(82), dp(52)));
        content.addView(start);
        open.setOnClickListener(v -> {
            String name = person.getText().toString().trim();
            if (name.isEmpty()) Toast.makeText(this, "Enter a username first.", Toast.LENGTH_SHORT).show();
            else openThread(name);
        });

        TextView label = text("Recent conversations", 16, white);
        label.setPadding(0, dp(18), 0, dp(8));
        content.addView(label);

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        list.addView(text("Loading conversations...", 14, muted));

        worker.execute(() -> {
            try {
                JSONObject result = Api.conversations();
                JSONArray rows = result.optJSONArray("conversations");
                runOnUiThread(() -> {
                    list.removeAllViews();
                    if (rows == null || rows.length() == 0) {
                        list.addView(text("No conversations yet. Enter a username above to start a chat.", 15, muted));
                        return;
                    }
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.optJSONObject(i);
                        if (row == null) continue;
                        String name = row.optString("username", "");
                        String preview = row.optString("last_message", "");
                        boolean mine = row.optBoolean("sent_by_me");
                        TextView item = text("●   @" + name + "\n      " +
                                (mine ? "You: " : "") + preview, 15, white);
                        item.setPadding(dp(12), dp(14), dp(12), dp(14));
                        item.setBackground(shape(panel, 14));
                        LinearLayout.LayoutParams ip = fullWidth();
                        list.addView(item, ip);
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

    private void openThread(String name) {
        page = 3;
        appShell("@" + name);
        TextView back = text("‹  Back to Inbox", 14, cyan);
        content.addView(back);
        back.setOnClickListener(v -> openPage(3));

        ScrollView scroll = new ScrollView(this);
        LinearLayout messagesBox = new LinearLayout(this);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        messagesBox.setPadding(0, dp(8), 0, dp(8));
        scroll.addView(messagesBox);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        EditText draft = field("Write a message...", false);
        composer.addView(draft, new LinearLayout.LayoutParams(0, dp(54), 1));
        Button send = button("SEND");
        composer.addView(send, new LinearLayout.LayoutParams(dp(82), dp(54)));
        content.addView(composer);

        send.setOnClickListener(v -> {
            String body = draft.getText().toString().trim();
            if (body.isEmpty()) return;
            send.setEnabled(false);
            worker.execute(() -> {
                try {
                    Api.sendMessage(name, body);
                    runOnUiThread(() -> {
                        draft.setText("");
                        send.setEnabled(true);
                        loadThreadMessages(name, messagesBox, scroll);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        send.setEnabled(true);
                        Toast.makeText(this, "Message not sent: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            });
        });
        loadThreadMessages(name, messagesBox, scroll);
    }

    private void loadThreadMessages(String name, LinearLayout box, ScrollView scroll) {
        worker.execute(() -> {
            try {
                JSONObject result = Api.messages(name);
                JSONArray rows = result.optJSONArray("messages");
                runOnUiThread(() -> {
                    box.removeAllViews();
                    if (rows == null || rows.length() == 0) {
                        box.addView(text("This is the start of your conversation with @" + name + ".", 14, muted));
                    } else {
                        for (int i = 0; i < rows.length(); i++) {
                            JSONObject row = rows.optJSONObject(i);
                            if (row == null) continue;
                            boolean mine = row.optBoolean("sent_by_me");
                            TextView bubble = text((mine ? "You\n" : "@" + name + "\n")
                                    + row.optString("body", ""), 15, white);
                            bubble.setPadding(dp(12), dp(10), dp(12), dp(10));
                            bubble.setBackground(shape(mine ? Color.rgb(95, 35, 63) : panel, 16));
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
        stopVideo();
        worker.shutdownNow();
        super.onDestroy();
    }
}
