# :feature:editor wiring

Developer doc: [`docs/features/editor.md`](../../docs/features/editor.md).

## Route and screen
- Route: `EditorRoute(mediaId: Long) : NavKey` (`EditorNavigation.kt`).
- Screen: `EditorScreen(mediaId: MediaId, onDone: () -> Unit, modifier, viewModel = metroViewModel())`.
  `onDone` runs after Done saved or after Cancel. Already wired in `app/navigation/LumaNavDisplay.kt`
  (`ViewerScreen.onEdit` pushes the route, `onDone` pops it). No change needed.

### Video trim (new)
- Route: `VideoEditorRoute(mediaId: Long) : NavKey` (`VideoEditorNavigation.kt`).
- Screen: `VideoEditorScreen(mediaId: MediaId, onDone: () -> Unit, modifier, viewModel = metroViewModel())`.
  `onDone` runs after Cancel/Back discards the unsaved trim; Export copy is a separate action.
- **Wiring still needed (orchestrator):**
  1. `app/navigation/LumaNavDisplay.kt`, beside `entry<EditorRoute>` (currently line 504):
     ```kotlin
     entry<VideoEditorRoute> { key ->
         VideoEditorScreen(mediaId = MediaId(key.mediaId), onDone = { backStack.removeLastOrNull() })
     }
     ```
     Add `import app.luma.feature.editor.VideoEditorRoute` and
     `import app.luma.feature.editor.VideoEditorScreen`.
  2. `feature/viewer/ViewerContent.kt` (currently line 490): `val canEdit = current.kind == MediaKind.Image`
     must also allow `MediaKind.Video`. Then the Edit action needs to open the video route for a
     video: either add `ViewerDestination.VideoEditor(mediaId)` to the viewer contract and map it to
     `VideoEditorRoute` in the `entry<ViewerRoute>` callback, or make `ViewerDestination.Editor`
     carry the kind and map it in the same callback. The viewer contract is owned by the viewer
     builder, so this is deliberately left as the single cross-module call site.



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
| `video.VideoEditorSource` | `video.MediaStoreVideoSource` | `Context`, `MediaRepository`, `EditRepository`, `@Dispatcher(IO)` |
| `video.VideoExporter` | `video.PlatformVideoExporter` | `Context`, `MediaRepository`, `@Dispatcher(IO)` |
| `video.VideoEditorDraftStore` | `video.FileVideoEditorDraftStore` | `Context`, `@Dispatcher(IO)` |
| `video.VideoMomentAnalyzer` | `video.MediaStoreVideoMomentAnalyzer` | `Context`, `@Dispatcher(IO)` |
| `VideoEditorViewModel` (into map) | | `VideoEditorSource`, `VideoEditorDraftStore`, `VideoExporter`, `VideoMomentAnalyzer` |

Required from other modules (not implemented here): `EditRepository` and `PeopleRepository`
(`:core:data`), `MediaRepository` (`:core:data`, exists). The graph fails until both repositories
are bound.

Not bound (previews/tests only): `SyntheticEditorSource`, `InMemoryEditorDraftStore`,
`InMemoryEditRepository`, `FakeEditorExport`, `FakeFrameSubjectSource`.

## Build
`feature/editor/build.gradle.kts` adds: `kotlinx-serialization-json`, `androidx-activity-compose`,
`androidx-exifinterface`, `androidx-media3-exoplayer`, `androidx-media3-ui-compose`; tests:
`junit4`, `kotlinx-coroutines-test`, `robolectric`, `roborazzi`, `roborazzi-compose`,
`compose-ui-test-junit4`. All aliases already exist in `libs.versions.toml`.

## Manifest / permissions
None added. Export inserts its own MediaStore image or video rows (no permission on API 29+).
Copying location uses `ACCESS_MEDIA_LOCATION` only if the app already holds it; without it the copy
has no GPS.
