package me.kavishdevar.librepods.data.app

object LibrePodsIntents {
    const val ACTION_CONNECT = "me.kavishdevar.librepods.pixel.action.CONNECT"
    const val ACTION_TAKEOVER = "me.kavishdevar.librepods.pixel.action.TAKEOVER"
    const val ACTION_SET_ANC_MODE = "me.kavishdevar.librepods.pixel.action.SET_ANC_MODE"
    const val ACTION_CYCLE_ANC_MODE = "me.kavishdevar.librepods.pixel.action.CYCLE_ANC_MODE"
    const val ACTION_TOGGLE_CONVERSATION_AWARENESS = "me.kavishdevar.librepods.pixel.action.TOGGLE_CONVERSATION_AWARENESS"
    const val ACTION_TOGGLE_HEARING_PROTECTION = "me.kavishdevar.librepods.pixel.action.TOGGLE_HEARING_PROTECTION"
    const val ACTION_APPLY_PRESET = "me.kavishdevar.librepods.pixel.action.APPLY_PRESET"
    const val ACTION_UPDATE_WIDGETS = "me.kavishdevar.librepods.pixel.action.UPDATE_WIDGETS"

    object Extras {
        const val MAC_ADDRESS = "me.kavishdevar.librepods.pixel.extra.MAC_ADDRESS"
        const val ANC_MODE = "me.kavishdevar.librepods.pixel.extra.ANC_MODE"
        const val PRESET_ID = "me.kavishdevar.librepods.pixel.extra.PRESET_ID"
        const val OPEN_ROUTE = "me.kavishdevar.librepods.pixel.extra.OPEN_ROUTE"
    }

    object Routes {
        const val FIND_AIRPODS = "find_airpods"
        const val AUTOMATIONS = "automations"
        const val QS_SETTINGS = "qs_settings"
    }
}
