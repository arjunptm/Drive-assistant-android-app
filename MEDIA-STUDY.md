# E2A · Media capabilities

[Central issue #66](https://github.com/arjunptm/smart-keychain/issues/66) follows [the stationary study](https://github.com/arjunptm/smart-keychain/pull/65). Android 0.24-mediastudy (12) is an unsigned offline candidate over [build 11](ALBUM.md). The installed pair remains signed study 11 and restored Preview 05 firmware. No permission, account action, production playback, protocol or enrollment change. Keep HID independent.

## Proposed stationary check

After separate authorization, verify the exact unsigned input, private signer, association and listener. Upgrade in place. Confirm Mode A and recording off. No watch is needed to run the phone study.

1. Start a song in YouTube Music. In Drive Assistant release choose **Menu → Media capabilities → Start study**, then **Close**. Start only this diagnostic.
2. Pause and resume in the player, change tracks within an album and once across albums. Leave a few seconds between actions.
3. Start a regular YouTube video, seek on the **phone** and change speed if offered. Pause it, then return to YouTube Music. If convenient, lock and unlock during playback. No Like, rating or account changes.
4. Reopen **Media capabilities**, tap **Stop and review**, then **Export stopped report**. Save the private text report using internal storage → Documents. A cloud or Downloads shortcut can fail or leave an empty placeholder. Verify a nonempty file. Transfer only deliberately into the ignored private workspace.
5. Note relative action order and audible results separately without identifying the content. Check Navigation and existing command behavior independently if a watch is connected.

Closing the dialog keeps a manually started session running. Stop, the 30-minute safeguard, confirmed Forget, notification listener loss or process death ends collection. No automatic restart. Bluetooth loss alone leaves phone observation running. Start again replaces the in-memory report after confirmation. Process death discards it. An explicit export remains under owner control. No upload or automatic file writes.

## Evidence matrix

| Observation | YouTube Music | YouTube |
| --- | --- | --- |
| Session metadata and playback | Existing live text and commands preserved | Diagnostic only |
| Embedded artwork | Build 11 selected and transformed all 10 observed ALBUM_ART bitmaps across 12 samples | Same extraction path, availability unknown |
| Position, duration, speed, buffering, seek advertisement | Observe in E2A | Observe independently in E2A |
| Like and Unlike | Visible notification affordance reported, command and confirmation unknown | Unknown |
| Live, ads, item stability, concurrent sessions | Needs physical evidence | Needs physical evidence |

### Selection and replacement

`MediaStudy` has its own temporary [active session listener](https://developer.android.com/reference/android/media/session/MediaSessionManager). Only exact YouTube Music and YouTube packages can register observers. The Maps listener forwards new, non-Maps posts to the armed study only. The study checks the package before examining action counts or the public media-session token. No notification contents, action labels, remote views or executable intents are collected.

Prefer one playing controller, then one buffering or connecting controller. Otherwise prefer the previous paused controller while it remains paused, then a unique paused controller. Multiple playing or multiple waiting candidates within the winning group are ambiguous. On API 33+ a known foreign [media-key target](https://developer.android.com/reference/android/media/session/MediaSessionManager#getMediaKeyEventSession()) or known target conflict suppresses selection. Missing target evidence cannot rule out unsupported ownership. Never infer a safe command target from this fallback. Neither debug sessions nor the live MediaWatcher acquire additional providers.

Identifiers stay in memory. Compare the last useful media ID, queue ID, title, artist, album, duration and optional [compat ad hint](https://developer.android.com/reference/android/support/v4/media/MediaMetadataCompat#METADATA_KEY_ADVERTISEMENT). New fields and duration corrections can refine the current item. Conflicting identifiers, ad boundaries, title changes and artist conflicts without identifiers conservatively split the item. Temporary gaps invalidate current timing and cover comparison, preserving only clues for recovery. Ownership loss resets the comparison. A stable title with no identifiers can hide a replacement. Provider corrections or out-of-order queue changes may split one item. Restart or seek alone does not change identity.

### Reading the export

Private `media-study-v1` retains the latest 1,500 event rows plus summary. Times are milliseconds relative to Start. Long traces may lose earlier context. Provider order, timing and voting evidence can be sensitive even without identifying labels. Never publish a report.

- Selection rows use local session numbers, preferred controller, system target if observable, foreign-target flag and supported phases. Session numbers expire with this run. Playback updates show sampled keyguard status, anonymous session and item, metadata revision and sequential update count. The study samples on callbacks, without polling playback. Reads may coalesce or straddle provider updates.
- Metadata field flags in order are ID, queue, title, artist, album, duration and ad key. A plus indicates availability. No titles, personal identifiers or original media IDs enter the report.
- [PlaybackState](https://developer.android.com/reference/android/media/session/PlaybackState) supplies raw position, speed, buffered position, action mask, seek support and timestamp age in the phone elapsed-realtime domain. The estimate requires finite positive duration, valid position and update time. Playing extrapolation requires finite positive speed and rejects ages above 120 seconds. Paused or buffering holds position. This exploratory threshold needs calibration. A finite window can still be live. No universal live marker was established. Neither advancement nor returned callbacks prove audibility.
- Art rows report ART, ALBUM_ART, DISPLAY_ICON and description shape/format and URI availability in order. The existing bitmap adapter samples only the first two eligible fields. Times in microseconds include bitmap access and conversion. One transform and one replaceable pending sample are allowed. Generation checks discard superseded work. A transient equality digest compares successive 512-byte outputs. Shared means equal bytes across a boundary. Correct attribution still needs verification. Late means a usable result after a gap within an inferred item. Missing samples, supersession and callback timing can conceal latency. No images, digests or URI values leave memory.
- [User rating](https://developer.android.com/reference/android/media/MediaMetadata#METADATA_KEY_USER_RATING), controller rating type, SET_RATING bit and sanitized action-name hints are independent observations. New media notices report counts, candidate token match and [semantic thumbs-up](https://developer.android.com/reference/android/app/Notification.Action#SEMANTIC_ACTION_THUMBS_UP) where available. Unknown labels remain unknown. Custom identifier suffixes can mislead. Thumbs down does not mean removing a Like. No notification action, PendingIntent, rating or seek is invoked by the diagnostic.

## E2C gate

Only advance [#45](https://github.com/arjunptm/smart-keychain/issues/45) after separate approval and evidence of current state, correct item/owner, action semantics and fresh confirmation on that same item. Reject delayed inputs on revision or owner changes. Never infer success from dispatch. Keep actions disabled when uncertain.

Propose connection-scoped owner and item generations, independent metadata, timing and artwork revisions, supported action flags and optional bounded tile. Project position to send time on the phone and rebase on receipt against firmware uptime. Reject stale revisions, suppress ambiguous data, clear obsolete fields and refresh after reconnect. Send state changes and occasional corrections, avoiding continuous ticks. No live extension in this branch.

## Verification and recovery

Use the isolated unsigned build workflow with both complete unit suites including CapabilityModelTest, assembleRelease, vital lint and a full lint comparison against the preserved build 11. Verify permissions, signer absence, manifest apart from version and input identity. Existing release lint findings belong to the previous baseline. No physical claim follows from JVM or release checks.

Retain signed 8–11 and the accepted firmware, backups and association. Do not sign or install as part of the offline assignment. If build 12 is later deployed, behavioral recovery requires a separately verified same-identity build of the prior behavior at an unused versionCode of at least 13. Avoid downgrades, data clearing or re-enrollment.
