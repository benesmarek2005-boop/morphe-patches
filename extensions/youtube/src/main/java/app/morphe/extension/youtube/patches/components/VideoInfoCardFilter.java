/*
 * Modification of Morphe Patches, not part of the original project.
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.patches.components;

import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.patches.VideoInfoCardPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Hides the title, view count, upload time and buttons below the player, which the video info card replaces.
 */
@SuppressWarnings("unused")
public final class VideoInfoCardFilter extends Filter {

    private final StringFilterGroup actionBar;

    public VideoInfoCardFilter() {
        StringFilterGroup metadata = new StringFilterGroup(
                Settings.VIDEO_INFO_CARD_HIDE_ORIGINAL,
                "video_metadata.e"
        );

        actionBar = new StringFilterGroup(
                Settings.VIDEO_INFO_CARD_HIDE_ORIGINAL,
                "video_action_bar.e",
                "compactify_video_action_bar.e"
        );

        addIdentifierCallbacks(metadata, actionBar);
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        if (contentIndex != 0) {
            return false;
        }
        // The buttons are only hidden if the card has its own Download button.
        if (matchedGroup == actionBar) {
            return VideoInfoCardPatch.replacesDownloadButton();
        }
        // Without the card the information would not be shown anywhere.
        return Settings.VIDEO_INFO_CARD.get();
    }
}
