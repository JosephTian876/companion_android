package com.companion.space.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import com.companion.space.core.model.AnniversaryCalendar
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDate

private data class WidgetFrame(
    val snapshot: WidgetDisplaySnapshot,
    val avatar: Bitmap?,
    val postcardPhoto: Bitmap? = null,
)

/** The date and nearest entry can change while the app is closed. Never reuse a stored countdown. */
private suspend fun loadFrame(
    context: Context,
    includePostcardPhoto: Boolean = false,
): WidgetFrame = withContext(Dispatchers.IO) {
    val snapshot = WidgetStateStore.readSnapshot(context)
    val today = LocalDate.now()
    val nearest = try {
        val dao = EntryPointAccessors.fromApplication(context, WidgetRefreshEntryPoint::class.java).anniversaryDao()
        AnniversaryCalendar.nearest(dao.getAll().map { it.toDomain() }, today)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Leave only the anniversary blank when the local database cannot be read.
        null
    }
    WidgetFrame(
        snapshot = snapshot.copy(
            nextAnniversaryTitle = nearest?.title.orEmpty(),
            nextAnniversaryDays = nearest?.let { AnniversaryCalendar.daysUntil(it.targetDateIso, today) },
        ),
        avatar = WidgetStateStore.loadWidgetAvatarBitmap(snapshot.cachedAvatarLocalPath),
        postcardPhoto = if (includePostcardPhoto) {
            WidgetStateStore.loadWidgetPostcardBitmap(snapshot.latestPostcardImageLocalPath)
        } else {
            null
        },
    )
}

internal suspend fun GlanceAppWidget.provideWidget(
    context: Context,
    render: @Composable (WidgetDisplaySnapshot, Bitmap?) -> Unit,
) {
    val revision = WidgetStateStore.revision.value
    val initial = loadFrame(context, includePostcardPhoto = false)
    val updates = WidgetStateStore.revision.filter { it != revision }.map { loadFrame(context, includePostcardPhoto = false) }
    provideContent {
        val frame by updates.collectAsState(initial)
        render(frame.snapshot, frame.avatar)
    }
}

internal suspend fun GlanceAppWidget.providePostcardWidget(
    context: Context,
    render: @Composable (WidgetDisplaySnapshot, Bitmap?, Bitmap?) -> Unit,
) {
    val revision = WidgetStateStore.revision.value
    val initial = loadFrame(context, includePostcardPhoto = true)
    val updates = WidgetStateStore.revision.filter { it != revision }.map { loadFrame(context, includePostcardPhoto = true) }
    provideContent {
        val frame by updates.collectAsState(initial)
        render(frame.snapshot, frame.avatar, frame.postcardPhoto)
    }
}
