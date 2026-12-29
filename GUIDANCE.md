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

## Preview 03

Unsigned Android 0.23-preview03 (7) on top of preview 02. No changes to enrollment, notifications access, media scope, watch protocol or permissions. Separate authorization required for private signing and installation.

### Parked workflow

1. Open **⋮ → Icon discovery → Actions → Enable discovery** once. This setting survives restarts independently of the two Journey slots. The existing authorized listener must be running. No watch connection is necessary for observation. Start Maps navigation after enabling. Only new notification callbacks feed discovery.
2. Optionally start **Journey diagnostics** while parked. Existing preview 02 counters occupy their original slots. Export before clearing both to free space. Stop after the journey. All interaction must wait until parked.
3. Reopen **Icon discovery** for updated counts. Under **Actions → Review temporary** examine each uncertain candidate within two hours while the process is alive. Keep only a clean standalone symbol. Discard any label, number, badge, face, scene, route or ambiguous graphic. Switching discovery off, listener loss or Forget drops temporary candidates. Forget also disables discovery. Stored samples survive until explicit clearing.
4. Use **Inspect saved** before exporting. If sensitive content appears, clear graphics and report the format privately. **Export private ZIP** includes stored samples and both available journey summaries with transitions, even with zero icons. In Files use the internal storage root and a local folder. Only the Android external storage documents authority is accepted. A separate Downloads provider, vendor picker or cloud provider may fail or leave an empty placeholder. Keep the ZIP private, outside synced folders. Transfer it deliberately into the central ignored .local area and run tools/icon_review/review.py there as described in that tool's README.
5. Repeat exports as needed. Compare full sample IDs with previous private reports. Pending counts refer to automatically saved samples without in-app confirmation. Desktop reviews never feed back into the phone. **Clear graphics → Erase** disables collection and removes local saved and temporary samples. **Journey diagnostics → Clear → Erase** removes both stopped slots. Delete exported copies separately.

### Evidence and live behavior

NotificationReader reads ordinary and expanded fields independently. GuidanceFields.baseline probes the previous stateless parser on bounded title and ordinary text (expanded body only if ordinary is absent). It does not replay historical session ownership. GuidanceFields.post makes the single live decision, only when linked. Explicit “Continue straight on/onto” with a simple label maps to existing straight guidance. A separate unambiguous distance and “Take Exit 7 toward Example” on an already tracked ongoing navigation key can replace the old arrow with a neutral unknown frame and preserve ownership. An unrelated key, service category or differing expanded content cannot start this fallback. Explicit conflicting commands, malformed core fields and invalidations can veto live guidance. Expanded ETA alone does not override a current command.

Bare road plus distance and expanded-only commands beyond the existing fallback remain observations. Retain immediate stale clearing and the existing 15-second removal path. The foreground notification describes the Bluetooth link only. This may still leave gaps and requires field review.

Journey slots retain the original boot and two-hour expiry and up to 120 changes each, grouped separately for lifecycle, format and each image source. Each run records its first relative minute and total repeats. Older entries roll off. Read the legend in diagnostics.txt. Field classes include primary, expanded, auxiliary, API 31 picture description and up to four text lines. Only the fixed categories survive. Image events are sampled asynchronously and cannot be joined to a specific post. No sample IDs in transitions. Offline means no live evaluation. Baseline acceptance, candidate evidence, live selection, enqueue and GATT acknowledgment have separate meanings. Neither agreement nor an acknowledgment proves the watch displayed a correct instruction.

Only bounded determinate progress contributes to comparisons. Across successive matching source hashes in memory compare changes of scale, label and rounded distance to progress changes. Formatting changes, collisions and missing callbacks can affect counts. No raw hashes, units, exact distances, progress values, directions or location history in reports. SDK 34 can identify a template hint but cannot inspect typed API 36 segments.

### Collection and export contract

The exact Maps provider, ongoing navigation/service category, distance title and bounded non-status body gate sampling. One in-flight job, at most one start per 750 ms. Sample losses, process death and async preference writes make counts approximate. Standard and expanded large icons are independent. Accept directly decoded bitmaps or API 28+ bitmap Icons and size-checked PNG resources owned by Maps. Ignore unknown Icon types on older platforms. No arbitrary drawable rendering, adaptive, URI, encoded-data, remote layout inflation or view actions. Require sRGB, transparent margins, bounded complexity and 16–256 pixels per side at up to 2:1. Keep decoded ARGB at source dimensions with no styling. No assumption about System UI tint, density or original pre-notification assets.

Only a narrow upright solid arrow silhouette with single black or white ink, centered shaft and widening tip from a navigation bitmap can save automatically. This heuristic can miss valid arrows and cannot guarantee privacy. Other simple shapes including most turns, resource candidates and service posts require confirmation from the eight-entry memory queue. Complex or opaque imagery is rejected. Journey inspection alone can count eligibility without retaining images.

One private atomic record per exact decoded pixel ID. Counts cap at one million and flush every 32 encounters, on opening the summary, disabling or exporting. Full collections stop accepting new samples. Corrupt records are excluded and block additions until cleared. Archive v1 uses a sorted manifest.json with version and samples, icons/<id>.png and diagnostics.txt. Fields are id (SHA-256 of big-endian 32-bit width and height then straight RGBA, fully transparent pixels zeroed), source, kind, width, height, alpha, rendered, count and review. At most 64 samples, 128 KiB per PNG, 4 MiB total PNGs, 240 KiB report. No graphic is used to produce a maneuver or sent over BLE.

## Controlled navigation research

This extension supersedes the unsigned-only checkpoint in [Preview 03](#preview-03). Version 0.23-preview03 (7) has a separately signed personal candidate. The earlier version 7 was never installed. No installation is implied. The [central test guide](https://github.com/arjunptm/smart-keychain/tree/AI-preview03-discovery/docs/navigation-testing) contains the planned routes, privacy boundary and v2 format.

### Operation while parked

Open **Navigation tests · Start or export** on the main screen. Select **01A**, **01B** or **Custom test**, then **Start recording** before starting Maps. Check that the listener is available and the button shows recording. No need to enable Journey diagnostics or Icon discovery. Leave those independent switches off to avoid duplicate work. The listener can observe with the watch disconnected. Watch delivery still requires the existing trusted connection.

Keep a single recording through intermediate arrivals. When parked at the end press **Stop**. Select the saved session and **Export ZIP**. Use a folder in internal storage through the system picker. Cloud and separate Downloads authorities are rejected. On picker interruption, return to **Saved tests and export** and retry to a fresh file. Check the copy before explicitly deleting any saved test. Deletion does not affect exported copies.

The test records actual navigation details and associated images including labels and numbers. Treat the entire archive as private. It has no password protection. Do not upload archives or reuse raw recordings as public fixtures. An automatic image filter cannot reliably distinguish all photography. Do not start this mode for everyday navigation.

### Implementation and tests

ControlledCapture assigns event order and session-local references before dispatch to a single writer. Live navigation proceeds independently. RouteJournal appends newline-terminated JSON and saves one PNG per exact decoded digest. A process restart never resumes the test. Review interrupted sessions for gaps. The recorder has no two-hour expiry. The previous v1 storage, queue and icon eligibility rules apply only to ordinary discovery. The package query is restricted to Maps for resource lookup. No new permission was added.

RouteLanguage recognizes explicit distance-paired traffic circle and lane commands. Circle ordinals stay in the text with a generic circle symbol. A lane selection alone does not determine turn geometry. Explicit named and numbered exit forms can use neutral information on an already tracked navigation key. Bare roads, unsupported departures and competing commands still cannot supply a direction. No inferred bitmap directions or protocol changes.

Run both JVM suites and release vital lint from the established unsigned build. Include RouteTest and ControlledGraphicsTest. The central tools/controlled replay uses these compiled release classes. Synthetic replay cannot verify Android resources, actual notification contents, lifecycle or the physical display. Preserve existing enrollment and require separate deployment approval.

## Preview 04

Version 8 supersedes the live rules above. The listener reads the exact provider's current primary fields. CurrentInstruction consumes one optional anchored distance and one whole instruction, with expanded text as the existing body fallback or a conflict/status veto. Never recover a command from a bare name or an icon. A service notification also requires distance. Circle labels carry the stated ordinal or direction. A named exit, numbered exit, ramp or unsided U-turn can stand alone as current text without a directional token. Payload encoding preserves both label ends within the frame budget.

An explicit valid post can establish ownership even immediately after a clear. A status may preserve tracking while revoking the display. Invalid owned updates, cancellation and owned removal clear immediately. The historical scheduled and expired events can therefore be adjacent. A new instruction never inherits optional fields. Reconnect refreshes active notifications. Keep GuidanceFields.post and NavigationSession.posted for historical replay.

MapsArt reads only a selected ongoing navigation ProgressStyle with a recognized stop action. The white transparent 135 and 101 pixel bitmap pair must pass ArtCodec coverage and alpha overlap. No URI, resources, progress markers or geometric inference. Unrecognized layouts, colors, dimensions, invalid pairs and oversized results fall back to text and safe native tokens. These gates cannot prove future semantic consistency.

The encrypted clock exchange permits a K4 capability notification. Otherwise use existing N framing. ArtStream compares compressed bytes exactly within an eight-entry link cache. Each G update names an image independently of the revision. Only matching R feedback starts I writes, behind normal traffic. H confirms cached availability. A changed image or clear supersedes partial data. On loss of feedback the next current G can request again. A final write callback does not establish physical presentation. In an explicitly armed test only, v2 records parser, payload budget and art outcomes with local references. Preserve separate opt-in and export rules.

After separate deployment approval, while stationary and connected, stop navigation and recording, open watch Navigation and choose Navigation tests → Parked rehearsal → Start test. During 18 seconds expect a left countdown, an exit with artificial white and gray bars, the same exit without distance, a neutral U-turn and a clear. Text only means capability was absent. Stop, backgrounding, link loss or a Maps post ends rehearsal. Check actual Maps separately. No rehearsal loads an archive or creates a recording.
