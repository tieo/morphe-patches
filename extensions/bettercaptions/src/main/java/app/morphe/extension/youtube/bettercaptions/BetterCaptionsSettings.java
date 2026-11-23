package app.morphe.extension.youtube.bettercaptions;

import static app.morphe.extension.shared.settings.Setting.parent;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * What this patch remembers, kept to itself.
 *
 * It does not go in Morphe's own settings class the way every other patch's does: a class
 * of this patch's own is left alone by every merge of Morphe's changes, and keeps the
 * patch to its own extension.
 *
 * Settings put themselves on the list as they are made, so this class has to be loaded
 * before the settings screen is built. Touching it from
 * {@link app.morphe.extension.youtube.bettercaptions.ui.CaptionPreviewPreference}, which
 * the screen builds as it inflates, is what does that.
 */
public final class BetterCaptionsSettings {

    public static final BooleanSetting ENABLED =
            new BooleanSetting("morphe_better_captions_enabled", Boolean.TRUE);
    /**
     * Whether the captions are showing. The captions button of the player sets it, and so
     * does the row in the captions menu; it is remembered the way the app remembers its
     * own.
     */
    public static final BooleanSetting CAPTIONS_ON =
            new BooleanSetting("morphe_better_captions_on", Boolean.FALSE);
    /**
     * Whether the video's own captions, the track it is spoken in, are shown as the upper
     * line. Switched off, only the translation is shown.
     */
    public static final BooleanSetting OWN_CAPTIONS =
            new BooleanSetting("morphe_better_captions_own_captions", Boolean.TRUE);
    /**
     * The language last picked to translate into, anywhere. A spoken language nobody has
     * picked for yet is translated into it; see {@link Translations}. The key is the one
     * the second line's language used to be kept under, so what was chosen there carries
     * over.
     */
    public static final StringSetting LAST_TRANSLATION =
            new StringSetting("morphe_better_captions_language", "");
    /**
     * Which language each spoken language is always translated into, as
     * {@link Translations#encode} writes it.
     */
    public static final StringSetting TRANSLATION_RULES =
            new StringSetting("morphe_better_captions_translation_rules", "");
    /**
     * How the "Always for …" switch under the translation picker starts: on at first,
     * then however it was last left.
     */
    public static final BooleanSetting TRANSLATE_ALWAYS =
            new BooleanSetting("morphe_better_captions_translate_always", Boolean.TRUE);
    public static final IntegerSetting TEXT_SIZE =
            new IntegerSetting("morphe_better_captions_text_size", 17);
    public static final IntegerSetting SECOND_TEXT_SIZE =
            new IntegerSetting("morphe_better_captions_second_text_size", 15);
    public static final IntegerSetting COLOR =
            new IntegerSetting("morphe_better_captions_color", 0xFFFFFFFF);
    public static final IntegerSetting SECOND_COLOR =
            new IntegerSetting("morphe_better_captions_second_color", 0xFFFFE082);
    public static final IntegerSetting BACKGROUND_OPACITY =
            new IntegerSetting("morphe_better_captions_background_opacity", 75);
    public static final EnumSetting<CaptionSlot> SLOT =
            new EnumSetting<>("morphe_better_captions_slot", CaptionSlot.BOTTOM_FIRST);
    public static final EnumSetting<CaptionSlot> SECOND_SLOT =
            new EnumSetting<>("morphe_better_captions_second_slot", CaptionSlot.BOTTOM_SECOND);
    /**
     * Whether the word being spoken is picked out in the upper line. Only some tracks
     * carry the timing for it - a machine-generated one, never a written one - so this
     * does nothing on a video whose track never said which word was which.
     */
    public static final BooleanSetting HIGHLIGHT_CURRENT_WORD =
            new BooleanSetting("morphe_better_captions_highlight_current_word", Boolean.TRUE);
    /**
     * How far ahead of the position the app reports the lines are read, in milliseconds,
     * negative to hold them back.
     *
     * Zero is the track's own times against the position the app reports, which is the
     * only timing there is anything to check against. Whether the picture on screen is a
     * moment behind that position is a property of the device and of the app, not of
     * this patch, and the eye watching it is the only instrument on hand for it - so it
     * is a number to set rather than one guessed at in the code. It moves the sentence
     * and the word together: a lead on the sentence alone reads the next cue while the
     * last word of this one is still being spoken, and that word is never highlighted.
     */
    public static final IntegerSetting TIMING_OFFSET =
            new IntegerSetting("morphe_better_captions_timing_offset", 0);

    /**
     * Whether the two lines have been put back under the video once.
     *
     * While the video was made to keep clear of the captions, the second line was moved
     * to the opposite edge for the room to be used, which left the arrangement split
     * between the top and the bottom. That feature is gone, so the arrangement is put
     * back together once.
     */
    private static final BooleanSetting SLOTS_SETTLED =
            new BooleanSetting("morphe_better_captions_slots_settled", Boolean.FALSE);

    /**
     * Loads this class, and with it every setting above.
     */
    public static void load() {
        if (SLOTS_SETTLED.get()) return;

        SLOTS_SETTLED.save(Boolean.TRUE);
        if (SLOT.get().isTop() || SECOND_SLOT.get().isTop()) {
            SLOT.save(CaptionSlot.BOTTOM_FIRST);
            SECOND_SLOT.save(CaptionSlot.BOTTOM_SECOND);
        }
    }

    private BetterCaptionsSettings() {
    }
}
