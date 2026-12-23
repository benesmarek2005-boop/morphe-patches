/*
 * Modification of Morphe Patches, not part of the original project.
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.icu.text.CompactDecimalFormat;
import android.net.Uri;
import android.os.SystemClock;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.utils.requests.ChannelSearchRoutes;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.videoplayer.ShortsDownloadButton;

/**
 * Shows the view count, upload date and channel of the video below the portrait player,
 * without opening the video description.
 */
@SuppressWarnings("unused")
public final class VideoInfoCardPatch {

    /** Age of a video published less than a day ago, such as 42 and "m". */
    private record Age(String number, String unit) {
    }

    private record Info(long views, @Nullable LocalDate date, @Nullable Age age, String channelName,
                        String channelId, long subscribers, @Nullable Bitmap avatar) {
    }

    /** Rows that end further below the player than this are not part of the title and buttons. */
    private static final int ROWS_MAX_HEIGHT_DP = 200;
    /** Used if the rows are not found. */
    private static final int ROWS_FALLBACK_HEIGHT_DP = 120;

    private static final int TILE_HEIGHT_DP = 68;

    private static final long REFRESH_AFTER_MS = 60_000;

    private static final Route.CompiledRoute GET_WATCH_PAGE = new Route(
            Route.Method.POST,
            "next" +
                    "?prettyPrint=false" +
                    "&fields=contents.twoColumnWatchNextResults.results.results.contents" +
                    ".videoPrimaryInfoRenderer.viewCount" +
                    ",contents.twoColumnWatchNextResults.results.results.contents" +
                    ".videoPrimaryInfoRenderer.dateText" +
                    ",contents.twoColumnWatchNextResults.results.results.contents" +
                    ".videoPrimaryInfoRenderer.relativeDateText" +
                    ",contents.twoColumnWatchNextResults.results.results.contents" +
                    ".videoSecondaryInfoRenderer.owner"
    ).compile();

    /**
     * The request is made in English, so these match regardless of the language of the app.
     */
    private static final Pattern DATE_PATTERN = Pattern.compile("[A-Z][a-z]{2} \\d{1,2}, \\d{4}");
    private static final Pattern AGE_PATTERN = Pattern.compile("(\\d+) (second|minute|hour)s? ago");
    private static final Pattern COUNT_PATTERN = Pattern.compile("([\\d.]+)\\s*([KMB]?)");

    private static final Map<String, Info> cache = Utils.createSizeRestrictedMap(50);

    /**
     * Injection point.
     */
    public static void onMainActivityCreate(Activity activity) {
        try {
            if (!Settings.VIDEO_INFO_CARD.get()) {
                return;
            }
            View decor = activity.getWindow().getDecorView();
            Card card = new Card(activity);
            decor.getViewTreeObserver().addOnPreDrawListener(card);
        } catch (Exception ex) {
            Logger.printException(() -> "onMainActivityCreate failure", ex);
        }
    }

    /**
     * @return If the card has a Download button, which replaces the buttons below the player.
     */
    public static boolean replacesDownloadButton() {
        return Settings.VIDEO_INFO_CARD.get()
                && Settings.VIDEO_INFO_CARD_HIDE_ORIGINAL.get()
                && !Settings.HIDE_DOWNLOAD_BUTTON.get()
                // False if the app downloads videos itself, then its button is left as it is.
                && DownloadsPatch.canDownloadWithoutAppButton();
    }

    private static final class Card implements ViewTreeObserver.OnPreDrawListener {
        private final Activity activity;

        private LinearLayout layout;
        private TextView views;
        private TextView uploaded;
        private TextView name;
        private TextView subscribers;
        private ImageView avatar;
        private View download;
        private View player;

        /** Video that was last requested. */
        private String requestedId = "";
        private long requestedAt;
        /** Data that the card currently shows. */
        private Info shownInfo;

        Card(Activity activity) {
            this.activity = activity;
        }

        @Override
        public boolean onPreDraw() {
            try {
                update();
            } catch (Exception ex) {
                Logger.printException(() -> "Video info card failure", ex);
            }
            return true;
        }

        private void update() {
            String videoId = VideoInformation.getVideoId();
            if (!isWatchPageVisible() || videoId.isEmpty()) {
                hide();
                return;
            }

            final boolean hidden = layout == null || layout.getVisibility() != View.VISIBLE;
            final long now = SystemClock.elapsedRealtime();
            if (!videoId.equals(requestedId) || (hidden && now - requestedAt > REFRESH_AFTER_MS)) {
                requestedId = videoId;
                requestedAt = now;
                fetch(videoId);
            }

            Info info = cache.get(videoId);
            FrameLayout root = activity.findViewById(android.R.id.content);
            View playerView = findPlayer();
            if (info == null || root == null || playerView == null) {
                hide();
                return;
            }

            if (layout == null) {
                createLayout();
            }
            if (layout.getParent() != root) {
                if (layout.getParent() instanceof ViewGroup parent) {
                    parent.removeView(layout);
                }
                root.addView(layout, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
            }
            if (info != shownInfo) {
                bind(info);
                shownInfo = info;
            }

            final int downloadVisibility = replacesDownloadButton() ? View.VISIBLE : View.GONE;
            if (download.getVisibility() != downloadVisibility) {
                download.setVisibility(downloadVisibility);
            }

            float top = contentBottom(playerView) - rootTop(root)
                    + Dim.dp(Settings.VIDEO_INFO_CARD_SPACING.get());
            if (layout.getTranslationY() != top) {
                layout.setTranslationY(top);
            }
            if (layout.getVisibility() != View.VISIBLE) {
                layout.setVisibility(View.VISIBLE);
            }
        }

        /**
         * @return The bottom, in the window, of the rows of the watch page directly below the player,
         *         such as the title and the action buttons. Which of them are shown depends on the
         *         components the user hides.
         */
        private int contentBottom(View playerView) {
            int[] location = new int[2];
            playerView.getLocationInWindow(location);
            final int playerBottom = location[1] + playerView.getHeight();
            final int limit = playerBottom + Dim.dp(ROWS_MAX_HEIGHT_DP);
            int bottom = 0;

            if (activity.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "watch_list"))
                    instanceof ViewGroup list) {
                for (int i = 0, count = list.getChildCount(); i < count; i++) {
                    View row = list.getChildAt(i);
                    if (row.getVisibility() != View.VISIBLE || row.getHeight() == 0) {
                        continue;
                    }
                    row.getLocationInWindow(location);
                    final int rowBottom = location[1] + row.getHeight();
                    if (rowBottom > bottom && rowBottom <= limit) {
                        bottom = rowBottom;
                    }
                }
            }

            if (bottom > playerBottom) {
                return bottom;
            }
            // No rows are left if the card replaces all of them.
            return replacesDownloadButton() ? playerBottom : playerBottom + Dim.dp(ROWS_FALLBACK_HEIGHT_DP);
        }

        private int rootTop(View root) {
            int[] location = new int[2];
            root.getLocationInWindow(location);
            return location[1];
        }

        private boolean isWatchPageVisible() {
            return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED
                    && activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT
                    && !activity.isInPictureInPictureMode()
                    // The description and other panels cover the same area.
                    && EngagementPanel.getLastOpenedPanelId() == null;
        }

        private void hide() {
            if (layout != null && layout.getVisibility() != View.GONE) {
                layout.setVisibility(View.GONE);
            }
        }

        @Nullable
        private View findPlayer() {
            if (player == null || !player.isAttachedToWindow() || player.getHeight() == 0) {
                player = activity.findViewById(
                        ResourceUtils.getIdentifier(ResourceType.ID, "player_view"));
            }
            return player == null || player.getHeight() == 0 ? null : player;
        }

        private void fetch(String videoId) {
            Utils.runOnBackgroundThread(() -> {
                Info info = request(videoId);
                if (info == null) {
                    return;
                }
                Utils.runOnMainThread(() -> {
                    cache.put(videoId, info);
                    // Draws again, which shows the card.
                    activity.getWindow().getDecorView().invalidate();
                });
            });
        }

        private void createLayout() {
            layout = new LinearLayout(activity);
            layout.setOrientation(LinearLayout.VERTICAL);
            // Same side margins as the buttons above the card.
            layout.setPadding(Dim.dp(20), 0, Dim.dp(20), 0);

            final int foreground = ThemeUtils.getAppForegroundColor();
            final int secondary = (foreground & 0x00FFFFFF) | 0xA0000000;

            LinearLayout numbers = new LinearLayout(activity);
            views = text(20, foreground, Typeface.DEFAULT_BOLD);
            TextView viewsLabel = text(12, secondary, Typeface.DEFAULT);
            viewsLabel.setText(isCzech() ? "Zobrazení" : str("morphe_video_info_card_views"));
            uploaded = text(20, foreground, Typeface.DEFAULT_BOLD);
            TextView uploadedLabel = text(12, secondary, Typeface.DEFAULT);
            uploadedLabel.setText(isCzech() ? "Nahráno" : str("morphe_video_info_card_uploaded"));

            LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            first.rightMargin = Dim.dp(4);
            LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            second.leftMargin = Dim.dp(4);
            numbers.addView(tile(views, viewsLabel, foreground), first);
            numbers.addView(tile(uploaded, uploadedLabel, foreground), second);
            layout.addView(numbers);

            LinearLayout channel = new LinearLayout(activity);
            channel.setOrientation(LinearLayout.VERTICAL);
            channel.setGravity(Gravity.CENTER);
            channel.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(10));
            channel.setMinimumHeight(Dim.dp(TILE_HEIGHT_DP));
            channel.setBackground(pressable(foreground));

            avatar = new ImageView(activity);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setClipToOutline(true);
            avatar.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            LinearLayout title = new LinearLayout(activity);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.addView(avatar, new LinearLayout.LayoutParams(Dim.dp(24), Dim.dp(24)));
            name = text(16, foreground, Typeface.create("sans-serif-medium", Typeface.NORMAL));
            name.setPadding(Dim.dp(8), 0, 0, 0);
            title.addView(name);
            subscribers = text(12, secondary, Typeface.DEFAULT);

            channel.addView(title, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            channel.addView(subscribers, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            channel.setOnClickListener(view -> openChannel());

            download = createDownloadButton(foreground, secondary);

            LinearLayout actions = new LinearLayout(activity);
            actions.addView(channel, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            // Only the Download button has a margin, so the channel fills the row without it.
            LinearLayout.LayoutParams downloadParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            downloadParams.leftMargin = Dim.dp(8);
            actions.addView(download, downloadParams);

            LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actionsParams.topMargin = Dim.dp(8);
            layout.addView(actions, actionsParams);
        }

        /** A tile with the icon in place of the number and the text in place of its label. */
        private View createDownloadButton(int foreground, int secondary) {
            LinearLayout button = new LinearLayout(activity);
            button.setOrientation(LinearLayout.VERTICAL);
            button.setGravity(Gravity.CENTER);
            button.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(10));
            button.setMinimumHeight(Dim.dp(TILE_HEIGHT_DP));
            button.setBackground(pressable(foreground));

            ImageView icon = new ImageView(activity);
            Drawable drawable = ResourceUtils.getDrawable(ShortsDownloadButton.DOWNLOAD_ICON);
            if (drawable != null) {
                drawable = drawable.mutate();
                drawable.setTint(foreground);
                icon.setImageDrawable(drawable);
            }
            button.addView(icon, new LinearLayout.LayoutParams(Dim.dp(24), Dim.dp(24)));

            TextView label = text(12, secondary, Typeface.DEFAULT);
            label.setText(isCzech() ? "Stáhnout" : str("morphe_video_info_card_download"));
            button.addView(label, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            button.setOnClickListener(view -> download());
            return button;
        }

        private void download() {
            try {
                String videoId = VideoInformation.getVideoId();
                if (!videoId.isEmpty()) {
                    DownloadsPatch.downloadVideoWithoutAppButton(videoId);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "download failure", ex);
            }
        }

        private RippleDrawable pressable(int foreground) {
            return new RippleDrawable(
                    ColorStateList.valueOf((foreground & 0x00FFFFFF) | 0x30000000),
                    rounded(foreground), null);
        }

        private TextView text(float sizeSp, int color, Typeface typeface) {
            TextView view = new TextView(activity);
            view.setTextSize(sizeSp);
            view.setTextColor(color);
            view.setSingleLine(true);
            view.setEllipsize(TextUtils.TruncateAt.END);
            view.setTypeface(typeface);
            return view;
        }

        /** Background of the tiles, as faint as the background of the buttons above the card. */
        private GradientDrawable rounded(int foreground) {
            GradientDrawable background = new GradientDrawable();
            background.setColor((foreground & 0x00FFFFFF) | 0x1A000000);
            background.setCornerRadius(Dim.dp(16));
            return background;
        }

        private LinearLayout tile(TextView value, TextView label, int foreground) {
            LinearLayout tile = column(value, label);
            tile.setPadding(Dim.dp(8), Dim.dp(10), Dim.dp(8), Dim.dp(10));
            tile.setMinimumHeight(Dim.dp(TILE_HEIGHT_DP));
            tile.setBackground(rounded(foreground));
            return tile;
        }

        private LinearLayout column(TextView first, TextView second) {
            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            column.addView(first, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            column.addView(second, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return column;
        }

        private Locale locale() {
            return activity.getResources().getConfiguration().getLocales().get(0);
        }

        private boolean isCzech() {
            return "cs".equals(locale().getLanguage());
        }

        private void bind(Info info) {
            Locale locale = locale();
            CompactDecimalFormat compact = CompactDecimalFormat.getInstance(
                    locale, CompactDecimalFormat.CompactStyle.SHORT);

            // YouTube shows subscribers with one more digit than views, such as "85.7K".
            CompactDecimalFormat subscriberNumber = CompactDecimalFormat.getInstance(
                    locale, CompactDecimalFormat.CompactStyle.SHORT);
            subscriberNumber.setMaximumSignificantDigits(3);

            views.setText(info.views() < 0 ? "–" : compact.format(truncate(info.views())));

            LocalDate date = info.date();
            Age age = info.age();
            if (age != null) {
                uploaded.setText(isCzech()
                        ? "před " + age.number() + " " + ("m".equals(age.unit()) ? "min" : age.unit())
                        : age.number() + " " + age.unit() + " ago");
            } else if (date == null) {
                uploaded.setText("–");
            } else {
                Date value = Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
                uploaded.setText(DateFormat.format(
                        DateFormat.getBestDateTimePattern(locale, "dMyyyy"), value));
            }

            name.setText(info.channelName());
            subscribers.setText(info.subscribers() < 0 ? ""
                    : isCzech() ? subscriberNumber.format(info.subscribers()) + " odběratelů"
                    : str("morphe_video_info_card_subscribers", subscriberNumber.format(info.subscribers())));
            avatar.setImageBitmap(info.avatar());
            avatar.setTag(info.channelId());
        }

        private void openChannel() {
            try {
                if (!(avatar.getTag() instanceof String channelId) || channelId.isEmpty()) {
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/channel/" + channelId));
                intent.setPackage(activity.getPackageName());
                activity.startActivity(intent);
            } catch (Exception ex) {
                Logger.printException(() -> "openChannel failure", ex);
            }
        }
    }

    @Nullable
    private static Info request(String videoId) {
        try {
            JSONObject json = ChannelSearchRoutes.fetch(GET_WATCH_PAGE,
                    ChannelSearchRoutes.createWebVideoBody(videoId, Locale.US));
            if (json == null) {
                return null;
            }

            JSONArray contents = json.getJSONObject("contents")
                    .getJSONObject("twoColumnWatchNextResults")
                    .getJSONObject("results")
                    .getJSONObject("results")
                    .getJSONArray("contents");

            JSONObject primary = null;
            JSONObject owner = null;
            for (int i = 0; i < contents.length(); i++) {
                JSONObject item = contents.getJSONObject(i);
                JSONObject renderer = item.optJSONObject("videoPrimaryInfoRenderer");
                if (renderer != null) {
                    primary = renderer;
                }
                renderer = item.optJSONObject("videoSecondaryInfoRenderer");
                if (renderer != null) {
                    owner = renderer.getJSONObject("owner").getJSONObject("videoOwnerRenderer");
                }
            }
            if (primary == null || owner == null) {
                Logger.printDebug(() -> "Video info not found: " + videoId);
                return null;
            }

            long views = -1;
            JSONObject viewCount = primary.optJSONObject("viewCount");
            if (viewCount != null) {
                JSONObject renderer = viewCount.optJSONObject("videoViewCountRenderer");
                if (renderer != null) {
                    // Digits only, such as "23,456,789 views".
                    String digits = text(renderer.optJSONObject("viewCount")).replaceAll("\\D", "");
                    if (!digits.isEmpty()) {
                        views = Long.parseLong(digits);
                    }
                }
            }

            LocalDate date = null;
            Matcher matcher = DATE_PATTERN.matcher(text(primary.optJSONObject("dateText")));
            if (matcher.find()) {
                date = LocalDate.parse(matcher.group(),
                        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US));
            }

            Age age = null;
            Matcher ageMatcher = AGE_PATTERN.matcher(text(primary.optJSONObject("relativeDateText")));
            if (ageMatcher.find()) {
                String unit = ageMatcher.group(2);
                age = new Age(ageMatcher.group(1), "hour".equals(unit) ? "h" : unit.substring(0, 1));
            }

            String channelId = "";
            JSONObject endpoint = owner.optJSONObject("navigationEndpoint");
            if (endpoint != null) {
                JSONObject browse = endpoint.optJSONObject("browseEndpoint");
                if (browse != null) {
                    channelId = browse.optString("browseId");
                }
            }

            String name = text(owner.optJSONObject("title"));
            if (name.isEmpty()) {
                // Videos with several channels.
                JSONObject attributed = owner.optJSONObject("attributedTitle");
                if (attributed != null) {
                    name = attributed.optString("content");
                }
            }

            return new Info(views, date, age, name, channelId,
                    parseCount(text(owner.optJSONObject("subscriberCountText"))),
                    loadAvatar(owner.optJSONObject("thumbnail")));
        } catch (Exception ex) {
            Logger.printException(() -> "Video info request failed: " + videoId, ex);
        }
        return null;
    }

    /**
     * YouTube cuts off the digits that do not fit, such as 6,850,000 shown as "6.8M",
     * while the number format rounds them to "6.9M".
     *
     * @return The count with only the digits that the short format shows.
     */
    private static long truncate(long count) {
        long unit = 1;
        while (count / unit >= 1_000) {
            unit *= 1_000;
        }
        if (unit == 1) {
            return count;
        }
        // One decimal below ten, such as "6.8M", otherwise none, such as "83K".
        final long step = count / unit < 10 ? unit / 10 : unit;
        return count - count % step;
    }

    /**
     * @return The text of a "simpleText" or "runs" object, or an empty string.
     */
    private static String text(@Nullable JSONObject object) {
        if (object == null) {
            return "";
        }
        JSONArray runs = object.optJSONArray("runs");
        if (runs == null) {
            return object.optString("simpleText");
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                builder.append(run.optString("text"));
            }
        }
        return builder.toString();
    }

    /**
     * @return The number of a text such as "167K subscribers", or -1 if not known.
     */
    private static long parseCount(String text) {
        Matcher matcher = COUNT_PATTERN.matcher(text);
        if (!matcher.find()) {
            return -1;
        }
        double number = Double.parseDouble(matcher.group(1));
        String suffix = matcher.group(2);
        if ("K".equals(suffix)) {
            number *= 1_000;
        } else if ("M".equals(suffix)) {
            number *= 1_000_000;
        } else if ("B".equals(suffix)) {
            number *= 1_000_000_000;
        }
        return Math.round(number);
    }

    @Nullable
    private static Bitmap loadAvatar(@Nullable JSONObject thumbnail) {
        try {
            if (thumbnail == null) {
                return null;
            }
            JSONArray thumbnails = thumbnail.getJSONArray("thumbnails");
            String url = thumbnails.getJSONObject(thumbnails.length() - 1).getString("url");
            if (url.startsWith("//")) {
                url = "https:" + url;
            }
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(10_000);
            try (InputStream stream = connection.getInputStream()) {
                return BitmapFactory.decodeStream(stream);
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not load the channel avatar", ex);
            return null;
        }
    }
}
