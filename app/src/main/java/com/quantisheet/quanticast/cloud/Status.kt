package com.quantisheet.quanticast.cloud

/** What the line under "Save to" says about uploads. */
data class Status(val kind: Kind, val words: String) {
    enum class Kind { Ready, Sending, Waiting, Done, Trouble }
}

/** What is known about uploads right now, to be put in words. */
data class Progress(
    val problem: String? = null, val waiting: Int = 0, val percent: Int = 0,
    /** The last try failed for a passing reason, such as a busy server, and Android will try again. */
    val stalled: Boolean = false,
    val recording: Boolean = false, val online: Boolean = true, val wifiOnly: Boolean = false, val onWifi: Boolean = true, val everDone: Boolean = false,
) {
    fun status(): Status {
        val what = if (waiting == 1) "1 recording" else "$waiting recordings"
        return when {
            problem != null -> Status(Status.Kind.Trouble, problem)
            waiting == 0 -> if (everDone) Status(Status.Kind.Done, "Everything is uploaded") else Status(Status.Kind.Ready, "Ready to upload")
            recording -> Status(Status.Kind.Waiting, "$what waiting until you stop recording")
            !online -> Status(Status.Kind.Waiting, "$what waiting for a connection")
            wifiOnly && !onWifi -> Status(Status.Kind.Waiting, "$what waiting for Wi-Fi")
            stalled -> Status(Status.Kind.Waiting, "$what waiting to try again")
            else -> Status(Status.Kind.Sending, "Uploading $what, $percent%")
        }
    }
}
