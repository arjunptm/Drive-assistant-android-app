# Smart Keychain fork

Keep upstream README, license, notices and build instructions intact. This fork sits beside smart-keychain. Read ../smart-keychain/AGENTS.md and ../smart-keychain/HANDOFF.md first. Use ../smart-keychain/docs/knowledge/INDEX.md for relevant source revisions, build guidance and decisions. If the central checkout is unavailable, report that before repeating research.

Keep personal setup, paths, machine details, accessory identities, raw logs and private test results exclusively in the central ignored ../smart-keychain/.local/ directory. Keep credentials and signing keys in secret storage. Treat tracked files, issues, PRs, commits, fixtures, captures and CI output as public. Use synthetic test data. Inspect staged content before commit and publication. Never force-add private files. Report any exposure with affected commits and seek approval before history repair.

Use a focused branch and PR. Keep source changes independent across firmware projects. Preserve existing user changes. Merge only with explicit approval.

On the audit branch, verify the Gradle 8.7 wrapper JAR against its published checksum and use the pinned distribution checksum. With JDK 17 and Android SDK 34, run the wrapper tasks :app:testDebugUnitTest, :app:assembleDebug and :app:assembleRelease. Inspect both merged manifests and the releaseRuntimeClasspath graph. Use synthetic parser examples. Keep notification, media and peer identifiers out of diagnostics. The central Android audit tracks BLE trust and installation approval.

The secure companion candidate uses the Android platform's secure LE L2CAP socket and Android 10+ for enrollment. Match it with the Keychain OS target. The central audit documents acceptance before install or notification access. Continue exercising the conservative notification classifier with synthetic fixtures.

Follow the central native-first decisions and controlled M5 acceptance. The debuggable APK has an explicitly armed, bounded Maps metadata inspection in the main menu. Use it only while stationary after separate authorization for actual notification access. It returns aggregate field/type, classifier, icon and lifecycle counts in memory; keep it out of ordinary release UI and never record raw notification content. Preserve the secure transport and classifier until inspected evidence justifies a reviewed change.
