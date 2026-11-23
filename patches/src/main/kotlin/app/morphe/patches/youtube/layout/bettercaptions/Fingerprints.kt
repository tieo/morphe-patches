package app.morphe.patches.youtube.layout.bettercaptions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.shared.LayoutConstructorFingerprint

/**
 * A method of the fragment behind every element renderer bottom sheet, which is what the
 * captions list is drawn in. Only used to reach the class; the interesting method is
 * [BottomSheetCreateViewFingerprint].
 *
 * The app also builds the captions menu out of a ListView, and shows whichever of the two
 * the player asks for; that one is [CaptionsListMenuViewFingerprint].
 */
internal object ElementBottomSheetFragmentFingerprint : Fingerprint(
    filters = listOf(
        string("ELEMENT_RENDERER_BOTTOM_SHEET_FRAGMENT_KEY"),
    ),
)

/**
 * The method that creates the view of a bottom sheet, in the class found by
 * [ElementBottomSheetFragmentFingerprint].
 */
internal object BottomSheetCreateViewFingerprint : Fingerprint(
    classFingerprint = ElementBottomSheetFragmentFingerprint,
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Landroid/view/LayoutInflater;",
        "Landroid/view/ViewGroup;",
        "Landroid/os/Bundle;",
    ),
)

/**
 * The method that builds the view of the captions menu the app makes out of a list rather
 * than out of server-sent components.
 *
 * The app has both and shows whichever the player asks for, so both have to be found. This
 * one puts the caption tracks into a ListView itself and ends by adding a footer that
 * points at the phone's caption settings, which is what it is recognised by.
 */
internal object CaptionsListMenuViewFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf(
        "Landroid/view/LayoutInflater;",
        "Landroid/view/ViewGroup;",
        "Landroid/os/Bundle;",
    ),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "bottom_sheet_list_view"),
        resourceLiteral(ResourceType.LAYOUT, "bottom_sheet_list_fragment_footer"),
        resourceLiteral(ResourceType.STRING, "subtitle_menu_settings_footer_info"),
    ),
)

/**
 * The method that says whether the video is showing captions.
 *
 * It is the one that turns the captions button on and off, and it remembers the answer
 * under a name of its own, which is what it is found by.
 */
internal object CaptionsButtonStateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        string("menu_item_captions"),
    ),
)

/**
 * A method of the class that holds the caption tracks of the video and picks between
 * them, found by the two words it builds its menu out of.
 *
 * Only used to reach the object: the extension is handed it and finds the list of tracks
 * and the way one is chosen on it by their shapes, since their names do not survive
 * obfuscation.
 */
internal object SubtitlesManagerFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Lcom/google/android/libraries/youtube/innertube/model/player/PlayerResponseModel;",
        "L",
    ),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "turn_off_subtitles"),
        resourceLiteral(ResourceType.STRING, "auto_translate_subtitles"),
    ),
)

/**
 * The method that lays out the overlays covering the player, in the class found by
 * [LayoutConstructorFingerprint].
 *
 * It inflates the inset overlay and casts it to a FrameLayout, which is the group the
 * caption lines are added to.
 */
internal object ControlsOverlayFingerprint : Fingerprint(
    classFingerprint = LayoutConstructorFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "inset_overlay_view_layout"),
        checkCast("Landroid/widget/FrameLayout;", MatchAfterWithin(20)),
    ),
)

/**
 * The view YouTube draws its own captions into.
 *
 * Part of a library the app links rather than of the app itself, so unlike almost
 * everything around it the name survives obfuscation.
 */
internal const val CAPTION_VIEW_CLASS =
    "Lcom/google/android/libraries/youtube/player/subtitles/ui/SubtitleWindowView;"
