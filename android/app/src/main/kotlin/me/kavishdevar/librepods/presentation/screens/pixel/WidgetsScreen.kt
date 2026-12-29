package me.kavishdevar.librepods.presentation.screens.pixel

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import me.kavishdevar.librepods.presentation.components.material.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.widgets.WidgetData
import me.kavishdevar.librepods.presentation.widgets.WidgetKind
import me.kavishdevar.librepods.presentation.widgets.WidgetRenderer
import me.kavishdevar.librepods.presentation.widgets.WidgetSamples
import me.kavishdevar.librepods.presentation.widgets.WidgetSize
import me.kavishdevar.librepods.presentation.widgets.loadWidgetData

/** All widgets of the app, with a button that puts them on the home screen. */
@Composable
fun WidgetsScreen(navigateBack: (() -> Unit)?) {
    StyledScaffold(
        title = stringResource(R.string.widgets_title),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))
            Text(
                text = stringResource(R.string.widgets_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            WidgetKind.entries.forEach { WidgetCard(it) }
            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }
}

/** How large the preview is on a usual 4x5 home screen. */
private fun previewSize(size: WidgetSize): DpSize = when (size) {
    WidgetSize.CELL -> DpSize(76.dp, 90.dp)
    WidgetSize.SHORT -> DpSize(160.dp, 90.dp)
    WidgetSize.MEDIUM -> DpSize(240.dp, 90.dp)
    WidgetSize.WIDE -> DpSize(330.dp, 90.dp)
    WidgetSize.TALL -> DpSize(76.dp, 200.dp)
    WidgetSize.SQUARE -> DpSize(160.dp, 200.dp)
    WidgetSize.LARGE -> DpSize(330.dp, 200.dp)
    WidgetSize.HUGE -> DpSize(330.dp, 300.dp)
}

@Composable
private fun WidgetCard(kind: WidgetKind) {
    val context = LocalContext.current
    val size = WidgetSamples.sizeOf(kind)
    val sample = remember(kind) { WidgetSamples.of(context, kind) }
    val data by produceState(sample, kind) {
        val live = withContext(Dispatchers.IO) { loadWidgetData(context, kind, null) }
        if (live.snapshot != null) value = live.copy(heart = live.heart ?: sample.heart)
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(kind.titleRes), style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = stringResource(kind.descriptionRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(onClick = { pinWidget(context, kind) }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.qs_add_tile_button))
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                WidgetPreview(kind, data, size)
            }
        }
    }
}

/** The widget itself, not a picture of it. Taps do nothing here. */
@Composable
private fun WidgetPreview(kind: WidgetKind, data: WidgetData, size: WidgetSize) {
    AndroidView(
        modifier = Modifier.size(previewSize(size)),
        factory = { context ->
            object : FrameLayout(context) {
                override fun onInterceptTouchEvent(ev: MotionEvent) = true
            }
        },
        update = { frame ->
            frame.removeAllViews()
            frame.addView(WidgetRenderer(frame.context).render(kind, data, size).apply(frame.context, frame))
        }
    )
}

private fun pinWidget(context: Context, kind: WidgetKind) {
    val manager = AppWidgetManager.getInstance(context)
    val requested = manager?.isRequestPinAppWidgetSupported == true &&
        manager.requestPinAppWidget(ComponentName(context, kind.provider), null, null)
    if (!requested) Toast.makeText(context, R.string.widgets_pin_unsupported, Toast.LENGTH_LONG).show()
}
