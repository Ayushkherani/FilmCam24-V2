package com.candidroll.app.data.model

enum class FlashModeOption(val label: String) {
    AUTO("AUTO"),
    ON("ON"),
    OFF("OFF");

    fun next(): FlashModeOption = when (this) {
        AUTO -> ON
        ON -> OFF
        OFF -> AUTO
    }
}
