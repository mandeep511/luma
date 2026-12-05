package app.luma.core.data.sync

import app.luma.core.data.util.throttleLatest
import app.luma.core.media.MediaChange
import kotlinx.coroutines.flow.Flow

/** A camera burst must make progress without waiting for MediaStore to become quiet. */
internal fun Flow<MediaChange>.mediaSyncSignals(): Flow<MediaChange> = throttleLatest(250)
