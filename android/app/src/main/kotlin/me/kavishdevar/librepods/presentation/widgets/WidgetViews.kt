package me.kavishdevar.librepods.presentation.widgets

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.annotation.LayoutRes
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.pixel.ListeningPreset
import me.kavishdevar.librepods.pixel.SavedAirPodsLocation
import me.kavishdevar.librepods.presentation.activities.MainActivity
import me.kavishdevar.librepods.presentation.activities.QuickSettingsDialogActivity
import me.kavishdevar.librepods.services.LibrePodsService

/** What a tap does. The address is part of the intent data, so intents of different buttons never replace each other. */
internal class WidgetActions(private val context: Context, private val mac: String?) {

    private fun service(action: String, path: String, extras: Intent.() -> Unit = {}): PendingIntent {
        val intent = Intent(context, LibrePodsService::class.java).apply {
            this.action = action
            data = Uri.parse("pixelpods://widget/${mac.orEmpty()}/$path")
            mac?.let { putExtra(LibrePodsIntents.Extras.MAC_ADDRESS, it) }
            putExtra(LibrePodsIntents.Extras.CONNECT_IF_NEEDED, true)
            extras()
        }
        return PendingIntent.getForegroundService(context, 0, intent, FLAGS)
    }

    private fun activity(path: String, intent: Intent): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        intent.apply { if (data == null) data = Uri.parse("pixelpods://widget/$path") },
        FLAGS
    )

    fun mode(mode: Int) = service(LibrePodsIntents.ACTION_SET_ANC_MODE, "mode/$mode") {
        putExtra(LibrePodsIntents.Extras.ANC_MODE, mode)
    }

    fun cycleMode() = service(LibrePodsIntents.ACTION_CYCLE_ANC_MODE, "cycle")
    fun conversation() = service(LibrePodsIntents.ACTION_TOGGLE_CONVERSATION_AWARENESS, "conversation")
    fun protection() = service(LibrePodsIntents.ACTION_TOGGLE_HEARING_PROTECTION, "protection")
    fun earDetection() = service(LibrePodsIntents.ACTION_TOGGLE_EAR_DETECTION, "ear")
    fun adaptiveVolume() = service(LibrePodsIntents.ACTION_TOGGLE_ADAPTIVE_VOLUME, "volume")

    fun preset(preset: ListeningPreset) = service(LibrePodsIntents.ACTION_APPLY_PRESET, "preset/${preset.id}") {
        putExtra(LibrePodsIntents.Extras.PRESET_ID, preset.id)
    }

    fun connect() = service(LibrePodsIntents.ACTION_TAKEOVER, "connect")
    fun findSound() = service(LibrePodsIntents.ACTION_TOGGLE_FIND_SOUND, "sound")
    fun heartRate() = service(LibrePodsIntents.ACTION_TOGGLE_HEART_RATE, "heart")

    fun panel() = activity(
        "panel",
        Intent(context, QuickSettingsDialogActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    )

    fun app(route: String? = null) = activity(
        "app/${route.orEmpty()}",
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply { route?.let { putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, it) } }
    )

    fun map(place: SavedAirPodsLocation) = activity(
        "map",
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse(
                "geo:${place.latitude},${place.longitude}?q=${place.latitude},${place.longitude}" +
                    "(${Uri.encode(place.deviceName)})"
            )
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    private companion object {
        const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}

/** An icon of a button. [art] are the mode pictures of the app; [inset] is the space around a line icon among them. */
internal class WidgetIcon(@param:DrawableRes val res: Int, val art: Boolean = false, val inset: Float = 0f) {
    companion object {
        /** The same pictures as on the mode buttons in the app. */
        fun mode(mode: Int) = when (mode) {
            1 -> WidgetIcon(R.drawable.ic_qs_off, art = true, inset = 0.16f)
            2 -> WidgetIcon(R.drawable.ic_noise_cancellation, art = true)
            3 -> WidgetIcon(R.drawable.ic_transparency, art = true)
            else -> WidgetIcon(R.drawable.ic_adaptive, art = true)
        }
    }
}

/** Assembles widgets from the small w_* layouts, so every widget and size looks the same. */
internal class WidgetViews(private val context: Context) {

    private fun views(@LayoutRes layout: Int) = RemoteViews(context.packageName, layout)

    fun root(onClick: PendingIntent?, vararg children: RemoteViews): RemoteViews =
        views(R.layout.w_root).apply {
            replaceViews(android.R.id.background, children.toList())
            onClick?.let { setOnClickPendingIntent(android.R.id.background, it) }
        }

    private fun container(@LayoutRes layout: Int, children: List<RemoteViews>) = views(layout).apply {
        replaceViews(R.id.w_row, children)
    }

    /** A launcher keeps the old views when the widget is resized or updated, so adding alone would pile the rows up. */
    private fun RemoteViews.replaceViews(id: Int, children: List<RemoteViews>) {
        removeAllViews(id)
        children.forEach { addView(id, it) }
    }

    fun row(children: List<RemoteViews>) = container(R.layout.w_row, children)
    fun row(vararg children: RemoteViews) = row(children.toList())
    fun largeRow(children: List<RemoteViews>) = container(R.layout.w_row_large, children)
    fun lowRow(children: List<RemoteViews>) = container(R.layout.w_row_wrap, children)
    fun column(children: List<RemoteViews>) = container(R.layout.w_column, children)

    /** The first cell gets as much room as all the others together. */
    fun wideFirstRow(first: RemoteViews, vararg others: RemoteViews) = row(column(listOf(row(first))), column(listOf(row(*others))))

    /** The last cell is twice as wide as the first one. */
    fun wideLastRow(first: RemoteViews, last: RemoteViews, tall: Boolean = false) = container(
        if (tall) R.layout.w_row_large else R.layout.w_row,
        listOf(first, container(R.layout.w_column_wide, listOf(row(last))))
    )

    /** Rows of [columns] equal cells. */
    fun grid(columns: Int, cells: List<RemoteViews>): List<RemoteViews> = cells.chunked(columns).map { row(it) }

    fun header(@DrawableRes icon: Int, title: String, subtitle: String, onClick: PendingIntent? = null) =
        views(R.layout.w_header).apply {
            setImageViewResource(R.id.w_icon, icon)
            setTextViewText(R.id.w_title, title)
            setTextViewText(R.id.w_subtitle, subtitle)
            onClick?.let { setOnClickPendingIntent(R.id.w_header, it) }
        }

    /** [last] marks what was on before the AirPods went away. */
    private fun RemoteViews.style(active: Boolean, was: Boolean, enabled: Boolean = true, last: Boolean = false) {
        setInt(R.id.w_btn, "setBackgroundResource", if (last && !active) R.drawable.w_btn_last else R.drawable.w_btn)
        val fill = when {
            active && !was -> R.layout.w_fill_in
            active -> R.layout.w_fill
            was -> R.layout.w_fill_out
            else -> null
        }
        replaceViews(R.id.w_on, listOfNotNull(fill?.let(::views)))
        val color = when {
            active -> R.color.w_on_active
            enabled -> R.color.w_on_surface
            else -> R.color.w_on_surface_dim
        }
        setColor(R.id.w_icon, "setColorFilter", color)
        setColor(R.id.w_label, "setTextColor", color)
    }

    /** One of the choices of [slider]. */
    class Choice(val icon: WidgetIcon, val label: String, val onClick: PendingIntent)

    /**
     * Buttons on one track with a highlight on the [chosen] one. It comes from [from], the place it had before,
     * the way the mode switch of the app does.
     */
    fun slider(choices: List<Choice>, chosen: Int, from: Int, last: Boolean, art: Float, tall: Boolean = false) =
        views(if (tall) R.layout.w_modes_tall else R.layout.w_modes).apply {
            replaceViews(R.id.w_slide, if (chosen < 0) emptyList() else listOf(highlight(choices.size, chosen, from, last, tall)))
            replaceViews(
                R.id.w_row,
                choices.mapIndexed { index, choice ->
                    val lit = index == chosen && !last
                    val arriving = lit && !tall && from >= 0 && from != chosen
                    val layout = if (tall) R.layout.w_mode_tall else if (arriving) R.layout.w_mode_in else R.layout.w_mode
                    views(layout).apply {
                        setImageViewResource(R.id.w_icon, choice.icon.res)
                        iconSize(choice.icon, art)
                        setColor(R.id.w_icon, "setColorFilter", if (lit && !arriving) R.color.w_on_active else R.color.w_on_surface)
                        if (arriving) {
                            setImageViewResource(R.id.w_icon_on, choice.icon.res)
                            iconSize(choice.icon, art, id = R.id.w_icon_on)
                            setColor(R.id.w_icon_on, "setColorFilter", R.color.w_on_active)
                        }
                        setContentDescription(R.id.w_btn, choice.label)
                        setOnClickPendingIntent(R.id.w_btn, choice.onClick)
                    }
                }
            )
        }

    private fun highlight(cells: Int, at: Int, from: Int, last: Boolean, tall: Boolean): RemoteViews {
        val steps = if (from < 0) 0 else from - at
        val layout = when {
            tall -> if (steps == 0) R.layout.w_slide_tall else R.layout.w_slide_tall_in
            else -> SLIDES[steps] ?: R.layout.w_slide
        }
        return views(layout).apply {
            (GAPS_BEFORE.take(at) + GAPS_AFTER.take(cells - 1 - at)).forEach { setViewVisibility(it, View.VISIBLE) }
            setInt(R.id.w_lit, "setBackgroundResource", if (last) R.drawable.w_slide_last else R.drawable.w_slide_on)
        }
    }

    fun button(
        @DrawableRes icon: Int,
        label: String,
        active: Boolean,
        onClick: PendingIntent,
        showLabel: Boolean = true,
        big: Boolean = false,
        was: Boolean = active
    ) = button(WidgetIcon(icon), label, active, onClick, showLabel, big = big, was = was)

    /**
     * Icon with a label under it, or the icon alone when [showLabel] is false. [art] is the size of a mode picture,
     * and [was] tells whether the button was on before this update: the change is animated.
     */
    fun button(
        icon: WidgetIcon,
        label: String,
        active: Boolean,
        onClick: PendingIntent,
        showLabel: Boolean = true,
        enabled: Boolean = true,
        big: Boolean = false,
        last: Boolean = false,
        art: Float = if (big) 46f else 34f,
        was: Boolean = active
    ) = views(if (big) R.layout.w_button_big else R.layout.w_button).apply {
        setImageViewResource(R.id.w_icon, icon.res)
        iconSize(icon, art, line = if (big) 34f else 24f)
        setViewLayoutMargin(R.id.w_label, RemoteViews.MARGIN_TOP, if (icon.art) 0f else 3f, TypedValue.COMPLEX_UNIT_DIP)
        setTextViewText(R.id.w_label, label)
        setViewVisibility(R.id.w_label, if (showLabel) View.VISIBLE else View.GONE)
        setContentDescription(R.id.w_btn, label)
        style(active, was, enabled, last)
        setOnClickPendingIntent(R.id.w_btn, onClick)
    }

    fun wideButton(
        @DrawableRes icon: Int,
        label: String,
        sublabel: String?,
        active: Boolean,
        onClick: PendingIntent,
        was: Boolean = active
    ) = wideButton(WidgetIcon(icon), label, sublabel, active, onClick, was = was)

    /** Icon on the left, label and an optional second line on the right. */
    fun wideButton(
        icon: WidgetIcon,
        label: String,
        sublabel: String?,
        active: Boolean,
        onClick: PendingIntent,
        enabled: Boolean = true,
        last: Boolean = false,
        was: Boolean = active
    ) = views(R.layout.w_button_wide).apply {
        setImageViewResource(R.id.w_icon, icon.res)
        iconSize(icon, 34f)
        setTextViewText(R.id.w_label, label)
        setTextViewText(R.id.w_sublabel, sublabel.orEmpty())
        setViewVisibility(R.id.w_sublabel, if (sublabel.isNullOrEmpty()) View.GONE else View.VISIBLE)
        style(active, was, enabled, last)
        setColor(R.id.w_sublabel, "setTextColor", if (active) R.color.w_on_active else R.color.w_on_surface_dim)
        setOnClickPendingIntent(R.id.w_btn, onClick)
    }

    /** A row that fills from the start, for the notification. Without [showLabel] only the level is written. */
    fun batteryPill(@DrawableRes icon: Int, label: String, battery: WidgetBattery?, showLabel: Boolean = true) =
        views(R.layout.w_battery_pill).apply {
            val text = levelText(battery)
            setImageViewResource(R.id.w_icon, icon)
            setTextViewText(R.id.w_value, text)
            setProgressBar(R.id.w_level, 100, battery?.level ?: 0, false)
            setContentDescription(R.id.w_btn, "$label, $text")
            val fill = when {
                battery == null || battery.stale -> R.color.w_fill_stale
                battery.charging -> R.color.w_fill_charging
                battery.level <= LOW_LEVEL -> R.color.w_fill_low
                else -> R.color.w_fill
            }
            setColorStateList(R.id.w_level, "setProgressTintList", fill)
            val content = contentColor(battery)
            setColor(R.id.w_icon, "setColorFilter", content)
            setColor(R.id.w_value, "setTextColor", content)
            // Kept as an empty spacer without a label, it pushes the percentage to the end
            setTextViewText(R.id.w_label, if (showLabel) label else "")
            setColor(R.id.w_label, "setTextColor", content)
            setViewVisibility(R.id.w_bolt, if (battery?.charging == true) View.VISIBLE else View.GONE)
        }

    private fun levelText(battery: WidgetBattery?) = battery?.let { "${it.level}%" } ?: "—"

    private fun contentColor(battery: WidgetBattery?) =
        if (battery == null || battery.stale) R.color.w_on_surface_dim else R.color.w_on_surface

    /** The picture of a bud or the case inside a ring that shows its level. [share] is the size of the picture. */
    fun batteryRing(@DrawableRes icon: Int, share: Float, label: String, battery: WidgetBattery?, large: Boolean = false) =
        views(R.layout.w_battery_ring).apply {
            val text = levelText(battery)
            val charging = battery?.charging == true
            setImageViewBitmap(R.id.w_ring_track, WidgetRing.track(charging))
            setImageViewBitmap(R.id.w_ring_level, WidgetRing.level(battery?.level ?: 0, charging))
            setImageViewBitmap(R.id.w_icon, WidgetRing.picture(context, icon, share, charging))
            setTextViewText(R.id.w_value, text)
            if (large) setTextViewTextSize(R.id.w_value, TypedValue.COMPLEX_UNIT_SP, 16f)
            setContentDescription(R.id.w_btn, "$label, $text")
            val level = when {
                battery == null || battery.stale -> R.color.w_last
                battery.level <= LOW_LEVEL && !charging -> R.color.w_error
                else -> R.color.w_accent
            }
            setColor(R.id.w_ring_track, "setColorFilter", R.color.w_ring_track)
            setColor(R.id.w_ring_level, "setColorFilter", level)
            setColor(R.id.w_icon, "setColorFilter", contentColor(battery))
            setColor(R.id.w_value, "setTextColor", contentColor(battery))
        }

    /** A round button of the same size as the rings. [besideRings] when it stands in one row with them, [changed] makes it pop. */
    fun disc(
        @DrawableRes icon: Int,
        share: Float,
        label: String,
        active: Boolean,
        onClick: PendingIntent,
        last: Boolean = false,
        besideRings: Boolean = false,
        large: Boolean = false,
        changed: Boolean = false
    ) = views(if (changed) R.layout.w_disc_pop else R.layout.w_disc).apply {
        setImageViewBitmap(R.id.w_disc, WidgetRing.disc())
        setImageViewBitmap(R.id.w_icon, WidgetRing.picture(context, icon, share))
        // An empty line keeps it level with the rings, which have percentages under them
        setViewVisibility(R.id.w_value, if (besideRings) View.INVISIBLE else View.GONE)
        if (large) setTextViewTextSize(R.id.w_value, TypedValue.COMPLEX_UNIT_SP, 16f)
        setContentDescription(R.id.w_btn, label)
        setColor(R.id.w_disc, "setColorFilter", if (active) R.color.w_active else if (last) R.color.w_last else R.color.w_ring_track)
        setColor(R.id.w_icon, "setColorFilter", if (active) R.color.w_on_active else R.color.w_on_surface)
        setOnClickPendingIntent(R.id.w_btn, onClick)
    }

    /** Mode pictures have empty space around them and need a larger box, [art], than the [line] icons. */
    private fun RemoteViews.iconSize(icon: WidgetIcon, art: Float, line: Float = 24f, id: Int = R.id.w_icon) {
        val box = if (icon.art) art else line
        setViewLayoutWidth(id, box, TypedValue.COMPLEX_UNIT_DIP)
        setViewLayoutHeight(id, box, TypedValue.COMPLEX_UNIT_DIP)
        val padding = (box * (if (icon.art) icon.inset else 0f) * context.resources.displayMetrics.density).toInt()
        setViewPadding(id, padding, padding, padding, padding)
    }

    fun stat(value: String, label: String, heart: Boolean = false, onClick: PendingIntent? = null) =
        views(R.layout.w_stat).apply {
            setTextViewText(R.id.w_value, value)
            setTextViewText(R.id.w_label, label)
            if (heart) setImageViewResource(R.id.w_icon, R.drawable.ic_w_heart)
            setViewVisibility(R.id.w_icon, if (heart) View.VISIBLE else View.GONE)
            onClick?.let { setOnClickPendingIntent(R.id.w_btn, it) }
        }

    fun smallStat(value: String, label: String) = views(R.layout.w_stat_small).apply {
        setTextViewText(R.id.w_value, value)
        setTextViewText(R.id.w_label, label)
    }

    fun chart(bitmap: android.graphics.Bitmap, description: String) = views(R.layout.w_chart).apply {
        setImageViewBitmap(R.id.w_chart, bitmap)
        setContentDescription(R.id.w_chart, description)
    }

    fun message(@DrawableRes icon: Int, text: String) = views(R.layout.w_message).apply {
        setImageViewResource(R.id.w_icon, icon)
        setTextViewText(R.id.w_label, text)
    }

    /** The one-line form of the shade notification: text and round buttons that work without expanding it. */
    fun notificationLine(title: String, text: String, buttons: List<RemoteViews>) = views(R.layout.n_collapsed).apply {
        setTextViewText(R.id.n_title, title)
        setTextViewText(R.id.n_text, text)
        replaceViews(R.id.n_root, buttons)
    }

    /** Rows of a notification have fixed heights: it is measured by its content, unlike a widget. */
    fun notificationBody(batteries: List<RemoteViews>, vararg buttonRows: List<RemoteViews>) = views(R.layout.n_expanded).apply {
        replaceViews(
            R.id.n_root,
            listOf(container(R.layout.n_row_battery, batteries)) + buttonRows.map { container(R.layout.n_row_buttons, it) }
        )
    }

    fun notificationButton(icon: WidgetIcon, label: String, active: Boolean, onClick: PendingIntent) =
        views(R.layout.n_button).apply {
            setImageViewResource(R.id.w_icon, icon.res)
            iconSize(icon, 32f)
            setContentDescription(R.id.w_btn, label)
            setInt(R.id.w_btn, "setBackgroundResource", if (active) R.drawable.w_btn_active else R.drawable.w_btn)
            setColor(R.id.w_icon, "setColorFilter", if (active) R.color.w_on_active else R.color.w_on_surface)
            setOnClickPendingIntent(R.id.w_btn, onClick)
        }

    /** The launcher picks the largest of these that fits, also while the widget is being resized. */
    fun responsive(vararg sizes: Pair<SizeF, RemoteViews>): RemoteViews = RemoteViews(mapOf(*sizes))

    companion object {
        const val LOW_LEVEL = 20
        private val GAPS_BEFORE = listOf(R.id.w_gap1, R.id.w_gap2, R.id.w_gap3)
        /** The highlight by the number of cells it comes from, the ones at the start being negative. */
        private val SLIDES = mapOf(
            -3 to R.layout.w_slide_start3,
            -2 to R.layout.w_slide_start2,
            -1 to R.layout.w_slide_start1,
            1 to R.layout.w_slide_end1,
            2 to R.layout.w_slide_end2,
            3 to R.layout.w_slide_end3
        )
        private val GAPS_AFTER = listOf(R.id.w_gap4, R.id.w_gap5, R.id.w_gap6)
    }
}
