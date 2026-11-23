package app.morphe.extension.youtube.bettercaptions.requests;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Cue;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Row;
import app.morphe.extension.youtube.bettercaptions.requests.TimedTextRequest.Segment;

/**
 * A whole real track, read from a test resource and built into cues through the very
 * pipeline the app uses ({@link TimedTextRequest#cuesFrom}).
 *
 * The resource holds what YouTube sent, one row per line: {@code tStartMs}, tab,
 * {@code dDurationMs}, then one field per seg written as {@code tOffsetMs|text}, with
 * line breaks and tabs inside a seg escaped. Kept in that shape rather than as the
 * original json3 because the org.json this project compiles against is Android's stub,
 * which throws on every method call in a plain JVM test.
 */
public final class TrackFixture {

    public static List<Cue> cuesOf(String resourceName) {
        return TimedTextRequest.cuesFrom(rowsOf(resourceName));
    }

    static List<Row> rowsOf(String resourceName) {
        List<Row> rows = new ArrayList<>();

        try (InputStream stream = TrackFixture.class.getClassLoader().getResourceAsStream(resourceName)) {
            if (stream == null) throw new IllegalArgumentException("no such fixture: " + resourceName);

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;

                final String[] fields = line.split("\t", -1);
                final long start = Long.parseLong(fields[0]);
                final long duration = Long.parseLong(fields[1]);

                List<Segment> pieces = new ArrayList<>(fields.length - 2);
                for (int index = 2; index < fields.length; index++) {
                    final int bar = fields[index].indexOf('|');
                    pieces.add(new Segment(unescaped(fields[index].substring(bar + 1)),
                            Long.parseLong(fields[index].substring(0, bar))));
                }
                rows.add(new Row(start, start + duration, pieces));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("could not read " + resourceName, ex);
        }

        return rows;
    }

    private static String unescaped(String written) {
        StringBuilder text = new StringBuilder(written.length());
        for (int index = 0; index < written.length(); index++) {
            final char character = written.charAt(index);
            if (character != '\\' || index + 1 >= written.length()) {
                text.append(character);
                continue;
            }
            final char escaped = written.charAt(++index);
            if (escaped == 'n') text.append('\n');
            else if (escaped == 't') text.append('\t');
            else text.append(escaped);
        }
        return text.toString();
    }

    private TrackFixture() {
    }
}
