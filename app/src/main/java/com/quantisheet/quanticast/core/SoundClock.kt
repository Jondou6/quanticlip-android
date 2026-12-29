package com.quantisheet.quanticast.core

/**
 * Keeps the sound lined up with the pictures over a long meeting.
 *
 * Sound is stamped by counting samples, but the microphone's own clock never runs at exactly
 * the same speed as the system clock the pictures use, and a busy phone can lose a few samples.
 * Over an hour either one can pull the voice a second or more away from the picture.
 * Every so often the recorder asks Android where a sample really sat in time and calls [correction]:
 * a positive answer is that many samples of silence to put in (sound was running early),
 * a negative one is that many samples to leave out (sound was running late).
 */
class SoundClock(private val rate: Int, private val frame0Us: Long, private val toleranceUs: Long = 30_000) {
    /** Samples written to the file so far. */
    var written = 0L
        private set

    fun stampUs(): Long = frame0Us + written * 1_000_000L / rate
    fun wrote(n: Int) { written += n }

    /** [atNs] and [position] come from AudioRecord.getTimestamp; [read] is how many samples have been read from the device so far. */
    fun correction(atNs: Long, position: Long, read: Long, most: Int): Int {
        val realUs = atNs / 1000 + (read - position) * 1_000_000L / rate
        val driftUs = realUs - stampUs()
        if (driftUs in -toleranceUs..toleranceUs) return 0
        val n = (driftUs * rate / 1_000_000L).toInt()
        return n.coerceIn(-most, rate * 2) // never more than two seconds of silence at once, never drop more than one chunk
    }
}
