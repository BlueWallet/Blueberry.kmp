# Glados round 2 on #91: plan

Spec: `docs/superpowers/specs/2026-12-13-perseverus-glados-round2-design.md`. TDD, minimal code, one commit per finding.

1. Proving key hardening
   - Tests in `perseverus/src/jvmTest/.../ProvingKeyTest.kt`: symlinked directory refused; symlinked `pk.bin.tmp` not followed (its target stays untouched); symlinked `pk.bin` replaced without touching its target; oversized `pk.bin` replaced. Watch them fail.
   - Implement in `ProvingKey.kt`. Point `PerseverusStatus.jvm.kt` at `blueberry.data/perseverus`; update the jvm `PerseverusStatusTest` path.
2. Android host test: add the Mac guard (cannot go red on Linux).
3. Regen script: reorder the Windows copy; `bash -n`; stubbed-generator check of match and mismatch paths.
4. Full runs: ktlintCheck, detekt, :perseverus:jvmTest, :shared:jvmTest, :shared:testAndroidHostTest, :androidApp:assembleDebug. Review loop, verification, push, thread replies, re-review, dispatch check.
