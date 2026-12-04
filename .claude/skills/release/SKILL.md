---
name: release
description: Cut a plMail Android release (tag vX.Y.Z) — bump the version, write the Play notes, merge, wait for green CI, tag, and watch the release and Play upload. Use when asked to release, tag, ship or publish a version of the app.
---

# Releasing plMail Android

The full reference is `docs/RELEASING.md`. This is the order that works without a failed run.
Write bash; check every exit status you report.

## 0. Before anything

- `git switch main && git pull --ff-only`, working tree clean.
- **Main must be green.** `gh run list --branch main --workflow ci.yml --limit 3`. If the newest
  run failed, fix that first (a `bug`-labelled PR needs no issue). A tag on a red commit is
  refused by the release workflow.
- The version the user named is `X.Y.Z`. The tag is `vX.Y.Z`. The previous one is
  `git tag --sort=-creatordate | head -1`.

## 1. The release commit (one PR, label `chore`)

The release workflow refuses a tag whose version differs from the build's, so the bump always
comes first.

1. `git switch -c chore/release-X.Y.Z`
2. In `build-logic/convention/src/main/kotlin/AndroidApplicationConventionPlugin.kt` set
   `VERSION_NAME = "X.Y.Z"`.
3. The versionCode is `X*10000 + Y*100 + Z` (0.5.0 → `500`, 1.2.3 → `10203`). Write
   - `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` — **required**; without it the
     Play upload fails.
   - `fastlane/metadata/android/de-DE/changelogs/<versionCode>.txt`, and any other locale that has a
     folder there.
   Each at most **500 characters** (`wc -m`), no trailing newline (`printf '%s'`). Build them from
   `git log --format=%s <previous tag>..HEAD`: what a user notices, newest-biggest first; leave out
   CI, lint, refactors and tooling. Match the tone of the previous changelog file.
4. Commit as `chore: release X.Y.Z` (body: one line on what is in it), push,
   `gh pr create --label chore`. The `chore` label is what lets it pass `linked-issue` without an
   issue — add it at creation, or the check fails first and has to re-run.
5. Merge only when the user said to release (asking for the release is that consent):
   `gh pr merge <n> --squash --delete-branch --admin`. The `--admin` is for the PR's own checks,
   which only touch a version string; main's CI on the merged commit is the real gate (step 2).

## 2. Wait for green on the release commit

```bash
sha=$(git rev-parse origin/main)    # after git pull: the squash-merged release commit
run=$(gh run list --branch main --workflow ci.yml --commit "$sha" --limit 1 --json databaseId -q '.[0].databaseId')
gh run watch "$run" --exit-status --interval 60 > /dev/null; echo "EXIT=$?"
```

Run the watch in the background (it takes ~10–15 min) and do not poll. If it is red: fix on a new
PR, then the release commit is that fix's merge commit instead — check `VERSION_NAME` is still
`X.Y.Z` there.

Tagging only after green is what makes the release fast: the workflow sees CI passed on this
commit, skips the unit tests, and builds mostly from CI's build cache.

## 3. Tag

```bash
git tag "vX.Y.Z" "$sha"
git push origin "vX.Y.Z"; echo "EXIT=$?"
```

Lightweight tag, like the earlier ones. Pushing it publishes: GitHub Release with four signed
artifacts plus mapping files, then the google AAB to Play's **beta** track (open testing). A tag
with a hyphen (`v1.2.0-rc1`) is a pre-release and skips Play.

## 4. Watch it through

```bash
gh run list --workflow release.yml --limit 1
gh run watch <id> --exit-status > /dev/null; echo "EXIT=$?"
```

Background again. Then confirm: `gh release view vX.Y.Z --json assets -q '.assets[].name'` lists
`plmail-X.Y.Z-{foss,google}.{apk,aab}` and the two mapping files, and the `play / upload` job
passed. Report the release URL. Promotion from beta to production is the user's, in the Play
Console.

## When it goes wrong

| Symptom | Fix |
|---|---|
| "Tag vX does not match the versionName" | Bump wasn't on the tagged commit. Delete the tag (`git push origin :refs/tags/vX.Y.Z`, `git tag -d vX.Y.Z`) — only if no release was published — and re-tag the right commit. |
| "CI failed on <sha>" | Fix main, tag the green commit after the fix. |
| Play: changelog missing | `en-US/changelogs/<versionCode>.txt` absent. Add it on main, then run the **Google Play** workflow by hand from `main` with the tag (`gh workflow run play.yml -f tag=vX.Y.Z`). |
| Play: versionCode already used | The version was uploaded before. Bump to the next patch version. |
| `Received status code 429 ... Too Many Requests` from `repo.maven.apache.org` | Maven Central rate-limited the runner; nothing was published. `gh run rerun <id> --failed`. |
| `linked-issue` red on the release PR | Add the `chore` label; the check re-runs on labelling. |

Never delete a tag whose GitHub Release was published or whose bundle reached Play: cut the next
patch version instead.
