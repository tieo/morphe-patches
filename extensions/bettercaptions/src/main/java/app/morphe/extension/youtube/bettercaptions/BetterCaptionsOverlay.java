package app.morphe.extension.youtube.bettercaptions;

import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.view.WindowInsets;
import android.view.DisplayCutout;
import android.os.Build;
import android.view.ViewGroup;
import android.widget.FrameLayout;


import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.bettercaptions.ui.WordSheet;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.shared.PlayerControlsVisibility;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * The caption lines drawn over the player: the language spoken, and a second language.
 *
 * Each line sits in one of four slots, two rows along the top edge and two along the
 * bottom, and stacks against its edge. Lines belong to an edge rather than to a point,
 * because an upright player and a landscape one are different shapes and a position
 * held as a fraction of one lands somewhere else in the other.
 *
 * Every frame asks the player itself where its video is (see {@link PlayerPosition}) and
 * draws the lines for that moment, so the captions stand and move exactly when the
 * picture does.
 */
@SuppressWarnings("unused")
public final class BetterCaptionsOverlay {

    /**
     * How often the lines are looked at while the picture stands still.
     *
     * While it moves they are looked at on every frame (see {@link #scheduleRefresh}).
     * Standing still, nothing in the video changes them, and this is how promptly
     * anything else does: a setting, the player leaving full screen.
     */
    private static final long SAFETY_INTERVAL_MILLISECONDS = 1000;

    private static WeakReference<FrameLayout> overlayRef = new WeakReference<>(null);
    private static WeakReference<CaptionLineView> spokenLineRef = new WeakReference<>(null);
    private static WeakReference<CaptionLineView> secondLineRef = new WeakReference<>(null);

    /**
     * Where a line is dropped to turn it off, on screen only while one is being carried.
     * What it does while it is there is its own (see {@link CaptionBin}).
     */
    @Nullable
    private static CaptionBin bin;

    /**
     * Brings the bin in, wherever the player can be seen right now.
     */
    private static void showTheBin() {
        FrameLayout overlay = overlayRef.get();
        if (bin == null || overlay == null) return;

        final int[] seen = seenPartOf(overlay);
        bin.arrive(overlay, seen[0], seen[1]);
    }

    /**
     * Turns off the line that was dropped on the bin.
     *
     * The lower line is the translation, and dropping it is the same as picking Off for
     * it in the captions menu, for this video or for its language as the "Always" switch
     * was last left. The upper line is the video's own captions: with a translation under
     * it, that one is left on its own; with nothing under it, there is nothing left to
     * show, which is captions off.
     */
    private static void turnOffTheLine(boolean upper) {
        final String videoId = VideoInformation.getVideoId();
        if (!upper) {
            final String spoken = CaptionLines.upperLanguage();
            if (!spoken.isEmpty()) {
                CaptionLines.translations.choose(videoId, spoken, Translations.OFF,
                        CaptionLines.translations.always());
            }
        } else if (BetterCaptionsSettings.OWN_CAPTIONS.get() && CaptionLines.lowerLineWanted()) {
            BetterCaptionsSettings.OWN_CAPTIONS.save(false);
        } else {
            // Through the app as well: its own captions button is what a viewer sees
            // first, and a button still lit over captions that are gone is the patch
            // saying one thing and the player another.
            toggleCaptions(false);
        }
        refreshNow();
    }

    /**
     * The views YouTube draws its own captions into, hidden while this draws the lines
     * itself and put back the moment it stops.
     *
     * There is more than one: the app makes a window per caption position the format
     * asks for, so keeping only the newest left the others on screen, which is what a
     * caption showing through the patch's own looked like.
     */
    private static final List<WeakReference<View>> originalCaptions = new ArrayList<>();

    @Nullable
    private static String lastSpokenText;
    @Nullable
    private static String lastSecondText;

    /**
     * Frames from the screen's own clock and ticks from the main thread's queue.
     */
    private static final class FramesAndTicks implements RefreshSchedule.Wakeups {
        @Nullable
        private Runnable onFrame;
        @Nullable
        private Runnable onTick;

        /** One callback for the life of the app, so withdrawing it withdraws it. */
        private final Choreographer.FrameCallback frame = frameTimeNanos -> {
            final Runnable run = onFrame;
            onFrame = null;
            if (run != null) run.run();
        };

        @Override
        public void onNextFrame(Runnable run) {
            onFrame = run;
            Choreographer.getInstance().postFrameCallback(frame);
        }

        @Override
        public void cancelFrame() {
            onFrame = null;
            Choreographer.getInstance().removeFrameCallback(frame);
        }

        @Override
        public void after(long milliseconds, Runnable run) {
            onTick = run;
            mainThread.postDelayed(run, milliseconds);
        }

        @Override
        public void cancelWait() {
            if (onTick != null) mainThread.removeCallbacks(onTick);
            onTick = null;
        }
    }

    /**
     * The one queue every wake-up goes through. Not the overlay's own: a new player
     * builds a new overlay, and a tick left waiting on the old one could never be
     * withdrawn, kept a second loop going beside the new one and held on to the old view.
     */
    private static final Handler mainThread = new Handler(Looper.getMainLooper());

    /**
     * When the captions are worked out again, with only ever one wake-up waiting - see
     * {@link RefreshSchedule} for what it cost when there could be more.
     */
    private static final RefreshSchedule schedule = new RefreshSchedule(
            new FramesAndTicks(),
            () -> {
                try {
                    refresh();
                } catch (Exception ex) {
                    Logger.printException(() -> "refresh failure", ex);
                }
            },
            SAFETY_INTERVAL_MILLISECONDS);

    /**
     * Injection point. Called with the view group covering the player.
     */
    public static void initialize(ViewGroup playerOverlays) {
        try {
            BetterCaptionsSettings.load();
            Context context = playerOverlays.getContext();

            FrameLayout overlay = new FrameLayout(context);
            overlay.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            // Nothing here takes touches; they belong to the player underneath.
            overlay.setClickable(false);
            overlay.setFocusable(false);
            // The captions sit in the room made beside the video, which is past the
            // edges of this group: it is as tall as the player was before the room was
            // made.
            overlay.setClipChildren(false);
            overlay.setClipToPadding(false);

            // Out of the way until there is something to say, so an empty line never
            // takes room from the video.
            CaptionLineView spoken = new CaptionLineView(context);
            CaptionLineView second = new CaptionLineView(context);
            spoken.setVisibility(View.GONE);
            second.setVisibility(View.GONE);
            // The line opposite says the same thing in the other language, which is what
            // tells the dictionary which sense of the word is the one being said.
            spoken.setOnWordTapped((word, position, videoMs) -> WordSheet.show(context, word,
                    position, videoMs, CaptionLines.upperLanguage(), textOf(spoken), textOf(second)));
            second.setOnWordTapped((word, position, videoMs) -> WordSheet.show(context, word,
                    position, videoMs, CaptionLines.lowerLanguage(), textOf(second), textOf(spoken)));
            // A short tap over the video still opens a word - only a held one starts a
            // drag, using the same slot math the settings preview drags with (see
            // CaptionLayout#dropped), so a line moved here shows in the same place the
            // preview would put it and vice versa.
            spoken.setDraggable(true, fractionY -> {
                CaptionLayout.dropped(true, fractionY);
                refreshNow();
            });
            spoken.setRequireLongPressToDrag(true);
            second.setDraggable(true, fractionY -> {
                CaptionLayout.dropped(false, fractionY);
                refreshNow();
            });
            second.setRequireLongPressToDrag(true);
            overlay.addView(spoken);
            overlay.addView(second);

            // Somewhere to drop a line that is not wanted, which only exists while a
            // line is being carried: an always-present bin over the video would be one
            // more thing in the way of watching it.
            bin = new CaptionBin(context);
            overlay.addView(bin.view());

            CaptionLineView.DragWatcher watcher = new CaptionLineView.DragWatcher() {
                @Override
                public void carrying(CaptionLineView line, boolean carrying) {
                    if (carrying) showTheBin();
                    else if (bin != null) bin.leave();
                }

                @Override
                public void moved(CaptionLineView line, int screenX, int screenY) {
                    if (bin != null) bin.setReady(bin.holds(screenX, screenY), true);
                }

                @Override
                public boolean dropped(CaptionLineView line, int screenX, int screenY) {
                    if (bin == null) return false;

                    final boolean overTheBin = bin.holds(screenX, screenY);
                    if (overTheBin) {
                        bin.swallow();
                        turnOffTheLine(line == spokenLineRef.get());
                    } else {
                        bin.leave();
                    }
                    return overTheBin;
                }
            };
            spoken.setDragWatcher(watcher);
            second.setDragWatcher(watcher);

            playerOverlays.addView(overlay);

            overlayRef = new WeakReference<>(overlay);
            spokenLineRef = new WeakReference<>(spoken);
            secondLineRef = new WeakReference<>(second);

            // Positions are settled between layout and drawing, so a frame is never
            // painted with a line still in the place it held before its text changed.
            // Only while this overlay is on screen, and only for as long as it is the
            // overlay in use: the player can be handed over again in the same window.
            PreDrawWhileAttached.run(overlay, () -> {
                if (overlayRef.get() != overlay) return;
                try {
                    CaptionLineView first = spokenLineRef.get();
                    CaptionLineView other = secondLineRef.get();
                    if (first != null && other != null) {
                        keepOnTop(overlay);
                        matchParentSize(overlay);
                        positionLines(overlay, first, other);
                        // Every frame, not on the tick: the app puts its own captions
                        // back whenever a new sentence arrives, and a tick later is a
                        // frame of them on screen.
                        keepOriginalCaptionsAway(overlay);
                        AccessibleCaption.mirror(overlay, first, other);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not position the caption lines", ex);
                }
            });

            scheduleRefresh();

            Logger.printDebug(() -> "Captions overlay attached to "
                    + playerOverlays.getClass().getSimpleName());
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * Keeps the lines above whatever the app adds to the player after them.
     *
     * Checked on each frame rather than by listening for children being added: a group
     * has room for only one such listener, and setting one here replaced whatever the
     * app had put there for itself.
     */
    private static void keepOnTop(FrameLayout overlay) {
        Object parent = overlay.getParent();
        if (!(parent instanceof ViewGroup)) return;

        ViewGroup group = (ViewGroup) parent;
        final int count = group.getChildCount();
        if (count > 0 && group.getChildAt(count - 1) != overlay) overlay.bringToFront();
    }

    /**
     * Forces the overlay to the size its own parent actually has right now.
     *
     * The overlay is added {@code MATCH_PARENT} into a wrapper the app itself resizes
     * for fullscreen ({@code StubWrapperLayout}, part of the app's own player chrome,
     * not this patch's). Measured live on device: every ancestor from that wrapper up
     * to the window correctly reports the real, current, full-screen size, but the
     * overlay itself — added once, when the player was still small — stays at the size
     * it had then, since nothing about the wrapper's own resize asks a `MATCH_PARENT`
     * child to measure again. A caption positioned against that stale size lands where
     * the small player used to be, nowhere near the foot of the real picture.
     *
     * Measuring and laying the overlay out here, by hand, catches that on the very next
     * frame regardless of why the app's own layout pass left it behind: a plain check
     * that costs nothing once the sizes already agree, corrected only when they do not.
     */
    private static void matchParentSize(FrameLayout overlay) {
        Object parent = overlay.getParent();
        if (!(parent instanceof View)) return;
        View parentView = (View) parent;

        final int width = parentView.getWidth();
        final int height = parentView.getHeight();
        if (width <= 0 || height <= 0) return;
        if (overlay.getWidth() == width && overlay.getHeight() == height) return;

        overlay.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        overlay.layout(0, 0, width, height);
    }

    /**
     * Injection point. Called as YouTube builds the view it draws its own captions into,
     * which is when the first caption of a video arrives rather than when the player is
     * built.
     */
    public static void onOriginalCaptionsCreated(View captionView) {
        try {
            for (Iterator<WeakReference<View>> known = originalCaptions.iterator(); known.hasNext(); ) {
                View view = known.next().get();
                if (view == null) known.remove();
                else if (view == captionView) return;
            }
            originalCaptions.add(new WeakReference<>(captionView));
        } catch (Exception ex) {
            Logger.printException(() -> "onOriginalCaptionsCreated failure", ex);
        }
    }

    /**
     * Injection point. Called on the main thread every time the player hands its controls
     * a new state, from the first frame of a video loading to its end.
     *
     * @param videoState What the video is doing, as the player's own enum: new, playing,
     *                   paused, ended or failed.
     * @param waiting    Whether it is waiting for the stream, which a video that is loading
     *                   or has run out of what it downloaded does while saying "playing".
     */
    public static void setPlayerState(@Nullable Enum<?> videoState, boolean waiting) {
        try {
            final Boolean wasMoving = PlayerState.moving();
            PlayerState.set(videoState == null ? null : videoState.name(), waiting);
            final Boolean moving = PlayerState.moving();
            if (PlayerState.stopped()) Playback.onStopped();

            // Redrawn straight away rather than on the next tick: a picture that started
            // has frames to follow, and one that stopped has none left to wake the lines.
            if (moving != null && !moving.equals(wasMoving)) refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerState failure", ex);
        }
    }

    /**
     * Injection point. Called when the app turns the captions of the video on or off,
     * which the patch follows: the captions button of the player is how anyone turns
     * captions on, and the lines drawn here are captions.
     */
    public static void onCaptionsEnabled(boolean enabled) {
        try {
            final String videoId = VideoInformation.getVideoId();
            final boolean appHadThemOn = appSaidOn && videoId.equals(appSaidFor);
            appSaidOn = enabled;
            appSaidFor = videoId;

            // Every video starts with the app's own captions off and says so, several
            // times over its first seconds, which is not the viewer turning anything off.
            // Measured on an English track: "off" came at 3.4s and three times at 5.8s,
            // after this patch's own track had loaded. Only the app's captions going from
            // on to off is someone turning them off.
            if (!enabled && !appHadThemOn) {
                Logger.printDebug(() -> "Ignoring the app saying again that its captions are off");
                return;
            }

            setCaptionsOn(enabled);
        } catch (Exception ex) {
            Logger.printException(() -> "onCaptionsEnabled failure", ex);
        }
    }

    /**
     * What the app last said about its own captions, and for which video: on and off is
     * only told apart from off said once more by what came before it.
     */
    private static boolean appSaidOn;
    private static String appSaidFor = "";

    /**
     * Whether the captions are showing. Remembered rather than followed, because the
     * lines are drawn by the patch and the app is never asked to draw any: asking it
     * would put its own captions on screen underneath these.
     */
    public static void setCaptionsOn(boolean enabled) {
        if (areCaptionsOn() == enabled) return;

        BetterCaptionsSettings.CAPTIONS_ON.save(enabled);
        Logger.printDebug(() -> "Captions " + (enabled ? "on" : "off"));
        refreshNow();
    }

    /**
     * Turns the captions on or off, here and in the app.
     *
     * The app is told as well so that its own captions button shows the same answer and
     * the next video starts the same way; what it draws is hidden while this patch is on,
     * so only these lines are ever on screen.
     */
    public static void toggleCaptions(boolean enabled) {
        setCaptionsOn(enabled);
        if (enabled) BetterCaptionsMenu.chooseTheShownTrack();
        else BetterCaptionsMenu.chooseTrack(0);
    }

    /**
     * Tells the app that this video is showing captions, so that its captions button
     * agrees with what is on screen. What the app then draws is hidden.
     */
    public static void tellTheAppCaptionsAreOn() {
        Utils.runOnMainThreadNowOrLater(BetterCaptionsMenu::chooseTheShownTrack);
    }

    public static boolean areCaptionsOn() {
        return BetterCaptionsSettings.CAPTIONS_ON.get();
    }



    public static void refreshNow() {
        Utils.runOnMainThreadNowOrLater(BetterCaptionsOverlay::refresh);
    }

    /**
     * @return The time in the video the captions are read at, in milliseconds: where the
     *         player is, moved by the chosen offset. -1 while there is no player to ask.
     *
     *         Every line and every marked word is read at this one time, so the chosen
     *         offset (see {@link CaptionTiming}) shifts all of them together. Shifting
     *         one lookup and not the other is what once dropped a sentence's last word.
     */
    public static long getCaptionTime() {
        // Main thread only: the player answers nothing else.
        final long position = PlayerPosition.positionMs();
        if (position < 0) return -1;

        return CaptionTiming.shifted(position, BetterCaptionsSettings.TIMING_OFFSET.get(),
                VideoInformation.getVideoLength());
    }

    /**
     * How many times the lines have been drawn again since the app started.
     *
     * Kept for the tests that hold what is on screen against what the track says: a word
     * never marked on a device that drew nothing while it was being said says nothing
     * about the lookups, and telling the two apart needs to know the drawing happened.
     */
    static volatile long refreshes;

    /**
     * The caption time the lines were last drawn at, for the tests, which read it from a
     * thread of their own that the player would refuse to answer.
     */
    static volatile long drawnAt = -1;

    private static void refresh() {
        refreshes++;
        try {
            FrameLayout overlay = overlayRef.get();
            CaptionLineView spoken = spokenLineRef.get();
            CaptionLineView second = secondLineRef.get();
            // Inside the try, so that the finally below still asks for the next wake-up:
            // returning before it stopped the loop for good, and the captions with it,
            // until a new player happened to start another.
            if (overlay == null || spoken == null || second == null) return;

            // Before anything this tick can return early over: a hold on the player's
            // buttons outlives whatever put it there if only a drawn frame can end it,
            // and a stopped picture draws none.
            buttonHold.update();

            final boolean active = BetterCaptionsSettings.ENABLED.get()
                    && areCaptionsOn()
                    && PlayerType.getCurrent().isMaximizedOrFullscreen()
                    && PlayerPosition.positionMs() >= 0
                    // A finished video is not paused on its last frame - it hands the
                    // picture to the end screen, "more videos" and all. Nothing said
                    // that time is still being said now, so the line frozen on it has
                    // nothing left to sit over.
                    && !PlayerState.ended();

            if (!active) {
                overlay.setVisibility(View.GONE);
                // The same rule the drawn frames follow, not one of its own: while the
                // patch is on the app's captions are never on screen, whether or not
                // these lines are. Showing them here while every frame hid them again
                // flipped them between the two on every tick.
                keepOriginalCaptionsAway(overlay);
                return;
            }


            overlay.setVisibility(View.VISIBLE);

            final String videoId = VideoInformation.getVideoId();
            if (!videoId.isEmpty()) CaptionLines.ensureLoaded(videoId);

            // One time for the sentence and for the word inside it. The two used to be
            // read at times a quarter of a second apart, so that a sentence went up
            // slightly before it was spoken; a sentence whose last word began inside
            // that quarter second was then replaced while that word was still being
            // said, and the word lookup, held to the sentence now on screen, had
            // nothing to mark in it. Measured on a real track, "fresh" at 26320ms was
            // left 30ms of its own 280ms - a flash too short to see, and on the device
            // not drawn at all.
            final long now = getCaptionTime();
            drawnAt = now;
            // Both lines and the marked word from one read of the track, so a track
            // arriving in the middle of this cannot leave them from two arrangements.
            final CaptionLines.At shown = CaptionLines.at(now);
            final String spokenText = shown.upper;
            final String secondText = shown.lower;

            reportChanges(now, spokenText, secondText);

            show(spoken, spokenText,
                    BetterCaptionsSettings.TEXT_SIZE.get(),
                    BetterCaptionsSettings.COLOR.get());
            show(second, secondText,
                    BetterCaptionsSettings.SECOND_TEXT_SIZE.get(),
                    BetterCaptionsSettings.SECOND_COLOR.get());
            highlightCurrentWord(spoken, spokenText, shown.word);
        } finally {
            scheduleRefresh();
        }
    }

    /**
     * Asks to be run again: on the next drawn frame while a video is playing, and on a
     * slow tick while it is not.
     *
     * The captions used to be woken exactly when the next word or sentence was due,
     * worked out in advance and posted as a delayed message. A delayed message is only
     * ever promised not to arrive early: on a busy main thread - decoding, laying out,
     * collecting - it arrives late, and a word whose whole turn has passed by then is
     * never drawn at all. Measured on a recording from the phone: the same line played
     * twice missed different words each time, and the mark sat on one word for 0.73s
     * before jumping over the next one entirely.
     *
     * A frame is the only moment a change can be seen, and frames come every 8-16ms,
     * which is shorter than any word. Nothing is predicted any more: each frame asks
     * what should be on screen now, and almost every frame finds it is already there -
     * the lines are only touched when their text actually changes, and the mark only
     * when it moves to another word.
     *
     * While nothing is playing there are no frames worth following, so the slow tick
     * takes over: that is what notices the video starting again, or a setting changing,
     * or the player leaving full screen.
     */
    private static void scheduleRefresh() {
        // Followed frame by frame while the player says its picture moves; the slow tick
        // covers the rest, and the player saying it moves again wakes the lines at once.
        schedule.next(BetterCaptionsSettings.ENABLED.get() && areCaptionsOn()
                && Boolean.TRUE.equals(PlayerState.moving()));
    }

    private static void show(CaptionLineView line, @Nullable String text,
                             int textSizeSp, int textColor) {
        if (text == null) {
            line.setVisibility(View.GONE);
            return;
        }

        line.setVisibility(View.VISIBLE);
        line.applyStyle(textSizeSp, textColor, BetterCaptionsSettings.BACKGROUND_OPACITY.get());
        if (!text.contentEquals(line.getText())) {
            line.setText(text);
            // A word highlighted on the sentence just replaced would otherwise survive
            // onto this new one at whatever character offset it happened to be at.
            line.forgetHighlight();
        }
    }

    /**
     * Picks out the word being said right now in the spoken line, for a track that says
     * which word that is. Left alone entirely for the second line: a translation's words
     * fall in a different order than the spoken track's own timing describes, so nothing
     * about when the spoken word changes says anything true about the translation.
     *
     * @param range Where the word being said sits in {@code spokenText}, found in the
     *              very arrangement that line came from.
     */
    private static void highlightCurrentWord(CaptionLineView spoken, @Nullable String spokenText,
                                              @Nullable int[] range) {
        if (!BetterCaptionsSettings.HIGHLIGHT_CURRENT_WORD.get() || spokenText == null) {
            spoken.setHighlight(-1, -1);
            return;
        }

        // Nothing to move to is not the same as nothing to show: an automatic track
        // leaves gaps between its cues, and a sentence can be up with no word of its own
        // due yet. Clearing the mark there blinks it off and straight back on - measured
        // on the device at 66ms and 166ms across one sentence boundary. What is already
        // marked stays until there is another word to mark, and a new sentence arrives
        // with nothing marked, since show() forgets the highlight whenever the line
        // changes.
        if (range != null) spoken.setHighlight(range[0], range[1]);
    }

    /**
     * Both lines come from one block, so a pass reporting only one of them changing is
     * a fault worth seeing.
     */
    private static void reportChanges(long at, @Nullable String spokenText,
                                      @Nullable String secondText) {
        final boolean spokenChanged = !Objects.equals(spokenText, lastSpokenText);
        final boolean secondChanged = !Objects.equals(secondText, lastSecondText);
        lastSpokenText = spokenText;
        lastSecondText = secondText;

        if (spokenChanged || secondChanged) {
            Logger.printDebug(() -> "lines at " + at
                    + ": [" + spokenText + "] [" + secondText + "]");
        }
    }

    /**
     * @return The part of the overlay the window actually shows, in the overlay's own
     *         coordinates: {@code {head, foot}}.
     */
    private static int[] seenPartOf(FrameLayout overlay) {
        try {
            Rect seen = new Rect();
            if (!overlay.getGlobalVisibleRect(seen)) return new int[]{0, overlay.getHeight()};

            int[] onScreen = new int[2];
            overlay.getLocationOnScreen(onScreen);
            return new int[]{Math.max(0, seen.top - onScreen[1]),
                    Math.min(overlay.getHeight(), seen.bottom - onScreen[1])};
        } catch (Exception ex) {
            return new int[]{0, overlay.getHeight()};
        }
    }

    /**
     * How far a caption sits from the edge of the picture when it sits beside it.
     */
    private static final int BESIDE_THE_PICTURE_GAP_DIP = 6;

    /**
     * @return Where the video itself is drawn inside the overlay, or null when that
     *         cannot be told. The player fills its whole group; the picture inside it is
     *         only as big as the video's own shape allows, and turned upright on a phone
     *         that leaves a band of black above and below it that belongs to nothing.
     */
    @Nullable
    private static Rect pictureIn(FrameLayout overlay) {
        View picture = theSurface(overlay);
        if (picture == null) return null;

        int[] pictureAt = new int[2];
        int[] overlayAt = new int[2];
        picture.getLocationOnScreen(pictureAt);
        overlay.getLocationOnScreen(overlayAt);

        final int top = pictureAt[1] - overlayAt[1];
        return new Rect(pictureAt[0] - overlayAt[0], top,
                pictureAt[0] - overlayAt[0] + picture.getWidth(), top + picture.getHeight());
    }

    /**
     * The surface the video was last found drawn on.
     *
     * Found once and kept for as long as it is still the one in use, rather than looked
     * for again on every frame: the search walks the whole window, which measured 313
     * views and about a millisecond a walk on the emulator, and it ran twice a frame -
     * a sizeable share of every frame spent finding a view that practically never
     * changes.
     */
    private static WeakReference<View> surfaceRef = new WeakReference<>(null);

    @Nullable
    private static View theSurface(FrameLayout overlay) {
        View kept = surfaceRef.get();
        if (stillTheSurface(kept, overlay)) return kept;

        View found = surfaceIn(overlay.getRootView(), 0);
        surfaceRef = new WeakReference<>(found);
        return stillTheSurface(found, overlay) ? found : null;
    }

    /**
     * @return Whether a surface found earlier is still one the video is drawn on in this
     *         window: attached to it, on screen and with a size. A player that goes
     *         fullscreen or rebuilds itself takes its surface with it, and a surface that
     *         is gone is no edge to set a caption against.
     */
    private static boolean stillTheSurface(@Nullable View surface, FrameLayout overlay) {
        return surface != null
                && surface.isAttachedToWindow()
                && surface.getRootView() == overlay.getRootView()
                && surface.getVisibility() == View.VISIBLE
                && surface.getWidth() > 0 && surface.getHeight() > 0;
    }

    /**
     * @return Whether a caption of this height fits in the band beside the picture,
     *         clear of what the screen keeps for itself. Where it does not - a picture
     *         filling its player, which is what a wide video does on a wide screen -
     *         the caption goes back over the picture.
     */
    private static boolean roomBeside(Rect picture, FrameLayout overlay, int height,
                                      int gap, int[] keptClear, boolean top) {
        return top
                ? picture.top - gap - height >= keptClear[0]
                : picture.bottom + gap + height <= overlay.getHeight() - keptClear[1];
    }

    /**
     * @return The view the video is drawn on: the biggest surface in the window, which
     *         is the app's own rather than anything this patch made.
     *
     *         Searched from the window's own root, and deeply. The surface is nowhere
     *         near the overlay in the tree - measured at sixteen groups down from the
     *         root, while the overlay is its own branch - so a search that starts beside
     *         the overlay and gives up after a few levels finds nothing at all, and the
     *         captions fall back to the foot of the screen as though the video had no
     *         edge to sit against.
     */
    @Nullable
    private static View surfaceIn(View view, int depth) {
        if (depth > 24 || view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof android.view.SurfaceView || view instanceof android.view.TextureView) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            View biggest = null;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = surfaceIn(group.getChildAt(index), depth + 1);
                if (found == null) continue;
                if (biggest == null
                        || found.getWidth() * found.getHeight()
                        > biggest.getWidth() * biggest.getHeight()) {
                    biggest = found;
                }
            }
            return biggest;
        }
        return null;
    }

    /**
     * @return How much of the overlay, at its head and at its foot, is behind the
     *         camera or whatever else the screen keeps for itself, in the overlay's own
     *         coordinates: {@code {head, foot}}.
     *
     *         Turned sideways, a phone's camera sits in the side of a full screen
     *         picture rather than above it, and a line laid against that edge is behind
     *         it. The window says where those parts are in its own coordinates, so where
     *         the overlay sits inside the window has to come off before the answer means
     *         anything here.
     */
    private static int[] keptClearOfTheCutout(FrameLayout overlay) {
        final int[] none = {0, 0};
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return none;
            WindowInsets insets = overlay.getRootWindowInsets();
            if (insets == null) return none;
            DisplayCutout cutout = insets.getDisplayCutout();
            if (cutout == null) return none;

            int[] onScreen = new int[2];
            overlay.getLocationOnScreen(onScreen);
            final int overlayTop = onScreen[1];
            final int overlayBottom = overlayTop + overlay.getHeight();

            int[] rootOnScreen = new int[2];
            overlay.getRootView().getLocationOnScreen(rootOnScreen);
            final int windowTop = rootOnScreen[1];
            final int windowBottom = windowTop + overlay.getRootView().getHeight();

            final int head = Math.max(0, (windowTop + cutout.getSafeInsetTop()) - overlayTop);
            final int foot = Math.max(0, overlayBottom - (windowBottom - cutout.getSafeInsetBottom()));
            return new int[]{head, foot};
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read what the screen keeps: " + ex);
            return none;
        }
    }

    /**
     * Keeps the player's own buttons off the screen while a word is read: pausing the
     * video for a word is what brings them up, and the word was tapped on a picture that
     * had none.
     */
    private static final ButtonHold buttonHold =
            new ButtonHold(new ThePlayersButtons(), new WhatIsAroundTheHold());

    /**
     * The player's own button group, which it fades by working a group above this one -
     * so an alpha set here is one only this code can undo. Measured on the device, a
     * group handed back faded out stayed invisible through four taps that should each
     * have brought it up.
     */
    private static final class ThePlayersButtons implements ButtonHold.Buttons {
        @Override
        public boolean takeOffScreen() {
            View controls = theControls();
            if (controls == null) return false;
            // The player fades its buttons in with an animation of its own, which would
            // put back whatever is set here, so the animation goes first.
            if (controls.getVisibility() != View.VISIBLE && controls.getAlpha() == 0f) return true;

            controls.animate().cancel();
            controls.setAlpha(0f);
            controls.setVisibility(View.INVISIBLE);
            return true;
        }

        @Override
        public void putBack(boolean thePlayerHidThem) {
            View controls = theControls();
            if (controls == null) return;

            // Solid, which is the only alpha the player works from: handed back faded,
            // every later fade of the group is a fade of something nobody can see, and
            // no tap brings anything up again. Off the screen when the player has put
            // its buttons away meanwhile, which is how it leaves a group it hid itself
            // (measured: alpha 1, not visible); on screen otherwise, since then it is
            // still counting them as up and hides them on its own timer.
            controls.setAlpha(1f);
            controls.setVisibility(thePlayerHidThem ? View.INVISIBLE : View.VISIBLE);
        }

        @Nullable
        private static View theControls() {
            FrameLayout overlay = overlayRef.get();
            return overlay == null ? null : CaptionLayout.controls(overlay);
        }
    }

    private static final class WhatIsAroundTheHold implements ButtonHold.Surroundings {
        @Override
        public boolean aWordIsOnScreen() {
            return WordSheet.isOnScreen();
        }

        @Nullable
        @Override
        public Boolean thePlayerSaysItsButtonsAreHidden() {
            try {
                final PlayerControlsVisibility said = PlayerControlsVisibility.getCurrent();
                if (said == null) return null;
                switch (said) {
                    case PLAYER_CONTROLS_VISIBILITY_HIDDEN:
                        return true;
                    case PLAYER_CONTROLS_VISIBILITY_SHOWN:
                    case PLAYER_CONTROLS_VISIBILITY_WILL_SHOW:
                    case PLAYER_CONTROLS_VISIBILITY_WILL_HIDE:
                        return false;
                    default:
                        return null;
                }
            } catch (Throwable ex) {
                // A build of Morphe's own extension without the visibility hook.
                return null;
            }
        }

        @Override
        public boolean thePictureIsMovingAgain() {
            return Boolean.TRUE.equals(PlayerState.moving());
        }

        @Override
        public long elapsedRealtime() {
            return SystemClock.elapsedRealtime();
        }
    }

    /**
     * Injection point, by way of the word sheet: a word has been opened over a picture
     * that was playing.
     */
    public static void keepTheButtonsAway(boolean away) {
        Logger.printDebug(() -> "Holding the player's buttons off the screen: " + away);
        if (away) {
            buttonHold.aWordIsBeingRead();
        } else {
            buttonHold.letGo();
        }
    }

    /**
     * The word is closed and the video is running again.
     */
    public static void letGoOncePlaying() {
        buttonHold.theWordIsClosed();
    }

    /**
     * Puts the player's buttons back the moment a word closes on a picture that is
     * staying paused, where nothing else will.
     *
     * When the word closes into the video playing again instead, this is skipped on
     * purpose: forcing the buttons up right here shows them for a beat before the
     * player's own pause-to-play transition would have hidden them anyway, which is a
     * flash the tap that closed the word never asked for.
     */
    public static void showTheButtonsNow() {
        buttonHold.letGo();
    }

    @Nullable
    private static String textOf(CaptionLineView line) {
        final CharSequence text = line.getText();
        return text == null || text.length() == 0 ? null : text.toString();
    }

    /**
     * Puts each line in the room kept for it.
     *
     * Lines stack against their edge, so one never floats in the middle because the row
     * beside it is empty, and two sharing an edge sit one above the other rather than
     * over each other.
     */
    private static void positionLines(FrameLayout overlay,
                                      CaptionLineView spoken, CaptionLineView second) {
        // Before anything else, and before any way out of this method: buttons taken off
        // the screen here are only ever given back here, so a frame that leaves early
        // while they are held is a frame the player cannot show its own buttons in.
        if (buttonHold.holdingThemOff()
                && (overlay.getVisibility() != View.VISIBLE || !settled(overlay))) {
            Logger.printDebug(() -> "Letting the player's buttons go: the captions are"
                    + " no longer being drawn, so nothing here is holding them");
            buttonHold.letGo();
        }

        if (overlay.getVisibility() != View.VISIBLE) return;
        if (!settled(overlay)) {
            // Nothing is drawn until the player has the size it is going to keep: placed
            // against a box that is still growing, a line at the foot lands at the head
            // and walks down the picture as the box grows under it.
            if (overlay.getAlpha() != 0f) overlay.setAlpha(0f);
            solidity = 0f;
            return;
        }

        // While the player's buttons are on screen the captions fade out of the way, so
        // that the buttons under them can be read and pressed. Whether the video is
        // paused makes no difference: it is the buttons that are in the way.
        buttonHold.update();
        fadeBehindTheButtons(overlay);

        final int margin = Dim.dp(CaptionLayout.EDGE_MARGIN_DIP);
        final int[] keptClear = keptClearOfTheCutout(overlay);
        // Once a frame, not once an edge: both edges are placed against the same picture.
        final Rect picture = pictureIn(overlay);
        final int[] seen = seenPartOf(overlay);
        for (boolean top : new boolean[]{true, false}) {
            CaptionLineView[] rows = rowsOn(top, spoken, second);
            if (rows == null) continue;

            final int height = stack(rows);

            // Against the picture itself where there is room beside it, so a line reads
            // as a caption under or over the video rather than as something written
            // across it. One place, always: the captions fade out while the player's
            // buttons are on screen rather than stepping aside for them, so nothing has
            // to move.
            final int gap = Dim.dp(BESIDE_THE_PICTURE_GAP_DIP);
            int stackTop;
            if (picture != null && roomBeside(picture, overlay, height, gap, keptClear, top)) {
                stackTop = top ? picture.top - gap - height : picture.bottom + gap;
            } else {
                stackTop = top
                        ? keptClear[0] + margin
                        : overlay.getHeight() - keptClear[1] - bottomMargin() - height;
            }

            // Held inside what can actually be seen, which is not the same as the
            // overlay: the overlay keeps the size the player had before the room beside
            // the video was made, so it can reach past the foot of the window, and a
            // line placed against its edge is then off the screen entirely - nothing to
            // read and nothing to take hold of.
            final int highest = Math.max(seen[0], keptClear[0]) + margin;
            final int lowest = Math.min(seen[1], overlay.getHeight() - keptClear[1])
                    - margin - height;
            stackTop = Math.max(highest, Math.min(stackTop, Math.max(highest, lowest)));
            place(overlay, rows, stackTop);
        }
    }

    /**
     * @return How far above the foot of the player the lines at the bottom edge end.
     *
     *         The player that is not fullscreen takes a drag along its foot as a seek even
     *         while its buttons are hidden, and a line over that strip takes the touch
     *         instead: the drag does nothing and a tap opens a word. Measured on the
     *         emulator, a drag still seeks 48px (18.3dp) above the foot and no longer at
     *         51px (19.4dp). The fullscreen player has no such strip while its buttons
     *         are hidden, and its lines keep the ordinary margin.
     */
    private static int bottomMargin() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED
                ? Dim.dp(CLEAR_OF_THE_SEEK_STRIP_DIP)
                : Dim.dp(CaptionLayout.EDGE_MARGIN_DIP);
    }

    private static final int CLEAR_OF_THE_SEEK_STRIP_DIP = 20;

    /**
     * The height the player had when it was last measured, and for how many passes it has
     * kept it.
     */
    private static int measuredHeight = -1;
    private static int passesAtThatHeight;

    /**
     * How many passes a size has to last before it is taken for the size the player is
     * keeping. The player grows into place over a few frames when a video opens and when
     * it goes fullscreen.
     */
    private static final int PASSES_TO_SETTLE = 3;

    /**
     * @return Whether the player has a size and has held it long enough to place a line
     *         against.
     */
    private static boolean settled(FrameLayout overlay) {
        final int height = overlay.getHeight();
        if (height <= 0 || overlay.getWidth() <= 0) {
            measuredHeight = -1;
            passesAtThatHeight = 0;
            return false;
        }

        if (height != measuredHeight) {
            measuredHeight = height;
            passesAtThatHeight = 0;
            return false;
        }
        return ++passesAtThatHeight >= PASSES_TO_SETTLE;
    }

    /**
     * @return Whether the player's own buttons are on the screen, which the captions get
     *         out of the way of.
     *
     *         The player's own word on its buttons, unless a word being read holds them
     *         off the screen while the player still believes they are up. Only where the
     *         player says nothing - a build of Morphe's extension without the hook - is
     *         the play button itself looked at.
     */
    private static boolean theButtonsAreOnScreen(FrameLayout overlay) {
        if (buttonHold.holdingThemOff()) return false;
        try {
            final PlayerControlsVisibility said = PlayerControlsVisibility.getCurrent();
            if (said != null) {
                switch (said) {
                    case PLAYER_CONTROLS_VISIBILITY_SHOWN:
                    case PLAYER_CONTROLS_VISIBILITY_WILL_SHOW:
                        return true;
                    case PLAYER_CONTROLS_VISIBILITY_HIDDEN:
                    case PLAYER_CONTROLS_VISIBILITY_WILL_HIDE:
                        return false;
                    default:
                        break;
                }
            }
        } catch (Throwable ex) {
            // A build of Morphe's own extension without the visibility hook.
        }
        return CaptionLayout.controlsShowing(overlay);
    }

    /**
     * How solid the captions are drawn at this moment.
     */
    private static float solidity = 1f;
    private static long solidityAt;

    /**
     * How quickly the captions fade, as the time it takes to cover all but a third of
     * the way. Measured in time rather than in frames: a fifth of the way per frame is
     * quick at sixty frames a second, and on a device drawing five it took longer than
     * the player keeps its buttons up, so the captions never got out of their way.
     */
    private static final float FADE_TIME_CONSTANT_MILLISECONDS = 75f;

    private static void fadeBehindTheButtons(FrameLayout overlay) {
        final float wanted = theButtonsAreOnScreen(overlay) ? 0f : 1f;

        final long now = SystemClock.uptimeMillis();
        // A gap longer than a slow frame is the captions not being drawn at all, not
        // time spent fading: counted whole, they would come back solid at once.
        final long elapsed = solidityAt == 0 ? 16 : Math.min(100, Math.max(0, now - solidityAt));
        solidityAt = now;
        solidity += (wanted - solidity)
                * (1f - (float) Math.exp(-elapsed / FADE_TIME_CONSTANT_MILLISECONDS));
        if (Math.abs(wanted - solidity) < 0.01f) {
            solidity = wanted;
        } else {
            overlay.postInvalidateOnAnimation();
        }
        if (overlay.getAlpha() != solidity) overlay.setAlpha(solidity);
    }

    /**
     * The lines belonging to one edge, nearest the edge first, or null when that edge
     * holds none.
     */
    @Nullable
    private static CaptionLineView[] rowsOn(boolean top,
                                            CaptionLineView spoken, CaptionLineView second) {
        CaptionSlot spokenSlot = BetterCaptionsSettings.SLOT.get();
        CaptionSlot secondSlot = CaptionLayout.secondSlot(spokenSlot);

        CaptionLineView firstRow = null;
        CaptionLineView secondRow = null;

        if (spokenSlot.isTop() == top) {
            if (spokenSlot.isFirstRow()) firstRow = spoken;
            else secondRow = spoken;
        }
        // A video that is not translated never shows a second line, so it keeps no room.
        if (secondSlot.isTop() == top && CaptionLines.lowerLineWanted()) {
            if (secondSlot.isFirstRow()) firstRow = second;
            else secondRow = second;
        }

        if (firstRow == null && secondRow == null) return null;
        return new CaptionLineView[]{firstRow, secondRow};
    }

    private static int stack(CaptionLineView[] rows) {
        final boolean firstShown = showing(rows[0]);
        final boolean secondShown = showing(rows[1]);
        final int firstHeight = firstShown ? slotHeight(rows[0]) : 0;
        final int secondHeight = secondShown ? slotHeight(rows[1]) : 0;
        final int gap = firstShown && secondShown ? Dim.dp(CaptionLayout.LINE_GAP_DIP) : 0;
        return firstHeight + gap + secondHeight;
    }

    /**
     * @return Whether a row actually has something drawn in it right now. A row with no
     *         current cue is set {@link View#GONE} rather than removed, and a GONE view
     *         keeps whatever height it last measured at — nothing here re-measures it —
     *         so counting it by non-nullness alone reserves room for a line that draws
     *         nothing, and the line that does draw sits away from its edge as if sharing
     *         the edge with a caption that only used to be there.
     */
    private static boolean showing(@Nullable CaptionLineView row) {
        return row != null && row.getVisibility() == View.VISIBLE;
    }

    /**
     * @return The room one line takes, which is the room its words take.
     *
     * A line used to keep two lines of room whatever it said, so that the video, which
     * was made smaller for the captions, did not change size as a caption wrapped.
     * Nothing is made smaller for them any more, so a caption of one line sits where one
     * line sits: keeping two moved every caption half a line further up the picture, and
     * two of them a whole line, which is a lot of picture on a phone.
     */
    private static int slotHeight(CaptionLineView line) {
        return line.getHeight();
    }

    /**
     * Centres each line in the room kept for it, so one line of text sits where the
     * middle of two would be rather than against the top of the space.
     */
    private static void place(FrameLayout overlay, CaptionLineView[] rows, int stackTop) {
        // Counted the way stack() counts them: a hidden first row keeps the height it last
        // had, and making room for it would push the second row past the room stack() kept.
        final boolean firstShown = showing(rows[0]);
        final int firstHeight = firstShown ? slotHeight(rows[0]) : 0;
        final int gap = firstShown && showing(rows[1]) ? Dim.dp(CaptionLayout.LINE_GAP_DIP) : 0;

        if (rows[0] != null) centreIn(overlay, rows[0], stackTop, firstHeight);
        if (rows[1] != null) {
            centreIn(overlay, rows[1], stackTop + firstHeight + gap, slotHeight(rows[1]));
        }
        keepTheSystemOffTheLines(overlay);
    }

    /**
     * Asks the system not to read a touch that starts on a caption as one of its own
     * gestures.
     *
     * A line runs nearly the whole width of a full screen picture, so its ends lie in
     * the strips down either side that a phone steering by gestures keeps for going
     * back. A press that starts there never reaches the app at all, which is a drag that
     * does nothing on a real phone while working on a device steering by buttons - and
     * the wider the picture, the more of the line is in them.
     */
    /** What the system was last asked to leave alone. */
    private static List<Rect> excludedFromGestures = new ArrayList<>();

    private static void keepTheSystemOffTheLines(FrameLayout overlay) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;

            List<Rect> mine = new ArrayList<>(2);
            for (CaptionLineView line : new CaptionLineView[]{spokenLineRef.get(), secondLineRef.get()}) {
                if (line == null || line.getVisibility() != View.VISIBLE) continue;
                final int top = Math.round(line.getY());
                mine.add(new Rect(Math.round(line.getX()), top,
                        Math.round(line.getX()) + line.getWidth(), top + line.getHeight()));
            }
            // Only when it changes: the rects are sent to the window manager each time
            // they are set, and this runs on every frame.
            if (!mine.equals(excludedFromGestures)) {
                excludedFromGestures = mine;
                overlay.setSystemGestureExclusionRects(mine);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not ask the system to leave the lines alone: " + ex);
        }
    }

    private static void centreIn(FrameLayout overlay, CaptionLineView line,
                                 int slotTop, int slotHeight) {
        // This runs every frame, but a finger moving the line is the one thing deciding
        // where it sits right now - snapping it back to its old slot on the very next
        // frame would fight the drag rather than let it happen.
        if (line.isBeingDragged()) return;

        centre(overlay, line);
        line.setY(slotTop + (slotHeight - line.getHeight()) / 2f);
    }

    private static void centre(FrameLayout overlay, CaptionLineView line) {
        // A caption never runs to the edges of the picture: it is set in from them the
        // way the app sets its own, and wraps within what is left.
        final int room = overlay.getWidth() - 2 * Dim.dp(SIDE_MARGIN_DIP);
        if (room > 0 && line.getMaxWidth() != room) line.setMaxWidth(room);

        line.setX(Math.max(0, (overlay.getWidth() - line.getWidth()) / 2f));
    }

    /**
     * How far a caption stays from the sides of the picture.
     */
    private static final int SIDE_MARGIN_DIP = 24;

    /**
     * While the patch is on, the app's own captions are never on screen: these lines are
     * the captions, and turning them off means none rather than the app's back again in
     * their place.
     */
    private static void keepOriginalCaptionsAway(FrameLayout overlay) {
        setOriginalCaptionsVisible(!BetterCaptionsSettings.ENABLED.get());
    }

    private static void setOriginalCaptionsVisible(boolean visible) {
        // Out of sight rather than out of the layout: the app moves its caption window
        // for its own buttons, and that is where these lines belong too, on any screen.
        final int wanted = visible ? View.VISIBLE : View.INVISIBLE;

        for (Iterator<WeakReference<View>> known = originalCaptions.iterator(); known.hasNext(); ) {
            View view = known.next().get();
            if (view == null) {
                known.remove();
            } else if (view.getVisibility() != wanted) {
                view.setVisibility(wanted);
            }
        }
    }

    private BetterCaptionsOverlay() {
    }
}
