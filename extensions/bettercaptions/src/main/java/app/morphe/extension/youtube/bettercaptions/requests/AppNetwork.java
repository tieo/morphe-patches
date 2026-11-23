package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import org.chromium.net.CronetEngine;
import org.chromium.net.CronetException;
import org.chromium.net.UrlRequest;
import org.chromium.net.UrlResponseInfo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Requests sent the way the app sends its own: through the app's Cronet engine.
 *
 * YouTube serves a translated caption track to the app's own network stack and refuses
 * the same request from anywhere else on the device. Measured on the emulator, signed
 * in, with one signed track URL out of the app's own player response: through the app's
 * Cronet it answered 200 twice; through a plain HttpURLConnection, the same URL with the
 * app's Authorization and visitor id answered 429, in both formats, again and again.
 */
public final class AppNetwork {

    /** What came back: the status and, for a 200, the body. */
    public static final class Response {
        public final int code;
        public final byte[] body;

        Response(int code, byte[] body) {
            this.code = code;
            this.body = body;
        }
    }

    private static final int READ_BUFFER_BYTES = 32 * 1024;

    private static volatile WeakReference<CronetEngine> engineRef = new WeakReference<>(null);

    /** One thread for every callback: the work in each is copying a buffer. */
    private static final ExecutorService callbacks = Executors.newSingleThreadExecutor();

    /**
     * Injection point. Called as the app makes its Cronet engine, which it does at start,
     * long before any video is open.
     */
    public static void setEngine(CronetEngine engine) {
        engineRef = new WeakReference<>(engine);
    }

    /**
     * @return Whether the app's engine is there to send through.
     */
    public static boolean ready() {
        return engineRef.get() != null;
    }

    /**
     * Sends a GET and waits for the whole answer.
     *
     * @throws IOException When there is no engine yet, the connection fails, or the
     *                     answer takes longer than the time given.
     */
    public static Response get(String url, Map<String, String> headers, long timeoutMilliseconds)
            throws IOException {
        @Nullable final CronetEngine engine = engineRef.get();
        if (engine == null) throw new IOException("The app's network stack is not up yet");

        final Collector collector = new Collector();
        UrlRequest.Builder builder = engine.newUrlRequestBuilder(url, collector, callbacks);
        for (Map.Entry<String, String> header : headers.entrySet()) {
            builder.addHeader(header.getKey(), header.getValue());
        }
        // A caption track is fetched once and kept on disk by this patch; an answer the
        // engine cached would hide a refusal that has since lifted, or the reverse.
        builder.disableCache();
        UrlRequest request = builder.build();
        request.start();

        try {
            if (!collector.done.await(timeoutMilliseconds, TimeUnit.MILLISECONDS)) {
                request.cancel();
                throw new IOException("No answer after " + timeoutMilliseconds + " ms");
            }
        } catch (InterruptedException ex) {
            request.cancel();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for the answer", ex);
        }

        if (collector.failure != null) throw collector.failure;
        return new Response(collector.code, collector.body.toByteArray());
    }

    /** Gathers one answer. Its fields are written on the callback thread and read after the latch. */
    private static final class Collector extends UrlRequest.Callback {
        final CountDownLatch done = new CountDownLatch(1);
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        volatile int code;
        @Nullable
        volatile IOException failure;

        @Override
        public void onRedirectReceived(UrlRequest request, UrlResponseInfo info, String newLocationUrl) {
            request.followRedirect();
        }

        @Override
        public void onResponseStarted(UrlRequest request, UrlResponseInfo info) {
            code = info.getHttpStatusCode();
            if (code != 200) {
                // A refusal's body is Google's "Sorry" page, which says nothing the
                // status does not.
                request.cancel();
                return;
            }
            request.read(ByteBuffer.allocateDirect(READ_BUFFER_BYTES));
        }

        @Override
        public void onReadCompleted(UrlRequest request, UrlResponseInfo info, ByteBuffer buffer) {
            buffer.flip();
            byte[] chunk = new byte[buffer.remaining()];
            buffer.get(chunk);
            body.write(chunk, 0, chunk.length);
            buffer.clear();
            request.read(buffer);
        }

        @Override
        public void onSucceeded(UrlRequest request, UrlResponseInfo info) {
            done.countDown();
        }

        @Override
        public void onFailed(UrlRequest request, UrlResponseInfo info, CronetException error) {
            failure = error;
            done.countDown();
        }

        @Override
        public void onCanceled(UrlRequest request, UrlResponseInfo info) {
            done.countDown();
        }
    }

    private AppNetwork() {
    }
}
