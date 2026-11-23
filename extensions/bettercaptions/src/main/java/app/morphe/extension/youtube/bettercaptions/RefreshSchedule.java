package app.morphe.extension.youtube.bettercaptions;

/**
 * When the captions are worked out again: on the next drawn frame while a video is
 * playing, and on a slow tick while it is not.
 *
 * There is only ever one wake-up waiting, whichever kind it is and however many times a
 * wake-up is asked for. That is the whole point of this class. The captions used to post
 * a frame callback every time they had been worked out, and they were worked out not
 * only on their own wake-ups but on every setting changed and every line dropped too -
 * so each of those left a second loop running beside the first, and a third, for the
 * life of the app. Measured on the emulator: 2.7 runs a second, then 17.4 after five
 * extra asks, then 35.4 after twenty more.
 *
 * Everything here runs on the main thread, which is the only thread any of it is ever
 * asked from; nothing is shared with another.
 */
final class RefreshSchedule {

    /**
     * The two ways of being woken, as something that can be stood in for without a
     * device.
     */
    interface Wakeups {
        /** Asks for {@code run} on the next frame drawn. */
        void onNextFrame(Runnable run);

        /** Withdraws a frame asked for with {@link #onNextFrame}, if it is still waiting. */
        void cancelFrame();

        /** Asks for {@code run} after a while. */
        void after(long milliseconds, Runnable run);

        /** Withdraws a wait asked for with {@link #after}, if it is still waiting. */
        void cancelWait();
    }

    private final Wakeups wakeups;
    private final Runnable work;
    private final long slowTickMilliseconds;

    private boolean frameWaiting;
    private boolean waitWaiting;

    /**
     * @param work What to run when woken. It is expected to say how it wants to be woken
     *             next by calling {@link #next} before it returns.
     */
    RefreshSchedule(Wakeups wakeups, Runnable work, long slowTickMilliseconds) {
        this.wakeups = wakeups;
        this.work = work;
        this.slowTickMilliseconds = slowTickMilliseconds;
    }

    /**
     * Asks to be woken next on a frame, or on the slow tick. Whatever was waiting is
     * replaced, never added to.
     */
    void next(boolean followFrames) {
        if (followFrames) {
            if (waitWaiting) {
                wakeups.cancelWait();
                waitWaiting = false;
            }
            if (frameWaiting) return;

            frameWaiting = true;
            wakeups.onNextFrame(this::wokenOnAFrame);
            return;
        }

        if (frameWaiting) {
            wakeups.cancelFrame();
            frameWaiting = false;
        }
        if (waitWaiting) wakeups.cancelWait();
        waitWaiting = true;
        wakeups.after(slowTickMilliseconds, this::wokenOnTheTick);
    }

    /**
     * @return Whether anything is waiting to wake the work, which it always should be: a
     *         loop with nothing waiting has stopped for good.
     */
    boolean somethingIsWaiting() {
        return frameWaiting || waitWaiting;
    }

    private void wokenOnAFrame() {
        frameWaiting = false;
        work.run();
    }

    private void wokenOnTheTick() {
        waitWaiting = false;
        work.run();
    }
}
