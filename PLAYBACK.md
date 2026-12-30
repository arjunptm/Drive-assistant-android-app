# Stage E1 · Playback diagnostics

Build 9 (0.23-e1a) stacks on [Preview 04](https://github.com/arjunptm/Drive-assistant-android-app/pull/8). [Central investigation #54](https://github.com/arjunptm/smart-keychain/issues/54) owns the comparison. Sustained audible playback remains unverified. No firmware changes.

## Operation

In the release app open **Menu → Playback diagnostics**. Choose a row before starting. Start recording, dismiss the dialog and leave the app in the background. The dialog shows the active mode, trace state and whether a connected watch has a ready YouTube Music session. Done closes the dialog. Neither Done nor Stop changes selection. Return to A restores direct commands immediately. The process starts in A with recording off and no saved traces. Losing the process invalidates the trial.

| Mode | Playing → pause | Paused → resume |
| --- | --- | --- |
| A · control | direct pause | direct play |
| B · first trial | direct pause | PLAY key |
| C | PAUSE key | PLAY key |
| D | PLAY_PAUSE key | PLAY_PAUSE key |

After observations, stop and export the trace using **Internal storage → Documents**. Use a unique local filename per trial. Starting another recording replaces the previous one after confirmation. Export before leaving the process. Keep traces private. A limit marker means incomplete evidence.

## Code contract

- BleManager validates the existing secure D2 command byte. MediaWatcher checks listener access, build policy and link before selecting a controller. Only the YouTube Music package qualifies. Prefer playing, then paused. Re-read state for P. A preserves the original direct toggle including its state race. N and V always mean direct next and previous.
- B–D require a stable playing or paused read at dispatch, suppress P within 500 ms of the last attempted P and check advertised actions for keys. D accepts toggle or the corresponding directional action. These checks cannot eliminate asynchronous state changes. Each key uses one controller and one down/up pair with shared uptime downTime and zero repeat. Release follows even an ambiguous down. No retries, fallback transport, global event, focus or routing changes.
- PlaybackTrial emits elapsedRealtime milliseconds, mode, event and fixed fields. RX sequence is local to recording. KEY edge 0/1 means down/up, with uptime timestamps for those events only. RETURN VOID and KEY true do not certify audible playback. Inspect SKIP, ERROR, BIND, FOUND, STATE, DESTROY and DETACH alongside RX. Anonymous ids identify session tokens within one trace. Session counts cover the filtered list and can include transitional states. A callback is observational and can arrive after replacement.
- Capture defaults off. One in-memory trace ends at Stop, 1,000 events or ten minutes (checked on access). No metadata, tokens, exception messages or cross-run identifiers. No Navigation recorder state or preference writes. Ordinary debug remains Maps-only.

## Offline verification

Use JDK 17, SDK 34 and the pinned wrapper in a clean unsigned workspace without signing properties. Run `gradlew --offline :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleRelease :app:lintVitalRelease`. Compare `:app:lintRelease` separately against build 8. Inspect both manifests and the release runtime graph. PlaybackTrialTest uses a synthetic target and injected clocks. Framework dispatch, UI, Bluetooth, locked-screen behavior and enforcement require a separately approved physical trial.
