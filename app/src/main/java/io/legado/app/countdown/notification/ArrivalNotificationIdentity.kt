package io.legado.app.countdown.notification

import io.legado.app.countdown.data.EventTransport

object ArrivalNotificationIdentity {
    const val ID = 1

    fun tag(eventId: String): String = EventTransport.wireId(eventId)
}
