package com.quantisheet.quanticast.cloud

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Lets a phone do the typing for a TV. The TV shows a square code; the phone opens it, which loads one small page from the
 * TV itself over the home or office Wi-Fi, and what is pasted there comes straight back. Nothing goes through a server.
 *
 * The page's address holds an unguessable name, and after the # a one-time key that phones never send. The page scrambles
 * the text with it, so others on the Wi-Fi can't read an access key. It takes one answer and then closes.
 */
class PhoneLink(at: InetAddress, private val page: String, private val got: (String) -> Unit) : AutoCloseable {
    private val name = random(16)
    private val key = ByteArray(LONGEST).also { SecureRandom().nextBytes(it) }
    private val socket = ServerSocket(0, 8, at)
    private val workers = Executors.newFixedThreadPool(3) { r -> Thread(r, "QuantiClip phone link").apply { isDaemon = true } }
    private var used = false

    /** What the square code says. */
    val address = "http://${at.hostAddress}:${socket.localPort}/$name#${url64(key)}"

    init {
        thread(isDaemon = true, name = "QuantiClip phone link") {
            while (true) {
                val s = try { socket.accept() } catch (_: SocketException) { break }
                try { workers.execute { s.use { runCatching { it.soTimeout = 5000; answer(it) } } } } catch (_: java.util.concurrent.RejectedExecutionException) { s.close() }
            }
        }
    }

    private fun answer(s: Socket) {
        val input = s.getInputStream().buffered()
        val (method, path) = line(input).split(" ").let { it[0] to (it.getOrNull(1) ?: "") }
        var length = 0; var lines = 0
        while (true) { val l = line(input); if (l.isEmpty()) break; if (++lines > 60) return; if (l.startsWith("content-length:", true)) length = l.substringAfter(':').trim().toIntOrNull() ?: return }
        if (path != "/$name") return reply(s, 404, "Not found")
        if (method == "GET") return reply(s, 200, page)
        if (method != "POST" || length !in 2..2 * LONGEST) return reply(s, 400, "")
        val sent = ByteArray(length); var n = 0
        while (n < length) { val r = input.read(sent, n, length - n); if (r < 0) return; n += r }
        val text = unscramble(String(sent, Charsets.US_ASCII)) ?: return reply(s, 400, "")
        synchronized(this) { if (used) return reply(s, 410, ""); used = true }
        reply(s, 200, "ok")
        got(text)
    }

    private fun unscramble(hex: String): String? {
        if (hex.length % 2 != 0 || hex.any { it !in "0123456789abcdef" }) return null
        val b = ByteArray(hex.length / 2) { ((hex.substring(2 * it, 2 * it + 2).toInt(16)) xor key[it].toInt()).toByte() }
        return String(b, Charsets.US_ASCII).takeIf { t -> t.all { it.code in 0x21..0x7E } }
    }

    private fun line(i: InputStream) = buildString { while (true) { val b = i.read(); if (b < 0 || b == '\n'.code) break; if (length > 4000) throw java.io.IOException("too long"); if (b != '\r'.code) append(b.toChar()) } }

    private fun reply(s: Socket, code: Int, text: String) {
        val b = text.toByteArray()
        s.getOutputStream().apply {
            write(("HTTP/1.1 $code X\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n" +
                "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'\r\nConnection: close\r\n\r\n").toByteArray())
            write(b); flush()
        }
    }

    override fun close() { runCatching { socket.close() }; workers.shutdown() }

    companion object {
        /** The longest code or key it can carry. */
        const val LONGEST = 96

        private fun random(n: Int) = url64(ByteArray(n).also { SecureRandom().nextBytes(it) })
        private fun url64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        private fun html(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

        /** The page for signing in to Dropbox: open its own sign-in page, then bring the code back. */
        fun dropboxPage(signIn: String) = page("Connect Dropbox", "Your TV will save recordings to your Dropbox.",
            """<li><b>Sign in to Dropbox</b><span>Press Allow. Dropbox then shows a code. Copy it.</span><a class="b" href="${html(signIn)}" target="_blank" rel="noopener noreferrer">Open Dropbox</a></li>""", "Paste the code", "Code from Dropbox")

        fun quantiLinkPage(site: String) = page("Connect QuantiLink", "Your TV will save recordings to QuantiLink.",
            """<li><b>Make an access key</b><span>In QuantiLink, press your name, then Account settings, then Desktop sync. Make a key for this TV and copy it.</span><a class="b" href="${html(site)}" target="_blank" rel="noopener noreferrer">Open QuantiLink</a></li>""", "Paste the key", "Access key")

        private fun page(title: String, words: String, first: String, second: String, hint: String) = """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$title</title><style>
:root{color-scheme:light dark;--page:#f5f5f7;--card:#fff;--ink:#1d1d1f;--soft:#6e6e73;--line:rgba(0,0,0,.09);--fill:rgba(0,0,0,.055)}
@media(prefers-color-scheme:dark){:root{--page:#000;--card:#161618;--ink:#f5f5f7;--soft:#98989d;--line:rgba(255,255,255,.12);--fill:rgba(255,255,255,.1)}}
*{box-sizing:border-box}body{margin:0;background:var(--page);color:var(--ink);font:17px/1.42 -apple-system,BlinkMacSystemFont,Inter,Roboto,"Segoe UI",sans-serif;letter-spacing:-.01em;-webkit-text-size-adjust:100%}
main{max-width:440px;margin:0 auto;padding:44px 20px}.k{color:var(--soft);font-size:13px;font-weight:600;letter-spacing:0}h1{font-size:30px;line-height:1.15;letter-spacing:-.022em;margin:6px 0 8px}p{color:var(--soft);margin:0 0 26px}
ol{list-style:none;margin:0;padding:0;background:var(--card);border:1px solid var(--line);border-radius:22px;box-shadow:0 8px 28px rgba(0,0,0,.05)}li{padding:22px}li+li{border-top:1px solid var(--line)}b{display:block;font-weight:600}span{display:block;color:var(--soft);font-size:15px;margin:4px 0 14px}
.b,button{display:block;width:100%;border:0;border-radius:99px;padding:14px;font:inherit;font-weight:600;text-align:center;text-decoration:none;background:var(--fill);color:var(--ink)}
button{background:linear-gradient(#e8463e,#b81f1e);color:#fff}button:disabled{opacity:.45}
input{width:100%;margin:12px 0;padding:14px 16px;border:1px solid var(--line);border-radius:14px;background:var(--page);color:var(--ink);font:16px/1.3 ui-monospace,Menlo,monospace}input:focus{outline:2px solid #d6302a;outline-offset:1px}
#m{color:var(--soft);font-size:15px;margin:18px 4px 0}</style></head><body><main><div class="k">QuantiClip</div><h1>$title</h1><p>$words</p><form id="f"><ol>$first
<li><b>$second</b><input id="t" aria-label="$hint" placeholder="$hint" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false"><button id="s">Send to the TV</button></li></ol></form><div id="m" role="status"></div></main><script>
const $=i=>document.getElementById(i),say=t=>$('m').textContent=t;
$('f').onsubmit=async e=>{e.preventDefault();
const v=$('t').value.replace(/\s+/g,'');if(!v)return say('Paste it first.');if(!/^[\x21-\x7e]+$/.test(v)||v.length>$LONGEST)return say("That doesn't look right. Copy it again.");
let k;try{k=atob(location.hash.slice(1).replace(/-/g,'+').replace(/_/g,'/'))}catch(_){k=''}if(k.length<v.length)return say('Scan the code on the TV again.');
$('s').disabled=true;let h='';for(let i=0;i<v.length;i++)h+=(v.charCodeAt(i)^k.charCodeAt(i)).toString(16).padStart(2,'0');
try{const r=await fetch(location.pathname,{method:'POST',body:h});if(r.ok){$('f').remove();say('Sent. Look at your TV to finish.')}else say('That code was already used. Scan the new one on the TV.')}catch(_){$('s').disabled=false;say("Couldn't reach the TV. Check that this phone is on the same Wi-Fi.")}}
</script></body></html>"""
    }
}
