package app.morphe.extension.youtube.bettercaptions.requests;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The track list of a real dubbed video, as YouTube sent it (only the signed addresses
 * replaced): an English video dubbed into twenty languages, carrying an automatic track
 * for every dub.
 */
public class CaptionTracksParseTest {

    private static JSONObject fixture(String name) throws Exception {
        try (InputStream stream = CaptionTracksParseTest.class.getClassLoader().getResourceAsStream(name)) {
            return new JSONObject(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    public void aDubbedVideoSaysWhichAudioIsTheOriginal() throws Exception {
        CaptionTracksRequest.Answer answer = TrackList.parse(fixture("dubbed_video_tracks.json"));

        assertEquals(21, answer.tracks.size());
        assertEquals("ar", answer.tracks.get(0).languageCode);
        assertEquals("en-US", answer.originalAudioLanguage);
    }

    @Test
    public void aVideoWithOneAudioTrackNamesNoOriginal() throws Exception {
        JSONObject list = new JSONObject("{\"audioTracks\":[{\"defaultCaptionTrackIndex\":0}],"
                + "\"defaultAudioTrackIndex\":0}");
        assertEquals("", TrackList.originalAudioLanguage(list));
    }
}
