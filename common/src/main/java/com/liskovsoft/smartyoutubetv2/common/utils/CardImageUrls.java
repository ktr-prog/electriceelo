package com.liskovsoft.smartyoutubetv2.common.utils;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The urls a card's image is tried from, in order, and the ones that aren't there (404). Only touched on the main thread (see Glide's listeners).
 */
public final class CardImageUrls {
    // The thumbnail the video has now: there as long as the video is (480x360, 4:3 like the feed's), unlike the url of the feed,
    // which can be gone, e.g. "sddefault_custom_2.jpg?sqp=...", the variant of a thumbnail test that ended
    private static final String MAIN_THUMB_URL = "https://i.ytimg.com/vi/%s/hqdefault.jpg";
    private final Set<String> mMissingUrls = new HashSet<>();
    private static final String SMALL_THUMB_URL = "https://i.ytimg.com/vi/%s/mqdefault.jpg";

    /** a video's usual picture on YouTube (not one of DeArrow, not a short's upright one) */
    private static boolean isPlainThumb(@Nullable String url) {
        return url == null || (url.contains("ytimg.com/vi") && !url.contains("/oar") && !url.contains("/frame"));
    }

    /**
     * @param imageUrl the url asked for (e.g. DeArrow's, a short's vertical thumbnail, a frame)
     * @param originalUrl the url of the feed
     * @param videoId of the video, null for a channel, a chapter...
     * @return each url once, the ones known to be missing left out but the last, so there's always one (null when there's none at all)
     */
    public List<String> get(@Nullable String imageUrl, @Nullable String originalUrl, @Nullable String videoId) {
        List<String> urls = new ArrayList<>();

        // Electric Eel (Oma & Opa): a video's own picture small first (320x180, 16:9, always there): a quarter of the pixels of
        // the feed's to read and draw for each card (a DeArrow picture, a short's upright one stay as they are)
        if (videoId != null && isPlainThumb(imageUrl != null ? imageUrl : originalUrl)) {
            urls.add(SMALL_THUMB_URL.replace("%s", videoId));
        }

        for (String url : new String[] {imageUrl, originalUrl, videoId != null ? MAIN_THUMB_URL.replace("%s", videoId) : null}) {
            if (url != null && !urls.contains(url)) {
                urls.add(url);
            }
        }

        // A card bound again doesn't wait for the ones that 404. The last is tried anyway: it's the one the card ends with.
        for (int i = urls.size() - 2; i >= 0; i--) {
            if (mMissingUrls.contains(urls.get(i))) {
                urls.remove(i);
            }
        }

        if (urls.isEmpty()) {
            urls.add(null); // Glide shows the error image
        }

        return urls;
    }

    /**
     * The url isn't there (404): it's left out from now on
     */
    public void setMissing(String url) {
        mMissingUrls.add(url);
    }
}
