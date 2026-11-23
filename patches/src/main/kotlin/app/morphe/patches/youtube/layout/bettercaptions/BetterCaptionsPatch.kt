package app.morphe.patches.youtube.layout.bettercaptions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.playerControlsOverlayVisibilityPatch
import app.morphe.patches.youtube.misc.playertype.ControlsStateToStringFingerprint
import app.morphe.patches.youtube.misc.playertype.VideoStateEnumFingerprint
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.PlayerInitFingerprint
import app.morphe.patches.youtube.video.information.SeekRelativeFingerprint
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil

private const val EXTENSION_PACKAGE = "Lapp/morphe/extension/youtube/bettercaptions"
private const val EXTENSION_CLASS_DESCRIPTOR = "$EXTENSION_PACKAGE/BetterCaptionsOverlay;"
private const val EXTENSION_MENU_CLASS_DESCRIPTOR = "$EXTENSION_PACKAGE/BetterCaptionsMenu;"
private const val EXTENSION_POSITION_CLASS_DESCRIPTOR = "$EXTENSION_PACKAGE/PlayerPosition;"
private const val EXTENSION_POSITION_INTERFACE = $$"$$EXTENSION_PACKAGE/PlayerPosition$Player;"
private const val EXTENSION_NETWORK_CLASS_DESCRIPTOR = "$EXTENSION_PACKAGE/requests/AppNetwork;"
private const val EXTENSION_HEADERS_CLASS_DESCRIPTOR =
    "$EXTENSION_PACKAGE/requests/PlayerRequestHeaders;"
private const val CRONET_ENGINE_CLASS = "Lorg/chromium/net/impl/CronetUrlRequestContext;"

@Suppress("unused")
val betterCaptionsPatch = patch(
    name = "Better captions",
    description = "Adds an option to show two subtitle lines at the same time, " +
        "the spoken language and a translation, for language learning.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // Supplies the headers the app sends, which the caption requests repeat.
        buildRequestPatch,
        // Supplies the video id and the length of the video, and finds the player.
        videoInformationPatch,
        // Supplies whether the regular player is on screen.
        playerTypeHookPatch,
        // Supplies whether the player itself is showing or hiding its buttons.
        playerControlsOverlayVisibilityPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    // This patch's own code, kept apart from Morphe's YouTube extension so that a merge of
    // Morphe's own changes does not touch it.
    extendWith("extensions/bettercaptions.mpe")

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_better_captions_screen",
                // Sorted by title, the switch that turns the whole thing on could land
                // anywhere and the preview with it, so the order written here is kept.
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_better_captions_enabled"),
                    SwitchPreference("morphe_better_captions_highlight_current_word"),
                    NonInteractivePreference(
                        // Named apart from the setting it writes: the settings screen
                        // syncs every row whose key is a setting's, and a row of this
                        // patch's own that it cannot sync is reported as a fault. The
                        // slider reads and writes the setting itself.
                        key = "morphe_better_captions_timing",
                        // The slider carries its own reading of the number it holds,
                        // which says more than a summary line repeating it would.
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.bettercaptions.ui.CaptionTimingPreference",
                        selectable = false,
                    ),
                    NonInteractivePreference(
                        key = "morphe_better_captions_preview",
                        // The preview says what it is by showing it; a summary line
                        // above it would only repeat the picture.
                        summaryKey = null,
                        tag = "app.morphe.extension.youtube.bettercaptions.ui.CaptionPreviewPreference",
                        selectable = false,
                    ),
                ),
            ),
        )

        // Hand over the view group covering the player, right after the app casts it
        // to a FrameLayout. The subtitle lines are added as a child of it, which puts
        // them above the video and below nothing else.
        ControlsOverlayFingerprint.let {
            it.method.apply {
                val checkCastIndex = it.instructionMatches.last().index
                val frameLayoutRegister =
                    getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

                addInstruction(
                    checkCastIndex + 1,
                    "invoke-static { v$frameLayoutRegister }, " +
                        "$EXTENSION_CLASS_DESCRIPTOR->initialize(Landroid/view/ViewGroup;)V",
                )
            }
        }

        announceTheAppsOwnCaptions()
        followTheAppsCaptionState()
        handOverTheSubtitleTracks()

        readThePlayersOwnPosition()
        followThePlayersOwnState()
        sendThroughTheAppsOwnNetwork()

        // The caption requests ask as the app does: these are the headers it sends,
        // and the only place the signed-in user's Authorization can be had from.
        hookBuildRequest("$EXTENSION_HEADERS_CLASS_DESCRIPTOR->remember")

        // The captions menu built out of a ListView, which the player asks for instead
        // of the sheet below on some videos. Its view is handed over once the app has
        // finished with it.
        CaptionsListMenuViewFingerprint.method.apply {
            val returnIndex = indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_OBJECT)
            val viewRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA

            addInstruction(
                returnIndex,
                "invoke-static { v$viewRegister }, " +
                    "$EXTENSION_MENU_CLASS_DESCRIPTOR->onCaptionsListCreated(Landroid/view/View;)V",
            )
        }

        // Every element renderer bottom sheet passes through here, the captions list
        // among them. Which sheet it is can only be told from what it renders, so the
        // extension decides whether to add its rows.
        BottomSheetCreateViewFingerprint.method.apply {
            val returnIndex = indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_OBJECT)
            val viewRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA

            addInstruction(
                returnIndex,
                "invoke-static { v$viewRegister }, " +
                    "$EXTENSION_MENU_CLASS_DESCRIPTOR->onBottomSheetCreated(Landroid/view/View;)V",
            )
        }
    }
}

/**
 * Says when the video starts and stops showing captions.
 *
 * The patch draws captions of its own, but only where the app would have drawn its own:
 * a video watched with captions off is watched with no captions at all, and takes no room
 * for them either.
 */
private fun followTheAppsCaptionState() {
    CaptionsButtonStateFingerprint.method.addInstruction(
        0,
        "invoke-static { p1 }, $EXTENSION_CLASS_DESCRIPTOR->onCaptionsEnabled(Z)V",
    )
}

/**
 * Hands the extension the app's own Cronet engine as the app makes it.
 *
 * YouTube serves a translated caption track to the app's own network stack and refuses
 * the same request from any other connection on the device, whatever identity it
 * carries; the caption requests go through this engine for that reason. The engine keeps
 * its Cronet name, so it is found by that rather than by fingerprint.
 */
private fun sendThroughTheAppsOwnNetwork() {
    mutableClassDefBy(CRONET_ENGINE_CLASS).methods.first { MethodUtil.isConstructor(it) }.apply {
        val superCalledAt = indexOfFirstInstructionOrThrow {
            opcode == Opcode.INVOKE_DIRECT && getReference<MethodReference>()?.name == "<init>"
        }
        // The register the super call ran on holds the engine; the constructor copies its
        // own reference out of p0, which sits past what a plain call can name.
        val self = getInstruction<FiveRegisterInstruction>(superCalledAt).registerC
        addInstruction(
            superCalledAt + 1,
            "invoke-static { v$self }, " +
                "$EXTENSION_NETWORK_CLASS_DESCRIPTOR->setEngine(Lorg/chromium/net/CronetEngine;)V",
        )
    }
}

/**
 * Lets the extension ask the player where its video is, at any moment.
 *
 * The app reports the position about once a second, far too coarse to time a word
 * against, and nothing between two reports says whether the picture moved: carried
 * forward by the wall clock, the captions ran on through loading and seeking and jumped
 * back with the next report. The player itself always knows. Its position is what its
 * own relative seek adds the offset to, so that is how the method answering it is found:
 * the private reading that seek takes, and the one public method that reads it in turn.
 */
private fun readThePlayersOwnPosition() {
    val player = PlayerInitFingerprint.classDef

    val seekRelative = SeekRelativeFingerprint.method
    val offsetAddedAt = seekRelative.indexOfFirstInstructionOrThrow(Opcode.ADD_LONG_2ADDR)
    val reading = (0 until offsetAddedAt).reversed().map { seekRelative.getInstruction(it) }
        .filter { it.opcode == Opcode.INVOKE_DIRECT }
        .map { (it as ReferenceInstruction).reference as MethodReference }
        .first { it.definingClass == player.type && it.returnType == "J" && it.parameterTypes.isEmpty() }

    val position = player.methods.singleOrNull { method ->
        AccessFlags.PUBLIC.isSet(method.accessFlags) &&
            method.returnType == "J" && method.parameterTypes.isEmpty() &&
            method.implementation?.instructions?.any {
                it.opcode == Opcode.INVOKE_DIRECT &&
                    (it as ReferenceInstruction).reference.toString() == reading.toString()
            } == true
    }
    val call = if (position != null) {
        "invoke-virtual { p0 }, $position"
    } else {
        "invoke-direct { p0 }, $reading"
    }

    player.addPatchInterface(
        EXTENSION_POSITION_INTERFACE,
        "patch_betterCaptionsPosition",
        """
            $call
            move-result-wide v0
            return-wide v0
        """,
    )

    player.methods.first { MethodUtil.isConstructor(it) }.apply {
        val superCalledAt = indexOfFirstInstructionOrThrow {
            opcode == Opcode.INVOKE_DIRECT && getReference<MethodReference>()?.name == "<init>"
        }
        val self = getInstruction<FiveRegisterInstruction>(superCalledAt).registerC

        addInstruction(
            superCalledAt + 1,
            "invoke-static { v$self }, " +
                "$EXTENSION_POSITION_CLASS_DESCRIPTOR->setPlayer($EXTENSION_POSITION_INTERFACE)V",
        )
    }
}

/**
 * Says what the player is doing every time its controls are told: playing, paused,
 * ended, and whether it is waiting for the stream.
 *
 * The captions are timed against an estimate carried forward between the position
 * reports, and only the player knows whether its picture is moving in between. A video
 * that is loading says it is playing and is not; read from anywhere else, the captions
 * ran on through every wait and jumped back when the next report came.
 */
private fun followThePlayersOwnState() {
    val controlsState = ControlsStateToStringFingerprint.originalClassDef
    val videoStateType = VideoStateEnumFingerprint.originalClassDef.type
    val videoStateField = controlsState.fields.single { it.type == videoStateType }
        .let { "${controlsState.type}->${it.name}:${it.type}" }
    val waitingField = controlsState.fields.single { it.type == "Z" }
        .let { "${controlsState.type}->${it.name}:${it.type}" }

    // The one method taking that state which keeps the last one it was handed and passes
    // on only a different one: it compares the two and stores the new one in a field of
    // its own.
    Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf(controlsState.type),
        filters = listOf(
            methodCall(definingClass = controlsState.type, name = "equals"),
            fieldAccess(
                opcode = Opcode.IPUT_OBJECT,
                definingClass = "this",
                type = controlsState.type,
            ),
        ),
    ).method.addInstructions(
        0,
        """
            iget-object v0, p1, $videoStateField
            iget-boolean v1, p1, $waitingField
            invoke-static { v0, v1 }, $EXTENSION_CLASS_DESCRIPTOR->setPlayerState(Ljava/lang/Enum;Z)V
        """,
    )
}

/**
 * Hands the extension the object the app picks caption tracks with.
 *
 * The captions menu the patch draws replaces the app's own list of tracks, so turning
 * captions on there has to reach the app as well: its own captions button reads from it,
 * and the next video starts the way it was left.
 */
private fun handOverTheSubtitleTracks() {
    SubtitlesManagerFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, " +
            "$EXTENSION_MENU_CLASS_DESCRIPTOR->rememberSubtitleTracks(Ljava/lang/Object;)V",
    )
}

/**
 * Has the view YouTube draws its own captions into say so when it is made.
 *
 * Hunting for it in the view tree by the name of its class was not good enough: it is
 * built when the first caption of a video arrives rather than with the player, and a
 * search that runs before then finds nothing, while one that runs after costs a walk of
 * the whole window on every frame. Being told once is exact and free.
 */
private fun announceTheAppsOwnCaptions() {
    val constructors = mutableClassDefBy(CAPTION_VIEW_CLASS).methods.filter { it.name == "<init>" }
    check(constructors.isNotEmpty()) { "The caption view has no constructor to hook" }

    constructors.forEach { constructor ->
        val returnIndex = constructor.indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID)

        constructor.addInstruction(
            returnIndex,
            "invoke-static { p0 }, " +
                "$EXTENSION_CLASS_DESCRIPTOR->onOriginalCaptionsCreated(Landroid/view/View;)V",
        )
    }
}
