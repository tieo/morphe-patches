package app.morphe.extension.youtube.bettercaptions;

/**
 * Which request for caption tracks is the one being waited for.
 *
 * A load answers over seconds, and goes on asking for a translation YouTube refuses for
 * as long as two hours, all of it on a background thread while the video plays and the
 * languages can be changed under it. Several loads are therefore in flight at once, and
 * only the newest of them has anything to say about what should be on screen: the others
 * were asked for languages nobody wants any more, and one finishing late used to write
 * its own answer over the newer one's.
 *
 * Every load takes a number here when it starts and hands that number back whenever it
 * wants to put something up. Checking and writing happen under the same lock, so a load
 * that was still the newest a moment ago cannot land after the one that replaced it.
 */
final class LoadRequests {

    private final Object lock = new Object();

    private long newest;

    /**
     * @return The number of a new request, which retires every request before it.
     */
    long start() {
        synchronized (lock) {
            ++newest;
            // Every wait on an older request ends now rather than when it would have.
            lock.notifyAll();
            return newest;
        }
    }

    /**
     * @return Whether this request is still the one being waited for, which is worth
     *         asking before any step that takes a while.
     */
    boolean isNewest(long request) {
        synchronized (lock) {
            return request == newest;
        }
    }

    /**
     * Waits for as long as given, or until a newer request replaces this one, whichever
     * comes first.
     *
     * A load waiting between goes at a refused translation used to hold its thread
     * asleep for as long as five minutes after the viewer had gone on to another video.
     *
     * @return Whether the wait ran its course with this request still the newest.
     */
    boolean waitWhileNewest(long request, long milliseconds) throws InterruptedException {
        final long until = System.nanoTime() + milliseconds * 1_000_000L;
        synchronized (lock) {
            while (request == newest) {
                final long left = until - System.nanoTime();
                if (left <= 0) return true;
                lock.wait(left / 1_000_000L, (int) (left % 1_000_000L));
            }
            return false;
        }
    }

    /**
     * Does the work, unless a newer request has already replaced this one.
     *
     * @return Whether it was done, which is also whether there is any point carrying on.
     */
    boolean publish(long request, Runnable write) {
        synchronized (lock) {
            if (request != newest) return false;
            write.run();
            return true;
        }
    }
}
