/*
 * Modification of Morphe Patches, not part of the original project.
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.patches.youtube.layout.videoinfocard

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.interaction.downloads.downloadsPatch
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.patches.youtube.video.information.videoInformationPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/VideoInfoCardPatch;"
private const val EXTENSION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/VideoInfoCardFilter;"

@Suppress("unused")
val videoInfoCardPatch = patch(
    name = "Video info card",
    description = "Shows the view count, upload date and channel below the portrait player."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTypeHookPatch,
        engagementPanelHookPatch,
        videoInformationPatch,
        lithoFilterPatch,
        downloadsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_video_info_card", summary = true),
            SwitchPreference("morphe_video_info_card_hide_original", summary = true),
            TextPreference("morphe_video_info_card_spacing", inputType = InputType.NUMBER),
        )

        addLithoFilter(EXTENSION_FILTER)

        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityCreate(Landroid/app/Activity;)V",
        )
    }
}
