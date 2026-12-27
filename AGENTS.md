# Smart Keychain fork

Keep upstream README, license, notices and build instructions intact. This fork sits beside smart-keychain. Read ../smart-keychain/AGENTS.md and ../smart-keychain/HANDOFF.md first. Use ../smart-keychain/docs/knowledge/INDEX.md for relevant source revisions, build guidance and decisions. If the central checkout is unavailable, report that before repeating research.

Keep personal setup, paths, machine details, accessory identities, raw logs and private test results exclusively in the central ignored ../smart-keychain/.local/ directory. Keep credentials and signing keys in secret storage. Treat tracked files, issues, PRs, commits, fixtures, captures and CI output as public. Use synthetic test data. Inspect staged content before commit and publication. Never force-add private files. Report any exposure with affected commits and seek approval before history repair.

Use a focused branch and PR. Keep source changes independent across firmware projects. Preserve existing user changes. Merge only with explicit approval.

On the audit branch, verify the Gradle 8.7 wrapper JAR against its published checksum and use the pinned distribution checksum. With JDK 17 and Android SDK 34, run the wrapper tasks :app:testDebugUnitTest, :app:assembleDebug and :app:assembleRelease. Inspect both merged manifests and the releaseRuntimeClasspath graph. Use synthetic parser examples. Keep notification, media and peer identifiers out of diagnostics. The central Android audit tracks BLE trust and installation approval.

Follow the current central transport decision and the matching standalone watch contract. Continue exercising the conservative notification classifier with synthetic fixtures.

Keep navigation-only debug trials isolated from media session enumeration and playback commands, including on listener refresh and BLE reconnect. Review both call sites when changing this boundary. Stopping the metadata probe does not revoke Android notification access. Use -PmusicTrial=true only for a separately approved debug music trial. Filter controllers by package before reading playback or metadata. Default debug builds remain Maps-only.

Follow the central native-first decisions and controlled M5 acceptance. The debuggable APK has an explicitly armed, bounded Maps metadata inspection in the main menu. Use it only while stationary after separate authorization for actual notification access. It returns aggregate field/type, classifier, icon and lifecycle counts in memory; keep it out of ordinary release UI and never record raw notification content. Preserve the secure transport and classifier until inspected evidence justifies a reviewed change.

For failed synthetic enrollment, the separate pairing-stage diagnostic branch emits fixed debug-only chooser, GATT and secure-channel states under `KeychainPairing`. Use targeted app-process logs, never device identifiers, personal payloads, numeric comparison digits or exception messages. Association selection remains separate from authenticated ownership; trace outcomes without weakening the trust checks.

Normalize validated colon-separated peer addresses to uppercase at the Android BluetoothAdapter API boundary. Companion Device Manager's MacAddress string may use lowercase and previously triggered an invalid-argument exception before GATT began. Preserve exact identity comparisons (case-insensitive), authenticated ownership gates and the debug-only trace; validate the correction on the controlled hardware session.

Personal preview release uses ordinary release with MUSIC_TRIAL false and YouTube Music filtering in every variant. Build unsigned offline without keystore.properties and sign privately outside Gradle. Preserve the signing certificate across upgrades.

For [guidance review](GUIDANCE.md) use synthetic fields only. MapsNotificationListenerService filters the exact package before reading extras. NavigationSession.posted decides send, immediate clear or ignore. Only removal schedules the 15-second check. Keep this privacy policy and the current 193-byte frame limit. Exercise the real parser, decision and frame encoder with both :app:testReleaseUnitTest and :app:testDebugUnitTest. Verify unsigned :app:assembleRelease and vital lint. Debug APK assembly uses signing, so omit it for unsigned-only work. No version bump or release authorization is implied by a review build.

Field preview 02 has a separate release-safe Journey diagnostics summary. See GUIDANCE.md and FieldDiagnostics.kt. Keep it off by default, explicitly started while parked, two slots of two hours with fixed aggregate counters only. Do not expose the debug metadata probe or personal content. Test JourneyTest and the existing navigation suites in both variants. Keep signing outside Gradle and worker inputs.

Preview 03 extends those slots with bounded categorical transitions. Read [the discovery rules](GUIDANCE.md#preview-03) before modifying the listener, worker, release UI or export. Keep the independent persistent discovery switch off by default. Never apply RemoteViews or load notification URIs. Preserve the closed report vocabulary and v1 desktop contract. Test Preview03Test and IconPolicyTest alongside both existing suites. Real packages and derivatives stay private under the central ignored area.
