package app.morphe.extension.youtube.bettercaptions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Which load of the caption tracks gets to say what is on screen.
 *
 * Reported from the phone: both lines right one moment, and a little later the line on
 * top back in the language that had just been replaced, with the second line gone. Two
 * loads were in flight - a language had been changed while the first was still fetching
 * - and the one that had been left behind finished last and wrote its own answer over
 * the newer one's.
 */
public class LoadRequestsTest {

    private final LoadRequests requests = new LoadRequests();

    @Test
    public void aLoadThatNothingHasReplacedIsTheNewest() {
        final long only = requests.start();

        assertTrue(requests.isNewest(only));
    }

    @Test
    public void aNewRequestRetiresTheOneBeforeIt() {
        final long first = requests.start();
        final long second = requests.start();

        assertFalse(requests.isNewest(first));
        assertTrue(requests.isNewest(second));
    }

    @Test
    public void aLoadLeftBehindCannotPutAnythingUp() {
        final long left = requests.start();
        requests.start();

        StringBuilder onScreen = new StringBuilder("nothing");
        assertFalse(requests.publish(left, () -> onScreen.replace(0, onScreen.length(), "the old languages")));
        assertEquals("nothing", onScreen.toString());
    }

    /**
     * The order the fault actually arrived in: the newer load answers first, and the one
     * left behind finishes afterwards - which is the normal way round when the language
     * that was replaced is the one YouTube has to translate.
     */
    @Test
    public void whatTheNewestLoadPutUpSurvivesAnOlderOneFinishingAfterIt() {
        final long left = requests.start();
        final long newest = requests.start();

        StringBuilder onScreen = new StringBuilder("nothing");
        assertTrue(requests.publish(newest, () -> onScreen.replace(0, onScreen.length(), "the chosen languages")));
        assertFalse(requests.publish(left, () -> onScreen.replace(0, onScreen.length(), "the old languages")));

        assertEquals("the chosen languages", onScreen.toString());
    }

    @Test
    public void theNewestLoadPutsItsOwnLinesUp() {
        final long newest = requests.start();

        StringBuilder onScreen = new StringBuilder("nothing");
        assertTrue(requests.publish(newest, () -> onScreen.replace(0, onScreen.length(), "two lines")));
        assertEquals("two lines", onScreen.toString());
    }

    @Test
    public void aWaitRunsItsCourseWhileNothingReplacesIt() throws Exception {
        final long only = requests.start();
        final long before = System.nanoTime();

        assertTrue(requests.waitWhileNewest(only, 50));
        assertTrue((System.nanoTime() - before) / 1_000_000L >= 50);
    }

    @Test
    public void aNewRequestEndsTheWaitAtOnce() throws Exception {
        final long first = requests.start();
        final Thread replacing = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ignored) {
            }
            requests.start();
        });
        replacing.start();

        final long before = System.nanoTime();
        assertFalse(requests.waitWhileNewest(first, 60_000));
        assertTrue("woken by the new request, not by the time running out",
                (System.nanoTime() - before) / 1_000_000L < 5_000);
        replacing.join();
    }
}
