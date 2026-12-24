package com.quantisheet.quanticast.cloud

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * A recording on its way to the cloud, or already there. The folder is fixed when it is lined up, so choosing another one
 * later moves only new recordings.
 */
data class Item(
    val path: String, val name: String, val takenAt: Long, val folder: String, val shown: String, val seconds: Double = 0.0,
    /** Clear it off this device once the service has it and the checksum matches. */
    val clear: Boolean = false,
    /** The person sent it themselves, so it goes even while new recordings stay on this device. */
    val byHand: Boolean = false,
    val session: String? = null, val offset: Long = 0,
    /** When it arrived, or 0 while it is waiting; with the size and time of the file that was sent. */
    val sentAt: Long = 0, val size: Long = 0, val modified: Long = 0,
) {
    val file get() = File(path)
    val sent get() = sentAt > 0
}

/** The recordings to send and the ones sent, kept on disk so they survive the app closing and the device restarting. */
class Queue(private val file: File) {
    private var list: List<Item> = try {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Item(it.getString("path"), it.getString("name"), it.getLong("takenAt"), it.getString("folder"), it.getString("shown"), it.optDouble("seconds", 0.0), it.optBoolean("clear"), it.optBoolean("byHand"),
                it.optString("session").ifEmpty { null }, it.optLong("offset"), it.optLong("sentAt"), it.optLong("size"), it.optLong("modified"))
        }
    } catch (_: java.io.IOException) { emptyList() } catch (_: JSONException) { emptyList() }

    @Synchronized fun all(): List<Item> = list
    @Synchronized fun find(path: String): Item? = list.firstOrNull { it.path == path }

    /** Lines up a recording. One already waiting isn't sent twice; sending it by hand makes it go whatever the settings say. */
    @Synchronized fun add(i: Item) {
        val old = find(i.path)
        if (old != null && !old.sent && old.folder == i.folder) { if (i.byHand && !old.byHand) change(i.path) { it.copy(byHand = true) }; return }
        write(list.filter { it.path != i.path } + i)
    }
    @Synchronized fun change(path: String, how: (Item) -> Item) = write(list.map { if (it.path == path) how(it) else it })
    @Synchronized fun changeAll(how: (Item) -> Item) = write(list.map(how))
    @Synchronized fun remove(path: String) = write(list.filter { it.path != path })
    @Synchronized fun clear() = write(emptyList())

    /** Forgets old arrivals that aren't on this device any more, keeping the newest [KEEP] to show. */
    @Synchronized fun tidy() {
        val gone = list.filter { it.sent && !it.file.exists() }.sortedByDescending { it.sentAt }.drop(KEEP).toSet()
        if (gone.isNotEmpty()) write(list - gone)
    }

    /** Written beside and then swapped in, so a crash halfway leaves the old list whole. */
    private fun write(next: List<Item>) {
        if (next == list) return
        val a = JSONArray()
        next.forEach {
            a.put(JSONObject().put("path", it.path).put("name", it.name).put("takenAt", it.takenAt).put("folder", it.folder).put("shown", it.shown).put("seconds", it.seconds).put("clear", it.clear).put("byHand", it.byHand)
                .put("session", it.session).put("offset", it.offset).put("sentAt", it.sentAt).put("size", it.size).put("modified", it.modified))
        }
        val beside = File(file.path + ".new")
        FileOutputStream(beside).use { it.write(a.toString().toByteArray()); it.fd.sync() }
        check(beside.renameTo(file)) { "couldn't save the upload list" }
        list = next
    }

    private companion object { const val KEEP = 10 }
}

/** What one pass over the queue came to. */
enum class Pass { Done, TryLater, SignInAgain }

/**
 * Sends everything waiting, oldest first. A recording the service refuses stays in the queue and the rest still go; a lost
 * connection or sign-in stops the pass. Only the ones that are [wanted] go, and one deleted from this device is skipped.
 * A recording counts as sent only when the service has all of it and the checksum matches (see [Service.upload]).
 */
fun Queue.send(
    service: Service, keepGoing: () -> Boolean = { true }, wanted: (Item) -> Boolean = { true },
    moved: (Item, Long) -> Unit = { _, _ -> }, said: (String?) -> Unit = {}, arrived: (Item) -> Unit = {},
): Pass {
    var refused: String? = null
    for (w in all().filter { !it.sent && wanted(it) }) {
        if (!keepGoing()) return Pass.TryLater
        val i = find(w.path)?.takeIf { !it.sent } ?: continue
        val f = i.file
        if (!f.exists()) { remove(i.path); continue }
        val size = f.length(); val modified = f.lastModified()
        // An upload begun with a different version of the file can't be carried on.
        val same = i.session != null && i.size == size && i.modified == modified
        if (!same) change(i.path) { it.copy(session = null, offset = 0, size = size, modified = modified) }
        try {
            service.upload(Upload(f, i.name, i.takenAt, i.folder, i.session.takeIf { same }, if (same) i.offset else 0,
                reached = { s, o -> change(i.path) { it.copy(session = s, offset = o) } }, moved = { moved(i, it) }, keepGoing = { keepGoing() && find(i.path) != null }))
            change(i.path) { it.copy(session = null, offset = 0, sentAt = System.currentTimeMillis()) }
            find(i.path)?.let(arrived)
        } catch (e: CloudProblem.Refused) { refused = e.message }
        catch (e: CloudProblem.TryLater) { if (find(i.path) == null) continue; said(refused); return Pass.TryLater }
        catch (e: CloudProblem.SignInAgain) { said(e.message); return Pass.SignInAgain }
    }
    said(refused)
    return if (refused == null) Pass.Done else Pass.TryLater
}

/** True when [i]'s file may be cleared off this device: it was asked for, it arrived, and the file is still the one that was sent. */
fun mayClear(i: Item): Boolean = i.sent && i.clear && i.file.let { it.exists() && it.length() == i.size && it.lastModified() == i.modified }
