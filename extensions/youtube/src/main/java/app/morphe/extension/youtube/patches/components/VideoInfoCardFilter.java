/*
 * Modification of Morphe Patches, not part of the original project.
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.patches.components;

import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Hides the title, view count and upload time below the player, which the video info card replaces.
 */
@SuppressWarnings("unused")
public final class VideoInfoCardFilter extends Filter {

    public VideoInfoCardFilter() {
        addIdentifierCallbacks(
                new StringFilterGroup(
                        Settings.VIDEO_INFO_CARD_HIDE_ORIGINAL,
                        "video_metadata.e"
                )
        );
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
        // Without the card the information would not be shown anywhere.
        return contentIndex == 0 && Settings.VIDEO_INFO_CARD.get();
    }
}
