# Contributing to OS11

Pick something from [ROADMAP.md](ROADMAP.md) or an open issue. For anything large, open a proposal issue first. Fork the repository, work on a branch and send a pull request to `main`. By contributing you agree that your work is licensed under the [Apache License 2.0](LICENSE), and to follow the [code of conduct](CODE_OF_CONDUCT.md).

Never claim more than you tested. An emulator result is not a phone result, and a screen must not say it protects something it does not.

`CLAUDE.md` is the specification. When code and specification disagree, record a decision in `docs/decisions` before changing either.

## Before you submit

```bash
./gradlew :modules:policy:test :apps:aadishield:lintDebug :apps:aadishield:testDebugUnitTest :apps:aadishield:assembleDebug
```

- Every behaviour change needs a test that fails without it.
- A policy change starts as a case in `contracts/golden/policy/v1/decisions.json`. Those vectors are the contract that the future native evaluator must also pass.
- Changing the meaning of an existing vector is a contract change: update [ADR 0002](docs/decisions/0002-policy-semantics.md).
- Update `STATUS.md` with what you ran and what happened. Use its status words exactly.

## Dependencies

Versions live in `gradle/libs.versions.toml` and checksums in `gradle/verification-metadata.xml`. After changing a version, regenerate the checksums, review the diff, and check the licence against [upstream and licences](docs/development/upstream-and-licences.md):

```bash
GRADLE_USER_HOME="$(mktemp -d)" ./gradlew --no-daemon --write-verification-metadata sha256 :modules:policy:test :apps:aadishield:lintDebug :apps:aadishield:testDebugUnitTest :apps:aadishield:assembleDebug :apps:aadishield:assembleRelease :apps:aadishield:assembleDebugAndroidTest
```

The empty `GRADLE_USER_HOME` matters. With a warm cache Gradle leaves out files it has already read, and the build then fails for everyone else. It downloads everything again, so expect several minutes.

Gradle records only the build tool (AAPT2) for the machine you run this on. Keep the entries for both `osx` and `linux`, or the build fails on the other system.

GPL projects listed in the licence document are for reading only. Do not copy code from them.
