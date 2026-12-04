# Notes for coding agents

CONTRIBUTING.md and the README are the rules; read both before the first change. This file only
holds what agents got wrong here before.

## Where work starts

- `git fetch` first: outside pull requests get merged here, so a local `main` is often behind.
- Work in a worktree of your own, never in the main checkout, which other sessions share.
- **Open the issue first, then write its number** into code, KDoc and docs. Writing `#123` before
  issue 123 exists only comes out right by luck. A feature the server cannot do yet also gets a
  server issue, and the two link each other.

## Building and checking

- Install with `./gradlew :app:installGoogleDebug` (or `installFossDebug`). Plain `installDebug` is
  ambiguous with two flavours.
- Screenshots are compared only by the Roborazzi tasks, not by the unit tests:
  `./gradlew verifyRoborazziDebug :app:verifyRoborazziGoogleDebug` (the libraries have no flavours,
  the app does). `record…` instead of `verify…` when a change is meant to move pixels.
- A suspiciously fast Gradle build may not have compiled your change: check the timestamps of the
  class files under `build/` before trusting a green result.
- In KDoc, `image/*` opens a nested comment and breaks the file. Write `image/…` instead.

## Trying a change on a phone

```bash
tools/install-release
```

builds the minified Google release, signs it with `~/.android/debug.keystore` and installs it over
the previous one; `tools/install-release foss` for the other flavour, `ANDROID_SERIAL` when more
than one device is attached. A feature that needs a server change is only visible once that server
change is deployed; say so instead of reporting it tested.

## Merging

Neither "merge when green" nor auto-merge waits for anything a branch does not require: check that
the checks you mean to wait for have finished before you merge.
