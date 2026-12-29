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
    const val ACTION_TOGGLE_EAR_DETECTION = "me.kavishdevar.librepods.pixel.action.TOGGLE_EAR_DETECTION"
    const val ACTION_TOGGLE_ADAPTIVE_VOLUME = "me.kavishdevar.librepods.pixel.action.TOGGLE_ADAPTIVE_VOLUME"
    const val ACTION_TOGGLE_FIND_SOUND = "me.kavishdevar.librepods.pixel.action.TOGGLE_FIND_SOUND"
    const val ACTION_TOGGLE_HEART_RATE = "me.kavishdevar.librepods.pixel.action.TOGGLE_HEART_RATE"

    /** No reminders about forgotten AirPods at this place any more. */
    const val ACTION_QUIET_PLACE = "me.kavishdevar.librepods.pixel.action.QUIET_PLACE"

    object Extras {
        const val LATITUDE = "me.kavishdevar.librepods.pixel.extra.LATITUDE"
        const val LONGITUDE = "me.kavishdevar.librepods.pixel.extra.LONGITUDE"
        const val MAC_ADDRESS = "me.kavishdevar.librepods.pixel.extra.MAC_ADDRESS"
        const val ANC_MODE = "me.kavishdevar.librepods.pixel.extra.ANC_MODE"
        const val PRESET_ID = "me.kavishdevar.librepods.pixel.extra.PRESET_ID"
        const val OPEN_ROUTE = "me.kavishdevar.librepods.pixel.extra.OPEN_ROUTE"

        /** Connect first and run the command once the AirPods are ready. */
        const val CONNECT_IF_NEEDED = "me.kavishdevar.librepods.pixel.extra.CONNECT_IF_NEEDED"
    }

    object Routes {
        /** The settings of the AirPods themselves */
        const val AIRPODS = "airpods"
        const val FIND_AIRPODS = "find_airpods"
        const val AUTOMATIONS = "automations"
        const val QS_SETTINGS = "qs_settings"
        const val WIDGETS = "widgets"
        const val HEART_RATE = "heart_rate"
    }
}
