package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * There is only ever one wake-up waiting for the captions, however many times one is
 * asked for.
 *
 * Measured before this existed: the captions posted a frame callback every time they had
 * been worked out, including when a setting changed or a line was dropped, and each of
 * those left another loop running for the life of the app - 2.7 runs a second, then 17.4
 * after five extra asks, then 35.4 after twenty more.
 */
public class RefreshScheduleTest {

    /** Frames and waits as a list of what is waiting, run by hand. */
    private static final class FakeWakeups implements RefreshSchedule.Wakeups {
        final List<Runnable> frames = new ArrayList<>();
        final List<Runnable> waits = new ArrayList<>();

        @Override
        public void onNextFrame(Runnable run) {
            frames.add(run);
        }

        @Override
        public void cancelFrame() {
            frames.clear();
        }

        @Override
        public void after(long milliseconds, Runnable run) {
            waits.add(run);
        }

        @Override
        public void cancelWait() {
            waits.clear();
        }

        void drawAFrame() {
            List<Runnable> due = new ArrayList<>(frames);
            frames.clear();
            for (Runnable run : due) run.run();
        }

        void tick() {
            List<Runnable> due = new ArrayList<>(waits);
            waits.clear();
            for (Runnable run : due) run.run();
        }
    }

    private final FakeWakeups wakeups = new FakeWakeups();
    private int runs;
    private boolean following = true;

    private final RefreshSchedule schedule = new RefreshSchedule(wakeups, () -> {
        runs++;
        // What the captions do: work, then ask to be woken again.
        scheduleNext();
    }, 1_000);

    private void scheduleNext() {
        schedule.next(following);
    }

    @Test
    public void askingManyTimesLeavesOneFrameWaiting() {
        for (int ask = 0; ask < 20; ask++) schedule.next(true);
        assertEquals(1, wakeups.frames.size());
    }

    /**
     * The fault itself: working out the captions outside the loop - a setting changed, a
     * line dropped - and asking to be woken as the loop does, while the loop already has
     * a frame waiting.
     */
    @Test
    public void runningOutsideTheLoopDoesNotStartAnotherOne() {
        schedule.next(true);

        for (int outside = 0; outside < 20; outside++) {
            runs++;
            scheduleNext();
        }

        runs = 0;
        for (int frame = 0; frame < 10; frame++) wakeups.drawAFrame();
        assertEquals("one run a frame, however many times it was asked for outside it",
                10, runs);
    }

    @Test
    public void goingOverToTheSlowTickWithdrawsTheFrame() {
        schedule.next(true);
        following = false;
        schedule.next(false);

        assertEquals(0, wakeups.frames.size());
        assertEquals(1, wakeups.waits.size());
    }

    @Test
    public void goingOverToFramesWithdrawsTheTick() {
        following = false;
        schedule.next(false);
        following = true;
        schedule.next(true);

        assertEquals(0, wakeups.waits.size());
        assertEquals(1, wakeups.frames.size());
    }

    @Test
    public void theSlowTickNeverStacksEither() {
        following = false;
        for (int ask = 0; ask < 20; ask++) schedule.next(false);
        assertEquals(1, wakeups.waits.size());

        runs = 0;
        for (int tick = 0; tick < 5; tick++) wakeups.tick();
        assertEquals(5, runs);
    }

    /**
     * A loop with nothing waiting has stopped for good, and the captions with it.
     */
    @Test
    public void somethingIsAlwaysWaitingOnceStarted() {
        schedule.next(true);
        for (int frame = 0; frame < 5; frame++) {
            wakeups.drawAFrame();
            assertTrue(schedule.somethingIsWaiting());
        }

        following = false;
        wakeups.drawAFrame();
        assertTrue(schedule.somethingIsWaiting());
        wakeups.tick();
        assertTrue(schedule.somethingIsWaiting());
    }

    @Test
    public void nothingIsWaitingBeforeTheFirstAsk() {
        assertFalse(schedule.somethingIsWaiting());
    }
}
