# AURORA — Master Recovery, Stabilization & Development Readiness Report

**Date:** 2026-12-29 (Asia/Cairo) · **App:** Boooo — Aurora Ultra (`zs.videosaver`)
**Task:** 7-phase autonomous recovery & hardening. **Publishing: none performed** (live v7.1.3 APK + update.json untouched, sha `b3e23c97…` verified unchanged at end of session).

---

## 1. Recovered source version & verified release parity

- Local tree restored from **7.1.2 (39)** to **exact published 7.1.3 (40)** parity:
  - `DownloadService.java`, `LibraryActivity.java` pulled from live GitHub `source/` and cross-verified against the audit-time repo archive — byte-identical (sha256 `f3428b91…`, `1fb85039…`). These are the exact bytes that produced the published APK.
  - `AndroidManifest.xml` synced to `versionCode="40" versionName="7.1.3"` (diff vs 39 manifest: **only** the two version attributes).
  - `c_dls_done_where` + `c_dls_done_where_saf` re-added AR/EN verbatim from the published APK's `resources.arsc` (`0x7f0700fe/ff`), re-verified with `aapt2 dump resources`.
- **Parity gates (all PASS):** build compiles · badging `40 / 7.1.3` · both strings present with identical values (and identical resource IDs) · dex symbol set from audit §2.5 complete (`ACTION_LIB_CHANGED`, `zs.videosaver.LIB_CHANGED`, `lastFname`, `libRx`, `LibraryActivity$3`, `pingLibrary`, both string names).
- **`PROJECT_STATE.md` synced** (source-of-truth doc) + this report added to the repo docs.

## 2. Critical environment recovery (beyond the original audit)

A sandbox recycle had silently destroyed, beyond the 4 known files:

| Lost | Recovery |
|---|---|
| **29 resource files** (17 drawables incl. `ic_b1–4`, `ic_stat_down`; 13 launcher-icon mipmaps; `themes.xml`) | Restored byte-exact from the verified repo archive; detected by the extended `check_contracts.py` |
| **`scripts/keystore.jks`** (signing key of the live release) | **NOT recoverable — BLOCKER** (see §9). No copy exists in tree, source zip, or repo archive |
| `android-tools/platforms/android.jar` | Re-installed android-34 from `dl.google.com` (`platform-34-ext7_r03.zip`) |
| Full JDK (`javac`) | Extracted from surviving `dl/jdk21.tar.gz` → `android-tools/jdk21-full/` |

Backups: `backups/` (4 tarballs + full `/tmp/audit` evidence copy). Git checkpoints: `pre-recovery-39` → `v7.1.3-parity` → `stability-fixes-1` (+ tag on every commit).

## 3. Release & build pipeline hardening (Phase 2 — verified, not executed)

- `build_apk.sh`: version **read from AndroidManifest.xml** (the manifest silently overrides aapt2 flags — the old hardcoded `39/7.1.2` flags were a trap); **never auto-generates a keystore** (abort with instructions); **signer cert pinned** (SHA-256 `CB2BA1B1…`, verified post-sign); `ALLOW_UNSIGNED=1` writes `Boooo-unsigned.apk` only — the update-server path `download/Boooo.apk` can never receive an unsigned artifact; JDK resolution requires a real `javac`.
- `gh_push_repo.py`: mandatory preflight **P1–P10** — clean git tree (the drift-incident cause), manifest version, `apksigner verify`, badging==manifest, cert pin, **rollback guard vs live `update.json`**, rules.json contract, both contract checkers, changelog-freshness (`v{version}` prefix), staged-sha consistency; post-push byte-for-byte + sha cross-verification; auto release tag. `--preflight-only` runs everything without uploading.
- `gh_upload_updates.py`: same gates (old `--code 14` default removed; version must match manifest).
- `check_contracts.py` extended (java/**, `@string` in layouts/manifest, mipmaps, drawable-in-drawable) — this extension caught the 29 lost files.
- `check_keys.py` fixed (scanned all `zz_strings_*.xml`; previously false-reported 60 keys missing) + enforces **AR/EN parity** (647/647).
- `release_checkpoint.sh` — commit + tag discipline. Repo hygiene: artifact dirs untracked from git; `.gh_token` untracked.

**Preflight proven live:** P1–P5 PASS with the signed published APK; negative tests correctly abort on dirty tree, unsigned APK, and re-publishing 40 over live 40.

## 4. Technical health audit — bugs verified, then fixed (Phase 3)

| # | Defect (verified in code before touching) | Fix |
|---|---|---|
| 1 | **Engine false-success**: `enginePublish` published whatever arrived — an HTML error page/unknown blob could be announced as «تم التحميل» | Magic-byte validation before publish/notify (HTML/unknown rejected, MPEG-TS exempt) |
| 2 | **DASH audio dropped**: separate audio track ignored entirely on the `baseUrl` branch; sidecar-only on the segments branch | **Real merge**: video staged → audio fetched → `muxAv()` MediaMuxer merge into ONE progressive MP4; prior sidecar behavior preserved as honest fallback |
| 3 | **Watcher scheduling dead**: `ELAPSED_REALTIME_WAKEUP` fed wall-clock millis → alarm ~decades out; background checks died after the first one; `PendingIntent.getService` + immediate `startForeground` violates Android 12+ | `RTC_WAKEUP` + `PendingIntent.getForegroundService` (API 26+) |
| 4 | **Studio UI freeze**: `saveMany`/`saveOne` (full SAF copies of status videos) ran on the UI thread — ANR on multi-select | Moved to the scan pool; toasts/render marshal via UI handler with real aggregated results |
| 5 | **SAF write loss**: Studio grants persisted READ only — the save destination lost WRITE after process death → createDocument failed | Persist READ+WRITE at all three grant sites (SettingsActivity 41/42/43 + Studio) |
| 6 | **Doze exposure**: engine (parallel-chunk) jobs acquired **no** wake lock (acquire sat below the engine gate); legacy 30-min lock could expire mid-download | Wake lock acquired for the whole job + renewed from progress callbacks (`refreshWake`) |
| 7 | **Queue loss**: persisted queue only resumed when a *new* download arrived | Restored + dispatched in `onCreate` — a killed process resumes its queue on service rebirth |
| 8 | **Dishonest destination text**: `doneText` claimed the SAF folder whenever a tree was *set*, even when publish fell back to gallery | Tracks the real destination of the last publish |
| 9 | HLS `.ts` fallback + `EXT-X-BYTERANGE` gaps — see §5 |

Already-fixed-in-published-lineage (verified, no action): «ملفاتي» ScrollView crash (v7.1.1 single-child fix + crash net present), browser download leaving the browser (v7.1.2 direct-service start present), settings crash (v6.6), day/night (v6.4), designer back (v6.3).

## 5. Download engine stabilization (Phase 4)

- **HLS Byte Range implemented end-to-end**: `M3U8` already produced `{offset,length}` pairs — `SegFetch.fetch` now consumes them (running-offset resolution for `@`-less specs, `Range: bytes=o-(o+len-1)`, body slicing when a server answers 200, short-read verification), plus Referer passthrough (hotlink-protected CDNs) and init-segment retry budget.
- Engine-direct/segments now carry the page referer; legacy `Transfer` unchanged (already fsync + ETag/LM validation + Content-Length verify + SHA-256 + atomic rename — audited, solid).
- Classification: MPEG-TS magic detection added (`0x47@0` + `0x47@188`), honest `.ts` extension/mime mapping.
- No platform or capability was removed; no 100%-compatibility claim is made anywhere; auth/DRM/CAPTCHA restrictions remain untouched (Router explicitly refuses to bypass).

## 6. Security & performance (Phase 5)

- Redirects are manually controlled everywhere (`Transfer.openFollowed`, `UpdateChecker.download`, `HttpUtil` no-follow) — no open-redirect amplification.
- Aurora Cloud Resolver stays **opt-in, https-only** (LAN-http exception for local resolvers), token header optional; server-side SSRF guard unchanged.
- Update chain integrity: SHA-256 gate enforced at both install call sites (verified); APK signer cert now additionally pinned in the pipeline.
- `rules.json` remote rules: structural + monotonic-version validation present (client mirrors server contract); cryptographic pinning would need a second trust anchor — documented as future work, not speculated in.
- `usesCleartextTraffic="true"` **kept deliberately**: media CDNs still serve http redirects; removing it breaks legitimate downloads. `WRITE_EXTERNAL_STORAGE` correctly capped at maxSdk 28; storage goes through MediaStore/SAF only — no `MANAGE_EXTERNAL_STORAGE`.
- Memory/receiver audit: Studio + Library executors/receivers properly shut down/unregistered; no static Context leaks found. Library still queries MediaStore on the UI thread (fast cursors; noted as minor future polish).

## 7. WhatsApp Status Studio readiness (Phase 6)

Architecture verified complete against the requested capability list: Messenger **and** Business trees (dual SAF grants, `st_tree_wa`/`st_tree_w4b`), photo+video discovery (BFS ≤6 depth, ≤200 dirs, extension whitelist, `.Statuses` any level), in-app preview, individual + batch save, duplicate detection (`st_saved_set` + ✓ badges), saved archive tab, original bytes copied untouched, opt-in autosave, new/seen filters + dock badge, privacy: reads **only** user-granted SAF trees — never WhatsApp databases or encrypted stores.
**Gaps fixed this session:** UI-thread blocking (§4.4) and WRITE-persistence (§4.5). Status: **implemented and verified at code level; device-side confirmation remains** (no emulator in sandbox).

## 8. Build & test results (Phase 7)

- Final build: **7.1.3 (40)**, `aapt2→javac→d8→zipalign`, `ALIGN_OK`, **UNSIGNED** (`Boooo-unsigned.apk`, 1,033,598 B) — signing blocked by the lost keystore (§9). Not published.
- Gates: `CONTRACTS OK` · `KEYS OK 647/647 AR/EN, 0 mismatches` · **engine JVM suite 32/32 passed** (probe/ranges/chunked/resume/etag-flip/429-compliance/403-expiry/sequential-fallback/HLS/DASH, real measured benchmarks saved to `docs/aurora_bench.json`) · **update protocol 8/8** · badging/arsc/dex parity vs published 40 · dex contains all v7.1.4 fix symbols (`finishDash`, `muxAv`, `audioStageListener`).
- Regressions: none introduced by design — legacy paths, all 8 platforms, quality/audio/SAF/MediaStore behavior preserved; fallback chains kept everywhere.

## 9. Remaining blockers

1. **`keystore.jks` lost** — a new APK cannot be signed with the release cert (`CB2BA1B1…`), so it cannot install over the live v7.1.3 for existing users. Every signing path now **refuses** to fake it. Recovery requires the developer's own keystore copy (or a backup outside this sandbox). The OTA chain itself is healthy (live APK/signature/update.json all verified consistent).
2. **Live GitHub `source/` is still stale** (7.1.2 Java/res on the repo). Fixing it requires a push — publishing operations were forbidden this session. The hardened `gh_push_repo.py` preflight will also correctly **block a push** until the manifest is bumped to 41/7.1.4 (rollback guard) — bump → preflight → push is the intended path.
3. Device-side verification (real WhatsApp status dirs, HLS byterange CDN, DASH merge playback) impossible without a physical device/emulator.

## 10. Exact next development priorities

1. Restore `keystore.jks` from the developer copy → `bash scripts/build_apk.sh` must print `SIGN_OK` with the pinned cert.
2. Bump manifest to `versionCode 41 / 7.1.4` + update `CHANGELOG`/`PUBLISHED_AT` in `gh_push_repo.py` → `--preflight-only` (expect full PASS) → publish → tag `release/v7.1.4-41`.
3. Push the repo `source/` sync (same step) — resolves the stale-GitHub-source state and makes the repo compilable again.
4. Device test matrix: status save (multi-select, after process death), HLS byterange source, DASH-with-separate-audio playback (merged MP4), watch-engine two consecutive background cycles.
5. Later polish (non-blocking): Library MediaStore query off the UI thread, `rules.json` sha pinning with a second trust anchor, engine-side audio-only TaskDB rows for DASH sidecar fallback.
