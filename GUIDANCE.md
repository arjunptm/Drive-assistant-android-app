# Maps guidance review

This candidate addresses [Smart Keychain #44](https://github.com/arjunptm/smart-keychain/issues/44) on top of [preview #4](https://github.com/arjunptm/Drive-assistant-android-app/pull/4) at `5368f32`. Verification uses fictional inputs. The preview's missing directions remain unexplained.

## What the fixtures reproduce

| Input or sequence | Preview behavior | Candidate |
| --- | --- | --- |
| `Rechts halten Richtung A2` or `Keep right to take Exit 42B toward … / I-98 West` | Classifier rejects the command before the parser. A tracked update can therefore clear the watch. | Accept explicit keep forms and preserve the exit and highway ending. Recognize `Merge onto` with the existing merge token. |
| Two competing commands where one is a keep instruction | Only the other command matched the old filter. | Require a single recognized instruction. |
| `800` separated from `ft` by a narrow nonbreaking space | Distance disappears despite a recognized turn. | Normalize spacing before classification and parsing. |
| `Turn left onto Emergency Lane` | The road contains “merge” and changes the maneuver. | Detect from the recognized command prefix alone. |
| Long fictional parkway name ending in `Extension SW` | Street cut at 60 characters inside NavParser. | Apply the frame budget after display conversion. |

## Notification to display

The listener filters the exact Maps package before extracting title and text. Expanded text is the fallback only when text is absent. Subtext and icons do not supply directions. NavigationSession requires an ongoing navigation or service notification, a recognized command and a distance or displayable street. A service needs distance. A bare street, `Toward Example Street` and `Take exit 42B` without a supported maneuver remain unsupported. No direction is inferred from a street, icon or exit number.

NavParser selects the first applicable street marker in reading order. NavData converts to display ASCII and escapes vertical bars in the street. Unsupported characters can still disappear. A street that exceeds the remaining 192-byte payload budget gets a middle ellipsis. BleManager uses `navigationFrame` to prepend `N` and queues one pending frame per type. The [preview watch parser](https://github.com/arjunptm/Drive-assistant-device-firmware/blob/48249f819bce3e221bd67454b5051f1ca8a82b30/keychain_os/frame.h) accepts up to 193 bytes including type, printable ASCII with two separators. The preview display independently shortened fields over 31 characters. Updating either component alone leaves the other component's limit in place.

## Clearing and unknowns

- Recognized guidance replaces ownership and cancels pending removal. Tracked ETA summaries, recalculation and GPS status clear the turn immediately with `end||` while retaining only notification identity. An unclassified tracked update or loss of ongoing status clears and resets ownership. A later recognized post can recover. A clear cannot prove arrival.
- Only tracked removal schedules the 15-second check. Repost or replacement can cancel it. Unrelated keys cannot clear the current turn. This policy is unchanged. Review any proposal to delay invalidation separately because a stale maneuver can mislead.
- Disconnect discards pending writes and last-sent state. Listener loss disconnects the link. Refresh starts with empty ownership and reprocesses currently active Maps notifications in post-time order. A snapshot can contain only unsupported content or no active guidance. A newer pending navigation or clear can supersede an unsent frame.
- The tests exercise session decisions, reset and repost, provider checks, ASCII formatting and frame size. Android callback timing, actual notification formats, listener availability, active-list results, write acknowledgments and on-watch display require separate evidence. YouTube playback has no established causal role. Media eligibility and connection policy are unchanged.

## Recheck

With JDK 17, SDK 34, the pinned offline Gradle cache and no signing properties, run the wrapper with `--offline :app:testReleaseUnitTest :app:testDebugUnitTest :app:assembleRelease`. Check test XML, release vital lint, packaged permissions and unsigned output. Review `GuidanceTest` and `NavigationPostTest` alongside the existing suites. Preserve the previous signed preview and version code for this review. A future deployment needs a new version code, signer continuity and separate authorization.

For a separately authorized stationary investigation, compare aggregate counts of supported posts, status clears, unclassified clears, removal expiry, refresh and link loss. The existing debug metadata probe counts only some of these events. Do not log notification text, route data or identifiers.

## Personal field preview 02

Version 0.23-preview02 (6) adds an optional **Journey diagnostics** menu item in the main activity. It is independent of the debug metadata probe. Start only while parked. Choose **Start 1**, then close the dialog. After arrival reopen the menu and choose **Stop**. Read the first summary there. **Start 2** keeps the first and starts a second session. Both remain available after stopping until **Clear** and **Erase**. Reopen the dialog to refresh its snapshot. No attention or interaction is required on the road.

Each slot accepts counts for up to two hours of elapsed time including sleep, ending earlier on Stop or phone reboot. The existing app components update a dedicated private preference file. It holds a slot number, boot counter and elapsed start for expiry and two sets of fixed integer counters capped at 99,999. No route timeline, notification keys, text, actual numbers from exits, identifiers, artwork, music data or new permissions. No service, network export or release debugging access. Background callbacks and asynchronous preference writes are best effort.

- MapsPost counts new Maps callbacks including updates. Refresh can also replay active posts. OfflineSkip means processing stopped before reading guidance. Ignored includes unrelated or unsupported Maps updates. Accepted counts decisions, including repeats. WithDistance measures a non-empty parser distance, before firmware validation.
- ExitInSource and OrdinalInSource indicate simple numbered exit or roundabout ordinal patterns in existing title and text fields. Their InPayload counterparts indicate a corresponding pattern survived in the formatted guidance payload. These tests do not establish number equality, geometry or actual display. Coverage is language dependent.
- StatusClear and OtherClear distinguish immediate invalidations. RemovalScheduled, RemovalCancelled and RemovalExpired describe the separate delayed path. LinkReady and LinkClosed count transitions during the session. ReplacedPending counts unsent navigation replacements. GuidanceAck and ClearAck count successful navigation characteristic callbacks, including any test packets. NavWriteError covers nonzero navigation write callbacks only. No counter proves watch presentation or explains a gap by itself.
