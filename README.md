# Arena Overlay (Android)

Floating overlay for Hearthstone Arena drafts.

- Reads the three offered cards from the screen (screen capture + on-device text recognition).
- Shows each card's HearthArena tier-list value; the best one is green.
- Tap the value of the card you pick and it is added to the deck counter (x/30, average value,
  full list with copies per card).

## Build

Needs Android Studio (or JDK 17 + Android SDK 34) and an internet connection for the first build.

    ./gradlew assembleDebug
    adb install app/build/outputs/apk/debug/app-debug.apk

Or open the folder in Android Studio and press Run.

## Use

1. Open Arena Overlay, choose the class you are drafting. The tier list downloads by itself
   (button to refresh it; it is cached for a day).
2. Start overlay -> allow "Display over other apps" -> when Android asks what to share,
   choose **Entire screen**.
3. Open Hearthstone and start the draft. Drag the panel by "::  Arena" so it does not cover
   the card names.
4. Tap the chip of the card you pick, then pick it in the game.

Panel buttons: `Deck n/30` opens the list (- / + per card, hold the red line to clear),
`+` adds a card by name, `||` pauses scanning (use it outside the draft), `x` stops.

## Things to tune (OverlayService.kt / CardMatcher.kt)

- `DRAFT_AREA` (0.72): share of the screen width that is searched for card names. The right
  part is skipped because the in-game deck list there also shows card names.
- `SCAN_MS` (1000): time between scans.
- Match tolerance: `max / 5` in `CardMatcher.match` (20% of characters may differ).

## Known limits

- The app cannot see which card you tap in the game, so the pick is recorded by tapping the chip.
- Game language must be English (tier list names are English).
- HearthArena has no data feed; `TierList.parse` reads their web page. If they change the page
  the update will report "Only N cards found" and `parse` needs adjusting.
