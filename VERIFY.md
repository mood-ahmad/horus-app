# The gate every build passes before it goes anywhere

Mohamad's rule: no artifact reaches him until it passes the full gate, and the pass/fail summary
travels with the build. The gate lives in the workflows, not in anyone's memory, so it holds for
whoever runs the next build.

## Where it runs

`.github/workflows/build-release.yml` runs the whole gate around every release build:

1. **Unit tests, whole suite.** `./gradlew testOssReleaseUnitTest --continue` on the variant that
   ships. Every suite is summarised per class (tests, failures, errors, skipped, seconds). One
   failing test fails the build.
2. **Lint.** `./gradlew lintOssRelease`, then `scripts/gate_lint.py` compares the report with
   `scripts/lint-baseline.txt`. The tree already carries 63 blocking findings, almost all of them
   translations that were never written for the nine locales, and blocking every build on those
   would block every build forever. The baseline records what already existed; a **new** fatal or
   error finding fails the build, and the count of known ones is printed with the summary. Refresh
   the baseline only when a finding is deliberately accepted, never to make a build pass.
3. **Artifact gate.** `scripts/gate_artifact.py` reads the signed APK and checks, with evidence:
   the signature verifies and carries the CurBox certificate, the package name is
   `dev.mhmdahmd.horus`, the versionCode is above the delivered one (`scripts/version_floor.txt`),
   the APK is not debuggable, the versionName and versionCode are present in the built dex, the
   engine runtime assets and certificates are inside, the interpreter features the detectors use
   are present, every supported app marker is present, every relay path this app calls is present
   with the relay host and a compiled device key, no SMTP credentials ride along, and the only mail
   address in the build is the credit line.
4. **Relay gate.** `scripts/gate_relay.sh` calls every route the build uses on the deployed worker
   with the compiled key. A route that answers 404, or a worker that accepts a wrong key, fails the
   build.
5. **Summary.** A single PASS/FAIL block is written to the run summary and shipped next to the APK
   as `gate-summary.txt`.

The APK is uploaded **after** the gates, so a failed gate leaves no artifact to hand over.

## The version floor

`scripts/version_floor.txt` holds the highest versionCode already delivered. A build must be above
it. Bump the file to the shipped versionCode once a build is delivered, in the same change that
records the delivery.

## Running the gate without building

`.github/workflows/verify.yml` runs the same test and lint half on every push to `main` and on
demand, and uploads the raw reports. Use it when the question is only "is the tree green".

## What the gate cannot prove

It reads a built APK and the deployed relay. It cannot prove how the app behaves on a phone: live
notification promotion, OEM switches, the accessibility service, notification permission, the
privileged shell and real network conditions are device facts. Those are listed as device-only in
the report that goes with the build.
