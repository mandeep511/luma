# Release / benchmark: no Debug-level telemetry code survives (telemetry.md section 10).
-assumevalues class app.luma.core.telemetry.TelemetryBuild { public static int MAX_LEVEL return 2; }
