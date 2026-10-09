# :feature:editor wiring

Developer doc: [`docs/features/editor.md`](../../docs/features/editor.md).

## Route and screen
- Route: `EditorRoute(mediaId: Long) : NavKey` (`EditorNavigation.kt`).
- Screen: `EditorScreen(mediaId: MediaId, onDone: () -> Unit, modifier, viewModel = metroViewModel())`.
  `onDone` runs after Done saved or after Cancel. Already wired in `app/navigation/LumaNavDisplay.kt`
  (`ViewerScreen.onEdit` pushes the route, `onDone` pops it). No change needed.

## DI (Metro, `AppScope`)
Contributed here (`:feature:editor` must stay a direct `:app` dependency):

| Binding | Implementation | Needs from the graph |
|---|---|---|
| `app.luma.core.data.api.ExportService` | `export.LumaExportService` | `EditorExport`, `EditorDraftStore`, `MediaRepository` |
| `export.EditorExport` | `export.EditorExporter` | `Context`, `MediaRepository`, `@Dispatcher(IO)`, `@Dispatcher(Default)` |
| `data.EditorSource` | `data.MediaStoreEditorSource` | `Context`, `MediaRepository`, `EditRepository`, `@Dispatcher(IO)` |
| `data.EditorDraftStore` | `data.FileEditorDraftStore` | `Context`, `@Dispatcher(IO)` |
| `data.FrameSubjectSource` | `data.PeopleFrameSubjectSource` | `PeopleRepository` |
| `EditorViewModel` (into map) | | the above + `EditRepository`, `FrameSuggester` (`@Inject` class) |

Required from other modules (not implemented here): `EditRepository` and `PeopleRepository`
(`:core:data`), `MediaRepository` (`:core:data`, exists). The graph fails until both repositories
are bound.

Not bound (previews/tests only): `SyntheticEditorSource`, `InMemoryEditorDraftStore`,
`InMemoryEditRepository`, `FakeEditorExport`, `FakeFrameSubjectSource`.

## Build
`feature/editor/build.gradle.kts` adds: `kotlinx-serialization-json`, `androidx-activity-compose`,
`androidx-exifinterface`; tests: `junit4`, `kotlinx-coroutines-test`, `robolectric`, `roborazzi`,
`roborazzi-compose`, `compose-ui-test-junit4`. All aliases already exist in `libs.versions.toml`.

## Manifest / permissions
None added. Export inserts its own MediaStore rows (no permission on API 29+). Copying location
uses `ACCESS_MEDIA_LOCATION` only if the app already holds it; without it the copy has no GPS.
