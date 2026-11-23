package app.morphe.extension.youtube.bettercaptions.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * A video's caption tracks, read out of YouTube's answer to a player request.
 *
 * Apart from the request itself so it can be read in a test from an answer YouTube really
 * sent, without the app around it.
 */
final class TrackList {

    private TrackList() {
    }

    static CaptionTracksRequest.Answer parse(JSONObject response) {
        List<CaptionTracksRequest.Track> tracks = new ArrayList<>();
        int sourceTrackIndex = -1;
        String originalAudioLanguage = "";
        try {
            JSONObject captions = response.optJSONObject("captions");
            if (captions == null) return new CaptionTracksRequest.Answer(tracks, -1, "", false);
            JSONObject list = captions.optJSONObject("playerCaptionsTracklistRenderer");
            if (list == null) return new CaptionTracksRequest.Answer(tracks, -1, "", false);

            // Which track the video is actually spoken in. YouTube names it as the one
            // it offers translations of, which beats guessing from the order.
            JSONArray sourceIndices = list.optJSONArray("defaultTranslationSourceTrackIndices");
            sourceTrackIndex = (sourceIndices != null && sourceIndices.length() > 0)
                    ? sourceIndices.optInt(0, -1)
                    : -1;

            originalAudioLanguage = originalAudioLanguage(list);

            JSONArray captionTracks = list.optJSONArray("captionTracks");
            if (captionTracks != null) {
                for (int i = 0; i < captionTracks.length(); i++) {
                    // One entry that is not what it should be costs that entry, not the
                    // whole list.
                    JSONObject track = captionTracks.optJSONObject(i);
                    if (track == null) continue;
                    tracks.add(new CaptionTracksRequest.Track(
                            track.optString("languageCode"),
                            name(track.optJSONObject("name")),
                            track.optString("baseUrl"),
                            false,
                            "asr".equals(track.optString("kind"))));
                }
            }

            JSONArray translations = list.optJSONArray("translationLanguages");
            if (translations != null) {
                for (int i = 0; i < translations.length(); i++) {
                    JSONObject language = translations.optJSONObject(i);
                    if (language == null) continue;
                    tracks.add(new CaptionTracksRequest.Track(
                            language.optString("languageCode"),
                            name(language.optJSONObject("languageName")),
                            "",
                            true,
                            false));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not parse caption tracks", ex);
        }
        return new CaptionTracksRequest.Answer(tracks, sourceTrackIndex, originalAudioLanguage, false);
    }

    /**
     * @return The language of the audio track YouTube plays by default, from its id
     *         ("en-US.4"), or empty where the video has no audio tracks named that way.
     *         The default one is the original; the dubs are the others.
     */
    static String originalAudioLanguage(JSONObject list) {
        JSONArray audioTracks = list.optJSONArray("audioTracks");
        if (audioTracks == null || audioTracks.length() < 2) return "";
        JSONObject original = audioTracks.optJSONObject(
                Math.max(0, list.optInt("defaultAudioTrackIndex", 0)));
        if (original == null) return "";
        final String id = original.optString("audioTrackId", "");
        final int dot = id.indexOf('.');
        return dot > 0 ? id.substring(0, dot) : id;
    }

    /**
     * Names arrive either as a plain string or split into runs.
     */
    private static String name(@Nullable JSONObject name) {
        if (name == null) return "";
        String simple = name.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;

        JSONArray runs = name.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            // A run that is not an object said nothing, and throwing over it lost every
            // track the video has.
            JSONObject run = runs.optJSONObject(i);
            if (run != null) text.append(run.optString("text", ""));
        }
        return text.toString();
    }
}
