# TODO

## Check the reader for the runaway message height loop

The web reader had a bug where opening certain mails made the message body grow
without end, pushing reply/forward far down below a long stretch of empty space.
Fixed on the web in `pl_mail/templates/mail/_frame_script.js` (2026-10-02). The
Android reader has not been checked.

**The loop:** the WebView is sized to the height its content reports. A mail
that sizes something by the viewport (`min-height: 100vh` on a wrapper with a
footer under it, or an absolutely positioned `height: 100%`) measures
viewport + something, the view grows to fit, the content grows with it, and so
on.

**Where to look:** `feature/mail/src/main/kotlin/de/plmail/feature/mail/reader/MessageWebView.kt`
feeds the WebView's `contentHeight` into the Compose height, and
`MessageDocument.kt` builds the document and its fitting CSS. Android measures
differently from the web (native `contentHeight`, not a script reading
`scrollHeight`), so it may well be unaffected — but the view height still
follows the content, so viewport-sized content can still chase it.

**To do:**

- [ ] Reproduce: render a body containing
      `<div style="min-height:100vh"><p>hi</p></div><p>footer</p>` and watch
      whether the item keeps growing.
- [ ] If it does, neutralise viewport-unit declarations (`vh`, `dvh`/`svh`/`lvh`,
      `vb`, `vmin`, `vmax`) in `MessageDocument`, and ignore a content-height
      change that follows a height-only resize of the view.
- [ ] Check whether inline styles reach the WebView at all here (the web
      sanitizer keeps them; that is what lets `100vh` through).

## Follow up on reminder notifications

Calendar reminders arrive as pushes since 0.0.29 (pl_mail issue #34): over FCM
they are sealed to a key pair the app registers (`PushKeys`, `SealedPush`,
`PushRepository.deliverSealed`), and over UnifiedPush they arrive already
opened by the connector. `ReminderNotifier` shows them.

**What was verified and what was not.** The decryption is tested against a
payload sealed by the server's own code and against the RFC 8291 vector, and
the registration, delivery and notification paths have unit tests. On an
emulator (#120), a reminder delivered as an FCM message reached the shade on its
own channel, a tap opened its day (cold and warm), and an `UpdateAvailable`
notice opened Admin → Updates in the browser. That run skipped Google's leg (the
message was handed to the Firebase receiver directly) and used an unsealed
payload, because the local test server has no Firebase project.

**To do:**

- [ ] On a `google` build against a server with Firebase set up (production):
      set a reminder a few minutes out and confirm it arrives sealed. Check
      Admin → Push on the server for the delivery (`Accepted`, not
      `no-encryption-key`) and Settings → Push → Received pushes in the app for
      a `CalendarAlert` entry.
- [ ] The same on a `foss` build through a UnifiedPush distributor.
- [ ] A device that was already registered before updating: confirm the keys
      are handed over on the first launch (`ensureSealingKeys`) without the
      subscription losing its verified state.
- [x] Tapping a reminder opens its day, from the `url` the payload carries.
- [x] `UpdateAvailable` (administrators only) has its own channel and opens
      Admin → Updates.
- [x] The reminders channel stays out of the app's notification settings: that
      screen holds the server's scopes, and the per-account mail channels are
      not on it either. Both are adjusted in Android's own settings.
