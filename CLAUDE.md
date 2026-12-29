# Instructions for coding agents

Duovaaz (formerly PocketMic) turns an Android phone into a microphone or a speaker for a Windows PC. Read STATUS.md first,
then ARCHITECTURE.md, protocol/v1.md (microphone) and protocol/v2.md (speaker).

## Rules

- Never claim something works on hardware without evidence. Keep *compiled*,
  *auto-tested*, *simulated* and *physically verified* apart, also in the README.
- No fake implementations, no hardcoded success.
- The protocol is a contract: change `protocol/v1.md` or `v2.md`, both programs, the fixtures
  and the tests together. Fixtures come from `tests/tools/generate-fixtures.js` and `generate-speaker-fixtures.js`.
- Do not disable or work around Windows security features, including Smart App
  Control. Do not install drivers or change system audio settings.
- Internal names that contain PocketMic protect pairings and settings. Do not rename them, see
  docs/RENAMING.md. `node tests/branding/check.mjs` checks both directions.
- Microphone and speaker work one at a time. Both at once is only planned. Never describe it as available.
- Never publish a debug APK. The release key belongs to the owner alone.
- Do not bundle VB-CABLE. New dependencies need a license compatible with MIT and
  an entry in THIRD_PARTY_NOTICES.md.
- No cloud, accounts, analytics or recordings. Never log codes, tokens or credentials.
- Before each push, check staged files for secrets, addresses, device identifiers,
  recordings and binaries. Never force-push.
- Do not buy certificates, submit signing applications or accept license terms
  without the owner's approval.
- Keep the code simple and explained. A first-semester student studies it.

## Commands (Git Bash)

```
. scripts/env.sh                              # project-local tools, if present
bash scripts/test-windows.sh                  # Windows tests
cd android && ./gradlew :core:test            # phone core tests
cd android && ./gradlew :app:assembleDebug    # needs the Android SDK
node tests/e2e/run.mjs                        # both sides together, microphone
node tests/e2e/speaker.mjs                    # both sides together, speaker
```

After a milestone, update STATUS.md, CHANGELOG.md and, if it exists, the local
HANDOFF.md. HANDOFF.md is private and git-ignored.
