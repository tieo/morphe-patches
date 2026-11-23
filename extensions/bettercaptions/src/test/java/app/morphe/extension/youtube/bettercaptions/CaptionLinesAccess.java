package app.morphe.extension.youtube.bettercaptions;

import java.util.List;

import app.morphe.extension.youtube.bettercaptions.requests.CaptionTracksRequest;

/**
 * The track choices of {@link CaptionLines}, for tests in other packages.
 */
public final class CaptionLinesAccess {

    private CaptionLinesAccess() {
    }

    public static CaptionTracksRequest.Track sourceTrack(List<CaptionTracksRequest.Track> tracks,
                                                         int sourceTrackIndex, String originalAudio) {
        return CaptionLines.sourceTrack(tracks, sourceTrackIndex, originalAudio);
    }

    public static CaptionTracksRequest.Track trackOfLanguage(List<CaptionTracksRequest.Track> tracks,
                                                             String language) {
        return CaptionLines.trackOfLanguage(tracks, language);
    }
}
