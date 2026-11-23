# Better captions — draft, wording to be written by tieo

This is the material for the public README, not the README itself: the facts,
the screenshots and the claims that hold up, for you to write in your own voice
before anything goes out under the project's name.

## What the patch does

* Shows a second language under YouTube's captions, for language learning.
* The second language is chosen from YouTube's own captions menu, which gains one
  row at the bottom. Choosing "Off" there turns the second line off again.
* Everything about how captions look and where they sit is a setting: text size
  per line, background opacity, and the position of each line, dragged rather
  than typed.
* The two lines are placed separately, so the spoken language can sit at the top
  of the frame and the translation at the bottom, or anywhere else.
* Either YouTube draws the spoken language and this patch styles it, or the patch
  draws both lines itself. The first is in perfect step with the video; the second
  gives complete control.

## Screenshots

| | |
| --- | --- |
| ![Two languages over the video](player.png) | ![The row in YouTube's captions menu](menu.png) |
| Both lines over the video | The second subtitle row, in YouTube's own captions sheet |
| ![Choosing the second language](chooser.png) | ![Position and style](settings.png) |
| Choosing the language | Placing and styling the lines |

## Where the text comes from

* One request to YouTube's own player endpoint per video returns the caption
  track list and the languages YouTube will translate into.
* A track is fetched as `json3`, which carries a start time, a duration and
  per-word timings for every line.
* If the chosen language exists as its own track it is used directly. Otherwise
  the spoken track is fetched again with a target language and YouTube translates
  it. Those translations are made on demand: the first requests are refused with
  429 until one is ready, so they are retried in the background while the first
  line is already on screen.
* The track the video is spoken in is the one YouTube itself offers translations
  of, which it names in the track list. Taking the first entry instead gives
  Arabic on an English video.

## What holds it together

* The player reports its position once a second, which is far too coarse for
  subtitles, so the position in between is estimated from the elapsed wall clock
  and the playback speed and corrected on every report. Measured against the
  player: 2x advances at 2.0x, 0.25x at 0.24x, pausing freezes it, seeking
  resyncs it.
* Positions are fractions of the player rather than pixels, so they survive
  rotation, fullscreen and resizing, and the settings preview and the player
  agree on a position without knowing each other's size.
* YouTube's captions menu is built from components the server sends, so it is
  recognised by what it renders: the rows are compared against the caption tracks
  of the video playing, which needs no knowledge of the app's language.
* The setters that style YouTube's own captions have single letter names that
  change between releases, so the patch reads them out of the method that applies
  a caption style rather than writing today's letters down.

## Caveats worth stating publicly

* Built against YouTube 20.40.45, the newest version ReVanced supports.
* Translated tracks are YouTube's own machine translation, with its quality.
* A video with no captions at all has nothing to show.
