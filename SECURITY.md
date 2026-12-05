# Security

## Reporting

Please do not open a public issue for a vulnerability. Use GitHub's private vulnerability reporting
on this repository, or contact [@mandeep511](https://github.com/mandeep511) privately.

Include what you expected, what happened, the build or commit you tested, and the smallest
reproduction you can manage. If personal photos or library data are involved, describe them rather
than attaching them.

## What matters here

Luma is a local-first gallery. The sensitive part is the library itself: photos, videos, face
embeddings, search vectors, edit recipes and the catalog. None of it should leave the device unless
the owner explicitly starts a generation or export.

- **No network by default.** The browsing, search and People paths are on-device. Generation is a
  separate, consent-gated path.
- **The automation surface is privileged.** The `app.luma.gallery.debug` automation provider and
  `luma://` deep links accept only adb shell (uid 2000), root (uid 0) and the app's own uid. Treat
  them as a debugging door, not a public API.
- **The Locked folder is an app-level boundary.** It is a private, no-backup copy, not full-disk or
  at-rest encryption. Do not describe it as more than it is.
- **Secrets never belong in the repo.** `local.properties`, keystores, signing material, device
  dumps and personal evidence stay out of Git. Model weights are downloaded separately and keep
  their own licenses.

## Supported builds

Only the current `main` tip is supported. Debug builds are development builds; they are not signed
releases. If you are testing a fork, say which commit you used.

## Out of scope

- Vulnerabilities in third-party model weights or their licenses — report those to the model
  publisher.
- Issues that require a rooted device or a modified system image.
- Social engineering, physical access, or attacks that require the owner's unlocked phone.
