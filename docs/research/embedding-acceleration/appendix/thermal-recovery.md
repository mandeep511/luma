# Thermal recovery: live status and bounded forecasts

Status: static defect identified; focused regression test reproduced on host before the fix.
Device confirmation of this candidate is pending. No new physical measurement is claimed here.

## What was actually latched

`Governor.onSystem(Thermal)` already overwrote `thermalSevere` on every sample. `MlHost`
started `SystemMonitor` with an always-true activity predicate. There was no explicit
one-way severe-status latch in these paths.

A separate latch was real: a finite forecast above 0.85 was retained indefinitely when
later `PowerManager.getThermalHeadroom(10)` calls returned NaN. Bulk readiness and
noninteractive quantum admission both consulted that retained value. A cooled system
could therefore keep reporting `Waiting/Thermal` forever with no usable fresh forecast.
An exception in forecast or memory sampling could also end the one shared sampling
coroutine and freeze all subsequent readings.

A current system status of 1 alone does not establish that the forecast was stale. A
10-second forecast above 0.85 can coexist with a non-severe current status. The old
capture did not record the actual forecast or its age, so attribution of that exact
phone run remains UNMEASURED. The fast direct text-embedding failure is a separate
failure until its exception/admission cause is captured.

## Bounded change

- The governor retains a finite, nonnegative forecast for at most 15 seconds, spanning
  the new 10-second polling interval and ordinary jitter. This is a policy timeout,
  not a measured thermal quantity. Invalid samples do not renew it.
- An absent/expired forecast is reported as NaN. Normal work falls back to live system
  status; the severe gate still refuses loads. Opportunistic C4 work still needs an
  actual cool forecast. Duty-cycle arithmetic stays finite without inventing a measured
  zero-headroom value.
- The monitor reads current system status every second and through an API29 status
  listener on its background scope, even while ML work is inactive. Forecasts are
  sampled at most once per 10 seconds. Independent guards log/retry forecast and memory
  sampling failures rather than allowing one failure to kill the status loop.
- Forecast logs contain the current system status and raw 10-second forecast. They
  contain no media or query content. Monitor shutdown cancels polling and removes its
  listener.

## Evidence and qualification

`ThermalRecoveryTest` uses a virtual monotonic clock. Before the change, 4 tests ran and
2 failed: stale-NaN cooldown recovery and infinity rejection. Other cases preserve a
fresh predictive warning and severe-status refusal after forecast expiration. Post-fix
results and the on-device build identity belong in the parent qualification record.
No Gradle or device command was run by this thermal worker.

On the phone, capture `thermal sample status=... forecast10s=...`, current system
thermal status, battery/charger state, engine-open and warm-up lines in the same run.
Admission after cooldown proves recovery only for that pinned candidate; a fresh
forecast above 0.85 must continue to report a thermal wait. Never override the thermal
service or raise thresholds just to force a benchmark.

The [current Android PowerManager reference](https://developer.android.com/reference/android/os/PowerManager#getThermalHeadroom(int))
says forecasts can return NaN when unsupported or called significantly more often than
once per second. It describes headroom as a prediction of the thermal envelope, with
1.0 representing severe throttling. The
[Android Thermal API guide](https://developer.android.com/games/optimize/adpf/thermal)
also advises trying a 10-second interval if NaN is returned. Choosing 10 seconds is
compatibility policy; this investigation does not prove that the old 1-second poll
caused NaN on the Pixel 9.
