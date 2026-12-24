package com.quantisheet.quanticast.cloud

import java.io.File

/**
 * A folder on a cloud service. [path] is what the service understands (the top level is empty); [shown] is how to write it
 * for the person.
 */
data class Folder(val name: String, val path: String, val shown: String = path)

/** Who is signed in, and where their recordings go unless they pick another folder. */
data class Account(val label: String, val home: Folder)

/**
 * One recording on its way up. Recordings are long, so they go in pieces: [session] and [offset] say how far the last try
 * got, and [reached] is called after every piece so the next try carries on from there.
 */
class Upload(
    val file: File, val name: String, val takenAt: Long, val folder: String,
    val session: String? = null, val offset: Long = 0,
    val reached: (session: String?, offset: Long) -> Unit = { _, _ -> },
    /** Called as bytes leave, for the progress on screen. */
    val moved: (Long) -> Unit = {},
    /** Asked between small amounts of data; false stops right away. */
    val keepGoing: () -> Boolean = { true },
) {
    /** The same, for reading a piece without sending it, so the progress on screen doesn't jump. */
    internal fun quiet() = Upload(file, name, takenAt, folder, keepGoing = keepGoing)
}

/** Somewhere recordings can be sent. Every call blocks, so call from a background thread. All throw [CloudProblem]. */
interface Service {
    val name: String
    fun account(): Account
    fun folders(path: String): List<Folder>
    fun createFolder(parent: String, name: String): Folder
    /** Returns only when the service has the whole file and its checksum matches the one on this device. */
    fun upload(u: Upload)
}

/** Why a call failed, sorted by what to do about it. */
sealed class CloudProblem(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No connection, or the service is busy: try again later without bothering anyone. */
    class TryLater(message: String, cause: Throwable? = null) : CloudProblem(message, cause)
    /** Access was removed or has run out: nothing works until the person signs in again. */
    class SignInAgain(message: String) : CloudProblem(message)
    /** The service said no to this one thing, such as a full account or a folder that can't be written to. */
    class Refused(message: String) : CloudProblem(message)
}

/** The size of the pieces a recording goes up in, unless the service picks one. QuantiLink takes at most 8 MB at a time. */
internal const val PIECE = 8L * 1024 * 1024

/** Goes over the pieces of [u] from [from], giving up if the service keeps moving the mark without getting anywhere. */
internal fun inPieces(u: Upload, from: Long, size: Long, session: String, piece: Long = PIECE, send: (offset: Long, count: Long) -> Long): Long {
    var at = from; var stuck = 0
    while (at < size) {
        val next = send(at, minOf(piece, size - at))
        if (next > at) stuck = 0 else if (++stuck > 3) throw CloudProblem.TryLater("The upload isn't getting anywhere.")
        at = next; u.reached(session, at); u.moved(at)
    }
    return at
}
