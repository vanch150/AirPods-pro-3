package me.kavishdevar.librepods.presentation.widgets

import android.content.Context
import android.util.SizeF
import android.widget.RemoteViews
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.ListeningPreset

/** Smallest size in dp each layout is drawn for: from one cell up to 4x3 and more. */
internal enum class WidgetSize(val width: Float, val height: Float) {
    CELL(40f, 40f),
    SHORT(110f, 40f),
    MEDIUM(180f, 40f),
    WIDE(250f, 40f),
    TALL(40f, 170f),
    SQUARE(110f, 170f),
    LARGE(250f, 170f),
    HUGE(250f, 270f);

    val dp: SizeF get() = SizeF(width, height)
}

/** With [before], what the widget shows now, the changes are animated once. */
internal class WidgetRenderer(private val context: Context, private val before: WidgetData? = null) {
    private val ui = WidgetViews(context)
    private val old get() = before?.snapshot

    /** One RemoteViews for every size: resizing on the home screen switches between them by itself. */
    fun render(kind: WidgetKind, data: WidgetData): RemoteViews =
        ui.responsive(*WidgetSize.entries.map { it.dp to render(kind, data, it) }.toTypedArray())

    fun render(kind: WidgetKind, data: WidgetData, size: WidgetSize): RemoteViews {
        val snapshot = data.snapshot ?: return noDevice()
        val actions = WidgetActions(context, snapshot.mac)
        return when (kind) {
            WidgetKind.PANEL -> panel(snapshot, actions, size)
            WidgetKind.BATTERY -> battery(snapshot, actions, size)
            WidgetKind.MODES -> modes(snapshot, actions, size)
            WidgetKind.TOGGLES -> toggles(snapshot, actions, size)
            WidgetKind.PRESETS -> presets(snapshot, data.preset, actions, size)
            WidgetKind.FIND -> find(snapshot, data, actions, size)
            WidgetKind.HEART_RATE -> heart(snapshot, data.heart, actions, size)
        }
    }

    private fun text(res: Int) = context.getString(res)

    private fun noDevice(): RemoteViews = ui.root(
        WidgetActions(context, null).app(),
        ui.row(ui.message(R.drawable.ic_airpods, text(R.string.w_no_airpods)))
    )

    /** The shade notification: a line with mode buttons, and the panel when it is expanded. */
    fun notification(s: WidgetSnapshot, title: String, text: String): Pair<RemoteViews, RemoteViews> {
        val a = WidgetActions(context, s.mac)
        val lineButtons = if (s.isConnected) {
            s.modes.filter { it != 1 }.map { mode ->
                ui.notificationButton(
                    icon = WidgetIcon.mode(mode),
                    label = AirPodsRuntimeHub.modeShortLabel(context, mode),
                    active = s.mode == mode,
                    onClick = a.mode(mode)
                )
            }
        } else {
            listOf(ui.notificationButton(WidgetIcon(R.drawable.ic_qs_takeover), text(R.string.connect), true, a.connect()))
        }
        val rows = when {
            !s.isConnected -> listOf(listOf(connectButton(s, a), findButton(a)))
            else -> listOf(modeButtons(s, a), toggleList(s, a).map { it.button() })
        }
        val body = ui.notificationBody(pills(s), *rows.toTypedArray())
        // Three buttons leave little room, and the lit one already names the mode
        val buds = listOfNotNull(
            s.left?.let { text(R.string.battery_prefix_left) to it },
            s.right?.let { text(R.string.battery_prefix_right) to it }
        ).joinToString(" ") { (side, battery) -> "$side ${battery.level}%" }
        val line = if (s.isConnected && buds.isNotEmpty()) {
            ui.notificationLine(s.name, buds, lineButtons)
        } else {
            ui.notificationLine(title, text, lineButtons)
        }
        return line to body
    }

    // Blocks

    private fun pills(snapshot: WidgetSnapshot): List<RemoteViews> = buildList {
        if (snapshot.headset != null) {
            add(ui.batteryPill(R.drawable.ic_airpods, snapshot.name, snapshot.headset, showLabel = false))
        } else {
            add(ui.batteryPill(R.drawable.airpods_pro_left_notification, text(R.string.left), snapshot.left, showLabel = false))
            add(ui.batteryPill(R.drawable.airpods_pro_right_notification, text(R.string.right), snapshot.right, showLabel = false))
            add(ui.batteryPill(R.drawable.airpods_pro_case_notification, text(R.string.case_alt), snapshot.case, showLabel = false))
        }
    }

    /** Both buds in one ring: it shows the one that runs out first. */
    private fun budsRing(snapshot: WidgetSnapshot) =
        ui.batteryRing(R.drawable.ic_airpods, 0.56f, snapshot.name, snapshot.lowestBud)

    private fun caseRing(snapshot: WidgetSnapshot, large: Boolean = false) =
        ui.batteryRing(R.drawable.airpods_pro_case_notification, 0.44f, text(R.string.case_alt), snapshot.case, large)

    /** The buds together and the case. Headphones have neither a second side nor a case with a battery. */
    private fun pairRings(snapshot: WidgetSnapshot): List<RemoteViews> =
        if (snapshot.headset != null) listOf(budsRing(snapshot)) else listOf(budsRing(snapshot), caseRing(snapshot))

    /** Each bud on its own and the case. */
    private fun splitRings(snapshot: WidgetSnapshot, large: Boolean = false): List<RemoteViews> =
        if (snapshot.headset != null) {
            listOf(ui.batteryRing(R.drawable.ic_airpods, 0.56f, snapshot.name, snapshot.headset, large))
        } else {
            listOf(
                ui.batteryRing(R.drawable.airpods_pro_left_notification, 0.46f, text(R.string.left), snapshot.left, large),
                ui.batteryRing(R.drawable.airpods_pro_right_notification, 0.46f, text(R.string.right), snapshot.right, large),
                caseRing(snapshot, large)
            )
        }

    /** The current mode as a circle; a tap goes to the next one. */
    private fun modeDisc(snapshot: WidgetSnapshot, actions: WidgetActions, besideRings: Boolean = true, large: Boolean = false) = ui.disc(
        icon = WidgetIcon.mode(snapshot.mode).res,
        share = if (snapshot.mode == 1) 0.42f else 0.62f,
        label = AirPodsRuntimeHub.modeShortLabel(context, snapshot.mode),
        active = snapshot.isConnected && snapshot.mode != 1,
        onClick = actions.cycleMode(),
        last = !snapshot.isConnected && snapshot.mode != 1,
        besideRings = besideRings,
        large = large,
        changed = old?.let { it.mode != snapshot.mode || it.isConnected != snapshot.isConnected } == true
    )

    /** The first switch the model has, as a circle. */
    private fun toggleDisc(snapshot: WidgetSnapshot, actions: WidgetActions, besideRings: Boolean = true) =
        toggleList(snapshot, actions).first().let { ui.disc(it.icon, 0.4f, it.label, it.on, it.onClick, besideRings = besideRings, changed = it.was != it.on) }

    private fun modeButtons(snapshot: WidgetSnapshot, actions: WidgetActions, big: Boolean = false, art: Float = if (big) 46f else 34f) =
        snapshot.modes.map { mode ->
            ui.button(
                icon = WidgetIcon.mode(mode),
                label = AirPodsRuntimeHub.modeShortLabel(context, mode),
                active = snapshot.isConnected && snapshot.mode == mode,
                onClick = actions.mode(mode),
                showLabel = false,
                big = big,
                last = !snapshot.isConnected && snapshot.mode == mode,
                art = art,
                was = (old ?: snapshot).let { it.isConnected && it.mode == mode }
            )
        }

    /** All the modes on one track, for the sizes where they stand in one line. */
    private fun modeSlider(snapshot: WidgetSnapshot, actions: WidgetActions, art: Float = 34f, tall: Boolean = false) = ui.slider(
        choices = snapshot.modes.map { mode ->
            WidgetViews.Choice(WidgetIcon.mode(mode), AirPodsRuntimeHub.modeShortLabel(context, mode), actions.mode(mode))
        },
        chosen = snapshot.modes.indexOf(snapshot.mode),
        from = old?.takeIf { it.modes == snapshot.modes }?.let { it.modes.indexOf(it.mode) } ?: -1,
        last = !snapshot.isConnected,
        art = art,
        tall = tall
    )

    private fun currentMode(snapshot: WidgetSnapshot, actions: WidgetActions) =
        ui.button(
            icon = WidgetIcon.mode(snapshot.mode),
            label = AirPodsRuntimeHub.modeShortLabel(context, snapshot.mode),
            active = snapshot.isConnected && snapshot.mode != 1,
            onClick = actions.cycleMode(),
            showLabel = false,
            big = true,
            last = !snapshot.isConnected && snapshot.mode != 1,
            // The icon changes with every mode, so the fill comes in anew each time
            was = snapshot.isConnected && snapshot.mode != 1 && (old == null || old?.mode == snapshot.mode)
        )

    private class Toggle(
        val icon: Int,
        val label: String,
        val on: Boolean,
        val was: Boolean,
        val onClick: android.app.PendingIntent
    )

    private fun toggleList(snapshot: WidgetSnapshot, actions: WidgetActions): List<Toggle> = buildList {
        if (snapshot.supportsConversation) {
            add(Toggle(R.drawable.ic_qs_conversation, text(R.string.qs_tile_conversation_label), snapshot.conversation, (old ?: snapshot).conversation, actions.conversation()))
        }
        add(Toggle(R.drawable.ic_w_ear, text(R.string.w_ear_short), snapshot.earDetection, (old ?: snapshot).earDetection, actions.earDetection()))
        if (snapshot.supportsProtection) {
            add(Toggle(R.drawable.ic_qs_hearing_protection, text(R.string.w_protection_short), snapshot.protection, (old ?: snapshot).protection, actions.protection()))
        }
        if (snapshot.supportsAdaptiveVolume) {
            add(Toggle(R.drawable.ic_w_volume, text(R.string.w_volume_short), snapshot.adaptiveVolume, (old ?: snapshot).adaptiveVolume, actions.adaptiveVolume()))
        }
    }

    private fun Toggle.button(big: Boolean = false) =
        ui.button(icon, label, active = on, onClick = onClick, showLabel = false, big = big, was = was)

    private fun connectButton(snapshot: WidgetSnapshot, actions: WidgetActions) = ui.wideButton(
        icon = R.drawable.ic_qs_takeover,
        label = text(if (snapshot.connection == WidgetConnection.CONNECTING) R.string.connecting else R.string.connect),
        sublabel = null,
        active = true,
        onClick = actions.connect()
    )

    private fun findButton(actions: WidgetActions) = ui.wideButton(
        icon = R.drawable.ic_qs_find_radar,
        label = text(R.string.w_find),
        sublabel = null,
        active = false,
        onClick = actions.app(LibrePodsIntents.Routes.FIND_AIRPODS)
    )

    // Widgets

    /**
     * The same content with and without the AirPods: a tap on a mode connects them first.
     * No captions: the pictures are the ones from the app, and TalkBack still reads their names.
     */
    private fun panel(s: WidgetSnapshot, a: WidgetActions, size: WidgetSize): RemoteViews = when (size) {
        WidgetSize.CELL -> ui.root(a.panel(), ui.row(budsRing(s)))
        WidgetSize.SHORT -> ui.root(a.panel(), ui.row(budsRing(s), modeDisc(s, a)))
        WidgetSize.MEDIUM -> ui.root(a.panel(), ui.row(pairRings(s) + modeDisc(s, a)))
        WidgetSize.WIDE -> ui.root(a.panel(), ui.row(pairRings(s) + modeDisc(s, a) + toggleDisc(s, a)))
        WidgetSize.TALL -> ui.root(a.panel(), ui.row(budsRing(s)), ui.row(modeDisc(s, a, besideRings = false)))
        WidgetSize.SQUARE -> ui.root(
            a.panel(),
            ui.row(pairRings(s)),
            ui.row(modeDisc(s, a, besideRings = false), toggleDisc(s, a, besideRings = false))
        )
        WidgetSize.LARGE -> ui.root(a.panel(), ui.largeRow(splitRings(s)), ui.row(modeSlider(s, a, art = 42f)))
        WidgetSize.HUGE -> ui.root(
            a.panel(),
            ui.largeRow(splitRings(s, large = true)),
            ui.row(modeSlider(s, a, art = 42f)),
            ui.row(toggleList(s, a).map { it.button() })
        )
    }

    private fun battery(s: WidgetSnapshot, a: WidgetActions, size: WidgetSize): RemoteViews = when (size) {
        WidgetSize.CELL -> ui.root(a.panel(), ui.row(budsRing(s)))
        WidgetSize.SHORT -> ui.root(a.panel(), ui.row(pairRings(s)))
        WidgetSize.MEDIUM -> ui.root(a.panel(), ui.row(splitRings(s)))
        WidgetSize.WIDE -> ui.root(a.panel(), ui.row(splitRings(s) + modeDisc(s, a)))
        WidgetSize.TALL -> ui.root(a.panel(), *pairRings(s).map { ui.row(it) }.toTypedArray())
        WidgetSize.SQUARE -> ui.root(a.panel(), *ui.grid(2, splitRings(s) + modeDisc(s, a)).toTypedArray())
        WidgetSize.LARGE -> ui.root(a.panel(), ui.row(splitRings(s, large = true)))
        WidgetSize.HUGE -> ui.root(a.panel(), *ui.grid(2, splitRings(s, large = true) + modeDisc(s, a, large = true)).toTypedArray())
    }

    private fun modes(s: WidgetSnapshot, a: WidgetActions, size: WidgetSize): RemoteViews = when (size) {
        WidgetSize.CELL -> ui.root(null, ui.row(currentMode(s, a)))
        WidgetSize.SHORT, WidgetSize.MEDIUM -> ui.root(null, ui.row(modeSlider(s, a)))
        WidgetSize.WIDE -> ui.root(null, ui.row(modeSlider(s, a, art = 42f)))
        WidgetSize.TALL -> ui.root(null, ui.row(modeSlider(s, a, tall = true)))
        WidgetSize.SQUARE -> {
            // Three modes leave a free cell: the most useful switch goes there
            val extra = toggleList(s, a).take(1).map { it.button(big = true) }.takeIf { s.modes.size % 2 == 1 }.orEmpty()
            ui.root(null, *ui.grid(2, modeButtons(s, a, big = true) + extra).toTypedArray())
        }
        WidgetSize.LARGE -> ui.root(null, ui.largeRow(listOf(modeSlider(s, a, art = 46f))), ui.row(toggleList(s, a).map { it.button() }))
        WidgetSize.HUGE -> ui.root(
            null,
            *ui.grid(2, modeButtons(s, a, big = true, art = 56f)).toTypedArray(),
            ui.row(toggleList(s, a).map { it.button() })
        )
    }

    private fun toggles(s: WidgetSnapshot, a: WidgetActions, size: WidgetSize): RemoteViews {
        val all = toggleList(s, a)
        return when (size) {
            WidgetSize.CELL -> ui.root(null, ui.row(all.first().button(big = true)))
            WidgetSize.SHORT -> ui.root(null, ui.row(all.take(3).map { it.button() }))
            WidgetSize.MEDIUM, WidgetSize.WIDE -> ui.root(null, ui.row(all.map { it.button() }))
            WidgetSize.TALL -> ui.root(null, *all.map { ui.row(it.button()) }.toTypedArray())
            else -> ui.root(null, *ui.grid(2, all.map { it.button(big = true) }).toTypedArray())
        }
    }

    private fun presets(s: WidgetSnapshot, current: ListeningPreset?, a: WidgetActions, size: WidgetSize): RemoteViews {
        val active = current?.takeIf { s.isConnected }
        val last = if (before == null) active else before.preset?.takeIf { old?.isConnected == true }
        fun buttons(showLabel: Boolean) = ListeningPreset.entries.map {
            ui.button(it.iconRes, text(it.shortTitleRes), active == it, a.preset(it), showLabel, was = last == it)
        }
        val wide = ListeningPreset.entries.map {
            ui.wideButton(it.iconRes, text(it.shortTitleRes), text(it.summaryRes), active == it, a.preset(it), was = last == it)
        }
        val automations = a.app(LibrePodsIntents.Routes.AUTOMATIONS)
        val more = ui.button(R.drawable.ic_w_panel, text(R.string.w_presets_more), false, automations)
        val wideMore = ui.wideButton(R.drawable.ic_w_panel, text(R.string.w_presets_more), text(R.string.w_presets_more_desc), false, automations)
        return when (size) {
            // Goes through the presets one by one
            WidgetSize.CELL -> {
                val next = ListeningPreset.entries.let { it[((active?.ordinal ?: -1) + 1) % it.size] }
                val shown = active ?: next
                ui.root(null, ui.row(ui.button(shown.iconRes, text(shown.shortTitleRes), active != null, a.preset(next), showLabel = true, big = true, was = active != null && last == active)))
            }
            WidgetSize.SHORT -> ui.root(null, ui.row(buttons(false).take(3)))
            WidgetSize.MEDIUM -> ui.root(null, ui.row(buttons(false)))
            WidgetSize.WIDE -> ui.root(null, ui.row(buttons(true)))
            WidgetSize.TALL -> ui.root(null, *buttons(false).map { ui.row(it) }.toTypedArray())
            WidgetSize.SQUARE -> ui.root(null, *ui.grid(2, buttons(true) + more).toTypedArray())
            WidgetSize.LARGE, WidgetSize.HUGE -> ui.root(null, *ui.grid(2, wide + wideMore).toTypedArray())
        }
    }

    private fun find(s: WidgetSnapshot, data: WidgetData, a: WidgetActions, size: WidgetSize): RemoteViews {
        val soundIcon = if (data.soundPlaying) R.drawable.ic_w_stop else R.drawable.ic_w_sound
        val soundLabel = text(if (data.soundPlaying) R.string.find_stop_sound else R.string.w_find_sound)
        val radarClick = a.app(LibrePodsIntents.Routes.FIND_AIRPODS)
        fun sound(big: Boolean = false) =
            ui.button(soundIcon, soundLabel, data.soundPlaying, a.findSound(), showLabel = false, big = big, was = (before ?: data).soundPlaying)
        fun radar(big: Boolean = false) =
            ui.button(R.drawable.ic_qs_find_radar, text(R.string.w_find_radar), false, radarClick, showLabel = false, big = big)

        val place = data.place
        val placeTitle = when {
            s.isConnected -> text(R.string.w_find_connected)
            place != null -> text(R.string.w_find_last_seen)
            else -> text(R.string.w_find_no_place)
        }
        val placeDetail = when {
            s.isConnected -> text(R.string.w_find_connected_desc)
            place != null -> data.placeTime
            else -> text(R.string.w_find_no_place_hint)
        }
        val placeButton = ui.wideButton(
            icon = R.drawable.ic_w_place,
            label = placeTitle,
            sublabel = placeDetail,
            active = false,
            onClick = if (place != null && !s.isConnected) a.map(place) else radarClick
        )
        return when (size) {
            WidgetSize.CELL -> ui.root(null, ui.row(radar(big = true)))
            WidgetSize.SHORT, WidgetSize.MEDIUM -> ui.root(null, ui.row(sound(), radar()))
            WidgetSize.WIDE -> ui.root(null, ui.wideFirstRow(placeButton, sound(), radar()))
            WidgetSize.TALL -> ui.root(null, ui.row(sound()), ui.row(radar()))
            else -> ui.root(null, ui.row(placeButton), ui.row(sound(big = true), radar(big = true)))
        }
    }

    private fun heart(s: WidgetSnapshot, heart: HeartSummary?, a: WidgetActions, size: WidgetSize): RemoteViews {
        val measuring = s.measuringHeartRate
        val history = a.app(LibrePodsIntents.Routes.HEART_RATE)
        val value = heart?.last?.toString() ?: "—"
        val time = when {
            measuring -> text(R.string.w_heart_now)
            heart != null -> heart.lastTime
            else -> text(R.string.w_heart_empty)
        }
        fun stat() = ui.stat(value, time, heart = true, onClick = history)
        fun toggle() = ui.button(
            icon = if (measuring) R.drawable.ic_w_stop else R.drawable.ic_w_play,
            label = text(if (measuring) R.string.w_heart_stop else R.string.w_heart_start),
            active = measuring,
            onClick = a.heartRate(),
            showLabel = false,
            was = (old ?: s).measuringHeartRate
        )

        val (chartWidth, chartHeight) = when (size) {
            WidgetSize.SQUARE -> 140 to 62
            WidgetSize.LARGE -> 200 to 70
            WidgetSize.HUGE -> 200 to 115
            else -> 105 to 70
        }
        val chart = heart?.let {
            ui.chart(HeartChart.draw(it, chartWidth, chartHeight, context.resources.displayMetrics.density), heartDescription(it))
        } ?: ui.message(R.drawable.ic_w_heart, text(R.string.w_heart_hint))
        val stats = heart?.let {
            ui.lowRow(
                listOf(
                    ui.smallStat(it.min.toString(), text(R.string.hr_stat_min)),
                    ui.smallStat(it.average.toString(), text(R.string.hr_stat_avg)),
                    ui.smallStat(it.max.toString(), text(R.string.hr_stat_max))
                )
            )
        }
        val header = ui.header(R.drawable.ic_w_heart, text(R.string.w_title_heart), time, history)
        return when (size) {
            WidgetSize.CELL -> ui.root(history, ui.row(stat()))
            WidgetSize.SHORT -> ui.root(history, ui.row(stat(), toggle()))
            // A line is too low for the hint about the chart
            WidgetSize.MEDIUM -> ui.root(history, ui.row(stat(), if (heart != null) chart else toggle()))
            WidgetSize.WIDE -> ui.root(
                history,
                if (heart != null) ui.row(stat(), chart, toggle()) else ui.wideLastRow(stat(), toggleWide(s, a))
            )
            WidgetSize.TALL -> ui.root(history, ui.row(stat()), ui.row(toggle()))
            WidgetSize.SQUARE -> ui.root(history, *listOfNotNull(ui.row(stat(), toggle()), ui.row(chart), stats).toTypedArray())
            WidgetSize.LARGE, WidgetSize.HUGE -> ui.root(
                history,
                *listOfNotNull(
                    header,
                    ui.wideLastRow(ui.stat(value, text(R.string.bpm_unit)), chart, tall = true),
                    stats.takeIf { size == WidgetSize.HUGE },
                    ui.row(toggleWide(s, a))
                ).toTypedArray()
            )
        }
    }

    private fun toggleWide(s: WidgetSnapshot, a: WidgetActions) = ui.wideButton(
        icon = if (s.measuringHeartRate) R.drawable.ic_w_stop else R.drawable.ic_w_play,
        label = text(if (s.measuringHeartRate) R.string.w_heart_stop_long else R.string.w_heart_start_long),
        sublabel = null,
        active = s.measuringHeartRate,
        onClick = a.heartRate(),
        was = (old ?: s).measuringHeartRate
    )

    private fun heartDescription(heart: HeartSummary) =
        "${text(R.string.w_title_heart)}: ${text(R.string.hr_stat_min)} ${heart.min}, " +
            "${text(R.string.hr_stat_avg)} ${heart.average}, ${text(R.string.hr_stat_max)} ${heart.max}"
}
